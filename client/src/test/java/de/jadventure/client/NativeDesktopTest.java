package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.math.Quaternion;
import com.jme3.scene.Node;
import de.jadventure.client.DesktopLayout.Box;
import de.jadventure.client.DesktopPreferences.Dock;
import de.jadventure.client.DesktopPreferences.Panel;
import de.jadventure.client.DesktopPreferences.Profile;
import de.jadventure.client.DesktopPreferences.Shortcut;
import de.jadventure.client.DesktopPreferences.Tool;
import de.jadventure.client.view.FigureModel;
import de.jadventure.client.view.PersonalViewState.Scene;
import de.jadventure.client.view.PersonalViewState.Terrain;
import de.jadventure.facade.game.client.protocol.ActorInspection;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.EquipmentSlot;
import de.jadventure.facade.game.client.protocol.PersonalEffect;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F1;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F2;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F3;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F4;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F5;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F6;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F7;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F8;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F9;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F10;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F11;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F12;
import static org.lwjgl.sdl.SDLKeycode.SDLK_G;

/**
 * Check native desktop geometry, scene updates and profile preferences without a window.
 *
 * <p>Run the CPU-side layout and input components with synthetic scenes and
 * temporary preference files. Assert separate hit areas, correct world viewport
 * routing and independent profile settings. A native SDL window is checked by
 * the separate local acceptance probe.</p>
 */
class NativeDesktopTest {
    /** Render authorized effect sources separately and remove each one at its own deadline. */
    @Test
    @Tag("JADV-227/T")
    void showsSuppressedAndEquipmentAuraSources() {
        var effects = CombatState.newBuilder()
                .addEffects(PersonalEffect.newBuilder().setKind("RESTORATION").setSource("SELF")
                        .setExpiresAtMs(2000).setSourceSlot(1).setSuppressed(true))
                .addEffects(PersonalEffect.newBuilder().setKind("RESTORATION").setSource("SELF")
                        .setExpiresAtMs(3000).setSourceSlot(2).setSourceKind(PersonalEffect.SourceKind.EQUIPMENT))
                .build();
        assertEquals(List.of("Regeneration 1 · 1 s · Eigene Figur · Unterdrückt",
                "Regeneration 2 · 2 s · Ausrüstung"), NativeDesktop.effectRows(effects, 1000));
        assertEquals(List.of("Regeneration 2 · 1 s · Ausrüstung"), NativeDesktop.effectRows(effects, 2000));
    }

