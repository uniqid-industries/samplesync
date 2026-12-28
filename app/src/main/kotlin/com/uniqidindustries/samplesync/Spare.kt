package com.uniqidindustries.samplesync

/**
 * Keeps one connection to the MPC ready while the app is on the screen, because making one takes about a second.
 * For short reads only: syncing, moving and saving have their own. Whoever takes it has it alone.
 */
class Spare(private val mpc: Resume.Connector) {
    private var idle: MpcClient? = null
    private var on = false

    /** @param on false closes the connection, and any that comes back later. Not for the UI thread. */
    fun keep(on: Boolean) {
        val old = synchronized(this) {
            this.on = on
            if (on) null else idle.also { idle = null }
        }
        old?.close()
    }

    /** Makes one if there is none. */
    @Throws(Exception::class)
    fun ready() {
        synchronized(this) { if (!on || idle?.isConnected() == true) return }
        give(mpc.connect())
    }

    /** The one that was ready, or null. The caller closes it or gives it back. It may turn out to be dead. */
    fun take(): MpcClient? {
        val c = synchronized(this) { idle.also { idle = null } }
        if (c == null || c.isConnected()) return c
        c.close()
        return null
    }

    /** Only when nothing is being read from it any more. */
    fun give(c: MpcClient) {
        val extra = synchronized(this) {
            if (on && c.isConnected() && idle?.isConnected() != true) idle.also { idle = c } else c
        }
        extra?.close()
    }

    /** Runs the job on the connection that was ready. @return false if there was none or it failed; the job may have run halfway */
    fun quick(job: Resume.Job): Boolean {
        val c = take() ?: return false
        try {
            job.run(c)
        } catch (_: Exception) {
            c.close()
            return false
        }
        give(c)
        return true
    }

    /** Runs the job, on a new connection if needed; then it may run twice. */
    @Throws(Exception::class)
    fun run(job: Resume.Job) {
        if (quick(job)) return
        val c = mpc.connect()
        try {
            job.run(c)
        } catch (e: Exception) {
            c.close()
            throw e
        }
        give(c)
    }
}
