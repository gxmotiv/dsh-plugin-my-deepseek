package com.wskbuild.mydeepseek.gateway;

import android.util.Base64;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** DeepSeekHashV1: SHA3 sponge with Keccak-f rounds 1..23 (round zero omitted). */
public final class DeepSeekHashV1 {
    private static final int RATE = 136;
    private static final long[] RC = {
        0x0000000000000001L,0x0000000000008082L,0x800000000000808aL,0x8000000080008000L,
        0x000000000000808bL,0x0000000080000001L,0x8000000080008081L,0x8000000000008009L,
        0x000000000000008aL,0x0000000000000088L,0x0000000080008009L,0x000000008000000aL,
        0x000000008000808bL,0x800000000000008bL,0x8000000000008089L,0x8000000000008003L,
        0x8000000000008002L,0x8000000000000080L,0x000000000000800aL,0x800000008000000aL,
        0x8000000080008081L,0x8000000000008080L,0x0000000080000001L,0x8000000080008008L
    };
    private static final int[] ROT = {
        0,1,62,28,27,36,44,6,55,20,3,10,43,25,39,41,45,15,21,8,18,2,61,56,14
    };
    private DeepSeekHashV1() {}

    public static byte[] hash(byte[] input) {
        long[] state = new long[25];
        int blocks = input.length / RATE;
        int rem = input.length % RATE;
        for (int block = 0; block <= blocks; block++) {
            byte[] chunk = new byte[RATE];
            int offset = block * RATE;
            int count = block == blocks ? rem : RATE;
            if (count > 0) System.arraycopy(input, offset, chunk, 0, count);
            if (block == blocks) {
                chunk[count] ^= 0x06;
                chunk[RATE - 1] ^= (byte) 0x80;
            }
            for (int i = 0; i < RATE; i++) state[i >>> 3] ^= ((long) chunk[i] & 255L) << ((i & 7) * 8);
            permute(state);
        }
        byte[] out = new byte[32];
        for (int i = 0; i < out.length; i++) out[i] = (byte) (state[i >>> 3] >>> ((i & 7) * 8));
        return out;
    }

    public static String hex(String input) {
        byte[] bytes = hash(input.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder(64);
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }

    private static void permute(long[] a) {
        long[] c = new long[5], d = new long[5], b = new long[25];
        for (int round = 1; round < 24; round++) {
            for (int x = 0; x < 5; x++) c[x] = a[x] ^ a[x+5] ^ a[x+10] ^ a[x+15] ^ a[x+20];
            for (int x = 0; x < 5; x++) d[x] = c[(x+4)%5] ^ Long.rotateLeft(c[(x+1)%5], 1);
            for (int y = 0; y < 5; y++) for (int x = 0; x < 5; x++) {
                int i = x + 5*y;
                a[i] ^= d[x];
                b[y + 5*((2*x + 3*y)%5)] = Long.rotateLeft(a[i], ROT[i]);
            }
            for (int y = 0; y < 5; y++) for (int x = 0; x < 5; x++) {
                a[x+5*y] = b[x+5*y] ^ (~b[(x+1)%5+5*y] & b[(x+2)%5+5*y]);
            }
            a[0] ^= RC[round];
        }
    }

    private static boolean matchesHex(byte[] digest, String expected) {
        if (expected == null || expected.length() != digest.length * 2) return false;
        for (int i = 0; i < digest.length; i++) {
            int hi = Character.digit(expected.charAt(i * 2), 16);
            int lo = Character.digit(expected.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0 || ((hi << 4) | lo) != (digest[i] & 255)) return false;
        }
        return true;
    }

    /** Returns the single-use x-ds-pow-response header value. */
    public static String solveHeader(JSONObject challenge) throws Exception {
        String algorithm = challenge.optString("algorithm", "DeepSeekHashV1");
        if (!"DeepSeekHashV1".equals(algorithm)) throw new IllegalArgumentException("Unsupported PoW algorithm: " + algorithm);
        String salt = challenge.optString("salt", "");
        String challengeValue = challenge.optString("challenge", "");
        if (challengeValue.isEmpty()) throw new IllegalArgumentException("PoW challenge value is empty");
        long expireAt = challenge.optLong("expire_at", 0L);
        int difficulty = Math.max(1, Math.min(6, challenge.optInt("difficulty", 4)));
        String prefix = salt + "_" + expireAt + "_";
        long answer = -1L;
        final long maxAttempts = 10_000_000L;
        for (long nonce = 0; nonce < maxAttempts; nonce++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("PoW cancelled");
            byte[] digest = hash((prefix + nonce).getBytes(StandardCharsets.UTF_8));
            if (hasLeadingZeroHex(digest, difficulty)) { answer = nonce; break; }
        }
        if (answer < 0) throw new IllegalStateException("DeepSeekHashV1 did not find a " + difficulty + "-hex-zero nonce");
        String signature = hex(prefix + answer);
        JSONObject response = new JSONObject()
                .put("algorithm", algorithm)
                .put("challenge", challengeValue)
                .put("salt", salt)
                .put("answer", answer)
                .put("signature", signature)
                .put("target_path", challenge.optString("target_path", "/api/v0/chat/completion"));
        return Base64.encodeToString(response.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    private static boolean hasLeadingZeroHex(byte[] digest, int nibbles) {
        for (int i = 0; i < nibbles; i++) {
            int value = digest[i >>> 1] & 255;
            int nibble = (i & 1) == 0 ? value >>> 4 : value & 15;
            if (nibble != 0) return false;
        }
        return true;
    }
}
