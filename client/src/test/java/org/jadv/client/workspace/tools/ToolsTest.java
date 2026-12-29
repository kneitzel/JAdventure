package org.jadv.client.workspace.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import static org.jadv.client.workspace.tools.Tools.*;
import static org.jadv.client.workspace.tools.Tools.Tool.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercise the workspace independently of graphics and never touch player profiles. */
@Tag("JADV-44") @Tag("JADV-45") @Tag("JADV-83") @Tag("JADV-88")
@ResourceLock(Resources.SYSTEM_PROPERTIES)
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class ToolsTest {
    /** Temporary user directory. */
    @TempDir
    Path home;
    /** Original home property, restored on every test exit. */
    private String previous;

    /** Isolate all file operations. */
    @BeforeEach void isolate() {
        previous = System.setProperty("user.home", home.toString());
    }

    /** Restore the JVM environment. */
    @AfterEach void restore() {
        if (previous == null) System.clearProperty("user.home");
        else System.setProperty("user.home", previous);
    }

    /** Hidden members retain their place, but cannot steal activation. */
    @Test void tabs() {
        var tools = Tools.local("Robin");
        var initial = tools.groups();
        assertEquals(List.of(INVENTORY, EQUIPMENT), initial.getFirst().tabs());
        assertEquals(100, initial.getFirst().opacity());
        tools.hide(INVENTORY);
        assertEquals(EQUIPMENT, tools.groups().getFirst().active());
        tools.hide(EQUIPMENT);
        assertTrue(tools.groups().isEmpty());
        assertTrue(tools.save());
        tools = Tools.local("Robin");
        assertTrue(tools.groups().isEmpty());
        tools.show(INVENTORY);
        tools.show(EQUIPMENT);
        tools.move(INVENTORY, 45, 50);
        assertEquals(2, tools.groups().size());
        tools.join(EQUIPMENT, INVENTORY);
        assertEquals(Dock.FREE, tools.groups().getFirst().dock());
        assertEquals(List.of(INVENTORY, EQUIPMENT), tools.groups().getFirst().tabs());
        tools.show(MAP);
        tools.select(INVENTORY);
        assertEquals(INVENTORY, tools.groups().getLast().active());
        tools.reset();
        assertEquals(initial, tools.groups());
    }

    /** Docks use remaining space, narrower windows temporarily fold the older side. */
    @Test void docking() {
        var tools = Tools.local("Robin");
        tools.layout(1000, 600);
        tools.dock(EVENTS, Dock.BOTTOM);
        tools.dock(MAP, Dock.LEFT);
        tools.dock(STATS, Dock.LEFT);
        tools.resize(STATS, 230, 150);
        tools.resize(EVENTS, 500, 140);
        assertEquals(new Box(230, 0, 490, 460), tools.world());
        var before = tools.groups();
        tools.layout(480, 300);
        assertTrue(tools.world().width() >= 200);
        assertTrue(tools.world().height() >= 112);
        assertEquals(32, tools.world().y());
        assertTrue(tools.groups().stream().anyMatch(g -> g.dock() == Dock.RIGHT && g.collapsed()));
        tools.layout(1000, 600);
        assertEquals(before, tools.groups());
        tools.collapse(EVENTS);
        assertEquals(568, tools.world().height());
        tools.collapse(EVENTS);
        assertEquals(460, tools.world().height());
        tools.dock(MAP, Dock.FREE);
        assertEquals(List.of(STATS), tools.groups().stream()
                .filter(g -> g.dock() == Dock.LEFT).findFirst().orElseThrow().tabs());
    }

    /** Bounds are clamped for display. Restoring space recovers preferred size and position. */
    @Test void bounds() {
        var tools = Tools.local("Mira");
        tools.layout(900, 600);
        tools.move(BAGS, 500, 340);
        tools.resize(BAGS, 380, 240);
        tools.opacity(BAGS, -20);
        assertEquals(30, tools.groups().getLast().opacity());
        var preferred = tools.groups().getLast().box();
        tools.layout(480, 300);
        var box = tools.groups().getLast().box();
        assertEquals(new Box(100, 60, 380, 240), box);
        assertTrue(box.contains(100, 60));
        assertTrue(box.contains(479, 299));
        assertFalse(box.contains(480, 299));
        assertFalse(box.contains(479, 300));
        assertTrue(tools.save());
        tools = Tools.local("Mira");
        tools.layout(900, 600);
        assertEquals(preferred, tools.groups().getLast().box());
        tools.move(BAGS, Integer.MIN_VALUE, Integer.MAX_VALUE);
        tools.resize(BAGS, 2, 1);
        assertEquals(new Box(0, 488, 200, 112), tools.groups().getLast().box());
    }

    /** Fresh personal layouts have independent live docks, while saved choices win on return. */
    @Test void socialDocks() {
        var id = UUID.randomUUID();
        var tools = Tools.character(id, false);
        tools.layout(1200, 660);
        assertTrue(tools.groups().stream().anyMatch(g -> g.active() == GROUP && g.dock() == Dock.LEFT));
        assertTrue(tools.groups().stream().anyMatch(g -> g.active() == CHAT && g.dock() == Dock.BOTTOM));
        tools.hide(GROUP);
        assertTrue(tools.save());
        var next = Tools.character(id, false);
        assertFalse(next.groups().stream().anyMatch(g -> g.active() == GROUP));
        next.reset();
        assertTrue(next.groups().stream().anyMatch(g -> g.active() == GROUP));
        assertFalse(Tools.local("Robin").groups().stream().anyMatch(g -> g.active() == CHAT));
    }

    /** Separate every local name and each view of both synthetic identities. */
    @Test void profiles() {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var profiles = List.of(Tools.local("Robin"), Tools.local("Mira"), Tools.character(first, false),
                Tools.character(first, true), Tools.character(second, false), Tools.character(second, true));
        for (int i = 0; i < profiles.size(); i++) {
            Tools tools = profiles.get(i);
            tools.move(SKILLS, 40 + i, 65);
            tools.join(JOURNAL, SKILLS);
            tools.opacity(JOURNAL, 49 + i);
            tools.collapse(JOURNAL);
            tools.hide(EQUIPMENT);
            assertTrue(tools.save());
        }
        var restored = List.of(Tools.local("Robin"), Tools.local("Mira"), Tools.character(first, false),
                Tools.character(first, true), Tools.character(second, false), Tools.character(second, true));
        for (int i = 0; i < profiles.size(); i++) {
            assertEquals(profiles.get(i).groups(), restored.get(i).groups());
        }
        assertThrows(IllegalArgumentException.class, () -> Tools.local("../Robin"));
    }

    /** Reject a damaged layout as a whole, including trailing bytes.
     * @throws IOException if a temporary test file cannot be prepared
     */
    @Test void damage() throws IOException {
        var tools = Tools.local("Robin");
        var initial = tools.groups();
        tools.show(CHARACTER);
        assertTrue(tools.save());
        Path file = home.resolve(".jadventure/jme/tools-Robin.bin");
        byte[] valid = Files.readAllBytes(file);
        for (int length : new int[]{0, 4, valid.length - 1, valid.length + 1, 4097}) {
            Files.write(file, java.util.Arrays.copyOf(valid, length));
            assertEquals(initial, Tools.local("Robin").groups());
        }
        valid[0] = 0;
        Files.write(file, valid);
        assertEquals(initial, Tools.local("Robin").groups());
        assertTrue(tools.save());
        assertEquals(tools.groups(), Tools.local("Robin").groups());
    }

    /** Reject links at each level, preserving both the entry and its target.
     * @throws IOException if temporary files cannot be created
     */
    @Test void links() throws IOException {
        Path outside = Files.createDirectory(home.resolve("outside"));
        Path profile = home.resolve(".jadventure");
        for (Path dir : List.of(profile, profile.resolve("jme"))) {
            try {
                Files.createSymbolicLink(dir, outside);
            } catch (UnsupportedOperationException | java.nio.file.FileSystemException unavailable) {
                org.junit.jupiter.api.Assumptions.abort("Symbolic links unavailable");
            }
            assertFalse(Tools.local("Robin").save());
            assertTrue(Files.isSymbolicLink(dir));
            Files.delete(dir);
            Files.createDirectory(dir);
        }
        Path file = profile.resolve("jme/tools-Robin.bin");
        Path target = Files.writeString(outside.resolve("keep"), "unchanged");
        Files.createSymbolicLink(file, target);
        assertFalse(Tools.local("Robin").save());
        assertTrue(Files.isSymbolicLink(file));
        assertEquals("unchanged", Files.readString(target));
    }
}
