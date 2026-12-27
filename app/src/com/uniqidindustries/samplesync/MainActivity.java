package com.uniqidindustries.samplesync;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Lists new Splice samples with a category each, lets you change it on pads, and sends them to the MPC. */
public final class MainActivity extends Activity {
    private static final String LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK", AUDIO = "android.permission.READ_MEDIA_AUDIO";
    private static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int TRASH = 3, MAX_TRASH = 500; // files per question; Android has a limit
    private static final long RETRY_MS = 2000;
    private static final String[] TABS = {"New", "Synced", "Skipped"};

    private final ExecutorService worker = Executors.newSingleThreadExecutor(); // reading the phone, then the MPC, in order
    private Library library;
    private Ledger ledger;
    private List<Library.Sample> all = new ArrayList<>();
    private final List<Library.Sample> items = new ArrayList<>(); // what the open tab shows
    private Ledger.State tab = Ledger.State.NEW;
    private Library.Sample selected;
    private boolean kind; // the pads show loop categories
    private List<String> cards = new ArrayList<>(); // empty while not connected
    private volatile int request; // the latest check of the connection; older answers are ignored
    private String note = ""; // shown once, below the next summary
    private boolean syncing, askedNetwork, askedAudio, backActive;
    private volatile boolean stopSync;

    private PadGrid light;
    private TextView title, detail, sync, barName, barTime, barButton;
    private LinearLayout chips, panel, choices;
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
        TextView licenses = button("Licenses", Look.BUTTON, Look.WHITE);
        licenses.setPadding(gap, 0, gap, 0);
        licenses.setOnClickListener(v -> showLicenses());
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1));
        head.addView(licenses);
        body.addView(head);

        // The "display": pad grid as status light, with the status in words next to it. Tap to try again.
        LinearLayout screen = new LinearLayout(this);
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
            Library.Sample s = items.get(i);
            if (s == selected) player.toggle();
            else select(s);
        });
        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(FILL, 0, 1);
        fill.topMargin = gap / 2;
        body.addView(list, fill);

        player = new Player(this, this::showPlayer);
        body.addView(makePanel(gap), margins(gap / 2, 0));

        sync = button("SYNC", Look.GREEN, Look.INK);
        sync.setTextSize(15);
        sync.setLetterSpacing(0.12f);
        sync.setMinHeight(Look.dp(this, 52));
        sync.setOnClickListener(v -> { if (syncing) stopSync = true; else if (tab == Ledger.State.SENT) cleanUp(); else chooseCard(); });
        body.addView(sync, margins(gap / 2, gap / 2));
        setContentView(body);
        refresh();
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
        int at = items.indexOf(s);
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
        Library.Sample next = items.isEmpty() || category(items.get(0)).name != null ? null : items.get(0); // these are on top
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
        items.sort(Comparator.comparing((Library.Sample s) -> category(s).name == null ? "" : category(s).folder())
                .thenComparing(s -> s.name.toLowerCase(Locale.ROOT)));
        rows.notifyDataSetChanged();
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
        if (all.isEmpty()) return "No Splice samples on this phone";
        return fresh == 0 ? "Everything is synced" : fresh + " new" + (open == 0 ? "" : "\n" + open + " without a category");
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            MainActivity c = MainActivity.this;
            LinearLayout row = old != null ? (LinearLayout) old : make();
            Library.Sample s = items.get(i);
            Category k = category(s);
            boolean known = k.name != null;
            LinearLayout words = (LinearLayout) row.getChildAt(1);
            ((TextView) row.getChildAt(0)).setText(s == selected ? "\u25B6\uFE0E" : known ? String.format(Locale.ROOT, "%02d", i + 1) : "?");
            ((TextView) words.getChildAt(0)).setText(s.name);
            TextView folder = (TextView) words.getChildAt(1);
            folder.setText(known ? k.folder().replace("/", " / ") : tab == Ledger.State.NEW ? "Choose a category" : "No category");
            folder.setTextColor(known || tab != Ledger.State.NEW ? Look.INK : Look.WARN);
            ((TextView) words.getChildAt(2)).setText(s.pack);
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
            TextView pack = Look.text(c, 12, Look.DIM, Typeface.DEFAULT);
            pack.setSingleLine();
            pack.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(pack);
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
    }

    /** Reads the samples on the phone, then looks for the MPC and for samples that are on its card already. */
    private void load() {
        if (syncing) return;
        if (checkSelfPermission(AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status(PadGrid.State.OFF, "NO ACCESS", "Allow access to music and audio to find your Splice samples. Tap here, or use Android's settings for this app.");
            if (!askedAudio) requestPermissions(new String[] {AUDIO}, 1);
            askedAudio = !askedAudio; // the next tap asks again
            return;
        }
        int mine = ++request;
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
                    for (String card : on) new MpcWriter(c, card).present(fresh, there);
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

    private void chooseCard() {
        if (cards.size() == 1) { sync(cards.get(0)); return; }
        String[] names = cards.toArray(new String[0]);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Which SD card?").setItems(names, (x, i) -> sync(names[i])).create();
        d.show();
    }

    private void sync(String card) {
        List<Library.Sample> todo = new ArrayList<>();
        Map<String, Category> where = new HashMap<>();
        for (Library.Sample s : all) {
            Category c = category(s);
            if (ledger.state(s.hash) != Ledger.State.NEW || c.name == null) continue;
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
                    MpcWriter w = new MpcWriter(c, card);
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
     * Moves synced samples to the phone's trash, but only those whose exact content is on the card right now:
     * a sample that was deleted on the MPC may have its last copy here.
     */
    private void cleanUp() {
        List<Library.Sample> sent = new ArrayList<>(items);
        List<String> on = new ArrayList<>(cards);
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
                Resume.run(Mpc.get(this)::connect, c -> { for (String card : on) new MpcWriter(c, card).present(ask, there); },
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
        List<Uri> uris = new ArrayList<>();
        int going = 0;
        for (Library.Sample s : sent)
            if (safe.contains(s.hash) && uris.size() + s.copies.size() <= MAX_TRASH) { uris.addAll(s.copies); going++; }
        int gone = sent.size() - safe.size();
        String kept = gone == 0 ? "" : "\n" + gone + " not on the MPC any more, so kept on this phone";
        if (uris.isEmpty()) { status(PadGrid.State.CONNECTED, "NOTHING REMOVED", kept.trim()); return; }
        status(PadGrid.State.CONNECTED, "READY TO REMOVE", going + (going == 1 ? " sample is" : " samples are") + " safely on the MPC" + kept);
        note = "\n" + going + " moved to the trash" + kept;
        try {
            startIntentSenderForResult(library.trash(uris).getIntentSender(), TRASH, null, 0, 0, 0);
        } catch (IntentSender.SendIntentException | RuntimeException e) {
            Log.w("SampleSync", "trash", e);
            note = "";
            status(PadGrid.State.CONNECTED, "NOTHING REMOVED", "Android couldn't remove the samples. Tap here, then try again.");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code != TRASH) return;
        if (result == RESULT_OK) { load(); return; }
        note = "";
        status(PadGrid.State.CONNECTED, "NOTHING REMOVED", "Your samples are still on this phone.");
    }

    private void waiting() {
        status(PadGrid.State.SEARCHING, "WAITING FOR MPC", "The MPC stopped answering. This usually passes within a minute; it continues by itself.");
    }

    private void status(PadGrid.State s, String head, String text) {
        light.set(s);
        title.setText(head);
        detail.setText(text);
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
        d.getWindow().setBackgroundDrawable(Look.panel(this, Look.ROW, 12));
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Look.INK);
    }
}
