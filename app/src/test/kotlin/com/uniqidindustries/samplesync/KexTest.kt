package com.uniqidindustries.samplesync

import java.nio.ByteBuffer
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import kotlin.experimental.xor
import org.junit.Test

/** Checks the ssh-ed25519 verification against signatures made by the JDK, a separate implementation. */
class KexTest {
    private fun blob(type: String, body: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + type.length + body.size).putInt(type.length).put(type.toByteArray()).putInt(body.size).put(body).array()

    private fun tail(p: KeyPair) = p.public.encoded.takeLast(32).toByteArray()

    @Test fun signatures() {
        val make = KeyPairGenerator.getInstance("Ed25519")
        val p = make.generateKeyPair()
        val q = make.generateKeyPair()
        val msg = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val raw = Signature.getInstance("Ed25519").run { initSign(p.private); update(msg); sign() }
        val key = blob("ssh-ed25519", tail(p))
        val sig = blob("ssh-ed25519", raw)
        check("valid signature accepted", MpcKex.verifyEd25519(key, msg, sig))
        check("altered signature refused", (0 until 64).none { i -> MpcKex.verifyEd25519(key, msg, blob("ssh-ed25519", raw.clone().also { it[i] = it[i] xor 1 })) })
        check("other message refused", !MpcKex.verifyEd25519(key, msg.clone().also { it[0] = it[0] xor 1 }, sig))
        check("other key refused", !MpcKex.verifyEd25519(blob("ssh-ed25519", tail(q)), msg, sig))
        check("wrong type or length refused", !MpcKex.verifyEd25519(blob("ssh-ed25518", tail(p)), msg, sig)
                && !MpcKex.verifyEd25519(key, msg, sig.copyOf(sig.size - 1)) && !MpcKex.verifyEd25519(key, msg, ByteArray(0))
                && !MpcKex().verify("ssh-rsa", key, 0, sig))
    }

    /** CVE-2024-30172: Bouncy Castle before 1.78 could go on forever for some keys and signatures. */
    @Test(timeout = 20_000) fun oddKeysAndSignatures() {
        val msg = ByteArray(32)
        val odd = listOf(ByteArray(32), ByteArray(32) { -1 }, ByteArray(32).also { it[0] = 1 }, ByteArray(32) { if (it == 31) 0x7f else -1 }, ByteArray(32).also { it[31] = -128 })
        for (k in odd) for (r in odd) for (s in odd) MpcKex.verifyEd25519(blob("ssh-ed25519", k), msg, blob("ssh-ed25519", r + s))
        check("odd keys and signatures don't make it hang", true)
    }
}
