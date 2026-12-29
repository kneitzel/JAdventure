package org.jadv.client.render.scene;

import com.google.protobuf.ByteString;
import com.jme3.anim.AnimComposer;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.math.Vector3f;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.VertexBuffer;
import com.jme3.system.NullRenderer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.session.facade.WorldVisit;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the real world graph without a graphics context or an account. */
@Tag("JADV-149")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
public final class PersonalSceneTest {
    /** Isolated camera and viewport registry. */
    private final RenderManager manager = new RenderManager(new NullRenderer());
    /** Controlled character. */
    private final Hero hero = new Hero(UUID.randomUUID(), "Asta", "human");
    /** Confirmed player with an eastward heading. */
    private final Actor self = new Actor("Asta", 18, 12, 90, "walk", .2, Set.of(), null);
    /** Same public label, distinct observation. */
    private final Actor other = new Actor("Asta", 17, 12, 90, "idle", 0, Set.of(), null, 12, 0);
    /** Shared display without a selection key. */
    private final Actor borrowed = new Actor("Asta", 17, 12, 0, "idle", 0, Set.of(), null, 0, 0, 13);

    /**
     * Construct a complete projection, including an unrelated private piece.
     * @param sequence approved view number
     * @param patch permitted terrain
     * @param ground loose positions
     * @param actors permitted observations
     * @return test release
     */
    public static Play release(long sequence, Patch patch, Map<String, Point> ground, Actor... actors) {
        var types = new java.util.HashMap<String, String>();
        types.put("private", "sword");
        ground.keySet().forEach(id -> types.put(id, "outline"));
        var frame = new Frame(sequence, List.of(actors), ground, types,
                Set.of("private"), "walk", "", "");
        return new Play(null, frame, sequence, 0, List.of(), true, true, sequence, null, patch,
                null, null, null, null, null, List.of());
    }

    /**
     * Apply the usual full-window projection without tools.
     * @param scene scene under test
     * @param width framebuffer width
     * @param height framebuffer height
     * @param hero admitted hero
     * @param play reconstructed view
     */
    private static void show(PersonalScene scene, int width, int height, Hero hero, Play play) {
        var rig = new CameraRig();
        rig.layout(width, height, new Tools.Box(0, 0, width, height));
        var player = WorldVisit.self(hero, play);
        if (player != null) rig.accept(player, play.patch());
        scene.show(width, height, hero, play, rig, play.patch(), Map.of());
    }

    /** The confirmed corpse lies flat for the player and for another personal observation. */
    @Test @Tag("JADV-98") void humanCorpse() {
        try (var scene = new PersonalScene(new DesktopAssetManager(true), manager)) {
            var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
            var ownDead = new Actor("Asta", 18, 12, 90, "dead", .2, Set.of(), null);
            var seenDead = new Actor("Asta", 17, 12, 90, "dead", .2, Set.of(), null, 12, 0);
            show(scene, 800, 600, hero, release(1, null, Map.of(), ownDead, seenDead));
            var own = stage.getChild("Spielfigur");
            var seen = stage.getChild("#12");
            assertEquals(0, own.getLocalRotation().mult(Vector3f.UNIT_Y).y, 0.0001);
            assertEquals(0, seen.getLocalRotation().mult(Vector3f.UNIT_Y).y, 0.0001);
            show(scene, 800, 600, hero, release(2, null, Map.of(), self, other));
            assertSame(own, stage.getChild("Spielfigur"));
            assertSame(seen, stage.getChild("#12"));
            assertEquals(1, own.getLocalRotation().mult(Vector3f.UNIT_Y).y, 0.0001);
            assertEquals(1, seen.getLocalRotation().mult(Vector3f.UNIT_Y).y, 0.0001);
        }
    }

    /** A recognized hostile keeps its own ring before and after selection switches, while its corpse keeps only the body. */
    @Test @Tag("JADV-174") void hostileRing() {
        var rig=new CameraRig();
        rig.layout(800,600,new Tools.Box(0,0,800,600));
        rig.accept(self,null);
        var wolf=new Actor("Wolf",20,12,0,"idle",0,Set.of(),null,18,-1,18,null,"",Map.of(),Map.of(),
                AnimalAppearance.WOLF,new Actor.Inspection(4,100,false));
        var corpse=new Actor("Wolf",20,12,0,"death",.2,Set.of(),null,0,0,18,null,"",Map.of(),Map.of(),
                AnimalAppearance.WOLF,new Actor.Inspection(4,0,false));
        try (var scene=new PersonalScene(new DesktopAssetManager(true),manager)) {
            var stage=(Node)manager.getMainView("Aufenthalt").getScenes().getFirst();
            var recognised=release(1,null,Map.of(),self,other,wolf);
            var poses=recognised.frame().actors();
            scene.show(800,600,hero,recognised,rig,null,Map.of(),poses,null,other.key());
            var ring=stage.getChild("Feindring "+wolf.key());
            assertNotNull(ring);
            assertEquals(new Vector3f(20,0,-12),ring.getLocalTranslation());
            assertEquals(new Vector3f(17,0,-12),stage.getChild("Auswahl").getLocalTranslation());
            var model=stage.getChild(wolf.key());
            scene.show(800,600,hero,recognised,rig,null,Map.of(),poses,null,wolf.key());
            assertSame(ring,stage.getChild("Feindring "+wolf.key()));
            assertEquals(ring.getLocalTranslation(),stage.getChild("Auswahl").getLocalTranslation());
            var defeated=release(2,null,Map.of(),self,other,corpse);
            scene.show(800,600,hero,defeated,rig,null,Map.of(),defeated.frame().actors(),null,wolf.key());
            assertSame(model,stage.getChild(wolf.key()));
            assertNull(ring.getParent());
            assertNull(stage.getChild("Auswahl"));
        }
    }

