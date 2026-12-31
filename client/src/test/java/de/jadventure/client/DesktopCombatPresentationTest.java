package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.font.BitmapText;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.math.Vector3f;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.NullRenderer;
import de.jadventure.client.DesktopCombatPresentation.Row;
import de.jadventure.client.DesktopCombatState.Event;
import de.jadventure.client.DesktopCombatState.Kind;
import de.jadventure.client.DesktopLayout.Box;
import de.jadventure.client.DesktopPreferences.Dock;
import de.jadventure.client.DesktopPreferences.Tool;
import de.jadventure.client.view.PersonalViewScene;
import de.jadventure.client.view.PersonalViewState;
import de.jadventure.facade.game.client.protocol.ActorGesture;
import de.jadventure.facade.game.client.protocol.ActorInspection;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.PendingCombatAction;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify the native labels, filters and target markers derived from confirmed combat.
 *
 * <p>Synthetic confirmed frames distinguish the player's status from details released
 * for the selected actor. The headless layout fixture exercises the rendered log
 * filter control and checks that old boss markers and warnings disappear on sight loss.</p>
 */
class DesktopCombatPresentationTest {
    /** Match the native state to the exact pending action, clear it on confirmation and gate revival by server step. */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-232/R")
    void activeWarningsAndRevivalFollowConfirmedCombatFrames() {
        var state = CombatState.newBuilder().setHealth(20).setHealthLimit(100)
                .setResource("MANA").setAvailable(12).setCapacity(20).setLocked(true)
                .addPendingActions(PendingCombatAction.newBuilder().setOrderId("private-order")
                        .setTechnique("combat-action:fireball").setDueStep(42)).build();
        assertEquals(List.of("Wenig Leben", "Vorbereitet: Feuerball · Schritt 42", "Leben 20/100", "Mana 12/20", "Im Kampf"),
                labels(DesktopCombatPresentation.status(state)));
        assertEquals(List.of("Wenig Leben", "Leben 20/100", "Mana 12/20", "Im Kampf"),
                labels(DesktopCombatPresentation.status(state.toBuilder().clearPendingActions().build())));
        assertTrue(DesktopCombatPresentation.status(CombatState.getDefaultInstance()).isEmpty());

        var death = state.toBuilder().setHealth(0).setRevivalOffer("exact-offer").setRevivalStep(100).setStep(99)
                .clearPendingActions();
        assertFalse(DesktopCombatState.revivalAvailable(death.build()));
        assertFalse(DesktopCombatState.revivalAvailable(death.setStep(100).setLocked(false).build()));
        assertFalse(DesktopCombatState.revivalAvailable(death.setRevivalReady(false).build()));
        assertTrue(DesktopCombatState.revivalAvailable(death.setRevivalReady(true).build()));
        assertFalse(DesktopCombatState.revivalAvailable(death.clearRevivalOffer().build()));
    }

    /** Withdraw every target hint when an actor becomes anonymous, including a previously visible boss. */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-232/R")
    void showsTheActualAttackAndBossOnlyForAnIdentifiedCurrentTarget() {
        var boss = VisibleActor.newBuilder().setReference(3).setName("Drache").setBossAttemptActive(true)
                .setAnimation("FLYING").setInspection(ActorInspection.newBuilder().setAttackDecision("ACCEPTED")
                        .setAttackRange(3)).build();
        assertTrue(DesktopCombatPresentation.canAttack(boss));
        assertEquals(List.of("Drache", "Bossversuch aktiv", "Ziel in Reichweite", "Reichweite: 3 Felder", "Fliegt"),
                labels(DesktopCombatPresentation.target(boss, false)));
        var distant = boss.toBuilder().setInspection(boss.getInspection().toBuilder().setAttackDecision("RANGE")
                .setAttackProtected(true)).build();
        assertFalse(DesktopCombatPresentation.canAttack(distant));
        assertEquals(List.of("Drache", "Bossversuch aktiv", "Außer Reichweite", "Ziel unter Schutz", "Reichweite: 3 Felder", "Fliegt"),
                labels(DesktopCombatPresentation.target(distant, false)));
        var outline = distant.toBuilder().clearReference().setObservation(8).build();
        assertFalse(DesktopCombatPresentation.canAttack(outline));
        assertEquals(List.of("Ziel entzogen. Neu wählen."), labels(DesktopCombatPresentation.target(outline, true)));
        assertEquals(List.of("Kein Ziel gewählt"), labels(DesktopCombatPresentation.target(null, false)));
    }

    /** Keep a bite warning only with its current identified target and distinguish it from fire and upper-body poses. */
    @Test
    @Tag("JADV-245")
    @Tag("JADV-232/U")
    void dropsConfirmedBiteWarningsOnSightLoss() {
        var dragon = VisibleActor.newBuilder().setReference(3).setName("Drache").setForm("npc").setAnimal("dragon");
        assertEquals(new Row("Feuergeste", false), DesktopCombatPresentation.target(dragon.setAnimation("FIRE").build(), false)
                .getLast());
        assertEquals(new Row("Beißt", true), DesktopCombatPresentation.target(dragon.setAnimation("BITE").build(), false)
                .getLast());
        var anonymous = dragon.clearReference().setObservation(12).clearName().build();
        assertEquals(List.of(new Row("Ziel entzogen. Neu wählen.", true)), DesktopCombatPresentation.target(anonymous, true));
        var player = VisibleActor.newBuilder().setReference(4).setName("West").setForm("player").setAnimation("WALK")
                .setGesture(ActorGesture.newBuilder().setKind(ActorGesture.Kind.BLOCK).setDuration(.20)).build();
        assertEquals(List.of("West", "Unterwegs", "Blockt"), labels(DesktopCombatPresentation.target(player, false)));
    }

