package com.uniqidindustries.samplesync;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;
import com.jcraft.jsch.SocketFactory;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The connection to the MPC, and reading from it. Everything that writes is in MpcWriter. */
public final class MpcClient implements Closeable {
    static final int TIMEOUT_MS = 8000;
    private static final int MAX_DEPTH = 6;
    private static final String[][] PLACES = {{"Exports", "/MPC-Sample/Samples/User/Export"}, {"Projects", "/MPC-Sample/Projects"},
            {"Samples", "/MPC-Sample/Samples"}, {"Expansions", "/Expansions"}};

    /** Makes a connected socket to the MPC's SSH port. */
    public interface Sockets { Socket connect() throws IOException; }

    public static final class Entry {
        public final String path, name;
        public final long size, time; // time: last changed, in seconds
        public final boolean dir;
        Entry(String path, String name, SftpATTRS a) {
            this.path = path;
            this.name = name;
            size = a.getSize();
            time = a.getMTime() & 0xffffffffL;
            dir = a.isDir();
        }
        /** The same one, under a name for on the screen. */
        Entry(Entry e, String name) { path = e.path; this.name = name; size = e.size; time = e.time; dir = e.dir; }
    }

    public static final class HostKeyChanged extends Exception { }

    private final Session session;
    final ChannelSftp sftp;

    /** @param knownKey host key seen earlier, or null the first time. */
    public MpcClient(Sockets sockets, String knownKey) throws Exception {
        // Opened here and not by JSch, which would replace the reason of a failure by a text of its own.
        Socket socket = sockets.connect();
        session = new JSch().getSession("root", "mpc", 22); // a label only: the socket comes from sockets
        // The key is checked below, before any file access. No secret is sent: the login has no password.
        session.setConfig("StrictHostKeyChecking", "no");
        // What the MPC (OpenSSH 9.6) and JSch 0.1.55 share; MpcKex adds the MPC's host key type.
        session.setConfig("kex", "ecdh-sha2-nistp256");
        session.setConfig("ecdh-sha2-nistp256", MpcKex.class.getName());
        session.setConfig("server_host_key", MpcKex.TYPE);
        for (String d : new String[] {"c2s", "s2c"}) {
            session.setConfig("cipher." + d, "aes128-ctr");
            session.setConfig("mac." + d, "hmac-sha2-256");
        }
        session.setConfig("PreferredAuthentications", "none,password");
        session.setPassword("");
        session.setSocketFactory(new SocketFactory() {
            @Override public Socket createSocket(String h, int p) throws IOException { return socket; }
            @Override public InputStream getInputStream(Socket s) throws IOException { return s.getInputStream(); }
            @Override public OutputStream getOutputStream(Socket s) throws IOException { return s.getOutputStream(); }
        });
        try {
            session.setServerAliveInterval(5000); // notices an unplugged cable
            session.setServerAliveCountMax(2);
            session.connect(TIMEOUT_MS);
            if (knownKey != null && !knownKey.equals(hostKey())) throw new HostKeyChanged();
            sftp = (ChannelSftp) session.openChannel("sftp");
            sftp.connect(TIMEOUT_MS);
        } catch (Exception e) {
            session.disconnect();
            socket.close();
            throw e;
        }
    }

    public String hostKey() { return MpcKex.hostKey(session.getHostKey().getKey()); }

    boolean isConnected() { return session.isConnected() && sftp.isConnected(); }

    /** Names of the cards that hold the MPC's own folder with user samples. */
    public List<String> cards() throws SftpException {
        List<String> out = new ArrayList<>();
        for (Entry e : children("/media"))
            if (e.dir && !e.name.startsWith(".") && stat(MpcWriter.userSamples(e.name)) != null) out.add(e.name);
        Collections.sort(out);
        return out;
    }

    // ---- looking around on the cards ----

    /** Audio in the MPC's export folder, by the folders below that ("" or "Song/Stems"), newest first. */
    Map<Entry, String> exports() throws SftpException {
        Map<Entry, String> found = new HashMap<>(), out = new LinkedHashMap<>();
        for (String card : cards()) walk("/media/" + card + PLACES[0][1], "", 0, found);
        List<Entry> order = new ArrayList<>(found.keySet());
        order.sort((a, b) -> a.time != b.time ? Long.compare(b.time, a.time) : a.path.compareToIgnoreCase(b.path));
        for (Entry e : order) out.put(e, found.get(e));
        return out;
    }

    private void walk(String dir, String below, int depth, Map<Entry, String> out) throws SftpException {
        for (Entry e : visible(dir)) {
            if (!e.dir) { if (Inbox.isAudio(e.name)) out.put(e, below); }
            else if (depth < MAX_DEPTH) walk(e.path, (below.isEmpty() ? "" : below + "/") + e.name, depth + 1, out);
        }
    }

