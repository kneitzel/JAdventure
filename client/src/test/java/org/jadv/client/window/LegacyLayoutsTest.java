package org.jadv.client.window;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Synthetic direct children only. No test discovers any real profile. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class LegacyLayoutsTest {
    /** One complete UUID with upper and lower case hexadecimal digits. */
    private static final String CHARACTER = "layout-game-01234567-89ab-cdef-0123-456789ABCDEF.json";
    /** One isolated profile per test. */
    @TempDir
    Path folder;

    /** Skip the destructive scenarios where link counts are unavailable. */
    @org.junit.jupiter.api.BeforeEach
    void requireLinkCounts() {
        org.junit.jupiter.api.Assumptions.assumeTrue(folder.getFileSystem().supportedFileAttributeViews().contains("unix"),
                "No verifiable link count available");
    }

    /** Only the three legacy forms are eligible. No layout format is parsed.
     * @throws IOException if the test data cannot be prepared or inspected
     */
    @Test @Tag("JADV-44") @Tag("JADV-83")
    void selection() throws IOException {
        var old = List.of("layout-game.json", "layout-wizard.json", CHARACTER);
        var other = List.of("layout-game-1-2-3-4-5.json", "layout-game-.json", "layout-game.json.tmp",
                "layout-game-01234567-89ab-cdef-0123-456789ABCDEG.json", "layout-game.json.bak",
                "layout-wizard-1.json", "server.json", "shortcuts.json", "textures", "save.json");
        for (String file : old) Files.writeString(folder.resolve(file), "old");
        for (String file : other) Files.writeString(folder.resolve(file), "keep");
        Path current = Files.createDirectory(folder.resolve("jme"));
        Path nested = Files.writeString(current.resolve("layout-game.json"), "nested");
        Path tools = Files.writeString(current.resolve("tools-Robin.bin"), "current");
        var selection = LegacyLayouts.scan(folder);
        assertEquals(3, selection.count());
        assertTrue(selection.failures().isEmpty());
        for (String file : old) assertTrue(Files.exists(folder.resolve(file)));
        assertTrue(selection.removeConfirmed().isEmpty());
        for (String file : old) assertFalse(Files.exists(folder.resolve(file)));
        for (String file : other) assertEquals("keep", Files.readString(folder.resolve(file)));
        assertEquals("nested", Files.readString(nested));
        assertEquals("current", Files.readString(tools));
        try (var files = Files.list(folder)) {
            assertEquals(other.size() + 1, files.count());
        }
    }

    /** Preserve exchanged and edited files even if length and modification time match.
     * @throws IOException if synthetic entries cannot be changed
     */
    @Test @Tag("JADV-44") @Tag("JADV-88")
    void changed() throws IOException {
        Path edited = Files.writeString(folder.resolve("layout-game.json"), "aaaa");
        Path exchanged = Files.writeString(folder.resolve("layout-wizard.json"), "bbbb");
        Path unchanged = Files.writeString(folder.resolve(CHARACTER), "cccc");
        var time = Files.getLastModifiedTime(edited);
        var otherTime = Files.getLastModifiedTime(exchanged);
        var selection = LegacyLayouts.scan(folder);
        Files.writeString(edited, "zzzz");
        Files.setLastModifiedTime(edited, time);
        Files.move(exchanged, folder.resolve("moved"));
        Files.writeString(exchanged, "bbbb");
        Files.setLastModifiedTime(exchanged, otherTime);
        Path added = Files.writeString(folder.resolve(CHARACTER.replace('A', 'a').replace('7', '8')), "new");
        assertEquals(Set.of(edited, exchanged), Set.copyOf(selection.removeConfirmed()));
        assertEquals("zzzz", Files.readString(edited));
        assertEquals("bbbb", Files.readString(exchanged));
        assertEquals("new", Files.readString(added));
        assertFalse(Files.exists(unchanged));
        assertEquals(3, LegacyLayouts.scan(folder).count());
    }

    /** A moved profile must not confer consent on another directory.
     * @throws IOException if the synthetic profile cannot be moved
     */
    @Test @Tag("JADV-44") @Tag("JADV-88")
    void switchedProfile() throws IOException {
        Path root = Files.createDirectory(folder.resolve("profile"));
        Path file = Files.writeString(root.resolve("layout-game.json"), "keep");
        var selection = LegacyLayouts.scan(root);
        Path original = Files.move(root, folder.resolve("original"));
        Files.createDirectory(root);
        Files.move(original.resolve(file.getFileName()), file);
        assertEquals(List.of(file), selection.removeConfirmed());
        assertEquals("keep", Files.readString(file));
    }

    /** Skip linked profiles, linked files, late substitutions and hard links on Unix.
     * @throws IOException if the file system fails after creating the fixtures
     */
    @Test @Tag("JADV-44") @Tag("JADV-88")
    void links() throws IOException {
        Path root = Files.createDirectory(folder.resolve("profile"));
        Path target = Files.writeString(folder.resolve("target"), "safe");
        Path linked = root.resolve("layout-game.json");
        Path alias = folder.resolve("alias");
        try {
            Files.createSymbolicLink(linked, target);
            Files.createSymbolicLink(alias, root);
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException unavailable) {
            org.junit.jupiter.api.Assumptions.abort("Symbolic links unavailable");
        }
        if (root.getFileSystem().supportedFileAttributeViews().contains("unix")) {
            Files.createLink(root.resolve(CHARACTER), target);
        }
        Path wizard = Files.writeString(root.resolve("layout-wizard.json"), "old");
        assertEquals(0, LegacyLayouts.scan(alias).count());
        var selection = LegacyLayouts.scan(root);
        assertEquals(1, selection.count());
        Files.delete(wizard);
        Files.createSymbolicLink(wizard, target);
        assertEquals(List.of(wizard), selection.removeConfirmed());
        assertTrue(Files.isSymbolicLink(wizard));
        assertTrue(Files.isSymbolicLink(linked));
        assertEquals("safe", Files.readString(target));
    }

    /** Return the precise inaccessible path and continue safely.
     * @throws IOException if temporary permissions cannot be controlled
     */
    @Test @Tag("JADV-44")
    void restrictions() throws IOException {
        Path file = Files.writeString(folder.resolve("layout-game.json"), "keep");
        var selection = LegacyLayouts.scan(folder);
        if (!folder.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            org.junit.jupiter.api.Assumptions.abort("POSIX permissions unavailable");
        }
        var original = Files.getPosixFilePermissions(folder);
        try {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"));
            if (Files.isWritable(folder)) org.junit.jupiter.api.Assumptions.abort("Elevated permission");
            assertEquals(List.of(file), selection.removeConfirmed());
            assertEquals("keep", Files.readString(file));
        } finally {
            Files.setPosixFilePermissions(folder, original);
        }
    }

    /** No proposal for absent profiles, directories or oversized files.
     * @throws IOException if the temporary files cannot be created
     */
    @Test @Tag("JADV-44")
    void missing() throws IOException {
        Path absent = folder.resolve("absent");
        assertEquals(0, LegacyLayouts.scan(absent).count());
        assertFalse(Files.exists(absent));
        Files.createDirectory(folder.resolve("layout-wizard.json"));
        Path large = Files.write(folder.resolve(CHARACTER), new byte[4 * 1024 * 1024 + 1]);
        var selection = LegacyLayouts.scan(folder);
        assertEquals(0, selection.count());
        assertEquals(List.of(large), selection.failures());
        assertEquals(List.of(large), selection.removeConfirmed());
        assertTrue(Files.exists(large));
    }
}
