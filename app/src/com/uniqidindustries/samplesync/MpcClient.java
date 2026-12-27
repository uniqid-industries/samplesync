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
import java.util.List;

/** The connection to the MPC, and reading from it. Everything that writes is in MpcWriter. */
public final class MpcClient implements Closeable {
    static final int TIMEOUT_MS = 8000;

    /** Makes a connected socket to the MPC's SSH port. */
    public interface Sockets { Socket connect() throws IOException; }

    public static final class Entry {
        public final String path, name;
        public final long size, time;
        public final boolean dir;
        Entry(String path, String name, SftpATTRS a) {
            this.path = path;
            this.name = name;
            size = a.getSize();
            time = a.getMTime();
            dir = a.isDir();
        }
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

    String sha256(String path) throws Exception {
        try (InputStream in = sftp.get(quote(path))) { return Hash.sha256(in); }
    }

    /** JSch treats * ? and \ in paths as patterns, so they are escaped. */
    static String quote(String path) { return path.replaceAll("([\\\\*?])", "\\\\$1"); }

    @Override public void close() { session.disconnect(); }
}