    /** Two namesakes at one location remain distinct. A lost display key removes only its own marker. */
    @Test void observations() {
        var meadow = manager.createMainView("Meadow", new Camera(640, 480));
        var scene = new PersonalScene(new DesktopAssetManager(true), manager);
        var view = manager.getMainView("Aufenthalt");
        var stage = (Node) view.getScenes().getFirst();
        assertFalse(scene.isUnavailable());
        assertFalse(view.isEnabled());
        assertTrue(view.isClearColor());
        assertTrue(view.isClearDepth());
        show(scene, 800, 600, hero, release(1, null, Map.of("view-3", new Point(15, 11)), other, self, borrowed));
        scene.update();
        assertTrue(view.isEnabled());
        assertEquals(4, stage.getQuantity());
        assertEquals(new Vector3f(15, 0, -11), stage.getChild("ground:view-3").getLocalTranslation());
        assertNull(stage.getChild("ground:private"));
        var personal = stage.getChild("#12");
        var shared = stage.getChild("#13");
        assertNotSame(personal, shared);
        assertEquals(personal.getLocalTranslation(), shared.getLocalTranslation());
        var changed = new Actor("Asta", 16, 11, 0, "idle", 0, Set.of(), null, 12, 0);
        show(scene, 800, 600, hero, release(2, null, Map.of(), self, changed));
        assertNull(shared.getParent());
        assertSame(personal, stage.getChild("#12"));
        assertEquals(new Vector3f(16, 0, -11), personal.getLocalTranslation());
        assertNull(stage.getChild("ground:view-3"));
        show(scene, 800, 600, hero, release(1, null, Map.of(), self, borrowed));
        assertNull(stage.getChild("#13"));
        assertSame(personal, stage.getChild("#12"));
        scene.hide();
        assertFalse(view.isEnabled());
        assertEquals(0, stage.getQuantity());
        show(scene, 800, 600, hero, release(1, null, Map.of(), self, other));
        assertNotSame(personal, stage.getChild("#12"));
        show(scene, 800, 600, hero, release(2, null, Map.of(), borrowed));
        assertFalse(view.isEnabled());
        assertEquals(0, stage.getQuantity());
        scene.close();
        scene.close();
        show(scene, 800, 600, hero, release(3, null, Map.of(), self));
        assertEquals(List.of(meadow), manager.getMainViews());
    }

    /** Camera and heading use world coordinates. No frame rate can move the clock beyond the last release. */
    @Test void followsOnlyConfirmedPlayer() {
        try (var scene = new PersonalScene(new DesktopAssetManager(true), manager)) {
            var view = manager.getMainView("Aufenthalt");
            var stage = (Node) view.getScenes().getFirst();
            var initial = release(1, null, Map.of(), self);
            show(scene, 800, 600, hero, initial);
            scene.update();
            var player = stage.getChild("Spielfigur");
            assertEquals(new Vector3f(18, 0, -12), player.getWorldTranslation());
            assertEquals(1, player.getWorldRotation().mult(Vector3f.UNIT_Z).x, .0001);
            var clocks = new ArrayList<AnimComposer>();
            player.depthFirstTraversal(node -> {
                if (node.getControl(AnimComposer.class) != null) clocks.add(node.getControl(AnimComposer.class));
            });
            var clock = clocks.getFirst();
            assertEquals(.2, clock.getTime(), .0001);
            view.getCamera().resize(1200, 600, false);
            show(scene, 1200, 600, hero, initial);
            scene.update();
            var camera = view.getCamera();
            assertEquals(1200, camera.getWidth());
            assertEquals(2, camera.getFrustumRight() / camera.getFrustumTop(), .0001);
            assertEquals(-Math.sin(Math.toRadians(48)), camera.getDirection().y, .0001);
            assertEquals(.2, clock.getTime(), .0001);
            var stopped = new Actor("Asta", 21, 17, 0, "idle", .05, Set.of(), null);
            show(scene, 1200, 600, hero, release(2, null, Map.of(), stopped));
            scene.update();
            assertEquals(new Vector3f(21, 0, -17), player.getWorldTranslation());
            assertEquals(600, camera.getScreenCoordinates(player.getWorldTranslation()).x, .001);
            assertSame(clock.getAction("idle"), clock.getCurrentAction());
            assertEquals(.05, clock.getTime(), .0001);
            show(scene, 1200, 600, new Hero(UUID.randomUUID(), "Mira", "human"), initial);
            assertFalse(view.isEnabled());
            assertNull(clock.getCurrentAction());
        }
    }