    /**
     * Keep each tab recognizable when many tools share a compact dock.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/F")
    void compactGroupCaptionsRemainDistinct() {
        var compact = java.util.Arrays.stream(Tool.values()).map(tool -> NativeDesktop.tabCaption(tool, 22)).toList();
        assertTrue(compact.stream().allMatch(caption -> caption.length() == 1));
        assertEquals(Tool.values().length, compact.stream().distinct().count());
        assertEquals("Umgebung", NativeDesktop.tabCaption(Tool.UMGEBUNG, 100));
    }

    /**
     * Portrait and phase geometry use only the selected race and authorized appearance.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/A")
    void confirmedFiguresDriveProceduralGeometryAndCosmeticGesture() {
        var assets = assets();
        var human = FigureModel.preview(assets, "human", "default");
        var orc = FigureModel.preview(assets, "orc", "female");
        assertNull(human.getChild("tusk"));
        assertNotNull(orc.getChild("tusk"));
        assertNull(human.getChild("braid"));
        assertNotNull(orc.getChild("braid"));
        var confirmed = VisibleActor.newBuilder().setReference(3).setForm("player").setRace("orc").setBody("female")
                .setX(4.5).setY(7.5).setAnimation("WALK").addEquipment("SHIELD").addEquipment("SWORD").build();
        var armed = FigureModel.observed(assets, confirmed);
        assertEquals(4.5, armed.getLocalTranslation().x, 0.001);
        assertEquals(-7.5, armed.getLocalTranslation().z, 0.001);
        assertNotNull(armed.getChild("shield"));
        assertNotNull(armed.getChild("blade"));
        var bare = FigureModel.observed(assets, confirmed.toBuilder().clearEquipment().build());
        assertNull(bare.getChild("shield"));
        assertNotNull(FigureModel.piece(assets, "SHIELD").getChild("shield"));
        var arm = (Node) armed.getChild("right-arm");
        assertEquals(Quaternion.IDENTITY, arm.getLocalRotation());
        FigureModel.animate(armed, "IDLE", 1f, .5f);
        assertNotEquals(Quaternion.IDENTITY, arm.getLocalRotation());
        FigureModel.animate(armed, "IDLE", 1f, 0);
        assertEquals(Quaternion.IDENTITY, arm.getLocalRotation());
        var dragon = FigureModel.observed(assets, confirmed.toBuilder().setForm("npc").setAnimal("dragon")
                .setAnimation("FLYING").build());
        assertTrue(dragon.getLocalTranslation().y > 0);
        assertNotNull(dragon.getChild("left-wing"));
        assertNotNull(FigureModel.observed(assets, confirmed.toBuilder().setAnimal("hare").build()).getChild("front-paw"));
        var outline = FigureModel.observed(assets, VisibleActor.newBuilder().setObservation(8).setForm("outline").build());
        assertNotNull(outline.getChild("silhouette"));
        assertNull(outline.getChild("head"));
    }

    /**
     * Apply two sequential poses to an already rendered model and verify its world transforms.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/A")
    void propagatesTurntableAndCombatPoseAtEveryGeometricUpdate() {
        var assets = assets();
        var portrait = new Node("portrait");
        var figure = FigureModel.preview(assets, "orc", "female");
        portrait.attachChild(figure);
        var arm = figure.getChild("right-arm");
        FigureModel.spinPreview(portrait, .6f);
        FigureModel.animate(figure, "IDLE", 1f, 0);
        portrait.updateGeometricState();
        var initialPortrait = portrait.getWorldRotation().clone();
        var initialArm = arm.getWorldRotation().clone();
        FigureModel.spinPreview(portrait, 1.15f);
        FigureModel.animate(figure, "IDLE", 2f, .5f);
        portrait.updateGeometricState();
        assertNotEquals(initialPortrait, portrait.getWorldRotation());
        assertNotEquals(initialArm, arm.getWorldRotation());
        var animatedArm = arm.getWorldRotation().clone();
        FigureModel.animate(figure, "IDLE", 2f, 0);
        portrait.updateGeometricState();
        assertNotEquals(animatedArm, arm.getWorldRotation());
        assertEquals(portrait.getWorldRotation(), arm.getWorldRotation());
    }

    /**
     * Write independently changed profiles and endpoints through two stale reader instances.
     * @param folder disposable local profile storage
     * @throws Exception if a temporary profile file cannot be saved or loaded
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/B")
    void mergesIndependentWindowsWithoutDroppingOtherProfiles(@TempDir Path folder) throws Exception {
        var file = folder.resolve("desktop.properties");
        var firstProfile = new Profile(8121, UUID.randomUUID());
        var secondProfile = new Profile(8122, UUID.randomUUID());
        var first = new DesktopPreferences(file);
        var second = new DesktopPreferences(file);
        first.register(8121);
        second.register(8122);
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var go = new java.util.concurrent.CountDownLatch(1);
            var firstWrite = workers.submit(() -> {
                go.await();
                first.move(firstProfile, Tool.INVENTAR);
                return null;
            });
            var secondWrite = workers.submit(() -> {
                go.await();
                second.move(secondProfile, Tool.ZIEL);
                return null;
            });
            go.countDown();
            firstWrite.get();
            secondWrite.get();
        }
        var reloaded = new DesktopPreferences(file);
        assertEquals(java.util.List.of(8121, 8122), reloaded.servers());
        assertEquals(Dock.BOTTOM, reloaded.dock(firstProfile, Tool.INVENTAR));
        assertEquals(Dock.RIGHT, reloaded.dock(secondProfile, Tool.ZIEL));
        assertEquals(Dock.RIGHT, reloaded.dock(secondProfile, Tool.INVENTAR));
        assertEquals(Dock.LEFT, reloaded.dock(firstProfile, Tool.ZIEL));
    }

    /**
     * Docked panels and world hit areas share the same resized framebuffer model and two separate profiles.
     * @param folder disposable local profile storage
     * @throws Exception if a temporary profile file cannot be saved or loaded
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/B")
    void retainsProfileDocksAndWorldInputBoundaries(@TempDir Path folder) throws Exception {
        var file = folder.resolve("desktop.properties");
        var first = new Profile(8121, UUID.randomUUID());
        var second = new Profile(8121, UUID.randomUUID());
        var preferences = new DesktopPreferences(file);
        preferences.register(8121);
        preferences.move(first, Tool.INVENTAR);
        preferences.move(first, Tool.INVENTAR);
        preferences.move(first, Tool.INVENTAR);
        preferences.move(second, Tool.ZIEL);
        var reloaded = new DesktopPreferences(file);
        assertEquals(Dock.LEFT, reloaded.dock(first, Tool.INVENTAR));
        assertEquals(Dock.RIGHT, reloaded.dock(second, Tool.INVENTAR));
        assertEquals(Dock.LEFT, reloaded.dock(first, Tool.ZIEL));
        assertEquals(Dock.RIGHT, reloaded.dock(second, Tool.ZIEL));
        assertEquals(8121, DesktopPreferences.port("localhost:8121"));
        assertEquals(0, DesktopPreferences.port("http://127.0.0.1:8121"));
        checkHit(new DesktopLayout(960, 600, tool -> reloaded.dock(first, tool)), Tool.ZIEL);
        checkHit(new DesktopLayout(1580, 900, tool -> reloaded.dock(second, tool)), Tool.INVENTAR);
        checkHit(new DesktopLayout(1580, 900, tool -> tool == Tool.STATUS ? Dock.BOTTOM : Dock.HIDDEN), Tool.STATUS);
        assertFalse(Files.readString(file).contains("password"));
        assertFalse(Files.readString(file).contains("ticket"));
    }

    /**
     * Restore a legacy file and show the equipment dock independently at two framebuffer sizes.
     * @param folder disposable local profile storage
     * @throws Exception if a temporary profile file cannot be saved or loaded
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/E")
    void restoresEquipmentDockSeparatelyFromAnOlderInventoryLayout(@TempDir Path folder) throws Exception {
        var file = folder.resolve("desktop.properties");
        var first = new Profile(8121, UUID.randomUUID());
        var second = new Profile(8121, UUID.randomUUID());
        Files.writeString(file, "servers=8121\ntool.8121." + first.hero() + ".INVENTAR=BOTTOM\n");
        var preferences = new DesktopPreferences(file);
        assertEquals(Dock.HIDDEN, preferences.dock(first, Tool.AUSRUESTUNG));
        preferences.move(first, Tool.AUSRUESTUNG);
        var reloaded = new DesktopPreferences(file);
        assertEquals(Dock.LEFT, reloaded.dock(first, Tool.AUSRUESTUNG));
        assertEquals(Dock.BOTTOM, reloaded.dock(first, Tool.INVENTAR));
        assertEquals(Dock.HIDDEN, reloaded.dock(second, Tool.AUSRUESTUNG));
        assertEquals(Dock.RIGHT, reloaded.dock(second, Tool.INVENTAR));
        checkHit(new DesktopLayout(768, 480, tool -> reloaded.dock(first, tool)), Tool.AUSRUESTUNG);
        checkHit(new DesktopLayout(1580, 900, tool -> reloaded.dock(first, tool)), Tool.AUSRUESTUNG);
        assertFalse(new DesktopLayout(768, 480, tool -> reloaded.dock(second, tool)).tools.containsKey(Tool.AUSRUESTUNG));
    }

    /**
     * Render exact own slot assignments and clear rows on lost authority or changed equipment.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/E")
    void equipmentRowsRequireTheActiveCharactersConfirmedSlots() {
        var self = VisibleActor.newBuilder().setOwn(true).addSlots(EquipmentSlot.newBuilder()
                .setSlot("OFF").setItem("154a97c4-5c0e-49f6-bcc9-3a87c559cb31")).build();
        assertEquals(List.of("Nebenhand  ·  154a97c4"), NativeDesktop.equipmentRows(self));
        var replacement = self.toBuilder().clearSlots().addSlots(EquipmentSlot.newBuilder()
                .setSlot("MAIN").setItem("203bf24d-e300-4c06-b408-8c518f4259e7")).build();
        assertEquals(List.of("Haupthand  ·  203bf24d"), NativeDesktop.equipmentRows(replacement));
        assertTrue(NativeDesktop.equipmentRows(self.toBuilder().setOwn(false).build()).isEmpty());
        assertTrue(NativeDesktop.equipmentRows(self.toBuilder().clearSlots().build()).isEmpty());
        assertTrue(NativeDesktop.equipmentRows(null).isEmpty());
    }

    /**
     * Map the SDL function keys to their saved equipment binding numbers.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/O")
    void mapsAllNativeFunctionKeysToTheirIndividualBindingNumbers() {
        int[] keys = {SDLK_F1, SDLK_F2, SDLK_F3, SDLK_F4, SDLK_F5, SDLK_F6,
                SDLK_F7, SDLK_F8, SDLK_F9, SDLK_F10, SDLK_F11, SDLK_F12};
        for (int i = 0; i < keys.length; i++) {
            assertEquals(i + 1, NativeDesktop.shortcutNumber(keys[i]));
        }
        assertEquals(0, NativeDesktop.shortcutNumber(SDLK_G));
    }

    /**
     * Check that separate profile and tool writes preserve explicit binding modes even from stale windows.
     * @param folder disposable local profile storage
     * @throws Exception if a temporary profile file cannot be saved or loaded
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/O")
    void savesIndependentShortcutBindingsAlongsideExistingLayouts(@TempDir Path folder) throws Exception {
        var file = folder.resolve("desktop.properties");
        var other = new Profile(8121, UUID.randomUUID());
        var first = new Profile(8121, UUID.randomUUID());
        var piece = new Shortcut("d93ca80b-aa53-4001-88d5-1325fbdbeed6", false);
        var template = new Shortcut("item:uebungsschild", true);
        var preferences = new DesktopPreferences(file);
        var stale = new DesktopPreferences(file);
        preferences.change(first, Tool.AUSRUESTUNG, panel -> panel.withDock(Dock.FLOATING));
        stale.shortcut(first, 1, piece);
        preferences.shortcut(first, 12, template);
        stale.shortcut(other, 1, template);

        var reopened = new DesktopPreferences(file);
        assertEquals(piece, reopened.shortcut(first, 1));
        assertEquals(template, reopened.shortcut(first, 12));
        assertEquals(template, reopened.shortcut(other, 1));
        assertNull(reopened.shortcut(other, 12));
        assertEquals(Dock.FLOATING, reopened.dock(first, Tool.AUSRUESTUNG));
        assertEquals(Dock.HIDDEN, reopened.dock(other, Tool.AUSRUESTUNG));

        reopened.reset(first);
        reopened.shortcut(first, 1, null);
        var after = new DesktopPreferences(file);
        assertEquals(Dock.HIDDEN, after.dock(first, Tool.AUSRUESTUNG));
        assertEquals(template, after.shortcut(first, 12));
        assertEquals(template, after.shortcut(other, 1));
        assertNull(after.shortcut(first, 1));
    }

    /**
     * Keep target and revival hit rectangles within their own panels even in the tightest dock arrangements.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/E")
    void compactDockActionsCannotReachTheAdjacentTool() {
        var stacked = new DesktopLayout(960, 600, tool -> switch (tool) {
            case INVENTAR, ZIEL, STATUS, AUSRUESTUNG -> Dock.RIGHT;
            default -> Dock.HIDDEN;
        });
        var bottom = new DesktopLayout(768, 480, tool -> switch (tool) {
            case INVENTAR -> Dock.BOTTOM;
            case ZIEL, STATUS, AUSRUESTUNG -> Dock.RIGHT;
            default -> Dock.HIDDEN;
        });
        for (var layout : List.of(stacked, bottom)) {
            for (var tool : List.of(Tool.ZIEL, Tool.STATUS)) {
                var panel = layout.tools.get(tool);
                var inset = layout.scale;
                var body = new Box(panel.x() + 8 * inset, panel.y() + 36 * inset,
                        panel.width() - 16 * inset, panel.height() - 40 * inset);
                var action = NativeDesktop.combatFooter(body, inset);
                assertNotNull(action);
                assertTrue(action.y() >= panel.y() + 54 * inset);
                assertTrue(panel.contains(action.x(), action.y()));
                assertTrue(panel.contains(action.x() + action.width() - 1, action.y() + action.height() - 1));
                assertFalse(layout.hitsWorld(action.x(), action.y()));
            }
        }
        assertNull(NativeDesktop.combatFooter(new Box(0, 0, 100, 40), 1));
    }

    /**
     * Restore a float after hiding it, merge changes from a stale window and reset only one character.
     * @param folder disposable local profile storage
     * @throws Exception if a temporary profile file cannot be saved or loaded
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/F")
    void persistsFloatingPreferencesAndResetsOnlyTheSelectedProfile(@TempDir Path folder) throws Exception {
        var file = folder.resolve("desktop.properties");
        var firstProfile = new Profile(8121, UUID.randomUUID());
        var secondProfile = new Profile(8121, UUID.randomUUID());
        Files.writeString(file, "servers=8121\ntool.8121." + secondProfile.hero() + ".INVENTAR=BOTTOM\n");
        var firstWindow = new DesktopPreferences(file);
        var staleWindow = new DesktopPreferences(file);
        firstWindow.change(firstProfile, Tool.CHARAKTER, panel -> panel.withDock(Dock.FLOATING)
                .withPosition(889, 713).withSize(125));
        staleWindow.change(firstProfile, Tool.CHARAKTER, panel -> panel.withOpacity(35)
                .withCollapsed(true).withGrouped(true).toggleVisibility());

        var reopened = new DesktopPreferences(file);
        var hidden = reopened.panel(firstProfile, Tool.CHARAKTER);
        assertEquals(Dock.HIDDEN, hidden.dock());
        assertEquals(Dock.FLOATING, hidden.toggleVisibility().dock());
        assertEquals(889, hidden.x());
        assertEquals(713, hidden.y());
        assertEquals(125, hidden.size());
        assertEquals(35, hidden.opacity());
        assertTrue(hidden.collapsed());
        assertTrue(hidden.grouped());
        assertEquals(Dock.BOTTOM, reopened.panel(secondProfile, Tool.INVENTAR).dock());
        assertEquals(Dock.HIDDEN, reopened.panel(secondProfile, Tool.CHARAKTER).dock());

        reopened.reset(firstProfile);
        var reset = new DesktopPreferences(file);
        var defaults = new DesktopPreferences();
        assertEquals(defaults.panel(firstProfile, Tool.CHARAKTER), reset.panel(firstProfile, Tool.CHARAKTER));
        assertEquals(defaults.panel(firstProfile, Tool.INVENTAR), reset.panel(firstProfile, Tool.INVENTAR));
        assertEquals(Dock.BOTTOM, reset.panel(secondProfile, Tool.INVENTAR).dock());
    }

    /**
     * Keep an old profile's camera bounds and preserve the social docks when a new profile first saves.
     * @param folder disposable local profile storage
     * @throws Exception if a temporary profile file cannot be saved or loaded
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/L")
    void enablesCompactSocialDocksForNewProfilesAndPreservesLegacyLayouts(@TempDir Path folder) throws Exception {
        var file = folder.resolve("desktop.properties");
        var old = new Profile(8121, UUID.randomUUID());
        var fresh = new Profile(8121, UUID.randomUUID());
        Files.writeString(file, "servers=8121\ntool.8121." + old.hero() + ".INVENTAR=BOTTOM\n");
        var preferences = new DesktopPreferences(file);
        assertEquals(Dock.HIDDEN, preferences.dock(old, Tool.GRUPPE));
        assertEquals(Dock.HIDDEN, preferences.dock(old, Tool.CHAT));
        assertEquals(Dock.LEFT, preferences.panel(old, Tool.GRUPPE).toggleVisibility().dock());
        assertEquals(Dock.BOTTOM, preferences.panel(old, Tool.CHAT).toggleVisibility().dock());
        assertEquals(Dock.LEFT, preferences.dock(fresh, Tool.GRUPPE));
        assertEquals(Dock.BOTTOM, preferences.dock(fresh, Tool.CHAT));

        var arrangement = new DesktopLayout(960, 600, tool -> preferences.panel(fresh, tool), null);
        var chat = arrangement.tools.get(Tool.CHAT);
        var group = arrangement.tools.get(Tool.GRUPPE);
        assertEquals(148, chat.height());
        assertEquals(452, chat.y());
        assertEquals(Tool.CHAT, arrangement.toolAt(480, 530));
        assertEquals(Tool.GRUPPE, arrangement.toolAt(group.x() + 2, group.y() + 2));
        assertFalse(arrangement.hitsWorld(480, 530));

        preferences.change(fresh, Tool.KARTE, panel -> panel.withDock(Dock.FLOATING));
        preferences.change(old, Tool.CHAT, Panel::toggleVisibility);
        var reopened = new DesktopPreferences(file);
        assertEquals(Dock.LEFT, reopened.dock(fresh, Tool.GRUPPE));
        assertEquals(Dock.BOTTOM, reopened.dock(fresh, Tool.CHAT));
        assertEquals(Dock.FLOATING, reopened.dock(fresh, Tool.KARTE));
        assertEquals(Dock.BOTTOM, reopened.dock(old, Tool.INVENTAR));
        assertEquals(Dock.BOTTOM, reopened.dock(old, Tool.CHAT));
        assertEquals(Dock.HIDDEN, reopened.dock(old, Tool.GRUPPE));
    }

    /**
     * Keep an edge-dragged floating tool reachable after resize and block clicks through transparent panels.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/F")
    void clampsFloatingToolsWithoutShrinkingTheCameraOrLeakingClicks() {
        var preferences = new DesktopPreferences();
        var profile = new Profile(8121, UUID.randomUUID());
        var original = preferences.panel(profile, Tool.CHARAKTER).withDock(Dock.FLOATING)
                .withSize(125).withOpacity(35);
        var large = new DesktopLayout(1580, 900, tool -> hidden(preferences, profile, tool), null);
        var edge = large.floatingPosition(original, Float.MAX_VALUE, Float.MAX_VALUE);
        assertEquals(Dock.FLOATING, edge.dock());
        assertEquals(1000, edge.x());
        assertEquals(1000, edge.y());
        for (int[] size : List.of(new int[] {1580, 900}, new int[] {768, 480})) {
            var clear = new DesktopLayout(size[0], size[1], tool -> hidden(preferences, profile, tool), null);
            var layout = new DesktopLayout(size[0], size[1],
                    tool -> tool == Tool.CHARAKTER ? edge : hidden(preferences, profile, tool), Tool.CHARAKTER);
            var box = layout.tools.get(Tool.CHARAKTER);
            assertEquals(clear.world, layout.world);
            assertTrue(box.x() >= 0);
            assertTrue(box.y() >= layout.toolbar);
            assertTrue(box.x() + box.width() <= size[0] + .1f);
            assertTrue(box.y() + box.height() <= size[1] + .1f);
            float insideX = box.x() + 1;
            float insideY = box.y() + 1;
            assertTrue(clear.hitsWorld(insideX, insideY));
            assertFalse(layout.hitsWorld(insideX, insideY));
            assertEquals(Tool.CHARAKTER, layout.toolAt(insideX, insideY));
            assertTrue(layout.hitsWorld(1, layout.toolbar + 1));

            var collapsed = new DesktopLayout(size[0], size[1],
                    tool -> tool == Tool.CHARAKTER ? edge.withCollapsed(true) : hidden(preferences, profile, tool),
                    Tool.CHARAKTER);
            var title = collapsed.tools.get(Tool.CHARAKTER);
            assertTrue(title.height() < box.height());
            assertEquals(Tool.CHARAKTER, collapsed.toolAt(title.x() + 1, title.y() + 1));
            assertEquals(clear.world, collapsed.world);
        }
    }

    /**
     * Select a member of a shared dock and make the focused floating panel win overlapping hit tests.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/F")
    void groupsDockedToolsAndRoutesOverlappingFloatsToTheFrontTool() {
        var preferences = new DesktopPreferences();
        var profile = new Profile(8121, UUID.randomUUID());
        var group = new DesktopLayout(960, 600, tool -> switch (tool) {
            case CHARAKTER, UMGEBUNG -> preferences.panel(profile, tool).withDock(Dock.LEFT).withGrouped(true);
            default -> hidden(preferences, profile, tool);
        }, Tool.UMGEBUNG);
        assertEquals(1, group.tools.size());
        assertFalse(group.tools.containsKey(Tool.CHARAKTER));
        assertTrue(group.group(Tool.UMGEBUNG).containsAll(List.of(Tool.CHARAKTER, Tool.UMGEBUNG)));
        var active = group.tools.get(Tool.UMGEBUNG);
        assertEquals(Tool.UMGEBUNG, group.toolAt(active.x() + 1, active.y() + 1));
        assertTrue(group.world.x() > 0);

        for (Tool focus : List.of(Tool.CHARAKTER, Tool.UMGEBUNG)) {
            var layout = new DesktopLayout(960, 600, tool -> switch (tool) {
                case CHARAKTER, UMGEBUNG -> preferences.panel(profile, tool).withDock(Dock.FLOATING)
                        .withPosition(0, 0).withOpacity(35);
                default -> hidden(preferences, profile, tool);
            }, focus);
            var floated = layout.tools.get(focus);
            assertEquals(focus, layout.toolAt(floated.x() + 1, floated.y() + 1));
            assertFalse(layout.hitsWorld(floated.x() + 1, floated.y() + 1));
        }
    }

    /**
     * Keep every dock reachable and isolate the world when all tools share a side.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/F")
    void smallWindowRetainsDistinctHitAreasForEveryDockedTool() {
        var preferences = new DesktopPreferences();
        var profile = new Profile(8121, UUID.randomUUID());
        var layout = new DesktopLayout(768, 480,
                tool -> preferences.panel(profile, tool).withDock(Dock.RIGHT), null);
        assertEquals(Tool.values().length, layout.tools.size());
        for (var entry : layout.tools.entrySet()) {
            var box = entry.getValue();
            assertTrue(box.width() > 0);
            assertTrue(box.height() > 0);
            assertEquals(entry.getKey(), layout.toolAt(box.x() + box.width() / 2, box.y() + box.height() / 2));
            assertFalse(layout.hitsWorld(box.x() + box.width() / 2, box.y() + box.height() / 2));
        }
        assertTrue(layout.hitsWorld(layout.world.x() + 1, layout.world.y() + 1));
    }

    /**
     * Restrict character rows to the owned projection and withdraw surroundings with the released scene.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/F")
    void desktopObservationsOnlyUseCurrentConfirmedDetails() {
        var character = VisibleActor.newBuilder().setReference(1).setOwn(true).setName("Eigene Figur")
                .setX(2.5).setY(3.5).setInspection(ActorInspection.newBuilder().setLifePercent(47)).build();
        var stranger = character.toBuilder().setReference(2).setOwn(false).setName("Nora").build();
        var outline = VisibleActor.newBuilder().setObservation(3).setForm("outline").setX(4.5).setY(3.5).build();
        var item = VisibleItem.newBuilder().setId("view-shield").setType("SHIELD").setX(3.5).setY(5.5).build();
        var notPositioned = VisibleItem.newBuilder().setId("view-no-position").setType("Verdeckter Gegenstand").build();
        var terrain = new Terrain(0, 0, 2.5, 3.5, Map.of(), Map.of());
        var scene = new Scene(terrain, Map.of(1L, character, 2L, stranger, 3L, outline),
                Map.of(item.getId(), item, notPositioned.getId(), notPositioned), List.of("privater-schluessel"), 2);

        var characterLines = DesktopObservations.character(character, "Krieger");
        assertTrue(characterLines.stream().anyMatch(line -> line.contains("Eigene Figur")));
        assertTrue(characterLines.stream().anyMatch(line -> line.contains("47")));
        assertTrue(DesktopObservations.character(stranger, "Krieger").isEmpty());
        assertTrue(DesktopObservations.character(null, "Krieger").isEmpty());

        assertEquals(List.of("Nora", "SHIELD", "Umriss", "Unbekanntes Bodenobjekt"),
                DesktopObservations.surroundings(scene));
        assertTrue(DesktopObservations.surroundings(null).isEmpty());
    }

    /**
     * Hide a tool while retaining valid per-type preference values.
     * @param preferences profile store
     * @param profile character and endpoint under test
     * @param tool selected tool
     * @return hidden placement for the selected tool
     */
    private static Panel hidden(DesktopPreferences preferences, Profile profile, Tool tool) {
        return preferences.panel(profile, tool).withDock(Dock.HIDDEN);
    }