    /** Where to start: the folders that matter, then each whole card. */
    List<Entry> places() throws SftpException {
        List<Entry> out = new ArrayList<>();
        List<String> cards = cards();
        for (String[] p : PLACES)
            for (String card : cards) {
                Entry e = stat("/media/" + card + p[1]);
                if (e != null && e.dir) out.add(new Entry(e, cards.size() > 1 ? p[0] + " (" + card + ")" : p[0]));
            }
        for (String card : cards) out.add(new Entry(stat("/media/" + card), "SD card " + card));
        return out;
    }

    /** What is in a folder, folders first, without hidden files and what computers leave on a card. */
    List<Entry> visible(String dir) throws SftpException {
        if (!isCardPath(dir)) throw new IllegalArgumentException("not on a card");
        List<Entry> out = children(dir);
        out.removeIf(e -> e.name.startsWith(".") || e.name.equals("System Volume Information") || e.name.equalsIgnoreCase("$RECYCLE.BIN"));
        out.sort((a, b) -> a.dir != b.dir ? (a.dir ? -1 : 1) : a.name.compareToIgnoreCase(b.name));
        return out;
    }

    /** Only paths on a card that aren't hidden, so nothing else on the MPC can be opened for other apps. */
    static boolean isCardPath(String path) {
        if (!path.startsWith("/media/")) return false;
        for (String part : path.substring(1).split("/", -1)) if (part.isEmpty() || part.startsWith(".")) return false;
        return true;
    }

    InputStream read(String path) throws SftpException { return sftp.get(quote(path)); }

    /** Reads one file at any position; reading on from the previous position is fast. Use one Reader per client. */
    final class Reader {
        private static final int SKIP_MAX = 512 * 1024;
        private final String path;
        final long size;
        private InputStream in;
        private long pos;

        Reader(String path) throws IOException, SftpException {
            Entry e = isCardPath(path) ? stat(path) : null;
            if (e == null || e.dir) throw new IOException("no such file");
            this.path = path;
            size = e.size;
        }

        /** Fills buf from at with up to len bytes; returns fewer only at the end of the file. */
        int read(long offset, byte[] buf, int at, int len) throws IOException {
            len = (int) Math.max(0, Math.min(len, size - offset));
            if (len == 0) return 0;
            try {
                if (in == null || offset < pos || offset - pos > SKIP_MAX) {
                    if (in != null) in.close();
                    in = null;
                    in = sftp.get(quote(path), null, offset);
                    pos = offset;
                }
                byte[] skip = new byte[(int) Math.min(8192, offset - pos)];
                while (pos < offset) fill(skip, 0, (int) Math.min(skip.length, offset - pos));
                fill(buf, at, len);
                return len;
            } catch (SftpException e) {
                throw new IOException(e);
            }
        }

        private void fill(byte[] buf, int at, int len) throws IOException {
            for (int done = 0; done < len; ) {
                int n = in.read(buf, at + done, len - done);
                if (n <= 0) throw new IOException("file ended early");
                done += n;
                pos += n;
            }
        }
    }

    /** Everything in a folder, hidden files too; empty when the folder isn't there. */
    List<Entry> children(String dir) throws SftpException {
        List<Entry> out = new ArrayList<>();
        try {
            sftp.ls(quote(dir), e -> {
                String n = e.getFilename();
                if (!n.equals(".") && !n.equals("..")) out.add(new Entry(dir + "/" + n, n, e.getAttrs()));
                return ChannelSftp.LsEntrySelector.CONTINUE;
            });
        } catch (SftpException e) {
            if (e.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw e;
        }
        return out;
    }

    /** Null when it doesn't exist. */
    Entry stat(String path) throws SftpException {
        try {
            return new Entry(path, path.substring(path.lastIndexOf('/') + 1), sftp.stat(quote(path)));
        } catch (SftpException e) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) return null;
            throw e;
        }
    }

    /** A whole file on a card of at most max bytes. */
    byte[] read(String path, int max) throws IOException, SftpException {
        Entry e = isCardPath(path) ? stat(path) : null;
        if (e == null || e.dir || e.size > max) throw new IOException("no such file");
        try (InputStream in = sftp.get(quote(path))) {
            byte[] all = in.readAllBytes();
            if (all.length != e.size) throw new IOException("file ended early");
            return all;
        }
    }

    String sha256(String path) throws Exception {
        try (InputStream in = sftp.get(quote(path))) { return Hash.sha256(in); }
    }

    /** JSch treats * ? and \ in paths as patterns, so they are escaped. */
    static String quote(String path) { return path.replaceAll("([\\\\*?])", "\\\\$1"); }

    @Override public void close() { session.disconnect(); }
}
