package org.jadv.client.window;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** Bounded, atomically replaced settings in the new profile directory only. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public final class ProfileFile {
    /** Check the two profile directories in parent-first order.
     * @param file destination under the jME profile
     * @param create allow creation of missing directories
     * @return whether the file is absent or regular, with real parent directories
     * @throws IOException if a directory cannot be created
     */
    private static boolean accessible(Path file, boolean create) throws IOException {
        Path folder = file.getParent();
        for (Path dir : List.of(folder.getParent(), folder)) {
            if (create && !Files.exists(dir, NOFOLLOW_LINKS)) {
                try {
                    Files.createDirectory(dir);
                } catch (FileAlreadyExistsException concurrent) {
                    // Verify the actual entry below, including a concurrent link.
                }
            }
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return false;
        }
        return Files.notExists(file, NOFOLLOW_LINKS) || Files.isRegularFile(file, NOFOLLOW_LINKS);
    }

    /** Read a complete bounded file or return an empty array for missing or unsafe paths.
     * @param file source
     * @param limit maximum accepted size
     * @return data or an empty array
     * @throws IOException on an I/O failure
     */
    public static byte[] read(Path file, int limit) throws IOException {
        if (!accessible(file, false) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return new byte[0];
        try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            byte[] data = input.readNBytes(limit + 1);
            return data.length <= limit ? data : new byte[0];
        }
    }

    /** Create an explicit local copy without changing an existing file.
     * @param file destination under the game profile
     * @param data validated bytes to write
     * @throws IOException if the destination is unsafe or already exists
     */
    public static void create(Path file, byte[] data) throws IOException {
        if (!accessible(file, true)) throw new IOException("Ungültiges Benutzerprofil");
        Files.write(file, data, java.nio.file.StandardOpenOption.CREATE_NEW, NOFOLLOW_LINKS);
    }

    /** Replace a file only after writing the complete contents in a sibling.
     * @param file destination
     * @param data validated settings
     * @throws IOException if the destination is unsafe or cannot be replaced atomically
     */
    public static void write(Path file, byte[] data) throws IOException {
        if (!accessible(file, true)) throw new IOException("Ungültiges Benutzerprofil");
        Path temp = Files.createTempFile(file.getParent(), "settings-", ".tmp");
        try {
            Files.write(temp, data, NOFOLLOW_LINKS);
            if (!accessible(file, false)) throw new IOException("Profil während Speicherung geändert");
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
