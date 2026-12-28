package com.uniqidindustries.samplesync

import com.jcraft.jsch.JSchException
import com.jcraft.jsch.SftpException
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Every failure gets a readable message, also after a trip through the real connection code. */
class ProblemTest {
    private fun connect(s: MpcClient.Sockets): Exception =
        try { MpcClient(s, null).close(); throw AssertionError("connected") } catch (e: Exception) { e }

    private fun title(e: Throwable, syncing: Boolean, title: String) {
        val p = Problem.of(e, syncing)
        assertEquals("for $e", title, p.title)
        readable(p.title + " " + p.text)
    }

    private fun readable(s: String) = assertFalse("not for users: $s", s.matches(Regex("(?s).*(Exception|java|jcraft|uniqid|null|\\$).*")))

    @Test fun whileConnecting() {
        title(connect { throw Problem.NotFound() }, false, "NO MPC FOUND")
        title(connect { throw Problem.NoAddress() }, false, "RESTART YOUR MPC")
        title(connect { Socket("127.0.0.1", 1) }, false, "MPC DOESN'T ANSWER")
        ServerSocket(0).use { s -> // answers, but hangs up
            thread { s.accept().close() }
            title(connect { Socket("127.0.0.1", s.localPort) }, false, "NOT CONNECTED")
        }
    }

    @Test fun everythingElse() {
        title(SocketTimeoutException("x"), false, "MPC DOESN'T ANSWER")
        title(ConnectException("failed: EPERM (Operation not permitted)"), false, "BLOCKED BY ANDROID")
        title(JSchException("Auth fail"), false, "NO ACCESS TO MPC")
        title(MpcClient.HostKeyChanged(), false, "DIFFERENT MPC")
        title(MpcWriter.CardFull(), true, "CARD FULL")
        title(MpcWriter.CardGone(), true, "NO CARD")
        title(SftpException(4, "java.io.IOException", SocketException("Broken pipe")), true, "CONNECTION LOST")
        title(SftpException(4, "Failure"), false, "CAN'T READ CARD")
        title(IllegalStateException("java.lang.Boom"), true, "CONNECTION LOST")
        readable(Problem.sample(FileNotFoundException("java.io.X")))
        readable(Problem.sample(MpcWriter.SampleChanged()))
        readable(Problem.sample(SftpException(3, "Permission denied")))
        readable(Problem.sample(IOException("java.io.X")))
    }

    @Test fun inTheFilePicker() {
        readable(Problem.picking(IOException("java.io.X")))
        check("no MPC has its own line", Problem.picking(IOException(Problem.NotFound())) != Problem.picking(IOException("x")))
    }
}