    /**
     * Host font rasterization provides actual renderable glyphs without a distributable asset.
     */
    @Test
    @Tag("JADV-232")
    @Tag("JADV-232/C")
    void createsNativeLabelAlphabetFromTheHost() {
        var font = DesktopTypeface.create(assets());
        assertTrue(font.getLineWidth("Kräftig") > 0);
        assertNotNull(font.getCharSet().getCharacter('ä'));
        assertTrue(font.getPage(0).getTextureParam("ColorMap").getTextureValue().getImage().getData(0).remaining() > 0);
    }

    /**
     * Exercise both physical hit zones using the exact rectangles consumed by the native UI.
     * @param layout chosen window dimensions
     * @param target tool that must retain its own input
     */
    private void checkHit(DesktopLayout layout, Tool target) {
        var box = layout.tools.get(target);
        assertFalse(layout.hitsWorld(box.x() + 1, box.y() + 1));
        assertFalse(layout.hitsWorld(layout.world.x() + 1, 0));
        assertTrue(layout.hitsWorld(layout.world.x() + 1, layout.world.y() + 1));
        assertFalse(layout.hitsWorld(layout.world.x() + layout.world.width(), layout.world.y() + 1));
    }

    /** {@return an asset loader for the existing jME unshaded geometry} */
    private static DesktopAssetManager assets() {
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        return assets;
    }
}
