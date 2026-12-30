package de.jadventure.application.world.authoring;

import de.jadventure.model.world.AttributeMap;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pair an opaque local media file with the evidence recorded for it.
 *
 * <p>The record validates the declared filename and checksum against the supplied bytes and keeps the bytes detached
 * from callers. The checksum confirms which bytes carry the recorded evidence. Rights review still determines their
 * permitted use.</p>
 *
 * @param evidence filename, digest, origin, licence and scope recorded in the manifest
 * @param bytes verified resource contents
 */
record WorldMedia(AttributeMap evidence, byte[] bytes) {
    /** Maximum byte count of one offline file, before parsing or copying. */
    static final int MAX_FILE_BYTES = 16 * 1024 * 1024;
    /** Maximum aggregate media byte count of one offline package. */
    static final int MAX_TOTAL_BYTES = 64 * 1024 * 1024;
    /** A media key is a single portable filename below the media directory. */
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9_-]*[.][a-z0-9]+");
    /** Supported manifest keys for a media file. */
    private static final Set<String> FIELDS = Set.of("name", "sha256", "origin", "license", "scope");

    /**
     * Require complete offline evidence and verify the actual contents.
     * @throws IllegalArgumentException if the evidence, scope or bytes are invalid
     */
    WorldMedia {
        String name = checkedName(evidence.require("name", String.class));
        if (bytes.length > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("Media file exceeds 16 MiB: " + name);
        }
        if (!evidence.values().keySet().equals(FIELDS)
                || evidence.require("origin", String.class).isBlank()
                || evidence.require("license", String.class).isBlank()
                || !"offline".equals(evidence.require("scope", String.class))) {
            throw new IllegalArgumentException("Invalid offline media evidence: " + name);
        }
        bytes = bytes.clone();
        if (!sha256(bytes).equals(evidence.require("sha256", String.class))) {
            throw new IllegalArgumentException("Media digest mismatch: " + name);
        }
    }

    /** @return filename from the verified evidence */
    String name() {
        return evidence.require("name", String.class);
    }

    /** @return a copy of the exact media contents */
    @Override
    public byte[] bytes() {
        return bytes.clone();
    }

    /** @return byte count without copying the file contents */
    int byteCount() {
        return bytes.length;
    }

    /**
     * Validate the name before resolving a local file.
     * @param name authored filename
     * @return the valid filename
     * @throws IllegalArgumentException if the name is not a portable basename
     */
    static String checkedName(String name) {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid media filename: " + name);
        }
        return name;
    }

    /**
     * Describe the exact local bytes using the manifest's checksum format.
     * @param bytes file contents
     * @return lowercase SHA-256 checksum
     */
    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required by the JDK", unavailable);
        }
    }
}
