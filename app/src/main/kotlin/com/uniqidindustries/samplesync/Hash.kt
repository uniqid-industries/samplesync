package com.uniqidindustries.samplesync

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

object Hash {
    @JvmStatic
    @Throws(IOException::class)
    fun sha256(from: InputStream): String {
        val d = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        while (true) {
            val n = from.read(buf)
            if (n < 0) return d.digest().toHexString()
            d.update(buf, 0, n)
        }
    }
}
