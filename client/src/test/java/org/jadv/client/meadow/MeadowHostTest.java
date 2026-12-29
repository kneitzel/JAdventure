package org.jadv.client.meadow;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jadv.client.menu.StartMenu;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** The local game waits for its own supervisor and never attaches to a conflicting port. */
@Tag("JADV-20")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class MeadowHostTest {
    /** Isolated control directory, separate from player data. */
    @TempDir Path folder;

    /** Either profile can request the server without starting a second one.
     * @throws IOException on failed fixture creation
     */
    @Test void paired() throws IOException {
        var robin = StartMenu.Options.parse("--player=Robin", "--pair=true");
        assertTrue(robin.direct());
        assertFalse(StartMenu.Options.parse("--meadow").direct());
        var first = new MeadowHost(robin, folder.toString());
        assertTrue(Files.isRegularFile(folder.resolve("request")));
        Files.writeString(folder.resolve("ready"), "ws://127.0.0.1:9881");
        var second = new MeadowHost(StartMenu.Options.parse("--player=Mira", "--pair=true"), folder.toString());
        assertEquals("ws://127.0.0.1:9881", first.address());
        assertEquals(first.address(), second.address());
    }

    /** Explicit addresses bypass the request directory. */
    @Test void existing() {
        var options = StartMenu.Options.parse("--server=ws://localhost:8877");
        assertEquals("ws://localhost:8877", new MeadowHost(options, folder.toString()).address());
        assertFalse(Files.exists(folder.resolve("request")));
    }

    /** A failure wins over an obsolete or unrelated endpoint.
     * @throws IOException on failed fixture creation
     */
    @Test void rejected() throws IOException {
        var options = StartMenu.Options.parse("--meadow");
        var pending = new MeadowHost(options, folder.toString());
        assertNull(pending.address());
        assertNull(pending.error());
        Files.writeString(folder.resolve("ready"), "wss://example.invalid:443");
        var wrong = new MeadowHost(options, folder.toString());
        assertNull(wrong.address());
        assertNotNull(wrong.error());
        Files.writeString(folder.resolve("failed"), "Port belegt");
        var conflict = new MeadowHost(options, folder.toString());
        assertNull(conflict.address());
        assertEquals("Port belegt", conflict.error());
    }
}
