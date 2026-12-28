package com.uniqidindustries.samplesync

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** Plays one file from the phone, or straight from the MPC. For the UI thread; what needs the network happens elsewhere. */
class Player(c: Context, private val spare: Spare, private val changed: Runnable) {
    /** MUTE: a file that isn't audio, only there to look at. */
    enum class State { IDLE, LOADING, PLAYING, PAUSED, FAILED, MUTE }

    private val context = c.applicationContext
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newCachedThreadPool()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(MUSIC)
        .setOnAudioFocusChangeListener { if (it < 0) pause() }.build()
    private var sample: Library.Sample? = null
    private var state = State.IDLE
    private var player: MediaPlayer? = null
    private var stream: Stream? = null
    private var request = 0 // the latest play or stop; anything older is dropped

    fun sample(): Library.Sample? = sample
    fun state(): State = state

    /** The player, once it can be asked things. */
    private fun ready(): MediaPlayer? = player?.takeIf { state == State.PLAYING || state == State.PAUSED }
    fun position(): Int = ready()?.currentPosition ?: 0
    fun duration(): Int = ready()?.duration?.coerceAtLeast(0) ?: 0
    fun seek(ms: Int) { ready()?.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST) }

    /** @param here where it is on this phone, or null to read it from the MPC */
    fun play(s: Library.Sample, here: Uri?) {
        release()
        sample = s
        if (here != null) {
            prepare { it.setDataSource(context, here) }
            return
        }
        val mine = request
        val path = checkNotNull(s.path)
        set(State.LOADING)
        worker.execute {
            try {
                if (s.size <= SHORT) {
                    lateinit var all: ByteArray
                    spare.run { c -> all = c.read(path, SHORT) }
                    ui.post { if (mine == request) prepare { it.setDataSource(Whole(all)) } }
                    return@execute
                }
                val opened = open(path)
                worker.execute { // for the next one
                    try { spare.ready() } catch (e: Exception) { Log.w(TAG, "spare", e) }
                }
                ui.post {
                    if (mine != request) opened.close()
                    else {
                        stream = opened
                        prepare { it.setDataSource(opened) }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, s.name, e)
                ui.post { if (mine == request) set(State.FAILED) }
            }
        }
    }

    private fun open(path: String): Stream {
        spare.take()?.let { try { return Stream(it, path) } catch (e: Exception) { Log.w(TAG, "again", e) } }
        return Stream(Mpc.get(context).connect(), path)
    }

    fun mute(s: Library.Sample) {
        release()
        sample = s
        set(State.MUTE)
    }

    private fun prepare(data: (MediaPlayer) -> Unit) {
        val mine = MediaPlayer()
        player = mine
        mine.setAudioAttributes(MUSIC)
        mine.setOnPreparedListener { if (it === player) resume() }
        mine.setOnCompletionListener { if (it === player && ready() != null) { it.seekTo(0); set(State.PAUSED) } }
        mine.setOnErrorListener { p, _, _ ->
            if (p === player) { release(); set(State.FAILED) }
            true
        }
        try {
            data(mine)
            mine.prepareAsync()
            set(State.LOADING)
        } catch (e: Exception) {
            Log.w(TAG, "prepare", e)
            release()
            set(State.FAILED)
        }
    }

    fun toggle() {
        if (state == State.PLAYING) pause()
        else if (state == State.PAUSED) resume()
    }

    private fun resume() {
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { set(State.PAUSED); return }
        player?.start()
        set(State.PLAYING)
    }

    fun pause() {
        if (state != State.PLAYING) return
        player?.pause()
        set(State.PAUSED)
    }

    fun stop() {
        release()
        sample = null
        set(State.IDLE)
    }

    /** Last call: the threads end once they are done. */
    fun close() {
        stop()
        worker.shutdown()
    }

    private fun release() {
        request++
        val p = player
        val s = stream
        player = null
        stream = null
        if (p == null) return
        audio.abandonAudioFocusRequest(focus)
        if (s == null) { p.release(); return }
        // Closing first ends a read that is still waiting, so release() can't hang. Not here: it uses the network.
        p.setVolume(0f, 0f)
        worker.execute { s.client.close(); p.release() }
    }

    private fun set(s: State) {
        state = s
        changed.run()
    }

    private class Whole(private val all: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (position >= all.size) return -1
            val n = minOf(size.toLong(), all.size - position).toInt()
            all.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
            return n
        }
        override fun getSize(): Long = all.size.toLong()
        override fun close() { }
    }

    private class Stream(val client: MpcClient, path: String) : MediaDataSource() {
        private val reader = try {
            client.Reader(path)
        } catch (e: Exception) {
            client.close()
            throw e
        }

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            return reader.read(position, buffer, offset, size).takeIf { it > 0 } ?: -1
        }
        override fun getSize(): Long = reader.size
        /** Not synchronized, so it can interrupt a read. On its own thread: it uses the network. */
        override fun close() { thread(name = "mpc-close") { client.close() } }
    }

    private companion object {
        const val TAG = "Player"
        const val SHORT = 3 * 1024 * 1024 // read in one go; anything longer plays while it is read
        val MUSIC: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    }
}
