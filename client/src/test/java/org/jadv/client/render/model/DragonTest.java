package org.jadv.client.render.model;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.math.Vector3f;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.system.NullRenderer;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.combat.TargetMap;
import org.jadv.client.combat.Targets;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.workspace.VisitPanel;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.client.render.scene.PersonalSceneTest.release;
import static org.junit.jupiter.api.Assertions.*;

/** The real wing rig follows one release, even when a phase is already in progress. */
@Tag("JADV-11") @Tag("JADV-18") @Tag("JADV-49") @Tag("JADV-97")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class DragonTest {
    /** Common cache to detect accidental coupling. */
    private final DesktopAssetManager assets = new DesktopAssetManager(true);
    /** A player can have the same name as the local hatchling. */
    private final Actor self = new Actor("Drache", 17, 15, 0, "walk", .2, Set.of(), null);

    /** Create an observation at the player's ground position.
     * @param action approved phase
     * @param elapsed phase age
     * @return selectable account dragon
     */
    private static Actor pose(String action, double elapsed) {
        return new Actor(Game.ACCOUNT_DRAGON, 17, 15, 0, action, elapsed, Set.of(), null, 2, -1);
    }

    /** Sample without advancing the render clock.
     * @param dragon isolated instance
     * @param actor current display pose
     */
    private static void show(Dragon dragon, Actor actor) {
        dragon.pose(actor);
        dragon.model().updateLogicalState(0);
        dragon.model().updateGeometricState();
    }

    /** A new observer must see the same folds, head and sparks as a continuous observer.
     * @throws IOException for missing game art
     */
    @Test void reentry() throws IOException {
        var retained = Dragon.load(new Models(assets));
        var fresh = Dragon.load(new Models(assets));
        show(retained, pose("walk", .25));
        show(retained, pose("run", .15));
        show(retained, pose("fly", 8.5));
        assertEquals(2.4f, retained.figure().model().getLocalTranslation().y);
        show(retained, pose("land", .2));
        show(fresh, pose("land", .2));
        assertEquals(1.2f, retained.figure().model().getLocalTranslation().y);
        assertEquals(fresh.figure().skin().getArmature().getJoint("wing.L").getModelTransform(),
                retained.figure().skin().getArmature().getJoint("wing.L").getModelTransform());
        show(retained, pose("fire", 1.5));
        var entry = Dragon.load(new Models(assets));
        show(entry, new Actor("Drache", 11, 12, 0, "fire", 1.5, Set.of(), null));
        assertEquals(1.5, entry.figure().clock().getTime());
        var first = (Node) retained.model().getChild("Funken");
        var second = (Node) entry.model().getChild("Funken");
        assertNotSame(first, second);
        assertTrue(second.getWorldTranslation().z > .7f, second.getWorldTranslation()::toString);
        assertTrue(second.getWorldRotation().mult(Vector3f.UNIT_Y).z > .85f);
        for (int i = 0; i < first.getQuantity(); i++) {
            assertEquals(first.getChild(i).getWorldTransform(), second.getChild(i).getWorldTransform());
        }
        show(retained, pose("fire", 4.5));
        assertEquals(Spatial.CullHint.Always, first.getCullHint());
        assertNotEquals(Spatial.CullHint.Always, second.getCullHint());
        assertEquals(Spatial.CullHint.Always, entry.model().getChild("Biss").getCullHint());
        show(retained, pose("attack", .2));
        assertEquals(Spatial.CullHint.Always, first.getCullHint());
        assertNotEquals(Spatial.CullHint.Always, retained.model().getChild("Biss").getCullHint());
        show(retained, pose("attack", .4));
        assertEquals(Spatial.CullHint.Always, retained.model().getChild("Biss").getCullHint());
    }

    /** Correct the pose after a gap, reject a stale flight and remove the entire plume on sight loss. */
    @Test void correction() {
        var manager = new RenderManager(new NullRenderer());
        var hero = new Hero(UUID.randomUUID(), self.name(), "human");
        var camera = new CameraRig();
        camera.layout(900, 600, new Tools.Box(0, 0, 900, 600));
        camera.accept(self, null);
        assertFalse(Dragon.visible(self));
        assertTrue(Dragon.visible(new Actor("Drache · 7", 1, 1, 0, "run", .1, Set.of(), null, 0, 0, 7)));
        try (var scene = new PersonalScene(assets, manager)) {
            var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
            var flight = release(4, null, Map.of(), self, pose("fly", 3.2));
            scene.show(900, 600, hero, flight, camera, null, Map.of());
            scene.update();
            var body = (Node) stage.getChild("#2");
            assertEquals(2.4f, body.getChild(0).getWorldTranslation().y);
            var landing = release(9, null, Map.of(), self, pose("land", .2));
            scene.show(900, 600, hero, landing, camera, null, Map.of());
            scene.show(900, 600, hero, flight, camera, null, Map.of());
            scene.update();
            assertEquals(1.2f, body.getChild(0).getWorldTranslation().y);
            var fire = release(54, null, Map.of(), self, pose("fire", 1.5));
            scene.show(900, 600, hero, fire, camera, null, Map.of());
            scene.update();
            assertNotEquals(Spatial.CullHint.Always, stage.getChild("Funken").getCullHint());
            var outline = new Actor("Gestalt · 3", 17, 15, 0, "idle", 0, Set.of(), null, 3, 0);
            scene.show(900, 600, hero, release(55, null, Map.of(), self, outline), camera, null, Map.of());
            scene.update();
            assertNull(body.getParent());
            assertNotNull(stage.getChild("#3"));
            assertNull(stage.getChild("Funken"));
            assertNull(stage.getChild("Biss"));
        }
    }

    /** A visible flight overlaps the player without changing either actor's ground position. */
    @Test void overlap() {
        var camera = new CameraRig();
        camera.layout(900, 600, new Tools.Box(0, 0, 900, 600));
        camera.accept(self, null);
        var targets = new Targets(self.name());
        var actors = List.of(self, pose("fly", 3));
        targets.update(actors);
        var map = TargetMap.project(actors, targets, camera);
        var chest = camera.screen(17, 15, 3.4);
        var hits = map.choices((int) chest.x(), (int) chest.y());
        assertEquals(List.of(self.key(), "#2"), hits.stream().map(hit -> hit.row().key()).toList());
        assertTrue(map.groups().getFirst().bodies().getLast().contains((int) chest.x(), (int) chest.y()));
        var attack = TargetMap.project(List.of(self, pose("attack", .2)), targets, camera);
        var fire = TargetMap.project(List.of(self, pose("fire", 1.5)), targets, camera);
        assertTrue(attack.groups().getFirst().caption().contains("Biss"));
        assertFalse(fire.groups().getFirst().caption().contains("Biss"));
        assertTrue(fire.groups().getFirst().caption().contains("Feuer (harmlos)"));
        assertEquals("Biss!", VisitPanel.warning(List.of(self, pose("attack", .2))));
        assertEquals("Feuer · harmlos", VisitPanel.warning(List.of(self, pose("fire", 1.5))));
        assertEquals("", VisitPanel.warning(List.of(self)));
    }
}
