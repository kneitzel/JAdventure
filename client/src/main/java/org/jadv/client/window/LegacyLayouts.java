package org.jadv.client.window;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;

/** A single proposed removal. No old layout is interpreted or used as a setting. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PRIVATE)
final class LegacyLayouts {
    /** Reject shortened UUIDs, alternate extensions and suffixes. */
    private static final Pattern NAME = Pattern.compile(
            "layout-(?:wizard|game(?:-[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12})?)\\.json");
    /** Refuse unusually large inputs instead of reading an unbounded file. */
    private static final int LIMIT = 4 * 1024 * 1024;

    /** Identity plus content evidence kept in memory only for the current decision.
     * @param key file-system identity
     * @param created creation time to distinguish reused identities
     * @param changed last modification time
     * @param size exact length in bytes
     * @param digest SHA-256 of raw bytes
     */
    private record Stamp(Object key, FileTime created, FileTime changed, long size, String digest) {}

    /** One candidate included in the displayed count.
     * @param file original path
     * @param stamp identity and content at scan time
     */
    private record Candidate(Path file, Stamp stamp) {}

    /** Directory identity at the start of the scan. */
    private final Object folderKey;
    /** Selected names. The decision never expands to newly encountered files. */
    private final List<Candidate> selection;
    /** Inaccessible paths, separate from the count. */
    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    private final List<Path> failures;

    /** Inspect direct children without following profile or file links.
     * @param folder local .jadventure directory
     * @return a proposal and the paths that could not be inspected
     */
    static LegacyLayouts scan(Path folder) {
        var selection = new ArrayList<Candidate>();
        var failures = new ArrayList<Path>();
        try {
            var profile = attributes(folder);
            if (!profile.isDirectory()) return new LegacyLayouts(null, List.of(), List.of());
            if (profile.fileKey() == null) throw new IOException("Keine Profilkennung");
            try (var entries = Files.newDirectoryStream(folder)) {
                for (Path file : entries) {
                    if (!NAME.matcher(file.getFileName().toString()).matches()) continue;
                    try {
                        var entry = attributes(file);
                        if (!entry.isRegularFile() || linked(file)) continue;
                        selection.add(new Candidate(file, stamp(file, entry)));
                    } catch (IOException | UnsupportedOperationException unsafe) {
                        failures.add(file);
                    }
                }
            }
            checkFolder(folder, profile.fileKey());
            return new LegacyLayouts(profile.fileKey(), List.copyOf(selection), List.copyOf(failures));
        } catch (NoSuchFileException absent) {
            return new LegacyLayouts(null, List.of(), List.of());
        } catch (IOException | DirectoryIteratorException | UnsupportedOperationException unsafe) {
            return new LegacyLayouts(null, List.of(), List.of(folder));
        }
    }

    /** Count the candidates to show before requesting confirmation.
     * @return number of proposed entries, excluding uncertain files
     */
    int count() {
        return selection.size();
    }

    /** Remove only unchanged entries from this proposal after an explicit user decision.
     * @return paths that could not be inspected, changed or could not be removed
     */
    List<Path> removeConfirmed() {
        var retained = new ArrayList<>(failures);
        for (Candidate candidate : selection) {
            Path file = candidate.file();
            Path folder = file.getParent();
            try {
                checkFolder(folder, folderKey);
                verify(file, candidate.stamp());
                removeVerified(candidate, retained);
            } catch (IOException | UnsupportedOperationException unsafe) {
                retained.add(file);
            }
        }
        return List.copyOf(retained);
    }

    /** Isolate the directory entry before unlinking. A later replacement at the original name is safe.
     * @param candidate entry the user agreed to remove
     * @param retained paths requiring manual attention
     * @throws IOException if a private directory cannot be created or the object cannot be isolated
     */
    private void removeVerified(Candidate candidate, List<Path> retained) throws IOException {
        Path file = candidate.file();
        Path folder = file.getParent();
        Path staging = Files.createTempDirectory(folder, ".layout-check-");
        Path isolated = staging.resolve(file.getFileName());
        Object stagingKey = attributes(staging).fileKey();
        try {
            checkStaging(staging, stagingKey);
            Files.move(file, isolated, ATOMIC_MOVE);
            try {
                checkStaging(staging, stagingKey);
                unlink(isolated, stagingKey, candidate.stamp());
            } catch (IOException | UnsupportedOperationException unsafe) {
                try {
                    checkStaging(staging, stagingKey);
                    Files.move(isolated, file);
                    retained.add(file);
                } catch (IOException | UnsupportedOperationException conflict) {
                    retained.add(isolated);
                }
            }
        } finally {
            try {
                checkStaging(staging, stagingKey);
                Files.delete(staging);
            } catch (IOException failure) {
                if (!retained.contains(isolated)) retained.add(staging);
            }
        }
    }

    /** Check both directories at every transition around the staged entry.
     * @param staging temporary directory
     * @param key initial directory identity
     * @throws IOException if either directory changed
     */
    private void checkStaging(Path staging, Object key) throws IOException {
        checkFolder(staging.getParent(), folderKey);
        checkFolder(staging, key);
    }

    /** Pin the private staging directory through removal on providers supporting relative operations.
     * @param isolated file protected from new entries at the original name
     * @param stagingKey expected staging directory
     * @param expected original instance and contents
     * @throws IOException if the file or directory cannot be verified or deletion fails
     */
    private static void unlink(Path isolated, Object stagingKey, Stamp expected) throws IOException {
        try (var directory = Files.newDirectoryStream(isolated.getParent())) {
            verify(isolated, expected);
            if (directory instanceof SecureDirectoryStream<Path> secure) {
                var parent = secure.getFileAttributeView(BasicFileAttributeView.class);
                var entry = secure.getFileAttributeView(isolated.getFileName(), BasicFileAttributeView.class, NOFOLLOW_LINKS);
                if (!stagingKey.equals(parent.readAttributes().fileKey())
                        || !expected.key().equals(entry.readAttributes().fileKey())) {
                    throw new IOException("Anordnung ausgetauscht");
                }
                secure.deleteFile(isolated.getFileName());
            } else {
                checkFolder(isolated.getParent(), stagingKey);
                Files.delete(isolated);
            }
        }
    }

    /** Check that the containing directory is still the scanned profile.
     * @param folder proposed parent
     * @param expected original file-system identity
     * @throws IOException if unavailable, redirected or exchanged
     */
    private static void checkFolder(Path folder, Object expected) throws IOException {
        var now = attributes(folder);
        if (!now.isDirectory() || expected == null || !expected.equals(now.fileKey())) throw new IOException("Profil geändert");
    }

    /** Query only the named entry.
     * @param path candidate or profile
     * @return metadata for the entry itself
     * @throws IOException if the entry cannot be inspected
     */
    private static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
    }

    /** Exclude entries unless their single-link status can be verified.
     * @param file candidate path
     * @return whether the entry has multiple names
     * @throws IOException on an inaccessible or unsupported link count
     */
    private static boolean linked(Path file) throws IOException {
        if (!file.getFileSystem().supportedFileAttributeViews().contains("unix")) {
            throw new IOException("Keine verlässliche Linkzahl");
        }
        return !Integer.valueOf(1).equals(Files.getAttribute(file, "unix:nlink", NOFOLLOW_LINKS));
    }

    /** Recheck a candidate against the exact selection.
     * @param file current location
     * @param expected original metadata and digest
     * @throws IOException if the candidate is unsafe or changed
     */
    private static void verify(Path file, Stamp expected) throws IOException {
        if (!expected.equals(stamp(file, attributes(file)))) throw new IOException("Anordnung geändert");
    }

    /** Fingerprint raw bytes only, guarding against changes during the read.
     * @param file current location
     * @param before observed metadata
     * @return an in-memory stamp
     * @throws IOException if the metadata or contents cannot be safely checked
     */
    private static Stamp stamp(Path file, BasicFileAttributes before) throws IOException {
        if (!before.isRegularFile() || before.fileKey() == null || before.size() > LIMIT || linked(file)) {
            throw new IOException("Unklare Datei");
        }
        byte[] bytes;
        try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            bytes = input.readNBytes((int) before.size() + 1);
        }
        var after = attributes(file);
        if (bytes.length != before.size() || after.size() != before.size() || !after.isRegularFile()
                || !before.fileKey().equals(after.fileKey()) || !before.creationTime().equals(after.creationTime())
                || !before.lastModifiedTime().equals(after.lastModifiedTime())) throw new IOException("Datei geändert");
        try {
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            return new Stamp(before.fileKey(), before.creationTime(), before.lastModifiedTime(), before.size(), digest);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IOException(unavailable);
        }
    }
}
