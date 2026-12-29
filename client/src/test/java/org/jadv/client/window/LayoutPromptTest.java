package org.jadv.client.window;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jadv.client.menu.PromptView;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.client.window.LayoutPrompt.Command.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** No real user profile participates in a cleanup decision. */
@Tag("JADV-44") @Tag("JADV-83") @Tag("JADV-88")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class LayoutPromptTest {
    /** Prepare a single artificial legacy file.
     * @param home disposable profile
     * @return test file
     * @throws IOException if setup fails
     */
    private static Path file(Path home) throws IOException {
        org.junit.jupiter.api.Assumptions.assumeTrue(home.getFileSystem().supportedFileAttributeViews().contains("unix"),
                "No verifiable link count available");
        return Files.writeString(Files.createDirectories(home.resolve(".jadventure")).resolve("layout-game.json"), "old");
    }

    /** Draw a complete frame in memory before accepting confirmation.
     * @param view current modal
     */
    private static void paint(PromptView view) {
        var image = new java.awt.image.BufferedImage(600, 392, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            view.draw(graphics);
        } finally {
            graphics.dispose();
        }
    }

    /** An absent stable identity or link count must never authorise removal.
     * @param root isolated test directory
     * @throws IOException on failed artificial file system setup or inspection
     */
    @Test void uncertain(@TempDir Path root) throws IOException {
        try (var archive = java.nio.file.FileSystems.newFileSystem(root.resolve("profile.zip"),
                java.util.Map.of("create", "true"))) {
            var profile = Files.createDirectory(archive.getPath("/profile"));
            Path candidate = Files.writeString(profile.resolve("layout-game.json"), "preserve");
            var offer = LegacyLayouts.scan(profile);
            assertEquals(0, offer.count());
            assertFalse(offer.removeConfirmed().isEmpty());
            assertEquals("preserve", Files.readString(candidate));
        }
    }

    /** Exercise each explicit decision with and without the checkbox. New files are never covered.
     * @param root isolated test directory
     * @throws IOException on failed fixture I/O
     */
    @Test void decisions(@TempDir Path root) throws IOException {
        for (boolean mute : List.of(false, true)) {
            for (boolean remove : List.of(false, true)) {
                Path home = Files.createTempDirectory(root, "profile");
                Path old = file(home);
                var prompt = new LayoutPrompt(home, null);
                prompt.started();
                assertEquals(List.of(KEEP, REMOVE, MUTE), prompt.getCommands());
                assertEquals(0, prompt.getSelection());
                assertFalse(prompt.isMuted());
                if (mute) prompt.choose(2);
                assertEquals("old", Files.readString(old));
                assertEquals(mute, prompt.isMuted());
                prompt.choose(remove ? 1 : 0);
                assertFalse(prompt.active());
                assertEquals(!remove, Files.exists(old));
                var another = Files.writeString(old.resolveSibling("layout-wizard.json"), "new");
                var again = new LayoutPrompt(home, null);
                again.started();
                assertEquals(!mute, again.active());
                assertEquals("new", Files.readString(another));
            }
        }
    }

    /** Opt-out is reversible and does not prevent an explicit manual check.
     * @param home artificial home
     * @throws IOException for setup or a failed preservation check
     */
    @Test void manual(@TempDir Path home) throws IOException {
        var old = file(home);
        var prompt = new LayoutPrompt(home, null);
        prompt.started();
        prompt.choose(2);
        prompt.choose(0);
        prompt.settings();
        prompt.choose(0);
        assertEquals(KEEP, prompt.getCommands().getFirst());
        assertFalse(prompt.isMuted());
        prompt.dismiss();
        prompt.settings();
        prompt.choose(1);
        assertEquals(List.of(BACK), prompt.getCommands());
        var next = new LayoutPrompt(home, null);
        next.started();
        assertTrue(next.active());
        assertEquals("old", Files.readString(old));
    }

    /** Neither Escape, close nor a pre-frame abort may change files.
     * @param home isolated home
     * @throws IOException for setup or failed reads
     */
    @Test void cancel(@TempDir Path home) throws IOException {
        Path old = file(home);
        var prompt = new LayoutPrompt(home, null);
        assertFalse(prompt.active());
        prompt.dismiss();
        var view = new PromptView(prompt);
        prompt.started();
        paint(view);
        view.key(SDLK_TAB, SDL_KMOD_LSHIFT);
        paint(view);
        view.key(SDLK_SPACE, 0);
        assertTrue(prompt.isMuted());
        view.key(SDLK_ESCAPE, 0);
        assertFalse(prompt.active());
        prompt.settings();
        prompt.choose(0);
        prompt.choose(2);
        prompt.dismiss();
        assertFalse(Files.exists(home.resolve(".jadventure/jme/layout-prompt-v1.txt")));
        assertEquals("old", Files.readString(old));
        prompt.started();
        assertFalse(prompt.active());
    }

    /** Pressing Remove cannot carry over across a focus loss, an unrelated release or a resize.
     * @param home artificial home
     * @throws IOException if setup or preservation verification fails
     */
    @Test void clicks(@TempDir Path home) throws IOException {
        var old = file(home);
        var prompt = new LayoutPrompt(home, null);
        prompt.started();
        var view = new PromptView(prompt);
        paint(view);
        view.key(SDLK_TAB, 0);
        paint(view);
        assertEquals(REMOVE, prompt.getCommands().get(prompt.getSelection()));
        for (int modifier : new int[]{SDL_KMOD_LALT, SDL_KMOD_RCTRL, SDL_KMOD_LGUI, SDL_KMOD_RSHIFT}) {
            view.key(SDLK_RETURN, modifier);
            assertTrue(prompt.active());
            assertEquals("old", Files.readString(old));
        }
        view.layout(620, 412);
        paint(view);
        view.pointer(100, 270, true);
        view.cancel();
        view.pointer(100, 270, false);
        view.pointer(100, 270, true);
        view.pointer(100, 210, false);
        paint(view);
        view.pointer(100, 270, true);
        view.layout(620, 412);
        paint(view);
        view.pointer(100, 270, false);
        assertTrue(prompt.active());
        assertEquals("old", Files.readString(old));
        view.pointer(100, 270, true);
        view.pointer(100, 270, false);
        assertFalse(prompt.active());
        assertFalse(Files.exists(old));
    }

    /** Commands pending during a scan must not confirm an unseen selection.
     * @param home artificial home
     * @throws IOException if the fixture cannot be created or checked
     */
    @Test void queued(@TempDir Path home) throws IOException {
        var old = file(home);
        var prompt = new LayoutPrompt(home, null);
        var view = new PromptView(prompt);
        view.layout(620, 412);
        prompt.settings();
        paint(view);
        view.pointer(100, 210, true);
        view.pointer(100, 210, false);
        view.pointer(100, 270, true);
        view.pointer(100, 270, false);
        assertEquals(KEEP, prompt.getCommands().getFirst());
        paint(view);
        view.key(SDLK_DOWN, 0);
        view.key(SDLK_RETURN, 0);
        assertEquals("old", Files.readString(old));
        assertEquals(REMOVE, prompt.getCommands().get(prompt.getSelection()));
        paint(view);
        view.key(SDLK_RETURN, 0);
        assertFalse(Files.exists(old));
    }

    /** Hide identifiers until after a failed explicit decision, then let the user return.
     * @param home isolated profile
     * @throws IOException for setup or a failed preservation check
     */
    @Test void changed(@TempDir Path home) throws IOException {
        var old = file(home);
        String id = "44000000-0000-0000-0000-000000000001";
        var second = Files.writeString(old.resolveSibling("layout-game-" + id + ".json"), "two");
        var prompt = new LayoutPrompt(home, null);
        prompt.started();
        assertTrue(prompt.getLines().getFirst().endsWith("2"));
        assertTrue(prompt.getLines().stream().noneMatch(s -> s.contains(id)));
        Files.writeString(second, "changed");
        prompt.choose(1);
        assertFalse(Files.exists(old));
        assertEquals("changed", Files.readString(second));
        assertTrue(prompt.getLines().contains(second.toString()));
        prompt.choose(0);
        assertFalse(prompt.active());
    }

    /** A late second process in the same pair cannot repeat a dismissed question.
     * @param home temporary home
     * @throws IOException if test fixtures cannot be created
     */
    @Test void once(@TempDir Path home) throws IOException {
        var group = Files.createDirectory(home.resolve("pair"));
        var empty = new LayoutPrompt(home, group);
        empty.started();
        assertFalse(empty.active());
        empty.settings();
        empty.choose(0);
        assertEquals(List.of(BACK), empty.getCommands());
        file(home);
        var first = new LayoutPrompt(home, group);
        first.started();
        assertTrue(first.active());
        first.dismiss();
        var second = new LayoutPrompt(home, group);
        second.started();
        assertFalse(second.active());
        second.settings();
        second.choose(0);
        assertTrue(second.active());
    }
}
