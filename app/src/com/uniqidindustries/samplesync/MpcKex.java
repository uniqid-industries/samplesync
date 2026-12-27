package com.uniqidindustries.samplesync;

import com.jcraft.jsch.DHEC256;

import org.bouncycastle.math.ec.rfc8032.Ed25519;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * JSch 0.1.55 doesn't know ssh-ed25519, the only host key type the MPC has.
 * This adds just that signature check (RFC 8709) to JSch's own ecdh-sha2-nistp256 exchange.
 */
public class MpcKex extends DHEC256 {
    static final String TYPE = "ssh-ed25519";

    @Override protected boolean verify(String alg, byte[] hostKey, int index, byte[] signature) {
        if (!TYPE.equals(alg) || !verifyEd25519(hostKey, H, signature)) return false;
        // JSch's HostKey class throws on types it can't name, and it looks only at this one letter.
        // Relabel the copy it stores, after the check has passed; hostKey() below undoes it.
        K_S = hostKey.clone();
        K_S[LABEL] = 'r';
        return true;
    }

    private static final int LABEL = 8; // the "e" in "ssh-ed25519", after the 4-byte length

    /** The real host key, in the same base64 form as in known_hosts. */
    static String hostKey(String stored) {
        byte[] k = Base64.getDecoder().decode(stored);
        k[LABEL] = 'e';
        return Base64.getEncoder().encodeToString(k);
    }

    /** hostKey and signature are SSH blobs: string "ssh-ed25519", then string key or signature. */
    static boolean verifyEd25519(byte[] hostKey, byte[] message, byte[] signature) {
        byte[] key = body(hostKey, Ed25519.PUBLIC_KEY_SIZE), sig = body(signature, Ed25519.SIGNATURE_SIZE);
        return key != null && sig != null && Ed25519.verify(sig, 0, key, 0, message, 0, message.length);
    }

    private static byte[] body(byte[] blob, int size) {
        byte[] type = TYPE.getBytes(StandardCharsets.US_ASCII);
        if (blob == null || blob.length != 4 + type.length + 4 + size) return null;
        ByteBuffer b = ByteBuffer.wrap(blob);
        byte[] t = new byte[type.length], out = new byte[size];
        if (b.getInt() != type.length) return null;
        b.get(t);
        if (!java.util.Arrays.equals(t, type) || b.getInt() != size) return null;
        b.get(out);
        return out;
    }
}
