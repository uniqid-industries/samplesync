package com.uniqidindustries.samplesync

import android.net.Network
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructTimeval
import java.io.FileDescriptor
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * Second way to reach the MPC, for when it started without an IPv4 address: its automatic IPv6 address.
 * Only on a direct cable, so it never knocks on the door of other computers in a network.
 */
object LinkLocal {
    private val CABLE = Regex("(eth|usb|ncm)\\d+")

    /** A connected socket, or null if there is no direct cable with exactly one device on it. */
    fun connect(network: Network?): Socket? {
        for (nif in NetworkInterface.getNetworkInterfaces()) {
            if (!isCable(nif)) continue
            val own = nif.inetAddresses.toList().toSet()
            if (own.isEmpty() || !own.all { it.isLinkLocalAddress }) continue // not direct
            val peer = onlyNeighbour(network, nif, own) ?: continue
            val s = network?.socketFactory?.createSocket() ?: Socket()
            try {
                s.connect(InetSocketAddress(Inet6Address.getByAddress(null, peer, nif), 22), MpcClient.TIMEOUT_MS)
                return s
            } catch (e: IOException) {
                s.close()
                throw e
            }
        }
        return null
    }

    private fun isCable(nif: NetworkInterface) = nif.isUp && CABLE.matches(nif.name)

    /** Is something plugged in that has no real network address, like an MPC that started without one? */
    fun cable(): Boolean = NetworkInterface.getNetworkInterfaces().toList().any { nif -> isCable(nif) && nif.inetAddresses.toList().all { it.isLinkLocalAddress } }

    /** Pings "everyone on this cable" and returns who answers, if that is one device. */
    private fun onlyNeighbour(network: Network?, nif: NetworkInterface, own: Set<InetAddress>): ByteArray? {
        val mine = own.map { it.address.toList() }.toSet()
        val seen = HashSet<List<Byte>>()
        val all = ByteArray(16).also { it[0] = 0xff.toByte(); it[1] = 2; it[15] = 1 } // ff02::1
        var fd: FileDescriptor? = null
        try {
            fd = Os.socket(OsConstants.AF_INET6, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMPV6)
            network?.bindSocket(fd)
            Os.setsockoptTimeval(fd, OsConstants.SOL_SOCKET, OsConstants.SO_RCVTIMEO, StructTimeval.fromMillis(500))
            val ping = byteArrayOf(128.toByte(), 0, 0, 0, 0, 0, 0, 1) // echo request; the kernel fills in the checksum
            Os.sendto(fd, ping, 0, ping.size, 0, Inet6Address.getByAddress(null, all, nif), 0)
            val buf = ByteArray(64)
            val end = System.nanoTime() + 1_500_000_000L
            while (System.nanoTime() < end) {
                val from = InetSocketAddress(0)
                Os.recvfrom(fd, buf, 0, buf.size, 0, from)
                val a = from.address.address.toList()
                if (from.address.isLinkLocalAddress && a !in mine) seen.add(a)
            }
        } catch (e: ErrnoException) {
            if (e.errno != OsConstants.EAGAIN) throw IOException(e) // EAGAIN: no more answers
        } finally {
            if (fd != null) try { Os.close(fd) } catch (_: ErrnoException) { }
        }
        return seen.singleOrNull()?.toByteArray()
    }
}
