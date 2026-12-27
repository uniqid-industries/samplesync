package com.uniqidindustries.samplesync;

import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SftpException;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;

/** Every failure gets a readable message, also after a trip through the real connection code. */
public final class ProblemTest {
    public static void main(String[] a) throws Exception {
        // Failures while connecting must come out of MpcClient recognisable.
        check(connect(() -> { throw new Problem.NotFound(); }), false, "NO MPC FOUND");
        check(connect(() -> { throw new Problem.NoAddress(); }), false, "RESTART YOUR MPC");
        check(connect(() -> new Socket("127.0.0.1", 1)), false, "MPC DOESN'T ANSWER");
        try (ServerSocket s = new ServerSocket(0)) { // answers, but hangs up
            Thread t = new Thread(() -> { try { s.accept().close(); } catch (IOException ignored) { } });
            t.start();
            check(connect(() -> new Socket("127.0.0.1", s.getLocalPort())), false, "NOT CONNECTED");
        }
        check(new SocketTimeoutException("x"), false, "MPC DOESN'T ANSWER");
        check(new ConnectException("failed: EPERM (Operation not permitted)"), false, "BLOCKED BY ANDROID");
        check(new JSchException("Auth fail"), false, "NO ACCESS TO MPC");
        check(new MpcClient.HostKeyChanged(), false, "DIFFERENT MPC");
        check(new MpcWriter.CardFull(), true, "CARD FULL");
        check(new MpcWriter.CardGone(), true, "NO CARD");
        check(new SftpException(4, "java.io.IOException", new SocketException("Broken pipe")), true, "CONNECTION LOST");
        check(new SftpException(4, "Failure"), false, "CAN'T READ CARD");
        check(new IllegalStateException("java.lang.Boom"), true, "CONNECTION LOST");
        readable(Problem.sample(new FileNotFoundException("java.io.X")));
        readable(Problem.sample(new SftpException(3, "Permission denied")));
        readable(Problem.sample(new IOException("java.io.X")));
        System.out.println("PROBLEMS PASS");
    }

    private static Exception connect(MpcClient.Sockets s) {
        try (MpcClient c = new MpcClient(s, null)) { throw new AssertionError("connected"); } catch (Exception e) { return e; }
    }

    private static void check(Throwable e, boolean syncing, String title) {
        Problem p = Problem.of(e, syncing);
        if (!p.title.equals(title)) throw new AssertionError(title + " expected, got " + p.title + " for " + e);
        readable(p.title + " " + p.text);
    }

    private static void readable(String s) {
        if (s.matches("(?s).*(Exception|java|jcraft|uniqid|null|\\$).*")) throw new AssertionError("not for users: " + s);
    }
}
