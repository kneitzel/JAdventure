package org.jadv.client.inventory;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.client.workspace.tools.Tools.Tool.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Equipment shortcuts and protection use only disposable profiles and synthetic releases. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class HotkeysTest {
    /** First character with an existing profile. */
    private static final UUID HERO = new UUID(3, 5);
    /** Individual shield. */
    private static final String ONE = new UUID(0, 1).toString();
    /** Replacement with an identical type. */
    private static final String TWO = new UUID(0, 2).toString();
    /** Another actor's shield. */
    private static final String OTHER = new UUID(0, 3).toString();
    /** Ground shield. */
    private static final String FLOOR = new UUID(0, 4).toString();
    /** Unequippable material. */
    private static final String ORE = new UUID(0, 5).toString();
    /** Smallest expanded tool with a nonzero offset. */
    private static final Box BODY = new Box(40, 30, 196, 78);
    /** Per-test temporary profile. */
    @TempDir Path directory;
    /** Equipment commands actually submitted. */
    private final List<Command> sent = new ArrayList<>();
    /** Local feedback including missing bindings. */
    private final List<String> messages = new ArrayList<>();

    /** Locate the persisted bindings.
     * @return legacy keyboard file in the disposable profile */
    private Path bindings() { return directory.resolve("shortcuts-" + HERO + ".properties"); }

    /** Locate the protection marker.
     * @return character's opt-out marker in the disposable profile */
    private Path marker() { return directory.resolve("attack-friendly-" + HERO + ".enabled"); }

    /** Reopen the same profile.
     * @return new client session for the first character */
    private Hotkeys open() { return new Hotkeys(directory, HERO, sent::add, messages::add); }

    /** Every clipping width leaves whole code points, even when the ellipsis itself cannot fit. */
    @Test @Tag("JADV-83")
    void supplementaryCaption() {
        var g = new BufferedImage(200, 30, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            var metrics = g.getFontMetrics();
            String text = "A🔑BCDEFG";
            for (int width = 0; width <= metrics.stringWidth(text); width++) {
                var caption = Hotkeys.fit(metrics, text, width);
                assertTrue(metrics.stringWidth(caption) <= width);
                assertTrue(caption.codePoints().noneMatch(cp -> cp >= 0xd800 && cp <= 0xdfff));
            }
            assertEquals("A🔑…", Hotkeys.fit(metrics, text, metrics.stringWidth("A🔑…")));
            assertEquals(text, Hotkeys.fit(metrics, text, metrics.stringWidth(text)));
        } finally {
            g.dispose();
        }
    }

    /** Preferences keep legacy references without requiring a currently released piece.
     * @throws IOException if the old profile or marker cannot be created
     */
    @Test @Tag("JADV-83") @Tag("JADV-88")
    void profile() throws IOException {
        Files.writeString(bindings(), "! Keep\r\nF10 : type/shield\r\nF1 " + ONE + "\r\n");
        Files.createFile(marker());
        var profile = new ShortcutProfile(directory, HERO, messages::add);
        assertTrue(profile.available());
        assertFalse(profile.protectedNpcs());
        var shield = new ShortcutProfile.Binding("shield", true);
        assertEquals(shield, profile.binding("F10"));
        assertEquals(new ShortcutProfile.Binding(ONE, false), profile.binding("F1"));
        assertFalse(profile.bind("F13", shield));
        assertFalse(profile.bind("F1", new ShortcutProfile.Binding("type/shield", false)));
        assertTrue(profile.bind("F1", null));
        var restored = new ShortcutProfile(directory, HERO, messages::add);
        assertTrue(restored.available());
        assertNull(restored.binding("F1"));
        assertEquals(shield, restored.binding("F10"));
        assertFalse(restored.protectedNpcs());
        assertTrue(Files.readString(bindings()).startsWith("! Keep"));
    }

    /** Include unrelated visible items to ensure type lookup stays private.
     * @param bag current inventory
     * @param equipped personal equipment
     * @return synthetic release for a single visit
     */
    private Play play(Set<String> bag, Set<String> equipped) {
        var other = new Actor("Ada", 1, 2, 0, "idle", 0, Set.of(OTHER), null, 0, 0, 2);
        var self = new Actor("Ada", 2, 3, 0, "idle", 0, equipped, null);
        var frame = new Frame(1, List.of(other, self), Map.of(FLOOR, new Point(2, 3)),
                Map.of(ONE, "shield", TWO, "shield", OTHER, "shield", FLOOR, "shield", ORE, "ore"),
                bag, "walk", "", "");
        return new Play(null, frame, 17, 0, List.of(), true, true, 55, null, null, 4L,
                null, null, null, null, List.of());
    }

    /** Load real Properties output and reject an exact stale binding even with a matching replacement.
     * @throws IOException if the old profile cannot be prepared
     */
    @Test @Tag("JADV-83")
    void legacy() throws IOException {
        var old = new Properties();
        old.setProperty("F1", ONE);
        old.setProperty("F12", "type/shield");
        old.setProperty("F4", OTHER);
        old.setProperty("F5", FLOOR);
        old.setProperty("F6", ORE);
        try (var stream = Files.newOutputStream(bindings())) { old.store(stream, null); }
        var keys = open();
        keys.update(play(Set.of(ONE, ORE), Set.of()));
        assertTrue(keys.key(SDLK_F1));
        assertFalse(keys.key(SDLK_F2));
        assertFalse(keys.key(SDLK_F13));
        keys.update(play(Set.of(), Set.of(TWO)));
        assertTrue(keys.key(SDLK_F1));
        assertTrue(messages.getLast().contains("F1") && messages.getLast().contains("nicht mehr"));
        assertTrue(keys.key(SDLK_F12));
        keys.update(play(Set.of(ORE), Set.of()));
        for (int code : List.of(SDLK_F4, SDLK_F5, SDLK_F6, SDLK_F12)) assertTrue(keys.key(code));
        assertTrue(messages.getLast().contains("Kein passendes"));
        assertEquals(List.of(ONE, TWO), sent.stream().map(Command::item).toList());
        assertEquals(List.of("equip", "unequip"), sent.stream().map(Command::op).toList());
        assertNotEquals(sent.getFirst().requestId(), sent.getLast().requestId());
    }

    /** Paint one off-screen tool and dispatch a local primary click.
     * @param keys active character
     * @param x local column
     * @param y local row
     */
    private void click(Hotkeys keys, int x, int y) {
        var graphics = new BufferedImage(300, 160, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            keys.draw(graphics, BODY);
        } finally {
            graphics.dispose();
        }
        keys.click(BODY, BODY.x() + x, BODY.y() + y, false);
    }

    /** Mouse and keyboard share selection, commit and activation across restarts.
     * @throws IOException if the resulting properties cannot be inspected
     */
    @Test @Tag("JADV-83")
    void controls() throws IOException {
        var keys = open();
        var play = play(Set.of(ONE, ORE), Set.of(TWO));
        keys.update(play);
        assertFalse(keys.key(INVENTORY, SDLK_B));
        click(keys, 184, 10);
        click(keys, 184, 37);
        click(keys, 40, 63);
        click(keys, 100, 10);
        assertTrue(keys.key(SHORTCUTS, SDLK_LEFT));
        keys.scroll(-1);
        assertTrue(keys.key(SHORTCUTS, SDLK_T));
        assertTrue(keys.key(SHORTCUTS, SDLK_RETURN));
        var properties = new Properties();
        try (var stream = Files.newInputStream(bindings())) { properties.load(stream); }
        assertEquals(Map.of("F1", "type/shield", "F2", TWO), properties);
        var restored = open();
        restored.update(play);
        assertTrue(restored.key(SDLK_F2));
        assertTrue(restored.key(SHORTCUTS, SDLK_DELETE));
        var reloaded = open();
        reloaded.update(play);
        assertFalse(reloaded.key(SDLK_F1));
        assertTrue(reloaded.key(SDLK_F2));
        assertEquals(List.of(TWO, ONE, TWO, TWO), sent.stream().map(Command::item).toList());
        var stranger = new Hotkeys(directory, UUID.randomUUID(), sent::add, messages::add);
        stranger.update(play);
        assertFalse(stranger.key(SDLK_F2));
    }

    /** Never reactivate an old click after rerouting or losing the private view. */
    @Test @Tag("JADV-83")
    void withdrawal() {
        var keys = open();
        keys.update(play(Set.of(ONE), Set.of()));
        assertTrue(keys.key(SHORTCUTS, SDLK_B));
        click(keys, 99, 38);
        keys.update(play(Set.of(), Set.of(ONE)));
        keys.click(BODY, BODY.x() + 80, BODY.y() + 10, false);
        click(keys, 99, 38);
        keys.update(null);
        keys.click(BODY, BODY.x() + 80, BODY.y() + 10, false);
        assertFalse(keys.key(SDLK_F1));
        assertFalse(keys.key(SHORTCUTS, SDLK_B));
        assertTrue(sent.isEmpty());
    }

    /** Missing and empty markers round-trip; changed files always leave local protection on.
     * @throws IOException if fixture files cannot be created or inspected
     */
    @Test @Tag("JADV-88")
    void protection() throws IOException {
        directory = directory.resolve(".jadventure");
        var keys = open();
        assertTrue(keys.protectedNpcs());
        assertTrue(keys.protection(false));
        assertEquals(0, Files.size(marker()));
        assertFalse(keys.protectedNpcs());
        assertTrue(new Hotkeys(directory, UUID.randomUUID(), sent::add, messages::add).protectedNpcs());
        var restored = open();
        assertFalse(restored.protectedNpcs());
        assertTrue(restored.protection(true));
        assertTrue(Files.notExists(marker()));
        assertTrue(open().protectedNpcs());
        assertTrue(restored.protection(false));
        Files.writeString(marker(), "nicht löschen");
        assertFalse(restored.protection(true));
        assertTrue(restored.protectedNpcs());
        var unknown = open();
        assertTrue(unknown.protectedNpcs());
        assertFalse(unknown.protection(false));
        assertEquals("nicht löschen", Files.readString(marker()));
    }

    /** No partial activation, rewriting of unknown data or overwriting of concurrent edits.
     * @throws IOException if synthetic settings cannot be written
     */
    @Test @Tag("JADV-83")
    void ambiguous() throws IOException {
        var play = play(Set.of(ONE), Set.of());
        for (String line : List.of("other=yes", "F1=type/shield", "F2=1-2-3-4-5", "F13=" + ONE, "#".repeat(8192))) {
            String content = "F1=" + ONE + "\n" + line;
            Files.writeString(bindings(), content);
            var keys = open();
            keys.update(play);
            assertFalse(keys.key(SDLK_F1));
            keys.key(SHORTCUTS, SDLK_B);
            assertEquals(content, Files.readString(bindings()));
        }
        Files.writeString(bindings(), "# keep\nF1=" + ONE);
        var keys = open();
        keys.update(play);
        keys.key(SHORTCUTS, SDLK_T);
        assertTrue(Files.readString(bindings()).startsWith("# keep\n"));
        Files.writeString(bindings(), "F1=" + TWO);
        keys.key(SHORTCUTS, SDLK_DELETE);
        assertEquals("F1=" + TWO, Files.readString(bindings()));
        assertTrue(messages.getLast().contains("unverändert"));
    }

    /** A second session cannot overwrite a first assignment, even after seeing an absent file.
     * A moved profile must not confer editing rights on a different profile.
     * @throws IOException if the disposable profile cannot be moved or inspected
     */
    @Test @Tag("JADV-83") @Tag("JADV-88")
    void conflicts() throws IOException {
        var root = directory;
        directory = Files.createDirectory(root.resolve("profile"));
        var first = open();
        var second = open();
        var play = play(Set.of(ONE), Set.of());
        first.update(play);
        second.update(play);
        first.key(SHORTCUTS, SDLK_B);
        second.key(SHORTCUTS, SDLK_T);
        assertEquals("F1=" + ONE + "\n", Files.readString(bindings()));
        assertFalse(second.key(SDLK_F1));
        assertTrue(first.protection(false));
        assertFalse(second.protection(true));
        assertTrue(second.protectedNpcs());
        assertTrue(Files.exists(marker()));
        if (directory.getFileSystem().supportedFileAttributeViews().contains("unix")) {
            var old = Files.move(directory, root.resolve("old"));
            Files.createDirectory(directory);
            for (var file : List.of(bindings(), marker())) Files.move(old.resolve(file.getFileName()), file);
            first.key(SHORTCUTS, SDLK_DELETE);
            assertFalse(first.protection(true));
            assertTrue(first.protectedNpcs());
            assertTrue(Files.exists(marker()));
            assertEquals("F1=" + ONE + "\n", Files.readString(bindings()));
        }
    }

    /** Neither link entries nor a redirected profile can confer an opt-out or receive writes.
     * @throws IOException if the disposable link fixtures cannot be created
     */
    @Test @Tag("JADV-83") @Tag("JADV-88")
    void links() throws IOException {
        org.junit.jupiter.api.Assumptions.assumeTrue(directory.getFileSystem().supportedFileAttributeViews().contains("unix"));
        var outside = Files.writeString(directory.resolve("other"), "F1=" + ONE);
        var empty = Files.createFile(directory.resolve("empty"));
        var root = Files.createDirectory(directory.resolve("profile"));
        var alias = Files.createSymbolicLink(directory.resolve("alias"), root);
        directory = root;
        Files.createSymbolicLink(bindings(), outside);
        Files.createLink(marker(), empty);
        var keys = open();
        keys.update(play(Set.of(ONE), Set.of()));
        assertFalse(keys.key(SDLK_F1));
        keys.key(SHORTCUTS, SDLK_T);
        assertTrue(keys.protectedNpcs());
        assertFalse(keys.protection(true));
        assertTrue(Files.isSymbolicLink(bindings()));
        assertEquals("F1=" + ONE, Files.readString(outside));
        assertTrue(Files.isSameFile(marker(), empty));
        Files.delete(bindings());
        Files.delete(marker());
        var redirected = new Hotkeys(alias, HERO, sent::add, messages::add);
        redirected.update(play(Set.of(ONE), Set.of()));
        redirected.key(SHORTCUTS, SDLK_T);
        assertFalse(redirected.protection(false));
        assertTrue(Files.notExists(bindings()));
        assertTrue(Files.notExists(marker()));
    }
}
