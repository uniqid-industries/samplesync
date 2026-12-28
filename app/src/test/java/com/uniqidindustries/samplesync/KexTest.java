package com.uniqidindustries.samplesync;

import java.nio.ByteBuffer;
import java.security.*;
import java.util.Arrays;

/** Checks the ssh-ed25519 verification against signatures made by the JDK, a separate implementation. */
public class KexTest {
    static byte[] blob(String type, byte[] body) {
        return ByteBuffer.allocate(8 + type.length() + body.length).putInt(type.length()).put(type.getBytes()).putInt(body.length).put(body).array();
    }
    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) System.exit(1);
    }
    public static void main(String[] a) throws Exception {
        KeyPair p = KeyPairGenerator.getInstance("Ed25519").generateKeyPair(), q = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] msg = new byte[32]; new SecureRandom().nextBytes(msg);
        Signature s = Signature.getInstance("Ed25519"); s.initSign(p.getPrivate()); s.update(msg);
        byte[] raw = s.sign(), key = blob("ssh-ed25519", tail(p)), sig = blob("ssh-ed25519", raw);
        check("valid signature accepted", MpcKex.verifyEd25519(key, msg, sig));
        boolean bad = false;
        for (int i = 0; i < 64; i++) { byte[] t = raw.clone(); t[i] ^= 1; bad |= MpcKex.verifyEd25519(key, msg, blob("ssh-ed25519", t)); }
        check("altered signature refused", !bad);
        byte[] m2 = msg.clone(); m2[0] ^= 1;
        check("other message refused", !MpcKex.verifyEd25519(key, m2, sig));
        check("other key refused", !MpcKex.verifyEd25519(blob("ssh-ed25519", tail(q)), msg, sig));
        check("wrong type or length refused", !MpcKex.verifyEd25519(blob("ssh-ed25518", tail(p)), msg, sig)
                && !MpcKex.verifyEd25519(key, msg, Arrays.copyOf(sig, sig.length - 1)) && !MpcKex.verifyEd25519(key, msg, new byte[0])
                && !new MpcKex().verify("ssh-rsa", key, 0, sig));
    }
    static byte[] tail(KeyPair p) { byte[] e = p.getPublic().getEncoded(); return Arrays.copyOfRange(e, e.length - 32, e.length); }
}
