package com.uniqidindustries.samplesync;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.util.Log;

import java.io.IOException;

/** Plays one sample from the phone. For the UI thread. */
final class Player {
    enum State { IDLE, LOADING, PLAYING, PAUSED, FAILED }

    private static final AudioAttributes MUSIC = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    private final Context context;
    private final Runnable changed;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private Library.Sample sample;
    private State state = State.IDLE;
    private MediaPlayer player;

    Player(Context c, Runnable changed) {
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

    /** The sample is on its way to this phone; play() or fail() follows. */
    void loading(Library.Sample s) {
        release();
        sample = s;
        set(State.LOADING);
    }

    void fail() {
        release();
        set(State.FAILED);
    }

    /** @param uri the sample itself, or a copy of one on the MPC */
    void play(Library.Sample s, Uri uri) {
        release();
        sample = s;
        MediaPlayer mine = player = new MediaPlayer();
        mine.setAudioAttributes(MUSIC);
        mine.setOnPreparedListener(p -> { if (p == player) resume(); });
        mine.setOnCompletionListener(p -> { if (p == player && ready()) { p.seekTo(0); set(State.PAUSED); } });
        mine.setOnErrorListener((p, what, extra) -> {
            if (p == player) { release(); set(State.FAILED); }
            return true;
        });
        try {
            mine.setDataSource(context, uri);
            mine.prepareAsync();
            set(State.LOADING);
        } catch (IOException | RuntimeException e) {
            Log.w("Player", s.name, e);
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

    private void release() {
        if (player == null) return;
        player.release();
        player = null;
        audio.abandonAudioFocusRequest(focus);
    }

    private void set(State s) {
        state = s;
        changed.run();
    }
}
