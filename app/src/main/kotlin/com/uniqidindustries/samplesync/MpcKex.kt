package com.uniqidindustries.samplesync

import com.jcraft.jsch.DHEC256
import java.nio.ByteBuffer
import java.util.Base64
import org.bouncycastle.math.ec.rfc8032.Ed25519

/**
 * JSch 0.1.55 doesn't know ssh-ed25519, the only host key type the MPC has.
 * This adds just that signature check (RFC 8709) to JSch's own ecdh-sha2-nistp256 exchange. JSch makes it, by its name.
 */
class MpcKex : DHEC256() {
    public override fun verify(alg: String?, hostKey: ByteArray, index: Int, signature: ByteArray): Boolean {
        if (alg != TYPE || !verifyEd25519(hostKey, H, signature)) return false
        // JSch's HostKey class throws on types it can't name, and it looks only at this one letter.
        // Relabel the copy it stores, after the check has passed; hostKey() below undoes it.
        K_S = hostKey.clone().also { it[LABEL] = 'r'.code.toByte() }
        return true
    }

    companion object {
        const val TYPE = "ssh-ed25519"
        private const val LABEL = 8 // the "e" in "ssh-ed25519", after the 4-byte length

        /** The real host key, in the same base64 form as in known_hosts. */
        fun hostKey(stored: String): String {
            val k = Base64.getDecoder().decode(stored)
            k[LABEL] = 'e'.code.toByte()
            return Base64.getEncoder().encodeToString(k)
        }

        /** hostKey and signature are SSH blobs: string "ssh-ed25519", then string key or signature. */
        fun verifyEd25519(hostKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
            val key = body(hostKey, Ed25519.PUBLIC_KEY_SIZE) ?: return false
            val sig = body(signature, Ed25519.SIGNATURE_SIZE) ?: return false
            return Ed25519.verify(sig, 0, key, 0, message, 0, message.size)
        }

        private fun body(blob: ByteArray, size: Int): ByteArray? {
            val type = TYPE.toByteArray(Charsets.US_ASCII)
            if (blob.size != 4 + type.size + 4 + size) return null
            val b = ByteBuffer.wrap(blob)
            if (b.getInt() != type.size) return null
            if (!ByteArray(type.size).also { b.get(it) }.contentEquals(type) || b.getInt() != size) return null
            return ByteArray(size).also { b.get(it) }
        }
    }
}
