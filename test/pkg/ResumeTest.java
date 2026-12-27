package com.uniqidindustries.samplesync;

import java.io.IOException;
import java.net.Socket;
import java.util.*;

/** Drops real connections to the test server and checks that the job is finished anyway, or given up when it should be. */
public final class ResumeTest {
    static MpcClient connect() throws Exception { return new MpcClient(() -> new Socket("127.0.0.1", 2222), null); }
    static void check(String what, boolean ok) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) System.exit(1); }

    public static void main(String[] a) throws Exception {
        int[] connects = {0}, waits = {0};
        List<Integer> done = new ArrayList<>();
        Resume.run(() -> { // the first two reconnects fail, as while the network is silent
            if (++connects[0] == 2 || connects[0] == 3) throw new java.net.SocketTimeoutException();
            return connect();
        }, c -> {
            while (done.size() < 6) {
                if (done.size() == 3 && connects[0] == 1) c.close();
                c.children("/media");
                done.add(done.size());
            }
        }, () -> false, () -> waits[0]++, 10);
        check("continues after a drop " + done, done.equals(Arrays.asList(0, 1, 2, 3, 4, 5)) && connects[0] == 4 && waits[0] == 1);

        check("no retry when it never connected", fails(() -> { connects[0]++; throw new Problem.NoAddress(); }, c -> { }, connects) instanceof Problem.NoAddress && connects[0] == 1);
        check("no retry for an error on a working connection", fails(() -> { connects[0]++; return connect(); }, c -> { throw new MpcWriter.CardFull(); }, connects)
                instanceof MpcWriter.CardFull && connects[0] == 1);
        Exception out = fails(() -> { if (++connects[0] > 1) throw new Problem.NotFound(); return connect(); }, c -> { c.close(); throw new IOException("dropped"); }, connects);
        check("cable pulled out: stops at once, reports the drop", "dropped".equals(out.getMessage()) && connects[0] == 2);
        fails(() -> { connects[0]++; return connect(); }, c -> { c.close(); throw new IOException("dropped"); }, connects);
        check("gives up when it keeps dropping", connects[0] == Resume.DROPS + 1);
        System.out.println("RESUME PASS");
        System.exit(0);
    }

    static Exception fails(Resume.Connector m, Resume.Job j, int[] connects) {
        connects[0] = 0;
        try { Resume.run(m, j, () -> false, () -> { }, 10); return null; } catch (Exception e) { return e; }
    }
}
