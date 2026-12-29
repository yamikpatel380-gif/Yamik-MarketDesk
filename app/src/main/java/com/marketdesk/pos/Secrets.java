package com.marketdesk.pos;

import android.util.Base64;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class Secrets {
    static final SecureRandom RANDOM = new SecureRandom();
    static final int ROUNDS = 180_000;

    static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    static byte[] derive(String secret, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(secret.toCharArray(), salt, ROUNDS, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }

    static String hash(String secret) {
        try {
            byte[] salt = random(16);
            return encode(salt) + "." + encode(derive(secret, salt));
        } catch (Exception e) { throw new IllegalStateException("Could not secure the credential.", e); }
    }

    static boolean matches(String secret, String stored) {
        try {
            String[] parts = stored.split("\\.", -1);
            return parts.length == 2 && MessageDigest.isEqual(decode(parts[1]), derive(secret, decode(parts[0])));
        } catch (Exception e) { return false; }
    }

    static String encode(byte[] data) { return Base64.encodeToString(data, Base64.NO_WRAP); }
    static byte[] decode(String data) { return Base64.decode(data, Base64.DEFAULT); }
    static String code() { return String.format(java.util.Locale.US, "%06d", RANDOM.nextInt(1_000_000)); }
}
