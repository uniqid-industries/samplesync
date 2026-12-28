package com.uniqidindustries.samplesync

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.core.content.edit
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Finds the MPC on the USB network. */
class Mpc private constructor(c: Context) {
    private val prefs = c.getSharedPreferences("mpc", Context.MODE_PRIVATE)
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var usb: Network? = null // has an address in the MPC's own range
    private var ethernet: Network? = null // any cable network
    private var listener: (() -> Unit)? = null

    init {
        // Asking for Ethernet, without requiring internet, keeps Wi-Fi and mobile data as the phone's default.
        c.getSystemService(ConnectivityManager::class.java).requestNetwork(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(),
            object : ConnectivityManager.NetworkCallback() {
                override fun onLinkPropertiesChanged(n: Network, lp: LinkProperties) {
                    val mpc = lp.linkAddresses.any { it.address.hostAddress.orEmpty().startsWith("192.168.155.") }
                    set(if (mpc) n else null, n)
                }
                override fun onLost(n: Network) = set(null, null)
            })
    }

    private fun set(mpc: Network?, any: Network?) {
        val l = lock.withLock {
            if (usb == mpc && ethernet == any) return
            usb = mpc
            ethernet = any
            changed.signalAll()
            listener
        }
        l?.invoke()
    }

    /** Called on a background thread whenever the MPC appears or disappears. */
    fun setListener(r: (() -> Unit)?) = lock.withLock { listener = r }

    /** Connects, waiting a moment for the USB network. Not for the UI thread. */
    fun connect(): MpcClient {
        val (n, any) = lock.withLock {
            var left = TimeUnit.SECONDS.toNanos(4)
            while (usb == null && left > 0) left = changed.awaitNanos(left)
            usb to ethernet
        }
        val c = MpcClient({ if (n != null) ipv4(n) else ipv6(any) }, prefs.getString("hostkey", null))
        prefs.edit { putString("hostkey", c.hostKey()) }
        return c
    }

    /** The next MPC that answers is the one to remember. */
    fun forgetKey() = prefs.edit { remove("hostkey") }

    companion object {
        private const val HOST = "192.168.155.1"
        private var instance: Mpc? = null

        @Synchronized
        fun get(c: Context): Mpc = instance ?: Mpc(c.applicationContext).also { instance = it }

        private fun ipv4(n: Network): Socket {
            val s = n.socketFactory.createSocket()
            try {
                s.connect(InetSocketAddress(HOST, 22), MpcClient.TIMEOUT_MS)
                return s
            } catch (e: IOException) {
                s.close()
                throw e
            }
        }

        private fun ipv6(any: Network?): Socket {
            try {
                LinkLocal.connect(any)?.let { return it }
            } catch (e: IOException) {
                Log.w("Mpc", "IPv6", e)
            }
            throw if (LinkLocal.cable()) Problem.NoAddress() else Problem.NotFound()
        }
    }
}
