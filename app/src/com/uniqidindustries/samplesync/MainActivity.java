package com.uniqidindustries.samplesync;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Lists new samples per pack with a category each, lets you change it on pads, and sends them to the MPC. */
public final class MainActivity extends Activity {
    private static final String LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK", AUDIO = "android.permission.READ_MEDIA_AUDIO";
    private static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int TRASH = 3, FOLDER = 4, MAX_TRASH = 500; // files per question; Android has a limit
    private static final String STORAGE = "com.android.externalstorage.documents"; // not Downloads or a cloud service
    private static final long RETRY_MS = 2000;
    private static final String[] TABS = {"New", "Synced", "Skipped"};

    private final ExecutorService worker = Executors.newSingleThreadExecutor(); // reading the phone, then the MPC, in order
    private final ExecutorService adding = Executors.newSingleThreadExecutor(); // shared files; doesn't wait for the MPC
    private Library library;
    private Ledger ledger;
    private List<Library.Sample> all = new ArrayList<>();
    private final List<Library.Sample> items = new ArrayList<>(); // everything in the open tab, in order
    private final List<Object> shown = new ArrayList<>(); // the rows: a Pack, then its samples unless it is closed
    private final Set<String> closed = new HashSet<>(); // names of packs
    private List<Uri> doomed = new ArrayList<>(); // the app's own copies, to delete once Android's question is answered
    private int busy; // shared files being added
    private String head = "", text = "";
    private AlertDialog settings;
    private Ledger.State tab = Ledger.State.NEW;
    private Library.Sample selected;
    private boolean kind; // the pads show loop categories
    private List<String> cards = new ArrayList<>(); // empty while not connected
    private volatile int request; // the latest check of the connection; older answers are ignored
    private String note = ""; // shown once, below the next summary
    private boolean syncing, askedNetwork, askedAudio, backActive;
    private volatile boolean stopSync;

