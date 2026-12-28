package com.uniqidindustries.samplesync

import android.Manifest
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.isEmpty
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The screen: draws AppModel's UiState and passes on what the user does. It decides nothing by itself. */
class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels {
        viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                File(app.cacheDir, "listen").delete() // version 0.10 and older copied a sample before playing it
                val mpc = Resume.Connector { Mpc.get(app).connect() }
                Mpc.get(app) // starts looking for the MPC
                val spare = Spare(mpc)
                AppModel(Library(app), Library.ledger(app), mpc, spare, Player(app, spare),
                    { app.checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED }, Dispatchers.Main.immediate, Dispatchers.IO)
            }
        }
    }
    private var drawn: UiState? = null
    private var askedNetwork = false

    private val back = object : OnBackPressedCallback(false) { override fun handleOnBackPressed() = model.back() }
    private val trash = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { model.removed(it.resultCode == RESULT_OK) }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) addFolder(it) }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) model.load() }

    private lateinit var light: PadGrid
    private lateinit var title: TextView
    private lateinit var detail: TextView
    private lateinit var screen: LinearLayout
    private lateinit var chips: LinearLayout
    private lateinit var top: LinearLayout
    private lateinit var folders: LinearLayout
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private lateinit var extras: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var choices: LinearLayout
    private lateinit var barButton: TextView
    private lateinit var barName: TextView
    private lateinit var barFrom: TextView
    private lateinit var barTime: TextView
    private lateinit var seek: SeekBar
    private lateinit var main: TextView
    private lateinit var tools: LinearLayout
    private val rows = Rows()
    private var seeking = false
    private val tick = Runnable { showTime() }
    private var question: AlertDialog? = null
    private var settings: AlertDialog? = null

    private fun dp(v: Int) = Look.dp(this, v)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val bold = Typeface.create("sans-serif-medium", Typeface.BOLD)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(makeScreen())
        onBackPressedDispatcher.addCallback(this, back)
        lifecycleScope.launch { model.state.collect(::draw) }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { for (e in model.effects) act(e) } }
        if (savedInstanceState == null) receive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onStart() {
        super.onStart()
        Mpc.get(this).setListener { runOnUiThread(model::load) }
        model.start()
    }

    override fun onStop() {
        super.onStop()
        Mpc.get(this).setListener(null)
        model.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        barTime.removeCallbacks(tick)
        question?.dismiss()
        settings?.dismiss()
    }

    /** Files that were shared to the app, or a zip opened with it. */
    private fun receive(i: Intent) {
        if (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return // had these already
        model.add(when (i.action) {
            Intent.ACTION_VIEW -> listOfNotNull(i.data)
            Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
            else -> return
        })
    }

    private fun act(e: Effect) {
        when (e) {
            is Effect.Toast -> Toast.makeText(this, e.text, Toast.LENGTH_LONG).show()
            is Effect.Share -> share(e.samples)
            is Effect.Trash -> try {
                trash.launch(IntentSenderRequest.Builder(model.trash(e.uris).intentSender).build())
            } catch (x: Exception) {
                Log.w(TAG, "trash", x)
                model.trashFailed()
            }
            Effect.AskAudio -> permission.launch(Manifest.permission.READ_MEDIA_AUDIO)
            Effect.AskNetwork -> askLocalNetwork()
            is Effect.ScrollTo -> list.post { list.smoothScrollToPosition(e.row) }
            Effect.ScrollToTop -> list.setSelection(0)
        }
    }

    // ---- making the screen ----

    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun margins(top: Int, bottom: Int) = LinearLayout.LayoutParams(FILL, WRAP).apply { topMargin = top; bottomMargin = bottom }
    private fun wide() = LinearLayout.LayoutParams(0, WRAP, 1f)

    private fun button(text: String, color: Int, ink: Int) = Look.text(this, 13, ink, bold, text).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        background = Look.pressable(context, color, 8)
    }

    private fun makeScreen(): View {
        val gap = dp(16)
        val body = column()
        body.setOnApplyWindowInsetsListener { v, all ->
            val i = all.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(i.left + gap, i.top + gap / 2, i.right + gap, i.bottom)
            WindowInsets.CONSUMED
        }

        val name = Look.text(this, 22, Look.INK, Typeface.create("sans-serif-black", Typeface.NORMAL), "SAMPLESYNC").apply { letterSpacing = 0.18f }
        val options = button("Settings", Look.BUTTON, Look.WHITE).apply { setPadding(gap, 0, gap, 0); setOnClickListener { showSettings() } }
        body.addView(row().apply { addView(name, wide()); addView(options) })

        // The "display": pad grid as status light, with the status in words next to it. Tap to try again.
        light = PadGrid(this)
        title = Look.text(this, 17, Look.YELLOW, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD))
        detail = Look.text(this, 13, Look.WHITE, Typeface.MONOSPACE)
        val words = column().apply {
            setPadding(gap, 0, 0, 0)
            addView(title)
            addView(detail)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        screen = row().apply {
            setPadding(gap, gap, gap, gap)
            background = Look.pressable(context, Look.DISPLAY, 10)
            setOnClickListener { model.load() }
            addView(light, LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(words, wide())
        }
        body.addView(screen, margins(gap / 2, 0))

        chips = LinearLayout(this)
        body.addView(chips, margins(gap / 2, 0))
        top = row()
        body.addView(top, margins(gap / 2, 0))
        folders = column().apply {
            setPadding(gap / 4, gap / 2, gap / 4, gap / 2)
            background = Look.panel(context, Look.PAD_PANEL, 10)
        }
        body.addView(folders, margins(gap / 2, 0))

        list = ListView(this).apply {
            adapter = rows
            divider = null
            dividerHeight = dp(2)
            setSelector(android.R.color.transparent)
            isVerticalScrollBarEnabled = false
            setOnItemClickListener { _, _, i, _ -> model.click(rows.all[i]) }
            setOnItemLongClickListener { _, _, i, _ -> model.longClick(rows.all[i]) }
        }
        fun fill() = LinearLayout.LayoutParams(FILL, 0, 1f).apply { topMargin = gap / 2 }
        body.addView(list, fill())
        empty = Look.text(this, 15, Look.DIM, Typeface.DEFAULT).apply { gravity = Gravity.CENTER; setPadding(gap, gap, gap, gap) }
        body.addView(empty, fill())

        extras = column()
        body.addView(extras)
        body.addView(makePanel(gap), margins(gap / 2, 0))
        main = button("SYNC", Look.GREEN, Look.INK).apply {
            textSize = 15f
            letterSpacing = 0.12f
            minHeight = dp(52)
            setOnClickListener { model.mainClick() }
        }
        body.addView(main, margins(gap / 2, gap / 2))
        tools = LinearLayout(this)
        body.addView(tools, margins(gap / 2, gap / 2))
        return body
    }

    /** Player and pads for the selected sample. */
    private fun makePanel(gap: Int): View {
        barButton = button("", Look.GREEN, Look.INK).apply { textSize = 20f; setOnClickListener { model.playPause() } }
        barName = Look.text(this, 13, Look.WHITE, medium).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.MIDDLE; setPadding(gap, 0, 0, 0) }
        barFrom = Look.text(this, 12, Look.WHITE, Typeface.DEFAULT).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(gap, 0, 0, 0) }
        seek = SeekBar(this).apply {
            progressTintList = ColorStateList.valueOf(Look.CYAN)
            progressBackgroundTintList = ColorStateList.valueOf(Look.PAD)
            thumbTintList = ColorStateList.valueOf(Look.CYAN)
            contentDescription = "Position"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, ms: Int, user: Boolean) { if (user && !seeking) model.seek(ms) }
                override fun onStartTrackingTouch(s: SeekBar) { seeking = true }
                override fun onStopTrackingTouch(s: SeekBar) { seeking = false; model.seek(s.progress) }
            })
        }
        barTime = Look.text(this, 13, Look.YELLOW, Typeface.MONOSPACE)
        val words = column().apply { addView(barName); addView(barFrom); addView(seek, LinearLayout.LayoutParams(FILL, WRAP)) }
        choices = column()
        panel = column().apply {
            setPadding(gap / 2, gap / 2, gap / 2, gap / 2)
            background = Look.panel(context, Look.PAD_PANEL, 10)
            addView(row().apply { addView(barButton, LinearLayout.LayoutParams(dp(48), dp(48))); addView(words, wide()); addView(barTime) })
            addView(choices)
        }
        return panel
    }

    // ---- drawing the state ----

    private fun View.show(yes: Boolean) { visibility = if (yes) View.VISIBLE else View.GONE }
    private fun View.usable(yes: Boolean) { isEnabled = yes; alpha = if (yes) 1f else 0.4f }

    private fun draw(s: UiState) {
        val was = drawn
        drawn = s
        fun changed(what: (UiState) -> Any?) = was == null || what(was) != what(s)
        // Short messages while busy don't shrink the display, or the list below would jump away under a finger.
        if (changed { listOf(it.light, it.head, it.text) }) {
            screen.minimumHeight = if (s.light == Light.SEARCHING) screen.height else 0
            light.set(s.light)
            title.text = s.head
            detail.text = s.text
        }
        if (changed { it.syncing }) window.run { if (s.syncing) addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        if (changed { listOf(it.tab, it.fresh, it.onMpc) }) drawChips(s)
        if (changed { listOf(it.tab, it.place, it.lastSeen) }) drawTop(s)
        if (changed { it.folders }) drawFolders(s.folders)
        if (changed { it.rows }) {
            rows.all = s.rows
            rows.notifyDataSetChanged()
            list.show(s.rows.isNotEmpty())
        }
        if (changed { it.empty }) { empty.show(s.empty != null); empty.text = s.empty }
        if (changed { listOf(it.removable, it.skipped, it.allFiles, it.online) }) drawExtras(s)
        if (changed { it.playing }) drawPlayer(s.playing)
        if (changed { it.choices }) drawChoices(s.choices)
        if (changed { it.main }) {
            main.show(s.main != null)
            s.main?.let {
                val stop = it.look == MainButton.Look.STOP
                main.background = Look.pressable(this, if (stop) Look.RED else if (it.look == MainButton.Look.UNSKIP) Look.ORANGE else Look.GREEN, 8)
                main.setTextColor(if (stop) Look.WHITE else Look.INK)
                main.text = it.text
                main.usable(it.enabled)
            }
        }
        if (changed { it.tools }) drawTools(s.tools)
        back.isEnabled = s.back
        if (changed { it.dialog }) drawDialog(s.dialog)
    }

    private fun drawChips(s: UiState) {
        chips.removeAllViews()
        for (t in listOf(Tab.NEW, Tab.MPC, Tab.EXPORTS)) {
            val on = t == s.tab || t == Tab.NEW && s.tab == Tab.SKIPPED || t == Tab.EXPORTS && s.tab == Tab.CARD
            val text = if (t == Tab.NEW) "New ${s.fresh}" else if (t == Tab.EXPORTS) "Exports" else if (s.onMpc == 0) "On MPC" else "On MPC ${s.onMpc}"
            chips.addView(button(text, if (on) Look.CYAN else Look.BUTTON, if (on) Look.INK else Look.WHITE).apply { isSelected = on; setOnClickListener { model.go(t) } }, padSize())
        }
    }

    private fun drawTop(s: UiState) {
        top.removeAllViews()
        top.show(s.tab == Tab.SKIPPED || s.tab == Tab.CARD || s.lastSeen != null)
        if (s.lastSeen != null) top.addView(Look.text(this, 13, Look.DIM, Typeface.DEFAULT, "Last seen " + DateUtils.formatDateTime(this, s.lastSeen,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL) + ". Connect your MPC to move samples."))
        else if (s.tab == Tab.SKIPPED) top.addView(Look.text(this, 17, Look.INK, bold, "Skipped"), wide())
        else if (s.tab == Tab.CARD) top.addView(Look.text(this, 15, Look.INK, bold, s.place.ifEmpty { "All files on the card" }).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.START }, wide())
        if (s.tab == Tab.SKIPPED || s.tab == Tab.CARD) extra(top, "BACK", Look.BUTTON, Look.WHITE) { model.back() }
    }

    private fun drawFolders(f: Folders?) {
        folders.removeAllViews()
        folders.show(f != null)
        if (f == null) return
        if (f.hint != null) folders.addView(Look.text(this, 13, Look.WHITE, Typeface.DEFAULT, f.hint).apply { setPadding(dp(6), 0, dp(6), 0) })
        var row = padRow(folders)
        for (k in f.kinds) folder(row, if (k.loop) "LOOP" else "ONE SHOT", if (k.loop) "Loops" else "One shots", k.odd, k.on, Look.CYAN, f.enabled) { model.folderKind(k.loop) }
        f.pads.forEachIndexed { i, p ->
            if (i % 4 == 0) row = padRow(folders)
            folder(row, p.where.name + (if (p.count == 0) "" else " ${p.count}"), "${p.where.name}, ${p.count}" + (if (p.count == 1) " sample" else " samples") + (if (p.lit == Folders.Lit.SUGGESTED) ", suggested" else ""),
                p.odd, p.lit != Folders.Lit.NO, if (p.lit == Folders.Lit.SUGGESTED) Look.GREEN else Look.ORANGE, f.enabled) { model.folder(p.where) }
        }
        repeat((4 - f.pads.size % 4) % 4) { row.addView(View(this), padSize(40)) }
    }

    /** @param odd how many samples in it seem to belong elsewhere; gives the pad a dot */
    private fun folder(row: LinearLayout, text: String, spoken: String, odd: Int, on: Boolean, lit: Int, can: Boolean, click: () -> Unit) {
        row.addView(button(text, if (on) lit else Look.PAD, Look.INK).apply {
            minHeight = 0
            maxLines = 1
            setPadding(dp(4), 0, dp(4), 0)
            setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, TypedValue.COMPLEX_UNIT_SP)
            isSelected = on
            isEnabled = can
            contentDescription = spoken + (if (odd == 0) "" else ", $odd to check")
            if (odd > 0) foreground = Look.dot(context)
            setOnClickListener { click() }
        }, padSize(40))
    }

    private fun drawExtras(s: UiState) {
        extras.removeAllViews()
        extras.show(s.removable > 0 || s.skipped > 0 || s.allFiles)
        if (s.removable > 0) extras.addView(row().apply {
            addView(Look.text(context, 13, Look.INK, Typeface.DEFAULT, if (s.removable == 1) "1 sample here is also on your MPC" else "${s.removable} samples here are also on your MPC"), wide())
            extra(this, "REMOVE FROM PHONE", Look.ORANGE, Look.INK) { model.removeFromPhone() }.usable(s.online)
        }, margins(dp(8), 0))
        fun more(text: String, t: Tab) = extras.addView(button("$text  \u203A", Look.PAD, Look.INK).apply { minHeight = dp(44); setOnClickListener { model.go(t) } }, margins(dp(8), 0))
        if (s.skipped > 0) more("Skipped: ${s.skipped}", Tab.SKIPPED)
        if (s.allFiles) more("All files on the card", Tab.CARD)
    }

    private fun extra(row: LinearLayout, text: String, color: Int, ink: Int, click: () -> Unit): TextView = small(row, text, color, ink, 44, 8, click)

    private fun small(row: LinearLayout, text: String, color: Int, ink: Int, height: Int, left: Int, click: () -> Unit): TextView {
        val b = button(text, color, ink).apply {
            textSize = 12f
            minHeight = dp(height)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { click() }
        }
        row.addView(b, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(left) })
        return b
    }

    private fun drawTools(all: List<ToolButton>) {
        tools.removeAllViews()
        tools.show(all.isNotEmpty())
        for (t in all) {
            val main = t.what == ToolButton.What.MOVE || t.what == ToolButton.What.SHARE
            tools.addView(button(t.what.name + (if (t.count == 0) "" else " ${t.count}"), if (main) Look.ORANGE else Look.BUTTON, if (main) Look.INK else Look.WHITE).apply {
                maxLines = 1
                usable(t.enabled)
                setOnClickListener { model.tool(t.what) }
            }, padSize())
        }
    }

    private fun drawChoices(c: Choices?) {
        choices.removeAllViews()
        if (c == null) return
        var row = padRow(choices)
        for (loop in listOf(false, true)) pad(row, if (loop) "LOOP" else "ONE SHOT", c.loop == loop, if (c.loop == loop) Look.CYAN else Look.PAD, Look.INK) { model.chooseKind(loop) }
        c.names.forEachIndexed { i, n ->
            if (i % 4 == 0) row = padRow(choices)
            pad(row, n, n == c.on, if (n == c.on) Look.ORANGE else Look.PAD, Look.INK) { model.decide(n) }
        }
        if (c.names.size % 4 == 0) row = padRow(choices)
        pad(row, "Skip", false, Look.BUTTON, Look.WHITE) { model.decide(null) }
        repeat((4 - (c.names.size + 1) % 4) % 4) { row.addView(View(this), padSize()) }
    }

    private fun padRow(to: LinearLayout) = LinearLayout(this).also {
        it.isBaselineAligned = false // text sizes differ
        to.addView(it, margins(if (to.isEmpty()) 0 else dp(6), 0))
    }

    private fun padSize(height: Int = 48) = LinearLayout.LayoutParams(0, dp(height), 1f).apply { setMargins(dp(3), 0, dp(3), 0) }

    private fun pad(row: LinearLayout, text: String, on: Boolean, color: Int, ink: Int, click: () -> Unit) {
        row.addView(button(text, color, ink).apply { textSize = 12f; setSingleLine(); isSelected = on; setOnClickListener { click() } }, padSize())
    }

    private fun drawDialog(d: Dialog?) {
        question?.run { setOnCancelListener(null); dismiss() }
        question = null
        if (d == null) return
        question = AlertDialog.Builder(this).setTitle(d.title).setOnCancelListener { model.answer(null) }.apply {
            if (d.text == null) setItems(d.choices.toTypedArray()) { _, i -> model.answer(i) }
            else {
                setMessage(d.text)
                if (d.choices.isEmpty()) setPositiveButton("OK") { _, _ -> model.answer(null) }
                else setNegativeButton("Cancel") { _, _ -> model.answer(null) }.setPositiveButton(d.choices[0]) { _, _ -> model.answer(0) }
            }
        }.create().also(::show)
    }

    // ---- the list ----

    private inner class Rows : BaseAdapter() {
        var all: List<Row> = emptyList()
        override fun getCount() = all.size
        override fun getItem(i: Int) = all[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(i: Int) = if (all[i] is Row.Header) 1 else 0

        override fun getView(i: Int, old: View?, parent: ViewGroup): View = when (val r = all[i]) {
            is Row.Header -> header(r, old as LinearLayout?)
            is Row.Folder -> line(old as LinearLayout?, "\u25B8", r.entry.name, "", "", false, Look.ROW, 10)
            is Row.Line -> line(old as LinearLayout?, when (r.mark) {
                Row.Mark.NONE -> ""
                Row.Mark.OPEN -> "\u25B6\uFE0E"
                Row.Mark.UNPICKED -> "\u25CB"
                Row.Mark.PICKED -> "\u2713"
            }, r.name, r.from, r.end ?: date(r.sample.time), r.doubt, if (r.mark == Row.Mark.OPEN || r.mark == Row.Mark.PICKED) Look.PAD else Look.ROW, if (r.indent) 26 else 10)
        }

        private fun header(h: Row.Header, old: LinearLayout?): View {
            val row = old ?: row()
            row.removeAllViews()
            row.minimumHeight = dp(36)
            row.setPadding(0, dp(4), 0, dp(4))
            val many = if (h.count == 0) "" else " \u00B7 ${h.count}"
            val name = h.pack.name
            row.addView(column().apply {
                addView(Look.text(context, 14, if (name == null) Look.WARN else Look.INK, bold, if (name == null) "Choose a category$many" else (if (h.closed) "\u25B8 " else "\u25BE ") + name + many)
                    .apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                if (h.undecided > 0) addView(Look.text(context, 12, Look.DIM, Typeface.DEFAULT, "${h.undecided} without a category"))
            }, wide())
            for (b in h.buttons) {
                val color = if (b.what == HeaderButton.What.SYNC) Look.GREEN else if (b.what == HeaderButton.What.DELETE) Look.RED else Look.BUTTON
                small(row, b.what.name + (if (b.count == 0) "" else " ${b.count}"), color, if (b.what == HeaderButton.What.SYNC) Look.INK else Look.WHITE, 40, 6) { model.header(h.pack, b.what) }.run {
                    isFocusable = false // or the list stops reacting to taps next to it
                    usable(b.enabled)
                }
            }
            return row
        }

        private fun line(old: LinearLayout?, mark: String, name: String, from: String, end: String, doubt: Boolean, color: Int, left: Int): View {
            val row = old ?: row().apply {
                minimumHeight = dp(40)
                addView(Look.text(context, 14, Look.INK, Typeface.DEFAULT_BOLD), LinearLayout.LayoutParams(dp(22), WRAP))
                addView(column().apply {
                    setPadding(0, dp(4), 0, dp(4))
                    addView(Look.text(context, 14, Look.INK, medium).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.MIDDLE }) // what it is often stands at the end
                    addView(Look.text(context, 12, Look.DIM, Typeface.DEFAULT).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END })
                }, wide())
                addView(Look.text(context, 12, Look.DIM, Typeface.DEFAULT).apply { setPadding(dp(10), 0, 0, 0); setSingleLine(); ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(130) })
            }
            row.setPadding(dp(left), 0, dp(10), 0)
            (row.getChildAt(0) as TextView).text = mark
            val words = row.getChildAt(1) as LinearLayout
            (words.getChildAt(0) as TextView).text = name
            (words.getChildAt(1) as TextView).run { text = from; show(from.isNotEmpty()) }
            (row.getChildAt(2) as TextView).run {
                text = end
                setTextColor(if (doubt) Look.WARN else Look.DIM)
                typeface = if (doubt) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            row.background = Look.pressable(this@MainActivity, color, 4)
            return row
        }
    }

    private fun date(ms: Long): String =
        DateUtils.formatDateTime(this, ms, if (DateUtils.isToday(ms)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)

    // ---- the player ----

    private fun drawPlayer(p: Playing?) {
        barTime.removeCallbacks(tick)
        panel.show(p != null)
        if (p == null) return
        val mute = p.state == Playback.State.MUTE
        val playing = p.state == Playback.State.PLAYING
        val loading = p.state == Playback.State.LOADING
        barName.text = p.name
        val from = (if (p.time == 0L) listOf(p.from) else listOf(p.from, Formatter.formatShortFileSize(this, p.size), date(p.time), if (mute) "not audio" else "")) + (if (p.onPhone) "on phone" else "")
        barFrom.text = from.filter { it.isNotEmpty() }.joinToString(" \u00B7 ")
        barFrom.show(barFrom.text.isNotEmpty())
        for (v in listOf(barButton, seek, barTime)) v.show(!mute)
        barButton.text = if (playing) "\u275A\u275A" else if (loading) "\u2026" else "\u25B6\uFE0E"
        barButton.contentDescription = if (playing) "Pause" else if (loading) "Loading" else "Play"
        seek.isEnabled = playing || p.state == Playback.State.PAUSED
        showTime()
    }

    private fun showTime() {
        barTime.removeCallbacks(tick)
        val state = drawn?.playing?.state ?: return
        if (state == Playback.State.FAILED) { barTime.text = "Can't play"; return }
        val all = model.duration
        if (!seeking) {
            seek.max = all
            seek.progress = model.position
        }
        val at = model.position / 1000
        val s = all / 1000
        barTime.text = if (s < 60) String.format(Locale.ROOT, "%.1f s", all / 1000f) else String.format(Locale.ROOT, "%d:%02d / %d:%02d", at / 60, at % 60, s / 60, s % 60)
        if (state == Playback.State.PLAYING) barTime.postDelayed(tick, 60)
    }

    // ---- other apps ----

    /** Hands files to another app, which reads them over USB. */
    private fun share(some: List<Library.Sample>) {
        val uris = ArrayList(some.map { MpcProvider.know(checkNotNull(it.file)); MpcProvider.uri(it.file.path) })
        val types = some.map { MpcProvider.mime(it.name) }.toSet()
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
            .setType(types.singleOrNull() ?: if (some.all { Inbox.isAudio(it.name) }) "audio/*" else "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uris.size == 1) send.putExtra(Intent.EXTRA_STREAM, uris[0]) else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { for (u in uris.drop(1)) addItem(ClipData.Item(u)) } // what the permission to read goes with
        startActivity(Intent.createChooser(send, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(componentName)))
    }

    /** Asks once, only on Android versions that have this permission. */
    private fun askLocalNetwork() {
        if (askedNetwork || checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) return
        try {
            packageManager.getPermissionInfo(LOCAL_NETWORK, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return
        }
        askedNetwork = true
        permission.launch(LOCAL_NETWORK)
    }

    // ---- settings ----

    /** Shows a dialog in the app's own colours. */
    private fun show(d: AlertDialog) {
        d.show()
        d.window?.setBackgroundDrawable(InsetDrawable(Look.panel(this, Look.ROW, 12), dp(20)))
        for (b in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) d.getButton(b)?.setTextColor(Look.INK)
    }

    private fun showSettings() {
        val pad = dp(20)
        val gap = dp(8)
        val v = column().apply { setPadding(pad, pad, pad, 0) }
        fun heading(text: String) = v.addView(Look.text(this, 13, Look.DIM, bold, text), margins(if (v.isEmpty()) 0 else dp(20), 0))
        fun wideButton(text: String, color: Int, ink: Int, click: () -> Unit) = v.addView(button(text, color, ink).apply { setPadding(gap, gap, gap, gap); setOnClickListener { click() } }, margins(gap, 0))
        val sources = model.sources()
        heading("Folders on this phone")
        if (sources.isEmpty()) v.addView(Look.text(this, 13, Look.DIM, Typeface.DEFAULT, "None. You can still share samples to this app."))
        for (s in sources) v.addView(row().apply {
            addView(Look.text(context, 15, Look.INK, Typeface.DEFAULT, s.label()), wide())
            addView(button("Remove", Look.BUTTON, Look.WHITE).apply {
                setPadding(pad / 2, 0, pad / 2, 0)
                contentDescription = "Remove " + s.label()
                setOnClickListener { setSources(sources - s) }
            })
        }, margins(gap, 0))
        wideButton("Add folder", Look.CYAN, Look.INK, ::pickFolder)
        if (Source.SPLICE !in sources) wideButton("Add Splice", Look.CYAN, Look.INK) { setSources(listOf(Source.SPLICE) + sources) }
        heading("Folder on the MPC")
        wideButton("Samples/User/" + model.folder, Look.BUTTON, Look.WHITE) { if (model.mayChangeFolder()) editFolder() }
        settings?.dismiss()
        settings = AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(v) }).setPositiveButton("Close", null)
            .setNeutralButton("Licenses") { _, _ -> showLicenses() }.create().also(::show)
    }

    private fun setSources(s: List<Source>) {
        model.setSources(s)
        showSettings()
    }

    /** Android's picker is only used to choose; the samples are read through the media index, like those of Splice. */
    private fun pickFolder() {
        try {
            folderPicker.launch(DocumentsContract.buildDocumentUri(STORAGE, "primary:Download"))
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "picker", e)
        }
    }

    private fun addFolder(tree: Uri) {
        val s = if (tree.authority == STORAGE) Source.ofDocument(DocumentsContract.getTreeDocumentId(tree)) else null
        if (s == null) {
            show(AlertDialog.Builder(this).setTitle("CAN'T USE THIS FOLDER")
                .setMessage("Pick a folder in the storage of this phone. In the menu of the folder picker, choose the name of your phone instead of Downloads or a cloud service.")
                .setPositiveButton("OK", null).create())
            return
        }
        val all = model.sources()
        setSources(if (s in all) all else all + s)
    }

    private fun editFolder() {
        val pad = dp(20)
        val edit = EditText(this).apply {
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextColor(Look.INK)
            setText(model.folder)
            contentDescription = "Folder on the MPC"
        }
        val v = column().apply {
            setPadding(pad, pad, pad, 0)
            addView(Look.text(context, 13, Look.DIM, Typeface.DEFAULT, "Folder in Samples/User. Samples that are on the MPC already stay where they are."))
            addView(edit)
        }
        val d = AlertDialog.Builder(this).setView(v).setNegativeButton("Cancel", null).setNeutralButton("Default", null).setPositiveButton("Save", null).create()
        show(d)
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { edit.setText(MpcWriter.FOLDER) }
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { // stays open when the name is no good
            if (model.setFolder(edit.text.toString())) { d.dismiss(); showSettings() }
            else edit.error = "Use letters, numbers and spaces, with / between folders"
        }
    }

    /** The app's own license and those of the libraries in it, from the same files as in the repository. */
    private fun showLicenses() {
        val marks = Regex("(?m)^(```.*\\R|#+ )")
        val text = listOf("LICENSE", "THIRD_PARTY_NOTICES.md").joinToString("", "SampleSync\n\n") { f -> marks.replace(assets.open(f).use { it.readBytes().decodeToString() }, "") + "\n\n" } +
                "Not affiliated with or endorsed by Akai Professional, inMusic or Splice."
        val pad = dp(20)
        val t = Look.text(this, 12, Look.INK, Typeface.MONOSPACE, text).apply { setPadding(pad, pad, pad, pad) }
        show(AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(t) }).setPositiveButton("Close", null).create())
    }

    private companion object {
        const val TAG = "SampleSync"
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        const val STORAGE = "com.android.externalstorage.documents" // not Downloads or a cloud service
        const val FILL = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
