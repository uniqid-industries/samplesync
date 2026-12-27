package com.uniqidindustries.samplesync;

import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SftpException;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.util.zip.ZipException;

/** What to tell the user when something fails: a short title and what to do. Never an exception's own text; that goes to the log. */
public final class Problem {
    /** No MPC on USB. */
    static final class NotFound extends IOException { }
    /** Something is on the cable, but it has no usable network address. */
    static final class NoAddress extends IOException { }

    public final String title, text;

    private Problem(String title, String text) { this.title = title; this.text = text; }

    /** @param syncing it happened during a sync, not while looking for the MPC */
    public static Problem of(Throwable e, boolean syncing) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof NotFound)
                return new Problem("NO MPC FOUND", "Switch on your MPC, connect it over USB and tap here. Still nothing? Check that Developer Mode is on.");
            if (t instanceof NoAddress)
                return new Problem("RESTART YOUR MPC", "The cable works, but the MPC has no network address. Is it still starting up? Tap here in a moment. "
                        + "If not, save your project and restart the MPC with the cable plugged in.");
            if (t instanceof MpcClient.HostKeyChanged)
                return new Problem("DIFFERENT MPC", "This is not the MPC you used before, or its software was reinstalled. "
                        + "If that is right, clear this app's storage in Android's settings. That also clears your choices.");
            if (t instanceof MpcWriter.CardFull)
                return new Problem("CARD FULL", "There is not enough space left on the SD card. Make some room, then sync again.");
            if (t instanceof MpcWriter.CardGone)
                return new Problem("NO CARD", "The SD card is no longer in the MPC. Put it back, then tap here.");
            if (t instanceof Inbox.NoRoom)
                return new Problem("PHONE FULL", "There is not enough free space on this phone. Make some room, then save again.");
            if (t instanceof SftpException)
                return syncing ? lost() : new Problem("CAN'T READ CARD", "The MPC is connected, but its SD card can't be read. Check the card, then tap here.");
            if (t instanceof JSchException && String.valueOf(t.getMessage()).startsWith("Auth"))
                return new Problem("NO ACCESS TO MPC", "The MPC refused the connection. Check that Developer Mode is on, then tap here.");
            if (t instanceof IOException && String.valueOf(t.getMessage()).matches("(?s).*\\b(EPERM|EACCES)\\b.*"))
                return new Problem("BLOCKED BY ANDROID", "Allow \"Nearby devices\" for this app in Android's settings, then tap here.");
            if (t instanceof ConnectException || t instanceof SocketTimeoutException || t instanceof NoRouteToHostException)
                return new Problem("MPC DOESN'T ANSWER", "The MPC is connected, but doesn't let the app in. Check that Developer Mode is on. "
                        + "If it is, save your project and restart the MPC with the cable plugged in.");
        }
        return syncing ? lost() : new Problem("NOT CONNECTED", "Connecting to the MPC didn't work. Tap here to try again. "
                + "If it keeps happening, unplug the cable and plug it back in.");
    }

    private static Problem lost() {
        return new Problem("CONNECTION LOST", "The connection to the MPC was lost. Check the cable, tap here, then try again.");
    }

    /** For Android's file picker, which has room for one line and nothing to tap. */
    static String picking(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause())
            if (t instanceof NotFound) return "Switch on your MPC, connect it over USB, then open this folder again.";
        return "The MPC can't be read right now. Open SampleSync to see why.";
    }

    /** Why shared files were not added. */
    public static Problem adding(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof Inbox.NoRoom)
                return new Problem("PHONE FULL", "There is not enough free space on this phone for these samples. Make some room, then share them again.");
            if (t instanceof Inbox.Unplayable)
                return new Problem("NOT FOR THE MPC", "The MPC can't play M4A and AAC files. Convert them to WAV first, then share them again.");
            if (t instanceof Inbox.NoAudio)
                return new Problem("NO SAMPLES", "There are no samples in it. SampleSync takes WAV, AIFF, FLAC, MP3 and OGG files, and zips with those.");
            if (t instanceof ZipException)
                return new Problem("CAN'T OPEN ZIP", "This zip is damaged or has a password. Download it again, or unpack it first and share the files.");
        }
        return new Problem("NOT ADDED", "The files couldn't be read. Save them on this phone first, then share them again.");
    }

    /** Why one sample was not copied while the connection kept working. */
    public static String sample(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof FileNotFoundException || t instanceof SecurityException) return "Can't read it on this phone. Download or share it again.";
            if (t instanceof SftpException) return "The SD card didn't accept it. Is the card locked or damaged?";
        }
        return "Copying it didn't work. Sync again to retry.";
    }
}
