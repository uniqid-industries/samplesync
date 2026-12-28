package com.uniqidindustries.samplesync

import com.jcraft.jsch.JSchException
import com.jcraft.jsch.SftpException
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.util.zip.ZipException

/** What to tell the user when something fails: a short title and what to do. Never an exception's own text; that goes to the log. */
class Problem private constructor(val title: String, val text: String) {
    /** No MPC on USB. */
    class NotFound : IOException()
    /** Something is on the cable, but it has no usable network address. */
    class NoAddress : IOException()

    companion object {
        /** The title that comes with a question; see AppModel.tap(). */
        const val DIFFERENT = "DIFFERENT MPC"
        private val BLOCKED = Regex("\\b(EPERM|EACCES)\\b")

        private fun causes(e: Throwable) = generateSequence(e) { it.cause }

        /** @param syncing it happened during a sync, not while looking for the MPC */
        fun of(e: Throwable, syncing: Boolean): Problem = causes(e).firstNotNullOfOrNull { known(it, syncing) }
            ?: if (syncing) lost() else Problem("NOT CONNECTED", "Connecting to the MPC didn't work. Tap here to try again. "
                    + "If it keeps happening, unplug the cable and plug it back in.")

        private fun known(t: Throwable, syncing: Boolean): Problem? = when {
            t is NotFound ->
                Problem("NO MPC FOUND", "Switch on your MPC, connect it over USB and tap here. Still nothing? Check that Developer Mode is on.")
            t is NoAddress ->
                Problem("RESTART YOUR MPC", "The cable works, but the MPC has no network address. Is it still starting up? Tap here in a moment. "
                        + "If not, save your project and restart the MPC with the cable plugged in.")
            t is MpcClient.HostKeyChanged ->
                Problem(DIFFERENT, "This is not the MPC you used before, or its software was reinstalled. Tap here if that is right.")
            t is MpcWriter.CardFull ->
                Problem("CARD FULL", "There is not enough space left on the SD card. Make some room, then sync again.")
            t is MpcWriter.CardGone ->
                Problem("NO CARD", "The SD card is no longer in the MPC. Put it back, then tap here.")
            t is Inbox.NoRoom ->
                Problem("PHONE FULL", "There is not enough free space on this phone. Make some room, then save again.")
            t is SftpException ->
                if (syncing) lost() else Problem("CAN'T READ CARD", "The MPC is connected, but its SD card can't be read. Check the card, then tap here.")
            t is JSchException && t.message.orEmpty().startsWith("Auth") ->
                Problem("NO ACCESS TO MPC", "The MPC refused the connection. Check that Developer Mode is on, then tap here.")
            t is IOException && BLOCKED.containsMatchIn(t.message.orEmpty()) ->
                Problem("BLOCKED BY ANDROID", "Allow \"Nearby devices\" for this app in Android's settings, then tap here.")
            t is ConnectException || t is SocketTimeoutException || t is NoRouteToHostException ->
                Problem("MPC DOESN'T ANSWER", "The MPC is connected, but doesn't let the app in. Check that Developer Mode is on. "
                        + "If it is, save your project and restart the MPC with the cable plugged in.")
            else -> null
        }

        private fun lost() = Problem("CONNECTION LOST", "The connection to the MPC was lost. Check the cable, tap here, then try again.")

        /** For Android's file picker, which has room for one line and nothing to tap. */
        fun picking(e: Throwable): String =
            if (causes(e).any { it is NotFound }) "Switch on your MPC, connect it over USB, then open this folder again."
            else "The MPC can't be read right now. Open SampleSync to see why."

        /** Why shared files were not added. */
        fun adding(e: Throwable?): Problem = (if (e == null) emptySequence() else causes(e)).firstNotNullOfOrNull {
            when (it) {
                is Inbox.NoRoom ->
                    Problem("PHONE FULL", "There is not enough free space on this phone for these samples. Make some room, then share them again.")
                is Inbox.Unplayable ->
                    Problem("NOT FOR THE MPC", "The MPC can't play M4A and AAC files. Convert them to WAV first, then share them again.")
                is Inbox.NoAudio ->
                    Problem("NO SAMPLES", "There are no samples in it. SampleSync takes WAV, AIFF, FLAC, MP3 and OGG files, and zips with those.")
                is ZipException ->
                    Problem("CAN'T OPEN ZIP", "This zip is damaged or has a password. Download it again, or unpack it first and share the files.")
                else -> null
            }
        } ?: Problem("NOT ADDED", "The files couldn't be read. Save them on this phone first, then share them again.")

        /** Why one sample was not copied while the connection kept working. */
        fun sample(e: Throwable?): String = (if (e == null) emptySequence() else causes(e)).firstNotNullOfOrNull {
            when (it) {
                is FileNotFoundException, is SecurityException -> "Can't read it on this phone. Download or share it again."
                is MpcWriter.SampleChanged -> "It changed on this phone. Tap here, then sync again."
                is SftpException -> "The SD card didn't accept it. Is the card locked or damaged?"
                else -> null
            }
        } ?: "Copying it didn't work. Sync again to retry."
    }
}