    private PadGrid light;
    private TextView empty, title, detail, sync, barName, barTime, barButton;
    private LinearLayout screen, chips, panel, choices;
    private ListView list;
    private Rows rows;
    private SeekBar seek;
    private boolean seeking;
    private Player player;
    private final Runnable tick = this::showTime;
    private final OnBackInvokedCallback back = () -> select(null);

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        library = new Library(this);
        ledger = Library.ledger(this);
        int gap = Look.dp(this, 16);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left + gap, i.top + gap / 2, i.right + gap, i.bottom);
            return WindowInsets.CONSUMED;
        });

        TextView name = Look.text(this, 22, Look.INK, Typeface.create("sans-serif-black", Typeface.NORMAL));
        name.setText("SAMPLESYNC");
        name.setLetterSpacing(0.18f);
        TextView options = button("Settings", Look.BUTTON, Look.WHITE);
        options.setPadding(gap, 0, gap, 0);
        options.setOnClickListener(v -> showSettings());
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1));
        head.addView(options);
        body.addView(head);

        // The "display": pad grid as status light, with the status in words next to it. Tap to try again.
        screen = new LinearLayout(this);
        screen.setGravity(Gravity.CENTER_VERTICAL);
        screen.setPadding(gap, gap, gap, gap);
        screen.setBackground(Look.pressable(this, Look.DISPLAY, 10));
        screen.setOnClickListener(v -> load());
        light = new PadGrid(this);
        screen.addView(light, new LinearLayout.LayoutParams(Look.dp(this, 56), Look.dp(this, 56)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(gap, 0, 0, 0);
        title = Look.text(this, 17, Look.YELLOW, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        detail = Look.text(this, 13, Look.WHITE, Typeface.MONOSPACE);
        words.addView(title);
        words.addView(detail);
        words.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        screen.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
        body.addView(screen, margins(gap / 2, 0));

        chips = new LinearLayout(this);
        body.addView(chips, margins(gap / 2, 0));

        rows = new Rows();
        list = new ListView(this);
        list.setAdapter(rows);
        list.setDivider(null);
        list.setDividerHeight(Look.dp(this, 8));
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setOnItemClickListener((p, v, i, id) -> {
            if (shown.get(i) instanceof Pack) {
                String pack = ((Pack) shown.get(i)).name;
                if (!closed.remove(pack)) closed.add(pack);
                refresh();
                return;
            }
            Library.Sample s = (Library.Sample) shown.get(i);
            if (s == selected) player.toggle();
            else select(s);
        });
        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(FILL, 0, 1);
        fill.topMargin = gap / 2;
        body.addView(list, fill);
        empty = Look.text(this, 15, Look.DIM, Typeface.DEFAULT, "No samples here yet.\n\nDownload some with Splice, share audio files or a zipped pack to SampleSync, or add a folder in Settings.");
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(gap, gap, gap, gap);
        empty.setVisibility(View.GONE);
        body.addView(empty, new LinearLayout.LayoutParams(fill));

        player = new Player(this, this::showPlayer);
        body.addView(makePanel(gap), margins(gap / 2, 0));

        sync = button("SYNC", Look.GREEN, Look.INK);
        sync.setTextSize(15);
        sync.setLetterSpacing(0.12f);
        sync.setMinHeight(Look.dp(this, 52));
        sync.setOnClickListener(v -> { if (syncing) stopSync = true; else if (tab == Ledger.State.SENT) cleanUp(); else chooseCard(null); });
        body.addView(sync, margins(gap / 2, gap / 2));
        setContentView(body);
        refresh();
        if (saved == null) receive(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        receive(i);
    }

    /** Files that were shared to the app, or a zip opened with it. */
    private void receive(Intent i) {
        String action = i.getAction();
        if ((i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return; // had these already
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_VIEW.equals(action)) uris.add(i.getData());
        else if (Intent.ACTION_SEND.equals(action)) uris.add(i.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class));
        else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            List<Uri> many = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class);
            if (many != null) uris.addAll(many);
        } else return;
        uris.removeIf(u -> u == null);
        busy++;
        status();
        adding.execute(() -> {
            Library.Added a = library.add(uris);
            List<Library.Sample> found = library.samples();
            runOnUiThread(() -> added(a, found));
        });
    }

    private void added(Library.Added a, List<Library.Sample> found) {
        busy--;
        if (isDestroyed()) return;
        status();
        if (a.fresh > 0 || a.known > 0) {
            tab = Ledger.State.NEW;
            if (a.pack != null) closed.remove(a.pack);
            Toast.makeText(this, a.fresh == 0 ? "These samples were added before" : a.fresh + (a.fresh == 1 ? " sample" : " samples") + " added", Toast.LENGTH_LONG).show();
        }
        if (a.problem != null || a.fresh + a.known == 0) {
            Problem p = Problem.adding(a.problem);
            show(new AlertDialog.Builder(this).setTitle(p.title).setMessage(p.text).setPositiveButton("OK", null).create());
        }
        if (syncing) { all = found; reselect(); refresh(); } // the sync has its own list
        else load();
    }

    private TextView button(String text, int color, int ink) {
        TextView b = Look.text(this, 13, ink, Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setText(text);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(Look.dp(this, 48));
        b.setBackground(Look.pressable(this, color, 8));
        return b;
    }

    private static LinearLayout.LayoutParams margins(int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(FILL, WRAP);
        p.topMargin = top;
        p.bottomMargin = bottom;
        return p;
    }

    /** Player and pads for the selected sample. */
    private View makePanel(int gap) {
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(gap / 2, gap / 2, gap / 2, gap / 2);
        panel.setBackground(Look.panel(this, Look.PAD_PANEL, 10));
        LinearLayout bar = new LinearLayout(this), words = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        barButton = button("", Look.GREEN, Look.INK);
        barButton.setTextSize(20);
        barButton.setOnClickListener(v -> player.toggle());
        bar.addView(barButton, new LinearLayout.LayoutParams(Look.dp(this, 48), Look.dp(this, 48)));
        words.setOrientation(LinearLayout.VERTICAL);
        barName = Look.text(this, 13, Look.WHITE, Typeface.create("sans-serif-medium", Typeface.NORMAL));
        barName.setSingleLine();
        barName.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        barName.setPadding(gap, 0, 0, 0);
        seek = new SeekBar(this);
        seek.setProgressTintList(ColorStateList.valueOf(Look.CYAN));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(Look.PAD));
        seek.setThumbTintList(ColorStateList.valueOf(Look.CYAN));
        seek.setContentDescription("Position");
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int ms, boolean user) { if (user && !seeking) player.seek(ms); }
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { seeking = false; player.seek(s.getProgress()); }
        });
        words.addView(barName);
        words.addView(seek, new LinearLayout.LayoutParams(FILL, WRAP));
        bar.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
        barTime = Look.text(this, 13, Look.YELLOW, Typeface.MONOSPACE);
        bar.addView(barTime);
        panel.addView(bar);
        choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        panel.addView(choices);
        panel.setVisibility(View.GONE);
        return panel;
    }

    // ---- choosing ----

    private Category category(Library.Sample s) { return ledger.category(s.hash, s.guess); }

    /** Opens a sample and plays it; null closes the panel. */
    private void select(Library.Sample s) {
        selected = s;
        if (s == null) player.stop();
        else {
            kind = category(s).loop;
            player.play(s);
        }
        boolean open = s != null;
        if (open != backActive) {
            if (open) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
            else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
            backActive = open;
        }
        panel.setVisibility(open ? View.VISIBLE : View.GONE);
        drawChoices();
        rows.notifyDataSetChanged();
        int at = shown.indexOf(s);
        if (at >= 0) list.post(() -> list.smoothScrollToPosition(at));
    }

    private void drawChoices() {
        choices.removeAllViews();
        if (selected == null || syncing) return;
        Library.Sample s = selected;
        if (tab != Ledger.State.NEW) {
            TextView again = button(tab == Ledger.State.SENT ? "SEND AGAIN" : "BRING BACK", Look.BUTTON, Look.WHITE);
            again.setOnClickListener(v -> { ledger.renew(s.hash); select(null); refresh(); });
            choices.addView(again, margins(Look.dp(this, 8), 0));
            return;
        }
        Category now = category(s);
        LinearLayout row = padRow();
        for (boolean loop : new boolean[] {false, true})
            pad(row, loop ? "LOOP" : "ONE SHOT", kind == loop, Look.CYAN, v -> {
                kind = loop;
                // Same category on the other side: done. Otherwise the choice waits for a pad.
                if (now.name != null && now.loop != loop && Category.names(loop).contains(now.name)) {
                    ledger.choose(s.hash, new Category(loop, now.name));
                    refresh();
                }
                drawChoices();
            });
        List<String> names = new ArrayList<>(Category.names(kind));
        names.add("Skip");
        for (int i = 0; i < names.size() || i % 4 != 0; i++) {
            if (i % 4 == 0) row = padRow();
            if (i >= names.size()) { row.addView(new View(this), padSize()); continue; }
            String n = names.get(i);
            boolean skip = i == names.size() - 1;
            pad(row, n, !skip && now.loop == kind && n.equals(now.name), Look.ORANGE, v -> decide(s, skip ? null : new Category(kind, n)));
        }
    }

    private LinearLayout padRow() {
        LinearLayout r = new LinearLayout(this);
        choices.addView(r, margins(Look.dp(this, 6), 0));
        return r;
    }

    private LinearLayout.LayoutParams padSize() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Look.dp(this, 48), 1);
        p.setMargins(Look.dp(this, 3), 0, Look.dp(this, 3), 0);
        return p;
    }

    private void pad(LinearLayout row, String text, boolean on, int lit, View.OnClickListener click) {
        TextView b = text.equals("Skip") ? button(text, Look.BUTTON, Look.WHITE) : button(text, on ? lit : Look.PAD, Look.INK);
        b.setTextSize(12);
        b.setSingleLine();
        b.setSelected(on);
        b.setOnClickListener(click);
        row.addView(b, padSize());
    }

    /** Stores the choice and moves on to the next sample without a category. */
    private void decide(Library.Sample s, Category c) {
        if (c == null) ledger.skip(s.hash);
        else ledger.choose(s.hash, c);
        refresh();
        Library.Sample next = null; // without a category: in the same pack, or else the first
        for (Library.Sample x : items)
            if (category(x).name == null && (next == null || x.pack.equals(s.pack) && !next.pack.equals(s.pack))) next = x;
        if (next != null && closed.remove(next.pack)) refresh();
        select(next != null ? next : c == null ? null : s, next == null && c != null);
    }

    /** @param quiet keep the sample open without playing it again */
    private void select(Library.Sample s, boolean quiet) {
        if (!quiet) { select(s); return; }
        drawChoices();
        rows.notifyDataSetChanged();
    }

    // ---- the list ----

    private void refresh() {
        int[] count = new int[TABS.length];
        items.clear();
        int ready = 0;
        for (Library.Sample s : all) {
            Ledger.State st = ledger.state(s.hash);
            count[st.ordinal()]++;
            if (st == tab) items.add(s);
            if (st == Ledger.State.NEW && category(s).name != null) ready++;
        }
        items.sort(Comparator.comparing((Library.Sample s) -> s.pack.toLowerCase(Locale.ROOT)).thenComparing(s -> s.pack)
                .thenComparing(s -> category(s).name == null ? "" : category(s).folder()).thenComparing(s -> s.name.toLowerCase(Locale.ROOT)));
        shown.clear();
        Pack pack = null;
        for (Library.Sample s : items) {
            if (pack == null || !pack.name.equals(s.pack)) shown.add(pack = new Pack(s.pack));
            pack.samples.add(s);
            if (!closed.contains(s.pack)) shown.add(s);
        }
        rows.notifyDataSetChanged();
        list.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        empty.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
        chips.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            Ledger.State st = Ledger.State.values()[i];
            boolean on = st == tab;
            TextView chip = button(TABS[i] + " " + count[i], on ? Look.CYAN : Look.BUTTON, on ? Look.INK : Look.WHITE);
            chip.setSelected(on);
            chip.setOnClickListener(v -> { tab = st; select(null); refresh(); list.setSelection(0); });
            chips.addView(chip, padSize());
        }
        if (!syncing) {
            boolean remove = tab == Ledger.State.SENT;
            if (remove) ready = items.size();
            boolean can = ready > 0 && !cards.isEmpty();
            sync.setBackground(Look.pressable(this, remove ? Look.ORANGE : Look.GREEN, 8));
            sync.setTextColor(Look.INK);
            sync.setText(remove ? "REMOVE FROM PHONE" : ready > 0 ? "SYNC " + ready : "SYNC");
            sync.setEnabled(can);
            sync.setAlpha(can ? 1 : 0.4f);
        }
    }

    private String summary() {
        int fresh = 0, open = 0;
        for (Library.Sample s : all) if (ledger.state(s.hash) == Ledger.State.NEW) { fresh++; if (category(s).name == null) open++; }
        if (all.isEmpty()) return "No samples on this phone";
        return fresh == 0 ? "Everything is synced" : fresh + " new" + (open == 0 ? "" : "\n" + open + " without a category");
    }

    /** The samples of one pack in the open tab. */
    private static final class Pack {
        final String name;
        final List<Library.Sample> samples = new ArrayList<>();
        Pack(String name) { this.name = name; }
    }

    private void skip(Pack p) {
        for (Library.Sample s : p.samples) ledger.skip(s.hash);
        select(null);
        refresh();
    }

    private void bringBack(Pack p) {
        for (Library.Sample s : p.samples) ledger.renew(s.hash);
        select(null);
        refresh();
    }

    /** Skipped samples that were shared to the app: it has its own copies, which nothing else can remove. */
    private void deleteCopies(Pack p) {
        List<Uri> own = new ArrayList<>();
        for (Library.Sample s : p.samples) for (Uri u : s.copies) if (Library.own(u)) own.add(u);
        show(new AlertDialog.Builder(this).setTitle("Delete " + own.size() + (own.size() == 1 ? " sample?" : " samples?"))
                .setMessage("This deletes the copies in this app. The files you shared stay where they are.")
                .setNegativeButton("Cancel", null).setPositiveButton("Delete", (d, w) -> {
                    select(null);
                    library.delete(own);
                    load();
                }).create());
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return shown.get(i) instanceof Pack ? 1 : 0; }

        private View header(Pack p, View old) {
            MainActivity c = MainActivity.this;
            LinearLayout row = old != null ? (LinearLayout) old : new LinearLayout(c);
            row.removeAllViews();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Look.dp(c, 48));
            int open = 0;
            boolean own = false;
            for (Library.Sample s : p.samples) {
                if (category(s).name == null) open++;
                for (Uri u : s.copies) own |= Library.own(u);
            }
            LinearLayout words = new LinearLayout(c);
            words.setOrientation(LinearLayout.VERTICAL);
            TextView name = Look.text(c, 15, Look.INK, Typeface.create("sans-serif-medium", Typeface.BOLD));
            name.setText((closed.contains(p.name) ? "\u25B8 " : "\u25BE ") + p.name);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(name);
            TextView count = Look.text(c, 12, Look.DIM, Typeface.DEFAULT);
            count.setText(p.samples.size() + (p.samples.size() == 1 ? " sample" : " samples")
                    + (tab == Ledger.State.NEW && open > 0 ? ", " + open + " without a category" : ""));
            words.addView(count);
            row.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
            if (syncing) return row;
            // One sample is just as quick by itself.
            if (tab == Ledger.State.NEW && p.samples.size() > 1) {
                boolean can = !cards.isEmpty() && open < p.samples.size();
                TextView go = small(row, "SYNC", Look.GREEN, Look.INK, v -> chooseCard(p.name));
                go.setEnabled(can);
                go.setAlpha(can ? 1 : 0.4f);
                small(row, "SKIP", Look.BUTTON, Look.WHITE, v -> skip(p));
            } else if (tab == Ledger.State.SKIPPED) {
                if (p.samples.size() > 1) small(row, "BRING BACK", Look.BUTTON, Look.WHITE, v -> bringBack(p));
                if (own) small(row, "DELETE", Look.RED, Look.WHITE, v -> deleteCopies(p));
            }
            return row;
        }

        private TextView small(LinearLayout row, String text, int color, int ink, View.OnClickListener click) {
            MainActivity c = MainActivity.this;
            TextView b = button(text, color, ink);
            b.setTextSize(12);
            b.setPadding(Look.dp(c, 12), 0, Look.dp(c, 12), 0);
            b.setFocusable(false); // or the list stops reacting to taps next to it
            b.setOnClickListener(click);
            LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(WRAP, WRAP);
            at.leftMargin = Look.dp(c, 6);
            row.addView(b, at);
            return b;
        }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            MainActivity c = MainActivity.this;
            if (shown.get(i) instanceof Pack) return header((Pack) shown.get(i), old);
            LinearLayout row = old != null ? (LinearLayout) old : make();
            Library.Sample s = (Library.Sample) shown.get(i);
            Category k = category(s);
            boolean known = k.name != null;
            LinearLayout words = (LinearLayout) row.getChildAt(1);
            ((TextView) row.getChildAt(0)).setText(s == selected ? "\u25B6\uFE0E" : known ? String.format(Locale.ROOT, "%02d", items.indexOf(s) + 1) : "?");
            ((TextView) words.getChildAt(0)).setText(s.name);
            TextView folder = (TextView) words.getChildAt(1);
            folder.setText(known ? k.folder().replace("/", " / ") : tab == Ledger.State.NEW ? "Choose a category" : "No category");
            folder.setTextColor(known || tab != Ledger.State.NEW ? Look.INK : Look.WARN);
            row.setBackground(Look.pressable(c, s == selected ? Look.PAD : Look.ROW, 8));
            return row;
        }

        private LinearLayout make() {
            MainActivity c = MainActivity.this;
            LinearLayout row = new LinearLayout(c), words = new LinearLayout(c);
            int p = Look.dp(c, 12);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(p, p, p, p);
            row.addView(Look.text(c, 15, Look.INK, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)),
                    new LinearLayout.LayoutParams(Look.dp(c, 36), WRAP));
            words.setOrientation(LinearLayout.VERTICAL);
            TextView file = Look.text(c, 15, Look.INK, Typeface.create("sans-serif-medium", Typeface.NORMAL));
            file.setMaxLines(2);
            file.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            words.addView(file);
            words.addView(Look.text(c, 13, Look.INK, Typeface.create("sans-serif-medium", Typeface.NORMAL)));
            row.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
            return row;
        }
    }

    // ---- the player ----

    private void showPlayer() {
        rows.notifyDataSetChanged();
        Player.State s = player.state();
        if (s == Player.State.IDLE) { barTime.removeCallbacks(tick); return; }
        barName.setText(player.sample().name);
        boolean playing = s == Player.State.PLAYING;
        barButton.setText(playing ? "\u275A\u275A" : s == Player.State.LOADING ? "\u2026" : "\u25B6\uFE0E");
        barButton.setContentDescription(playing ? "Pause" : s == Player.State.LOADING ? "Loading" : "Play");
        seek.setEnabled(playing || s == Player.State.PAUSED);
        showTime();
    }

    private void showTime() {
        barTime.removeCallbacks(tick);
        if (player.state() == Player.State.FAILED) { barTime.setText("Can't play"); return; }
        if (!seeking) {
            seek.setMax(player.duration());
            seek.setProgress(player.position());
        }
        barTime.setText(String.format(Locale.ROOT, "%.1f s", player.duration() / 1000f));
        if (player.state() == Player.State.PLAYING) barTime.postDelayed(tick, 60);
    }

    // ---- phone and MPC ----

    @Override protected void onStart() {
        super.onStart();
        Mpc.get(this).setListener(() -> runOnUiThread(this::load));
        load();
    }

    @Override protected void onStop() {
        super.onStop();
        Mpc.get(this).setListener(null);
        player.pause();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        stopSync = true;
        player.stop();
        worker.shutdown();
        adding.shutdown();
    }

    /** Reads the samples on the phone, then looks for the MPC and for samples that are on its card already. */
    private void load() {
        if (syncing) return;
        if (checkSelfPermission(AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status(PadGrid.State.OFF, "NO ACCESS", "Allow access to music and audio to find your samples. Tap here, or use Android's settings for this app.");
            if (!askedAudio) requestPermissions(new String[] {AUDIO}, 1);
            askedAudio = !askedAudio; // the next tap asks again
            return;
        }
        int mine = ++request;
        String folder = library.folder();
        status(PadGrid.State.SEARCHING, "READING", "Looking for your MPC over USB");
        worker.execute(() -> {
            List<Library.Sample> found = library.samples();
            runOnUiThread(() -> { if (mine == request) { all = found; reselect(); refresh(); } });
            try {
                List<String> on = new ArrayList<>();
                Map<String, Object[]> fresh = new HashMap<>();
                for (Library.Sample s : found)
                    if (ledger.unplaced(s.hash)) fresh.put(s.hash, new Object[] {s.name, s.size});
                Map<String, Category> there = new HashMap<>();
                Resume.run(Mpc.get(this)::connect, c -> {
                    on.clear();
                    on.addAll(c.cards());
                    for (String card : on) new MpcWriter(c, card, folder).present(fresh, there);
                }, () -> mine != request, () -> runOnUiThread(() -> { if (mine == request) waiting(); }), RETRY_MS);
                there.forEach(ledger::sent);
                runOnUiThread(() -> {
                    if (mine != request) return;
                    cards = on;
                    refresh();
                    if (on.isEmpty()) status(PadGrid.State.OFF, "NO CARD", "The MPC has no SD card with an MPC-Sample folder.");
                    else status(PadGrid.State.CONNECTED, "CONNECTED", summary() + note);
                    note = "";
                });
            } catch (Exception e) {
                Log.w("SampleSync", "connect", e);
                runOnUiThread(() -> {
                    if (mine != request) return;
                    cards = new ArrayList<>();
                    refresh();
                    Problem p = Problem.of(e, false);
                    status(PadGrid.State.OFF, p.title, p.text);
                    askLocalNetwork();
                });
            }
        });
    }

    /** After reading the phone again the sample objects are new. */
    private void reselect() {
        if (selected == null) return;
        for (Library.Sample s : all) if (s.hash.equals(selected.hash)) { selected = s; return; }
        select(null);
    }

    /** @param pack only this one, or null for everything */
    private void chooseCard(String pack) {
        if (cards.size() == 1) { sync(cards.get(0), pack); return; }
        String[] names = cards.toArray(new String[0]);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Which SD card?").setItems(names, (x, i) -> sync(names[i], pack)).create();
        d.show();
    }

    private void sync(String card, String pack) {
        String folder = library.folder();
        List<Library.Sample> todo = new ArrayList<>();
        Map<String, Category> where = new HashMap<>();
        for (Library.Sample s : all) {
            Category c = category(s);
            if (ledger.state(s.hash) != Ledger.State.NEW || c.name == null || pack != null && !pack.equals(s.pack)) continue;
            todo.add(s);
            where.put(s.hash, c);
        }
        if (todo.isEmpty()) return;
        syncing = true;
        stopSync = false;
        request++; // an older check may not change the display any more
        select(null);
        sync.setText("STOP");
        sync.setBackground(Look.pressable(this, Look.RED, 8));
        sync.setTextColor(Look.WHITE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status(PadGrid.State.SEARCHING, "SYNCING", "0 of " + todo.size());
        worker.execute(() -> {
            int[] done = {0}, failed = {0};
            Exception[] first = {null};
            Exception end = null;
            Deque<Library.Sample> left = new ArrayDeque<>(todo);
            try {
                Resume.run(Mpc.get(this)::connect, c -> {
                    MpcWriter w = new MpcWriter(c, card, folder);
                    w.cleanUp();
                    for (Library.Sample s; !stopSync && (s = left.peek()) != null; left.remove()) {
                        String text = done[0] + failed[0] + 1 + " of " + todo.size() + "\n" + s.name;
                        runOnUiThread(() -> { if (syncing) status(PadGrid.State.SEARCHING, "SYNCING", text); });
                        Library.Sample now = s;
                        try {
                            w.send(() -> library.open(now.uri), s.size, s.hash, s.name, where.get(s.hash));
                            ledger.sent(s.hash, where.get(s.hash));
                            done[0]++;
                        } catch (Exception e) {
                            Log.w("SampleSync", s.name, e);
                            if (e instanceof MpcWriter.CardFull || !c.isConnected()) throw e;
                            if (first[0] == null) first[0] = e;
                            failed[0]++;
                        }
                    }
                }, () -> stopSync, () -> runOnUiThread(this::waiting), RETRY_MS);
            } catch (Exception e) {
                Log.w("SampleSync", "sync", e);
                end = e;
            }
            int ok = done[0], bad = failed[0];
            Exception why = end, sample = first[0];
            runOnUiThread(() -> synced(ok, bad, sample, why));
        });
    }

    private void synced(int done, int failed, Exception sample, Exception why) {
        syncing = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (why != null && !(why instanceof MpcWriter.CardFull)) cards = new ArrayList<>();
        refresh();
        drawChoices(); // a sample opened during the sync gets its pads back
        int left = 0;
        for (Library.Sample s : all) if (ledger.state(s.hash) == Ledger.State.NEW && category(s).name == null) left++;
        String text = done + " synced" + (failed == 0 ? "" : "\n" + failed + " not copied, still in the list. " + Problem.sample(sample))
                + (left == 0 ? "" : "\n" + left + " without a category");
        if (why != null) {
            Problem p = Problem.of(why, true);
            status(PadGrid.State.OFF, p.title, text + "\n" + p.text);
        }
        else status(PadGrid.State.CONNECTED, stopSync ? "STOPPED" : "DONE", text + (done == 0 ? "" : "\nWait a minute before switching off the MPC."));
    }

    /**
     * Moves synced samples to the phone's trash, and deletes the app's own copies of shared ones, but only those whose exact content is on the card right now:
     * a sample that was deleted on the MPC may have its last copy here.
     */
    private void cleanUp() {
        List<Library.Sample> sent = new ArrayList<>(items);
        List<String> on = new ArrayList<>(cards);
        String folder = library.folder();
        syncing = true; // nothing else may start meanwhile
        stopSync = false;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        request++;
        select(null);
        sync.setEnabled(false);
        sync.setAlpha(0.4f);
        status(PadGrid.State.SEARCHING, "CHECKING", "Looking for " + sent.size() + (sent.size() == 1 ? " sample" : " samples") + " on the MPC");
        worker.execute(() -> {
            Map<String, Category> there = new HashMap<>();
            Exception error = null;
            try {
                Map<String, Object[]> ask = new HashMap<>();
                for (Library.Sample s : sent) ask.put(s.hash, new Object[] {s.name, s.size});
                Resume.run(Mpc.get(this)::connect, c -> { for (String card : on) new MpcWriter(c, card, folder).present(ask, there); },
                        () -> stopSync, () -> runOnUiThread(this::waiting), RETRY_MS);
            } catch (Exception e) {
                Log.w("SampleSync", "clean up", e);
                error = e;
            }
            Exception why = error;
            runOnUiThread(() -> remove(sent, there.keySet(), why));
        });
    }

    private void remove(List<Library.Sample> sent, Set<String> safe, Exception why) {
        syncing = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (isDestroyed()) return;
        if (why != null) cards = new ArrayList<>();
        refresh();
        if (why != null) {
            Problem p = Problem.of(why, true);
            status(PadGrid.State.OFF, p.title, p.text + "\nNothing was removed.");
            return;
        }
        List<Uri> uris = new ArrayList<>(), own = new ArrayList<>();
        int going = 0;
        for (Library.Sample s : sent)
            if (safe.contains(s.hash) && uris.size() + s.copies.size() <= MAX_TRASH) {
                for (Uri u : s.copies) (Library.own(u) ? own : uris).add(u);
                going++;
            }
        int gone = sent.size() - safe.size();
        String kept = gone == 0 ? "" : "\n" + gone + " not on the MPC any more, so kept on this phone";
        if (going == 0) { status(PadGrid.State.CONNECTED, "NOTHING REMOVED", kept.trim()); return; }
        status(PadGrid.State.CONNECTED, "READY TO REMOVE", going + (going == 1 ? " sample is" : " samples are") + " safely on the MPC" + kept);
        note = "\n" + going + " removed from this phone" + kept;
        doomed = own;
        if (uris.isEmpty()) { // Android has nothing to ask, so the app does
            show(new AlertDialog.Builder(this).setTitle("Remove " + going + (going == 1 ? " sample?" : " samples?"))
                    .setMessage("They are on the MPC. This deletes the copies in this app; the files you shared stay where they are.")
                    .setNegativeButton("Cancel", (d, w) -> removed(false)).setOnCancelListener(d -> removed(false))
                    .setPositiveButton("Remove", (d, w) -> removed(true)).create());
            return;
        }
        try {
            startIntentSenderForResult(library.trash(uris).getIntentSender(), TRASH, null, 0, 0, 0);
        } catch (IntentSender.SendIntentException | RuntimeException e) {
            Log.w("SampleSync", "trash", e);
            note = "";
            status(PadGrid.State.CONNECTED, "NOTHING REMOVED", "Android couldn't remove the samples. Tap here, then try again.");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == FOLDER && result == RESULT_OK && data != null) addFolder(data.getData());
        if (code == TRASH) removed(result == RESULT_OK);
    }

    private void removed(boolean yes) {
        if (yes) library.delete(doomed);
        doomed = new ArrayList<>();
        if (yes) { load(); return; }
        note = "";
        status(PadGrid.State.CONNECTED, "NOTHING REMOVED", "Your samples are still on this phone.");
    }

    private void waiting() {
        status(PadGrid.State.SEARCHING, "WAITING FOR MPC", "The MPC stopped answering. This usually passes within a minute; it continues by itself.");
    }

    private void status(PadGrid.State s, String head, String text) {
        // Short messages while busy don't shrink the display, or the list below would jump away under a finger.
        screen.setMinimumHeight(s == PadGrid.State.SEARCHING ? screen.getHeight() : 0);
        light.set(s);
        this.head = head;
        this.text = text;
        status();
    }

    private void status() {
        title.setText(head);
        detail.setText(busy == 0 ? text : text + "\nAdding your shared samples");
    }

    // ---- settings ----

    /** Shows a dialog in the app's own colours. */
    private void show(AlertDialog d) {
        d.show();
        d.getWindow().setBackgroundDrawable(new InsetDrawable(Look.panel(this, Look.ROW, 12), Look.dp(this, 20)));
        for (int b : new int[] {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL})
            if (d.getButton(b) != null) d.getButton(b).setTextColor(Look.INK);
    }

    private void showSettings() {
        int pad = Look.dp(this, 20), gap = Look.dp(this, 8);
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(pad, pad, pad, 0);
        List<Source> sources = library.sources();
        heading(v, "Folders on this phone");
        if (sources.isEmpty()) v.addView(Look.text(this, 13, Look.DIM, Typeface.DEFAULT, "None. You can still share samples to this app."));
        for (Source s : sources) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(Look.text(this, 15, Look.INK, Typeface.DEFAULT, s.label()), new LinearLayout.LayoutParams(0, WRAP, 1));
            TextView x = button("Remove", Look.BUTTON, Look.WHITE);
            x.setPadding(pad / 2, 0, pad / 2, 0);
            x.setContentDescription("Remove " + s.label());
            x.setOnClickListener(b -> { sources.remove(s); setSources(sources); });
            row.addView(x);
            v.addView(row, margins(gap, 0));
        }
        TextView add = button("Add folder", Look.CYAN, Look.INK);
        add.setOnClickListener(b -> pickFolder());
        v.addView(add, margins(gap, 0));
        if (!sources.contains(Source.SPLICE)) {
            TextView splice = button("Add Splice", Look.CYAN, Look.INK);
            splice.setOnClickListener(b -> { sources.add(0, Source.SPLICE); setSources(sources); });
            v.addView(splice, margins(gap, 0));
        }
        heading(v, "Folder on the MPC");
        TextView folder = button("Samples/User/" + library.folder(), Look.BUTTON, Look.WHITE);
        folder.setPadding(gap, gap, gap, gap);
        folder.setOnClickListener(b -> editFolder());
        v.addView(folder, margins(gap, 0));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(v);
        if (settings != null) settings.dismiss();
        settings = new AlertDialog.Builder(this).setView(scroll).setPositiveButton("Close", null)
                .setNeutralButton("Licenses", (d, w) -> showLicenses()).create();
        show(settings);
    }

    private void heading(LinearLayout v, String text) {
        v.addView(Look.text(this, 13, Look.DIM, Typeface.create("sans-serif-medium", Typeface.BOLD), text),
                margins(v.getChildCount() == 0 ? 0 : Look.dp(this, 20), 0));
    }

    private void setSources(List<Source> s) {
        library.setSources(s);
        showSettings();
        load();
    }

    /** Android's picker is only used to choose; the samples are read through the media index, like those of Splice. */
    private void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(STORAGE, "primary:Download"));
        try {
            startActivityForResult(i, FOLDER);
        } catch (ActivityNotFoundException e) {
            Log.w("SampleSync", "picker", e);
        }
    }

    private void addFolder(Uri tree) {
        Source s = tree != null && STORAGE.equals(tree.getAuthority()) ? Source.ofDocument(DocumentsContract.getTreeDocumentId(tree)) : null;
        if (s == null) {
            show(new AlertDialog.Builder(this).setTitle("CAN'T USE THIS FOLDER")
                    .setMessage("Pick a folder in the storage of this phone. In the menu of the folder picker, choose the name of your phone instead of Downloads or a cloud service.")
                    .setPositiveButton("OK", null).create());
            return;
        }
        List<Source> all = library.sources();
        if (!all.contains(s)) all.add(s);
        setSources(all);
    }

    private void editFolder() {
        if (syncing) { Toast.makeText(this, "Wait until the sync is done", Toast.LENGTH_LONG).show(); return; }
        int pad = Look.dp(this, 20);
        EditText edit = new EditText(this);
        edit.setSingleLine();
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setTextColor(Look.INK);
        edit.setText(library.folder());
        edit.setContentDescription("Folder on the MPC");
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(pad, pad, pad, 0);
        v.addView(Look.text(this, 13, Look.DIM, Typeface.DEFAULT, "Folder in Samples/User. Samples that are on the MPC already stay where they are."));
        v.addView(edit);
        AlertDialog d = new AlertDialog.Builder(this).setView(v).setNegativeButton("Cancel", null)
                .setNeutralButton("Default", null).setPositiveButton("Save", null).create();
        show(d);
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(b -> edit.setText(MpcWriter.FOLDER));
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> { // stays open when the name is no good
            String f = edit.getText().toString().trim().replaceAll("^/+|/+$", "");
            if (!MpcWriter.isFolder(f)) { edit.setError("Use letters, numbers and spaces, with / between folders"); return; }
            library.setFolder(f);
            d.dismiss();
            showSettings();
            load();
        });
    }

    /** Asks once, only on Android versions that have this permission. */
    private void askLocalNetwork() {
        if (askedNetwork || checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) return;
        try {
            getPackageManager().getPermissionInfo(LOCAL_NETWORK, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return;
        }
        askedNetwork = true;
        requestPermissions(new String[] {LOCAL_NETWORK}, 2);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) load();
    }

    /** The app's own license and those of the libraries in it, from the same files as in the repository. */
    private void showLicenses() {
        StringBuilder text = new StringBuilder("SampleSync\n\n");
        try {
            for (String f : new String[] {"LICENSE", "THIRD_PARTY_NOTICES.md"})
                try (InputStream in = getAssets().open(f)) {
                    text.append(new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?m)^(```.*\\R|#+ )", "")).append("\n\n");
                }
        } catch (IOException e) {
            throw new IllegalStateException(e); // they are part of the app
        }
        text.append("Not affiliated with or endorsed by Akai Professional, inMusic or Splice.");
        int pad = Look.dp(this, 20);
        TextView t = Look.text(this, 12, Look.INK, Typeface.MONOSPACE);
        t.setText(text);
        t.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(t);
        AlertDialog d = new AlertDialog.Builder(this).setView(scroll).setPositiveButton("Close", null).create();
        show(d);
    }
}
