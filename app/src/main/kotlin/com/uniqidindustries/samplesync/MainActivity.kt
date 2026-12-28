package com.uniqidindustries.samplesync

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.io.File
import kotlinx.coroutines.Dispatchers

/** Puts the screen on, and is the way to and from other apps and Android's own questions. */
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
                    { app.checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED }, { Mpc.get(app).forgetKey() }, Dispatchers.Main.immediate, Dispatchers.IO)
            }
        }
    }
    private var sheet by mutableStateOf(Sheet.NONE)
    private var askedNetwork = false

    private val trash = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { model.removed(it.resultCode == RESULT_OK) }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) addFolder(it) }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) model.load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString(SHEET)?.let { sheet = Sheet.valueOf(it) }
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            Screen(state, model, { sheet = Sheet.SETTINGS }, ::act)
            Sheets(sheet, state, model, { sheet = it }, ::pickFolder)
            state.dialog?.let { Question(it, model::answer) }
        }
        if (savedInstanceState == null) receive(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SHEET, sheet.name)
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
            is Effect.ScrollTo, Effect.ScrollToTop -> { } // by Screen
        }
    }

    /** Hands files to another app, which reads them over USB. */
    private fun share(some: List<Library.Sample>) {
        val uris = ArrayList(some.mapNotNull { it.file }.map { MpcProvider.know(it); MpcProvider.uri(it.path) })
        val types = some.map { MpcProvider.mime(it.name) }.toSet()
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
            .setType(types.singleOrNull() ?: if (some.all { Inbox.isAudio(it.name) }) "audio/*" else "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uris.size == 1) send.putExtra(Intent.EXTRA_STREAM, uris[0]) else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { for (u in uris.drop(1)) addItem(ClipData.Item(u)) } // what the permission to read goes with
        startActivity(Intent.createChooser(send, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf<ComponentName>(componentName)))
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
        if (s == null) { sheet = Sheet.WRONG_FOLDER; return }
        val all = model.state.value.sources
        model.setSources(if (s in all) all else all + s)
        sheet = Sheet.SETTINGS
    }

    private companion object {
        const val TAG = "SampleSync"
        const val SHEET = "sheet"
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        const val STORAGE = "com.android.externalstorage.documents" // not Downloads or a cloud service
    }
}
