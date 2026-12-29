package org.jadv.server.account;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Password records and opaque credentials. No plaintext enters a domain object. */
public final class Passwords {
    /** Entropy for salts, bootstrap passwords and session identifiers. */
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Iterations for new PBKDF2-HMAC-SHA256 records. */
    private static final int ROUNDS = 600_000;

    /** Static operations only. */
    private Passwords() {}

    /** @return an unguessable URL-safe token */
    public static String token() {
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * @param secret new password
     * @return versioned record with independent salt
     */
    public static String hash(String secret) {
        if (secret == null || secret.isBlank() || secret.length() < 12 || secret.length() > 256) {
            throw new IllegalArgumentException("Passwort mit 12 bis 256 Zeichen eingeben.");
        }
        String salt = token();
        return "pbkdf2-sha256:" + ROUNDS + ":" + salt + ":"
                + Base64.getEncoder().encodeToString(derive(secret, salt, ROUNDS));
    }

    /**
     * @param supplied candidate password
     * @param stored database verifier
     * @return true only for the matching credential
     */
    public static boolean matches(String supplied, String stored) {
        if (stored==null || stored.length()>128 || supplied == null || supplied.length() > 256) return false;
        String[] parts = stored.split(":", -1);
        if (parts.length != 4 || !"pbkdf2-sha256".equals(parts[0])) return false;
        if (!Integer.toString(ROUNDS).equals(parts[1]) || !parts[2].matches("[A-Za-z0-9_-]{43}")
                || !parts[3].matches("[A-Za-z0-9+/]{43}=")) return false;
        try {
            var bytes=Base64.getDecoder().decode(parts[3]);
            return Base64.getEncoder().encodeToString(bytes).equals(parts[3])
                    && Base64.getUrlEncoder().withoutPadding().encodeToString(Base64.getUrlDecoder().decode(parts[2])).equals(parts[2])
                    && MessageDigest.isEqual(bytes,derive(supplied,parts[2],ROUNDS));
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    /**
     * @param password input password
     * @param salt encoded random salt
     * @param iterations work factor
     * @return derived verifier bytes
     */
    private static byte[] derive(String password, String salt, int iterations) {
        var key = new PBEKeySpec(password.toCharArray(), Base64.getUrlDecoder().decode(salt), iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded();
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Passwortprüfung nicht verfügbar", failure);
        } finally {
            key.clearPassword();
        }
    }
}
