package org.jadv.client;

import java.util.HashMap;
import java.util.Map;
import org.jadv.client.menu.StartMenu;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.client.menu.StartMenu.Page.*;
import static org.junit.jupiter.api.Assertions.*;

/** The game entry separates local profiles from account access. */
@Tag("JADV-44") @Tag("JADV-37")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class LauncherTest {
    /** Enter and leave the account page, cycle backward and exit using the last row. */
    @Test void account() {
        var menu = new StartMenu(StartMenu.Options.parse());
        assertEquals(HOME, menu.getPage());
        menu.enter();
        assertEquals(ACCOUNT, menu.getPage());
        menu.enter();
        assertEquals(HOME, menu.getPage());
        menu.move(-1);
        menu.hover(-1);
        menu.hover(4);
        menu.enter();
        assertEquals(EXIT, menu.getPage());
    }

    /** Profile changes are retained on return and are separate from the account path. */
    @Test void profiles() {
        var menu = new StartMenu(StartMenu.Options.parse("--pair=true", "--player=Mira", "--check-start"));
        menu.enter();
        assertEquals(PROFILES, menu.getPage());
        assertEquals(1, menu.getSelection());
        menu.enter();
        assertEquals(MEADOW, menu.getPage());
        assertEquals("Mira", menu.player());
        menu.back();
        menu.hover(0);
        menu.enter();
        assertEquals("Robin", menu.player());
        menu.enter();
        assertEquals(0, menu.getSelection());
        menu.hover(2);
        menu.enter();
        assertEquals(HOME, menu.getPage());
        assertEquals(1, menu.getSelection());
        menu.back();
        assertEquals(EXIT, menu.getPage());
    }

    /** Report Linux SDL initialisation errors without relabelling OpenGL and application errors. */
    @Test @Tag("JADV-133") void displayFailure() {
        String startup = "Failed to create display";
        var unavailable = new IllegalStateException("Unable to initialize SDL video subsystem: x11 not available");
        assertTrue(Launcher.displayUnavailable(true, startup, unavailable));
        assertFalse(Launcher.displayUnavailable(false, startup, unavailable));
        assertFalse(Launcher.displayUnavailable(true, "Uncaught exception", unavailable));
        assertFalse(Launcher.displayUnavailable(true, startup, new RuntimeException("Failed to create SDL GL context")));
        assertFalse(Launcher.displayUnavailable(true, startup, null));
    }

    /** Preserve SDL overrides and give Linux both desktop backends even when locator variables coexist. */
    @Test @Tag("JADV-133") void packagedDesktopBackends() {
        var environment = new HashMap<>(Map.of("DISPLAY", ":99", "XDG_RUNTIME_DIR", "/tmp/synthetic-runtime"));
        PackagedGame.windowEnvironment(environment, "linux-x64");
        assertEquals("x11,wayland", environment.get("SDL_VIDEO_DRIVER"));
        assertEquals(":99", environment.get("DISPLAY"));
        assertEquals("/tmp/synthetic-runtime", environment.get("XDG_RUNTIME_DIR"));
        environment.put("SDL_VIDEO_DRIVER", "wayland");
        PackagedGame.windowEnvironment(environment, "linux-x64");
        assertEquals("wayland", environment.get("SDL_VIDEO_DRIVER"));
        var other = new HashMap<String, String>();
        PackagedGame.windowEnvironment(other, "macos-arm64");
        assertFalse(other.containsKey("SDL_VIDEO_DRIVER"));
    }

    /** Unknown flags, malformed origins and credentials never reach the renderer. */
    @Test void options() {
        assertTrue(StartMenu.Options.parse("--meadow").meadow());
        assertFalse(StartMenu.Options.parse("--server=wss://example.org:443/").meadow());
        assertEquals("localhost", StartMenu.Options.parse("--server=ws://localhost:8787").server().getHost());
        assertThrows(IllegalArgumentException.class, () -> StartMenu.Options.parse("--meadow", "--meadow"));
        for (String invalid : new String[]{"--player=", "--player=Max", "--pair=true", "--test",
                "--meadow=false", "--check-start=true", "--server", "--server=ws://example.org",
                "--server=wss://example.org:70000", "--server=ws://127.0.0.1:0", "--server=wss://example.org:",
                "--server=wss://a:b@example.org", "--server=wss://example.org/?b", "--server=xyz#b"}) {
            var error = assertThrows(IllegalArgumentException.class, () -> StartMenu.Options.parse(invalid));
            assertFalse(error.getMessage().contains(invalid));
            assertNull(error.getCause());
        }
    }

    /** A local trust override cannot be used on cleartext, a remote address or without an explicit port. */
    @Test void certificateRequiresLocalWssWithPort() {
        for (String endpoint : new String[]{"ws://127.0.0.1:8787", "wss://example.org:8787", "wss://127.0.0.1"}) {
            var rejected=assertThrows(IllegalArgumentException.class, () -> StartMenu.Options.parse(
                    "--server="+endpoint,"--server-certificate=/no-certificate"));
            assertEquals("Lokales Zertifikat erfordert wss://127.0.0.1 mit Port.",rejected.getMessage());
        }
        var absent=assertThrows(IllegalArgumentException.class, () -> StartMenu.Options.parse(
                "--server=wss://127.0.0.1:8787","--server-certificate=missing.pem"));
        assertEquals("Absoluten Pfad zum lokalen Serverzertifikat angeben.",absent.getMessage());
    }
}