    /** Repeated samples of one sequence move both poses and markers, even on dark terrain. */
    @Test @Tag("JADV-50") @Tag("JADV-51") void movingSelection() {
        var rig = new CameraRig();
        rig.layout(800, 600, new Tools.Box(0, 0, 800, 600));
        var current = release(1, null, Map.of(), self, other);
        var walking = new Actor("Asta", 17.9, 12, 90, "walk", .175, Set.of(), null);
        var observed = new Actor("Asta", 17.1, 12, 90, "idle", 0, Set.of(), null, 12, 0);
        try (var scene = new PersonalScene(new DesktopAssetManager(true), manager)) {
            var view = manager.getMainView("Aufenthalt");
            var stage = (Node) view.getScenes().getFirst();
            rig.accept(walking, null);
            scene.show(800, 600, hero, current, rig, null, Map.of(), List.of(walking, observed),
                    new Point(20, 13), other.key());
            scene.update();
            assertEquals(4, stage.getQuantity());
            var selected = stage.getChild("Auswahl");
            var actor = stage.getChild("#12");
            var goal = stage.getChild("Zielpunkt");
            var player = stage.getChild("Spielfigur");
            assertEquals(new Vector3f(17.9f, 0, -12), player.getWorldTranslation());
            assertEquals(new Vector3f(17.1f, 0, -12), actor.getWorldTranslation());
            assertEquals(actor.getWorldTranslation(), selected.getWorldTranslation());
            assertEquals(new Vector3f(20, 0, -13), goal.getWorldTranslation());
            rig.accept(self, null);
            scene.show(800, 600, hero, current, rig, null, Map.of(), current.frame().actors(),
                    new Point(16, 11), other.key());
            scene.update();
            assertEquals(new Vector3f(18, 0, -12), player.getWorldTranslation());
            assertEquals(new Vector3f(17, 0, -12), actor.getWorldTranslation());
            assertEquals(actor.getWorldTranslation(), selected.getWorldTranslation());
            assertEquals(new Vector3f(16, 0, -11), goal.getWorldTranslation());
            assertNotNull(stage.getChild("Standort"));
            var replacement = release(2, null, Map.of(), self, borrowed);
            scene.show(800, 600, hero, replacement, rig, null, Map.of(), replacement.frame().actors(),
                    null, other.key());
            assertNull(actor.getParent());
            assertNull(selected.getParent());
            assertNull(goal.getParent());
            assertNotNull(stage.getChild("#13"));
            scene.show(800, 600, hero, replacement, rig, null, Map.of(), current.frame().actors(),
                    new Point(20, 13), other.key());
            assertFalse(view.isEnabled());
            assertEquals(0, stage.getQuantity());
        }
    }

    /** Crop padding and unknown cells. Replacing the same patch with darkness removes the previous mesh. */
    @Test void approvedGroundOnly() {
        var cells = "?".repeat(Patch.SIDE * Patch.SIDE);
        int index = 12 * Patch.SIDE + 17;
        var memory = new java.util.BitSet();
        memory.set(index + 1);
        var patch = new Patch(0, 0, cells.substring(0, index) + "~w" + cells.substring(index + 2),
                ByteString.copyFrom(memory.toByteArray()), 19, 20);
        try (var scene = new PersonalScene(new DesktopAssetManager(true), manager)) {
            var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
            show(scene, 800, 600, hero, release(1, patch, Map.of(), self));
            var floor = (Geometry) ((Node) stage.getChild("Boden")).getChild(0);
            assertEquals(8, floor.getMesh().getTriangleCount());
            var colors = floor.getMesh().getFloatBuffer(VertexBuffer.Type.Color);
            assertNotEquals(colors.get(0), colors.get(1));
            int grey = colors.limit() / 2;
            assertEquals(colors.get(grey), colors.get(grey + 1));
            assertEquals(colors.get(grey), colors.get(grey + 2));
            show(scene, 800, 600, hero, release(2, new Patch(0, 0, cells, ByteString.EMPTY, 19, 20), Map.of(), self));
            assertNull(stage.getChild("Boden"));
            assertNull(floor.getParent());
        }
    }

    /** A missing asset must leave the account UI usable. */
    @Test void unavailable() {
        try (var scene = new PersonalScene(new DesktopAssetManager(false), manager)) {
            show(scene, 800, 600, hero, release(1, null, Map.of(), self));
            scene.update();
            assertTrue(scene.isUnavailable());
            assertTrue(manager.getMainViews().isEmpty());
        }
    }
}
