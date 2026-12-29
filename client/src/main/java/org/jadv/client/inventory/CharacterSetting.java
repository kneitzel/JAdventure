package org.jadv.client.inventory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Objects;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** Bounded snapshot of a legacy character setting directly in the profile.
 * The caller validates the contents before accepting a snapshot for editing.
 * @param file character-specific name
 * @param folder directory identity when available
 * @param key file identity when available
 * @param created creation time to distinguish reused identities
 * @param modified last write time
 * @param data exact single-byte contents, null for a missing file
 */
record CharacterSetting(Path file, Object folder, Object key, FileTime created, FileTime modified, String data) {
    /** Twelve properties plus any comments retained from the original client. */
    private static final int LIMIT = 8192;

    /** Read the entry itself, excluding redirected files and multiple hard links on Unix.
     * @param path setting or containing directory
     * @return attributes of the original path
     * @throws IOException if the entry is missing or unsafe
     */
    private static BasicFileAttributes attributes(Path path) throws IOException {
        var entry = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        if (entry.isOther() || entry.isSymbolicLink() || !entry.isDirectory() && !entry.isRegularFile()) {
            throw new IOException("Unsicherer Profileintrag");
        }
        if (entry.isRegularFile() && path.getFileSystem().supportedFileAttributeViews().contains("unix")
                && !Integer.valueOf(1).equals(Files.getAttribute(path, "unix:nlink", NOFOLLOW_LINKS))) {
            throw new IOException("Mehrere Dateinamen");
        }
        return entry;
    }

    /** Refuse redirected or exchanged directories throughout an edit.
     * @param path direct profile or private staging directory
     * @return provider's directory identity, possibly null
     * @throws IOException if the entry is no longer a safe directory
     */
    private static Object directoryKey(Path path) throws IOException {
        var directory = attributes(path);
        if (!directory.isDirectory()) throw new IOException("Kein Profilordner");
        return directory.fileKey();
    }

    /** Read one legacy file without creating anything in a fresh profile.
     * @param file expected direct child of the local profile
     * @return exact snapshot including absence
     * @throws IOException on an ambiguous or changing entry
     */
    static CharacterSetting read(Path file) throws IOException {
        Path parent = file.getParent();
        if (Files.notExists(parent, NOFOLLOW_LINKS)) return new CharacterSetting(file, null, null, null, null, null);
        Object folder = directoryKey(parent);
        if (Files.notExists(file, NOFOLLOW_LINKS)) return new CharacterSetting(file, folder, null, null, null, null);
        var before = attributes(file);
        if (!before.isRegularFile() || before.size() > LIMIT) throw new IOException("Ungültige Profildatei");
        byte[] bytes;
        try (var stream = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            bytes = stream.readNBytes(LIMIT + 1);
        }
        var entry = new CharacterSetting(file, folder, before.fileKey(), before.creationTime(),
                before.lastModifiedTime(), new String(bytes, ISO_8859_1));
        if (bytes.length != before.size() || !entry.sameFile(attributes(file))
                || !Objects.equals(folder, directoryKey(parent))) throw new IOException("Profil geändert");
        return entry;
    }

    /** Check the identity and times again after reading or moving a setting.
     * @param now fresh metadata
     * @return whether the entry still describes the same regular file
     */
    private boolean sameFile(BasicFileAttributes now) {
        return now.isRegularFile() && Objects.equals(key, now.fileKey())
                && modified.equals(now.lastModifiedTime()) && created.equals(now.creationTime())
                && data.length() == now.size();
    }

    /** Check both parent entries before manipulating isolated files.
     * @param stage private directory immediately below the profile
     * @param expected original staging directory identity
     * @throws IOException if either entry was exchanged
     */
    private void checkStage(Path stage, Object expected) throws IOException {
        if (!Objects.equals(folder, directoryKey(file.getParent())) || !Objects.equals(expected, directoryKey(stage))) {
            throw new IOException("Profilordner geändert");
        }
    }

    /** Replace only the setting originally shown. Isolate the previous entry and verify
     * it again before removal. A hard-link installation fails if another writer arrived.
     * @param next replacement bytes in the original encoding, null to remove an empty marker
     * @return snapshot after the change
     * @throws IOException on a conflict, inaccessible profile or failed write
     */
    CharacterSetting save(String next) throws IOException {
        if (next != null && next.length() > LIMIT || next == null && data != null && !data.isEmpty()) {
            throw new IOException("Ungültige Änderung");
        }
        Path parent = file.getParent();
        if (folder == null && Files.notExists(parent, NOFOLLOW_LINKS)) Files.createDirectory(parent);
        var current = read(file);
        if (!equals(current) && !(folder == null && data == null && current.data == null)) {
            throw new IOException("Profil zwischenzeitlich geändert");
        }
        if (Objects.equals(data, next)) return current;
        Path stage = Files.createTempDirectory(parent, ".character-");
        Object stageKey = directoryKey(stage);
        Path old = stage.resolve("previous");
        Path fresh = stage.resolve("new");
        try {
            current.checkStage(stage, stageKey);
            if (next != null) Files.writeString(fresh, next, ISO_8859_1, CREATE_NEW);
            if (!current.equals(read(file))) throw new IOException("Profil geändert");
            current.checkStage(stage, stageKey);
            if (data != null) {
                Files.move(file, old, ATOMIC_MOVE);
                try {
                    current.checkStage(stage, stageKey);
                    if (!sameFile(attributes(old)) || !data.equals(read(old).data)) throw new IOException("Datei geändert");
                    if (next != null) Files.createLink(file, fresh);
                } catch (IOException | UnsupportedOperationException failure) {
                    // Never overwrite a concurrent writer. On conflict the isolated original remains recoverable.
                    current.checkStage(stage, stageKey);
                    Files.move(old, file);
                    throw failure;
                }
                current.checkStage(stage, stageKey);
                Files.delete(old);
            } else {
                Files.createLink(file, fresh);
            }
        } finally {
            current.checkStage(stage, stageKey);
            Files.deleteIfExists(fresh);
            if (Files.notExists(old, NOFOLLOW_LINKS)) Files.delete(stage);
        }
        var saved = read(file);
        if (!Objects.equals(next, saved.data) || !Objects.equals(current.folder, saved.folder)) {
            throw new IOException("Speicherung nicht bestätigt");
        }
        return saved;
    }
}
