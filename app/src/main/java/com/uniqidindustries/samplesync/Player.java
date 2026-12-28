package com.uniqidindustries.samplesync;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Plays one file from the phone, or straight from the MPC. For the UI thread; what needs the network happens elsewhere. */
final class Player {
    /** MUTE: a file that isn't audio, only there to look at. */
    enum State { IDLE, LOADING, PLAYING, PAUSED, FAILED, MUTE }

    private static final AudioAttributes MUSIC = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    private static final int SHORT = 3 * 1024 * 1024; // read in one go; anything longer plays while it is read

    private final Context context;
    private final Spare spare;
    private final Runnable changed;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newCachedThreadPool();
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private Library.Sample sample;
    private State state = State.IDLE;
    private MediaPlayer player;
    private Stream stream;
    private int request; // the latest play or stop; anything older is dropped

    Player(Context c, Spare spare, Runnable changed) {
        this.spare = spare;
        context = c.getApplicationContext();
        this.changed = changed;
        audio = context.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(MUSIC)
                .setOnAudioFocusChangeListener(f -> { if (f < 0) pause(); }).build();
    }

    Library.Sample sample() { return sample; }
    State state() { return state; }
    private boolean ready() { return state == State.PLAYING || state == State.PAUSED; }
    int position() { return ready() ? player.getCurrentPosition() : 0; }
    int duration() { return ready() ? Math.max(0, player.getDuration()) : 0; }
    void seek(int ms) { if (ready()) player.seekTo(ms, MediaPlayer.SEEK_CLOSEST); }

    /** @param here where it is on this phone, or null to read it from the MPC */
    void play(Library.Sample s, android.net.Uri here) {
        release();
        sample = s;
        if (here != null) {
            prepare(p -> p.setDataSource(context, here));
            return;
        }
        int mine = request;
        set(State.LOADING);
        worker.execute(() -> {
            try {
                if (s.size <= SHORT) {
                    byte[][] all = new byte[1][];
                    spare.run(c -> all[0] = c.read(s.path, SHORT));
                    ui.post(() -> { if (mine == request) prepare(p -> p.setDataSource(new Whole(all[0]))); });
                    return;
                }
                Stream opened = open(s.path);
                worker.execute(() -> { // for the next one
                    try { spare.ready(); } catch (Exception e) { Log.w("Player", "spare", e); }
                });
                ui.post(() -> {
                    if (mine != request) { opened.close(); return; }
                    stream = opened;
                    prepare(p -> p.setDataSource(opened));
                });
            } catch (Exception e) {
                Log.w("Player", s.name, e);
                ui.post(() -> { if (mine == request) set(State.FAILED); });
            }
        });
    }

    private Stream open(String path) throws Exception {
        MpcClient c = spare.take();
        if (c != null) try { return new Stream(c, path); } catch (Exception e) { Log.w("Player", "again", e); }
        return new Stream(Mpc.get(context).connect(), path);
    }

    void mute(Library.Sample s) {
        release();
        sample = s;
        set(State.MUTE);
    }

    private interface Setup { void run(MediaPlayer p) throws IOException; }

    private void prepare(Setup data) {
        MediaPlayer mine = player = new MediaPlayer();
        mine.setAudioAttributes(MUSIC);
        mine.setOnPreparedListener(p -> { if (p == player) resume(); });
        mine.setOnCompletionListener(p -> { if (p == player && ready()) { p.seekTo(0); set(State.PAUSED); } });
        mine.setOnErrorListener((p, what, extra) -> {
            if (p == player) { release(); set(State.FAILED); }
            return true;
        });
        try {
            data.run(mine);
            mine.prepareAsync();
            set(State.LOADING);
        } catch (IOException | RuntimeException e) {
            Log.w("Player", "prepare", e);
            release();
            set(State.FAILED);
        }
    }

    void toggle() {
        if (state == State.PLAYING) pause();
        else if (state == State.PAUSED) resume();
    }

    private void resume() {
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { set(State.PAUSED); return; }
        player.start();
        set(State.PLAYING);
    }

    void pause() {
        if (state != State.PLAYING) return;
        player.pause();
        set(State.PAUSED);
    }

    void stop() {
        release();
        sample = null;
        set(State.IDLE);
    }

    /** Last call: the threads end once they are done. */
    void close() {
        stop();
        worker.shutdown();
    }

    private void release() {
        request++;
        MediaPlayer p = player;
        Stream s = stream;
        player = null;
        stream = null;
        if (p == null) return;
        audio.abandonAudioFocusRequest(focus);
        if (s == null) { p.release(); return; }
        // Closing first ends a read that is still waiting, so release() can't hang. Not here: it uses the network.
        p.setVolume(0, 0);
        worker.execute(() -> { s.client.close(); p.release(); });
    }

    private void set(State s) {
        state = s;
        changed.run();
    }

    private static final class Whole extends MediaDataSource {
        private final byte[] all;
        Whole(byte[] all) { this.all = all; }
        @Override public int readAt(long position, byte[] buffer, int offset, int size) {
            if (size == 0) return 0;
            if (position >= all.length) return -1;
            int n = (int) Math.min(size, all.length - position);
            System.arraycopy(all, (int) position, buffer, offset, n);
            return n;
        }
        @Override public long getSize() { return all.length; }
        @Override public void close() { }
    }

    private static final class Stream extends MediaDataSource {
        private final MpcClient client;
        private final MpcClient.Reader reader;

        Stream(MpcClient client, String path) throws Exception {
            this.client = client;
            try {
                reader = client.new Reader(path);
            } catch (Exception e) {
                client.close();
                throw e;
            }
        }

        @Override public synchronized int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
            if (size == 0) return 0;
            int n = reader.read(position, buffer, offset, size);
            return n == 0 ? -1 : n;
        }
        @Override public long getSize() { return reader.size; }
        /** Not synchronized, so it can interrupt a read. On its own thread: it uses the network. */
        @Override public void close() { new Thread(client::close, "mpc-close").start(); }
    }
}
