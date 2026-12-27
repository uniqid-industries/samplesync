package com.uniqidindustries.samplesync;

import java.util.function.BooleanSupplier;

/**
 * Runs a job on the MPC and picks it up again when the connection drops. The USB network sometimes goes silent
 * for half a minute or so and then comes back by itself (seen on a Pixel 9a, 2026-12-27).
 */
final class Resume {
    interface Connector { MpcClient connect() throws Exception; }
    /** Called again after a drop, so it must skip what it finished before. */
    interface Job { void run(MpcClient c) throws Exception; }

    static final int DROPS = 5;
    private static final long PATIENCE_NS = 90_000_000_000L;

    /** @param waiting called when the connection dropped and it will try again */
    static void run(Connector mpc, Job job, BooleanSupplier stop, Runnable waiting, long pauseMs) throws Exception {
        Exception lost = null;
        long since = 0;
        for (int drops = 0; ; ) {
            MpcClient c;
            try {
                c = mpc.connect();
            } catch (Exception e) {
                if (lost == null) throw e; // never connected
                // NotFound: the cable is out, so waiting makes no sense.
                if (e instanceof Problem.NotFound || e instanceof MpcClient.HostKeyChanged || stop.getAsBoolean()
                        || System.nanoTime() - since > PATIENCE_NS) throw lost;
                Thread.sleep(pauseMs);
                continue;
            }
            try {
                job.run(c);
                return;
            } catch (Exception e) {
                if (c.isConnected() || ++drops > DROPS || stop.getAsBoolean()) throw e;
                lost = e;
                since = System.nanoTime();
                waiting.run();
            } finally {
                c.close();
            }
            Thread.sleep(pauseMs);
        }
    }
}