    /** Follow the exact personally visible boss in the scene and clear its ring after reset, anonymity or withdrawal. */
    @Test
    @Tag("JADV-227")
    @Tag("JADV-232/R")
    void marksOnlyTheCurrentIdentifiedBossAtItsConfirmedPosition() {
        var root = new Node("test boss world");
        var renderer = new PersonalViewScene(root, assets());
        var visible = (Node) root.getChild("personal-view");
        var ground = Map.of(ViewWire.pair(2, 1), (int) '.', ViewWire.pair(2, 2), (int) '.');
        var terrain = new PersonalViewState.Terrain(0, ViewWire.pair(5, 5), 1.5, 1.5, ground, ground);
        var boss = VisibleActor.newBuilder().setReference(3).setForm("npc").setName("Drache").setAnimal("dragon")
                .setX(2.5).setY(1.5).setBossAttemptActive(true).build();
        renderer.render(bossFrame(terrain, boss));
        assertNotNull(visible.getChild("boss-attempt"));
        assertEquals(new Vector3f(2.5f, .058f, -1.5f), visible.getChild("boss-attempt").getLocalTranslation());
        renderer.render(bossFrame(terrain, boss.toBuilder().setY(2.5).build()));
        assertEquals(new Vector3f(2.5f, .058f, -2.5f), visible.getChild("boss-attempt").getLocalTranslation());
        renderer.render(bossFrame(terrain, boss.toBuilder().clearBossAttemptActive().build()));
        assertNull(visible.getChild("boss-attempt"));
        renderer.render(bossFrame(terrain, boss.toBuilder().clearReference().setObservation(8).setForm("outline").build()));
        assertNull(visible.getChild("boss-attempt"));
        renderer.render(bossFrame(terrain, boss));
        renderer.render(Optional.empty());
        assertNull(visible.getChild("boss-attempt"));
    }

    /**
     * Create one confirmed scene for the procedural world marker fixture.
     * @param terrain personally released ground
     * @param actor exact identified boss or replacement appearance
     * @return renderable scene with the supplied current actor
     */
    private static Optional<PersonalViewState.Scene> bossFrame(PersonalViewState.Terrain terrain, VisibleActor actor) {
        return Optional.of(new PersonalViewState.Scene(terrain, Map.of(ViewWire.actorKey(actor), actor), Map.of(), List.of(), 0));
    }

    /**
     * Render and use the registered native filter controls at the ordinary dock size, with no screen window.
     * @param temporary separate preferences directory for this render-only test
     * @throws Exception if the UI fixture or temporary profile cannot be accessed
     */
    @Test
    @Tag("JADV-232/R")
    void filtersConfirmedCombatFeedbackUsingTheRenderedDockControl(@TempDir Path temporary) throws Exception {
        var gui = new Node("test gui");
        var layout = new DesktopLayout(960, 600, tool -> switch (tool) {
            case ZIEL, GRUPPE, EREIGNISSE -> Dock.LEFT;
            case CHAT -> Dock.BOTTOM;
            default -> Dock.HIDDEN;
        });
        var panel = layout.tools.get(Tool.EREIGNISSE);
        try (var desktop = new NativeDesktop(assets(), gui, new Node("test world"), new RenderManager(new NullRenderer()),
                new CameraRig(), 0, 8790, temporary.resolve("desktop.properties"))) {
            var owner = NativeDesktop.class;
            var cachedLayout = owner.getDeclaredField("layout");
            cachedLayout.setAccessible(true);
            cachedLayout.set(desktop, layout);
            var renderLog = owner.getDeclaredMethod("combatEvents", Box.class, List.class);
            renderLog.setAccessible(true);
            var press = owner.getDeclaredMethod("pressControl", float.class, float.class, Tool.class, boolean.class);
            press.setAccessible(true);
            var overlay = (Node) gui.getChild("native-desktop");
            var events = List.of(new Event(Kind.HIT, "hit", "combat-action:attack", 12, "ACCEPTED", 8),
                    new Event(Kind.HEAL, "heal", "combat-action:heal", 11, "ACCEPTED", 3));
            renderLog.invoke(desktop, panel, events);
            assertEquals(List.of("<", ">", "Alle", "Treffer: 8 Schaden", "Heilung: 3 Leben"), rendered(overlay));
            float right = panel.x() + panel.width() - 17 * layout.scale;
            float top = panel.y() + 46 * layout.scale;
            assertTrue(panel.contains(right, top));
            for (int i = 0; i < 3; i++) {
                assertEquals(true, press.invoke(desktop, right, top, null, false));
            }
            overlay.detachAllChildren();
            renderLog.invoke(desktop, panel, events);
            assertEquals(List.of("<", ">", "Treffer", "Treffer: 8 Schaden"), rendered(overlay));
        }
    }

    /** {@return original jME test loader for unshaded materials and glyphs} */
    private static DesktopAssetManager assets() {
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        return assets;
    }

    /**
     * List only label text from the offscreen native renderer.
     * @param overlay rendered panel content
     * @return text in the inserted panel order
     */
    private static List<String> rendered(Node overlay) {
        return overlay.getChildren().stream().filter(BitmapText.class::isInstance).map(BitmapText.class::cast)
                .map(BitmapText::getText).toList();
    }

    /**
     * Extract formatted content independently of warning emphasis.
     * @param rows authorized presentation rows
     * @return text in its visible order
     */
    private static List<String> labels(List<Row> rows) {
        return rows.stream().map(Row::text).toList();
    }
}
