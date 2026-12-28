package com.uniqidindustries.samplesync

/** Plays one file at a time. Player does it with Android; the tests have one without sound. For the UI thread. */
interface Playback {
    /** MUTE: a file that isn't audio, only there to look at. */
    enum class State { IDLE, LOADING, PLAYING, PAUSED, FAILED, MUTE }

    val sample: Library.Sample?
    val state: State
    /** In milliseconds. */
    val position: Int
    val duration: Int
    /** Called whenever the state changed. */
    var changed: () -> Unit

    /** @param here where it is on this phone, or null to read it from the MPC */
    fun play(s: Library.Sample, here: String?)
    fun mute(s: Library.Sample)
    fun toggle()
    fun pause()
    fun seek(ms: Int)
    fun stop()
    /** Last call: the threads end once they are done. */
    fun close()
}
