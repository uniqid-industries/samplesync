package com.uniqidindustries.samplesync;

import android.net.Network;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructTimeval;

import java.io.FileDescriptor;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Second way to reach the MPC, for when it started without an IPv4 address: its automatic IPv6 address.
 * Only on a direct cable, so it never knocks on the door of other computers in a network.
 */
final class LinkLocal {
    /** A connected socket, or null if there is no direct cable with exactly one device on it. */
    static Socket connect(Network network) throws IOException {
        for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!isCable(nif)) continue;
            Set<InetAddress> own = new HashSet<>(Collections.list(nif.getInetAddresses()));
            boolean direct = !own.isEmpty();
            for (InetAddress a : own) direct &= a.isLinkLocalAddress();
            if (!direct) continue;
            byte[] peer = onlyNeighbour(network, nif, own);
            if (peer == null) continue;
            Socket s = network == null ? new Socket() : network.getSocketFactory().createSocket();
            try {
                s.connect(new InetSocketAddress(Inet6Address.getByAddress(null, peer, nif), 22), MpcClient.TIMEOUT_MS);
                return s;
            } catch (IOException e) {
                s.close();
                throw e;
            }
        }
        return null;
    }

    private static boolean isCable(NetworkInterface nif) throws IOException {
        return nif.isUp() && nif.getName().matches("(eth|usb|ncm)\\d+");
    }

    /** Is something plugged in that has no real network address, like an MPC that started without one? */
    static boolean cable() throws IOException {
        for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            boolean bare = isCable(nif);
            for (InetAddress a : Collections.list(nif.getInetAddresses())) bare &= a.isLinkLocalAddress();
            if (bare) return true;
        }
        return false;
    }

    /** Pings "everyone on this cable" and returns who answers, if that is one device. */
    private static byte[] onlyNeighbour(Network network, NetworkInterface nif, Set<InetAddress> own) throws IOException {
        Set<String> mine = new HashSet<>(), seen = new HashSet<>();
        for (InetAddress a : own) mine.add(java.util.Arrays.toString(a.getAddress()));
        byte[] all = new byte[16], found = null;
        all[0] = (byte) 0xff; all[1] = 2; all[15] = 1; // ff02::1
        FileDescriptor fd = null;
        try {
            fd = Os.socket(OsConstants.AF_INET6, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMPV6);
            if (network != null) network.bindSocket(fd);
            Os.setsockoptTimeval(fd, OsConstants.SOL_SOCKET, OsConstants.SO_RCVTIMEO, StructTimeval.fromMillis(500));
            byte[] ping = {(byte) 128, 0, 0, 0, 0, 0, 0, 1}, buf = new byte[64]; // echo request; the kernel fills in the checksum
            Os.sendto(fd, ping, 0, ping.length, 0, Inet6Address.getByAddress(null, all, nif), 0);
            long end = System.nanoTime() + 1_500_000_000L;
            while (System.nanoTime() < end) {
                InetSocketAddress from = new InetSocketAddress(0);
                Os.recvfrom(fd, buf, 0, buf.length, 0, from);
                byte[] a = from.getAddress().getAddress();
                String text = java.util.Arrays.toString(a);
                if (!from.getAddress().isLinkLocalAddress() || mine.contains(text)) continue;
                if (seen.add(text)) found = a;
            }
        } catch (ErrnoException e) {
            if (e.errno != OsConstants.EAGAIN) throw new IOException(e); // EAGAIN: no more answers
        } finally {
            if (fd != null) try { Os.close(fd); } catch (ErrnoException ignored) { }
        }
        return seen.size() == 1 ? found : null;
    }
}
