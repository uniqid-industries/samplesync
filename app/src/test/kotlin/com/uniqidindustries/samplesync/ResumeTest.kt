package com.uniqidindustries.samplesync

import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.Before
import org.junit.Test

/** Drops real connections to the test server and checks that the job is finished anyway, or given up when it should be. */
class ResumeTest {
    private var connects = 0

    @Before fun card() = TestCard.reset()

    private fun connect(): MpcClient = TestCard.connect(null)

    private fun failure(m: Resume.Connector, j: Resume.Job): Exception? {
        connects = 0
        return try { Resume.run(m, j, { false }, { }, 10); null } catch (e: Exception) { e }
    }

    @Test fun continuesAfterADrop() {
        var waits = 0
        val done = ArrayList<Int>()
        Resume.run({ // the first two reconnects fail, as while the network is silent
            connects++
            if (connects == 2 || connects == 3) throw SocketTimeoutException()
            connect()
        }, { c ->
            while (done.size < 6) {
                if (done.size == 3 && connects == 1) c.close()
                c.children("/media")
                done.add(done.size)
            }
        }, { false }, { waits++ }, 10)
        check("continues after a drop $done", done == listOf(0, 1, 2, 3, 4, 5) && connects == 4 && waits == 1)
    }

    @Test fun givesUp() {
        check("no retry when it never connected", failure({ connects++; throw Problem.NoAddress() }, { }) is Problem.NoAddress && connects == 1)
        check("no retry for an error on a working connection", failure({ connects++; connect() }, { throw MpcWriter.CardFull() }) is MpcWriter.CardFull && connects == 1)
        val out = failure({ if (++connects > 1) throw Problem.NotFound(); connect() }, { c -> c.close(); throw IOException("dropped") })
        check("cable pulled out: stops at once, reports the drop", out?.message == "dropped" && connects == 2)
        failure({ connects++; connect() }, { c -> c.close(); throw IOException("dropped") })
        check("gives up when it keeps dropping", connects == Resume.DROPS + 1)
    }

    @Test fun stopsWhenAsked() {
        var stop = false
        val e = try {
            Resume.run({ connects++; connect() }, { c -> c.close(); stop = true; throw IOException("dropped") }, { stop }, { }, 10)
            null
        } catch (e: Exception) { e }
        check("no reconnecting after STOP", e?.message == "dropped" && connects == 1)
    }
}
