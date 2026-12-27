package com.uniqidindustries.samplesync;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.util.Log;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/** Finds the MPC on the USB network. */
final class Mpc {
    private static final String HOST = "192.168.155.1";
    private static Mpc instance;

    static synchronized Mpc get(Context c) {
        if (instance == null) instance = new Mpc(c.getApplicationContext());
        return instance;
    }

    private final SharedPreferences prefs;
    private Network usb;      // has an address in the MPC's own range
    private Network ethernet; // any cable network
    private Runnable listener;

    private Mpc(Context c) {
        prefs = c.getSharedPreferences("mpc", Context.MODE_PRIVATE);
        // Asking for Ethernet, without requiring internet, keeps Wi-Fi and mobile data as the phone's default.
        c.getSystemService(ConnectivityManager.class).requestNetwork(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(), new ConnectivityManager.NetworkCallback() {
            @Override public void onLinkPropertiesChanged(Network n, LinkProperties lp) {
                boolean mpc = false;
                for (LinkAddress a : lp.getLinkAddresses()) mpc |= a.getAddress().getHostAddress().startsWith("192.168.155.");
                set(mpc ? n : null, n);
            }
            @Override public void onLost(Network n) { set(null, null); }
        });
    }

    private void set(Network mpc, Network any) {
        Runnable l;
        synchronized (this) {
            if (java.util.Objects.equals(usb, mpc) && java.util.Objects.equals(ethernet, any)) return;
            usb = mpc;
            ethernet = any;
            l = listener;
            notifyAll();
        }
        if (l != null) l.run();
    }

    /** Called on a background thread whenever the MPC appears or disappears. */
    synchronized void setListener(Runnable r) { listener = r; }

    /** Connects, waiting a moment for the USB network. Not for the UI thread. */
    MpcClient connect() throws Exception {
        Network n, any;
        synchronized (this) {
            long end = System.nanoTime() + 4_000_000_000L;
            for (long left; usb == null && (left = (end - System.nanoTime()) / 1_000_000) > 0; ) wait(left);
            n = usb;
            any = ethernet;
        }
        MpcClient c = new MpcClient(() -> n != null ? ipv4(n) : ipv6(any), prefs.getString("hostkey", null));
        prefs.edit().putString("hostkey", c.hostKey()).apply();
        return c;
    }

    private static Socket ipv4(Network n) throws IOException {
        Socket s = n.getSocketFactory().createSocket();
        try {
            s.connect(new InetSocketAddress(HOST, 22), MpcClient.TIMEOUT_MS);
            return s;
        } catch (IOException e) {
            s.close();
            throw e;
        }
    }

    private static Socket ipv6(Network any) throws IOException {
        try {
            Socket s = LinkLocal.connect(any);
            if (s != null) return s;
        } catch (IOException e) {
            Log.w("Mpc", "IPv6", e);
        }
        throw LinkLocal.cable() ? new Problem.NoAddress() : new Problem.NotFound();
    }
}
