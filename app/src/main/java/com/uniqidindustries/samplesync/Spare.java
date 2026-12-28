package com.uniqidindustries.samplesync;

/**
 * Keeps one connection to the MPC ready while the app is on the screen, because making one takes about a second.
 * For short reads only: syncing, moving and saving have their own. Whoever takes it has it alone.
 */
final class Spare {
    private final Resume.Connector mpc;
    private MpcClient idle;
    private boolean on;

    Spare(Resume.Connector mpc) { this.mpc = mpc; }

    /** @param on false closes the connection, and any that comes back later. Not for the UI thread. */
    void keep(boolean on) {
        MpcClient old = null;
        synchronized (this) {
            this.on = on;
            if (!on) { old = idle; idle = null; }
        }
        if (old != null) old.close();
    }

    /** Makes one if there is none. */
    void ready() throws Exception {
        synchronized (this) { if (!on || idle != null && idle.isConnected()) return; }
        give(mpc.connect());
    }

    /** The one that was ready, or null. The caller closes it or gives it back. It may turn out to be dead. */
    MpcClient take() {
        MpcClient c;
        synchronized (this) { c = idle; idle = null; }
        if (c == null || c.isConnected()) return c;
        c.close();
        return null;
    }

    /** Only when nothing is being read from it any more. */
    void give(MpcClient c) {
        MpcClient extra = c;
        synchronized (this) {
            if (on && c.isConnected() && (idle == null || !idle.isConnected())) { extra = idle; idle = c; }
        }
        if (extra != null) extra.close();
    }

    /** Runs the job on the connection that was ready. @return false if there was none or it failed; the job may have run halfway */
    boolean quick(Resume.Job job) {
        MpcClient c = take();
        if (c == null) return false;
        try {
            job.run(c);
        } catch (Exception e) {
            c.close();
            return false;
        }
        give(c);
        return true;
    }

    /** Runs the job, on a new connection if needed; then it may run twice. */
    void run(Resume.Job job) throws Exception {
        if (quick(job)) return;
        MpcClient c = mpc.connect();
        try {
            job.run(c);
        } catch (Exception e) {
            c.close();
            throw e;
        }
        give(c);
    }
}
