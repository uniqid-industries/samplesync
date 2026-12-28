package com.uniqidindustries.samplesync

import java.util.function.BooleanSupplier

/**
 * Runs a job on the MPC and picks it up again when the connection drops. The USB network sometimes goes silent
 * for half a minute or so and then comes back by itself (seen on a Pixel 9a, 2026-12-27).
 */
object Resume {
    fun interface Connector {
        @Throws(Exception::class) fun connect(): MpcClient
    }

    /** Called again after a drop, so it must skip what it finished before. */
    fun interface Job {
        @Throws(Exception::class) fun run(c: MpcClient)
    }

    const val DROPS = 5
    private const val PATIENCE_NS = 90_000_000_000L

    /** @param waiting called when the connection dropped and it will try again */
    @JvmStatic
    @Throws(Exception::class)
    fun run(mpc: Connector, job: Job, stop: BooleanSupplier, waiting: Runnable, pauseMs: Long) {
        var lost: Exception? = null
        var since = 0L
        var drops = 0
        while (true) {
            val c = try {
                mpc.connect()
            } catch (e: Exception) {
                if (lost == null) throw e // never connected
                // NotFound: the cable is out, so waiting makes no sense.
                if (e is Problem.NotFound || e is MpcClient.HostKeyChanged || stop.asBoolean || System.nanoTime() - since > PATIENCE_NS) throw lost
                Thread.sleep(pauseMs)
                continue
            }
            try {
                job.run(c)
                return
            } catch (e: Exception) {
                if (c.isConnected() || ++drops > DROPS || stop.asBoolean) throw e
                lost = e
                since = System.nanoTime()
                waiting.run()
            } finally {
                c.close()
            }
            Thread.sleep(pauseMs)
        }
    }
}
