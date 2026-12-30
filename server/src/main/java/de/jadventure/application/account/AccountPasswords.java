package de.jadventure.application.account;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * Create and verify the account register's stored password proofs and issue opaque random tokens.
 *
 * <p>A proof encodes its salt and derived bytes. {@link #matches(String, String)} is the comparison entry point for
 * sign-in and {@link #valid(String)} checks whether a previously stored proof has the expected representation. {@link
 * LocalAccounts} owns authentication decisions and authorization generations.</p>
 */
final class AccountPasswords {
    /** Random generator shared by credential and session creation. */
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Cost used by the existing JAdventure password proof. */
    private static final int ITERATIONS = 600_000;
    /** Length of salts, tokens and derived proofs in bytes. */
    private static final int BYTES = 32;

    /** This adapter has no instance state. */
    private AccountPasswords() { }

    /** @return an opaque random token for a local session */
    static String token() {
        return encode(randomBytes());
    }

    /**
     * Create a freshly salted password proof using the JDK provider.
     * @param password bounded password supplied by the caller
     * @return encoded salt and proof using this adapter's fixed parameters
     */
    static String hash(String password) {
        byte[] salt = randomBytes();
        return encode(salt) + "." + encode(derive(password, salt));
    }

    /**
     * Verify the supplied password against the stored proof.
     * @param password supplied password
     * @param proof encoded salt and proof from the account store
     * @return whether the proof matches
     */
    static boolean matches(String password, String proof) {
        String[] parts = proof.split("\\.", -1);
        byte[] salt = Base64.getUrlDecoder().decode(parts[0]);
        return MessageDigest.isEqual(Base64.getUrlDecoder().decode(parts[1]), derive(password, salt));
    }

    /**
     * Check stored format before the account registry is made available.
     * @param proof stored password proof
     * @return whether it contains a bounded salt and proof
     */
    static boolean valid(String proof) {
        return proof.matches("[A-Za-z0-9_-]{43}\\.[A-Za-z0-9_-]{43}");
    }

    /** @return securely generated salt or token bytes */
    private static byte[] randomBytes() {
        byte[] bytes = new byte[BYTES];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    /**
     * Derive a password proof using a standard JCA implementation.
     * @param password supplied password
     * @param salt stored or freshly generated salt
     * @return JDK-derived bytes
     * @throws IllegalStateException if the JDK lacks the required provider
     */
    private static byte[] derive(String password, byte[] salt) {
        char[] chars = password.toCharArray();
        var key = new PBEKeySpec(chars, salt, ITERATIONS, BYTES * Byte.SIZE);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded();
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("JDK password provider unavailable", unavailable);
        } finally {
            key.clearPassword();
            Arrays.fill(chars, '\0');
        }
    }

    /**
     * Format opaque bytes for use in a store field or cookie.
     * @param bytes random or derived bytes
     * @return URL-safe unpadded encoding
     */
    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
