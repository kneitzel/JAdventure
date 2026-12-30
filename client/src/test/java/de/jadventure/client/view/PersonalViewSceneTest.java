package de.jadventure.client.view;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import de.jadventure.facade.game.client.protocol.ActorGesture;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisualEquipment;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify actor pose and identity in independently released personal scenes.
 *
 * <p>Apply confirmed phases to early and late observers, then replace the detail
 * of one release. Check that equipment changes retain the correct gait and grip,
 * and that each dragon phase uses its own confirmed epoch without opening a window.</p>
 */
@Tag("JADV-232")
@Tag("JADV-232/U")
final class PersonalViewSceneTest {
    /** Create an independent scene test for Jupiter. */
    PersonalViewSceneTest() { }

    /** A delayed observer and both visible detail levels agree about the airborne phase and confirmed position. */
    @Test
    void sharesTheConfirmedPhaseAcrossLateEntryAndPersonalDetailChanges() {
        var earlyRoot = new Node("early world");
        var lateRoot = new Node("late world");
        var early = renderer(earlyRoot);
        var late = renderer(lateRoot);
        var identified = dragon(6, "FLYING", 16, 0).build();
        early.render(view(16, identified));
        early.animate(.10, 0);
        early.select(identified);
        assertNotNull(earlyRoot.getChild("selection"));

        // Unchanged actor rows can be omitted from a delta. The next frame still confirms its area clock.
        early.render(view(20, identified));
        var earlyModel = model(earlyRoot, 6);
        var lateActor = identified.toBuilder().setReference(45).setElapsed(.20).build();
        late.animate(34, 0);
        late.render(view(20, lateActor));
        assertSamePose(earlyModel, model(lateRoot, 45));
        assertNotNull(earlyModel.getChild("dragon-crest"));

        var animal = identified.toBuilder().clearReference().setObservation(75).clearName().setElapsed(.20).build();
        early.render(view(20, animal));
        var anonymous = model(earlyRoot, 75);
        assertNull(earlyRoot.getChild("actor:6"));
        assertNull(earlyRoot.getChild("selection"));
        assertNull(anonymous.getChild("dragon-crest"));
        assertSamePose(anonymous, model(lateRoot, 45));
        assertEquals(new Vector3f(2.5f, 0, -1.5f), anonymous.getParent().getLocalTranslation());

        var outline = animal.toBuilder().setObservation(76).setForm("outline").clearAnimal().clearAnimation()
                .clearAnimationStartStep().clearElapsed().build();
        early.render(view(21, outline));
        assertNull(earlyRoot.getChild("actor:75"));
        assertNotNull(model(earlyRoot, 76).getChild("silhouette"));
        assertTrue(early.targets(2.5, 1.5).isEmpty());
        early.render(Optional.empty());
        assertNull(earlyRoot.getChild("actor:76"));
        assertNotNull(model(lateRoot, 45));
    }

    /** Geometry and independently clocked combat actions never reset the current gait or reapply an old grant. */
    @Test
    @Tag("JADV-219")
    void preservesGaitAndGripAcrossAnEquipmentChangeAndConfirmedGestures() {
        var root = new Node("gait world");
        var scene = renderer(root);
        var player = VisibleActor.newBuilder().setForm("player").setName("West").setReference(8)
                .setRace("orc").setBody("female").setX(1.5).setY(1.5)
                .setAnimation("WALK").setAnimationStartStep(30).setElapsed(.10).build();
        scene.render(view(32, player));
        scene.animate(.15, 0);
        Node original = model(root, 8);
        var holder = original.getParent();
        Quaternion stride = original.getChild("left-leg").getLocalRotation().clone();
        Quaternion swing = original.getChild("right-arm").getLocalRotation().clone();

        var staff = VisualEquipment.newBuilder().setKind("TWO_HANDED").setModelForm("STAFF")
                .addAllSlots(List.of("MAIN", "OFF")).build();
        var dressed = player.toBuilder().addVisualEquipment(staff).build();
        scene.render(view(32, dressed));
        var replacement = model(root, 8);
        assertSame(holder, replacement.getParent());
        assertNotSame(original, replacement);
        assertNull(original.getParent());
        assertEquals(stride, replacement.getChild("left-leg").getLocalRotation());
        assertNotNull(replacement.getChild("equipment-MAIN-OFF"));
        assertNotEquals(swing, replacement.getChild("right-arm").getLocalRotation());

        var attack = ActorGesture.newBuilder().setKind(ActorGesture.Kind.ATTACK).setStartStep(32)
                .setElapsed(.10).setDuration(.30);
        Quaternion armedSwing = replacement.getChild("right-arm").getLocalRotation().clone();
        scene.render(view(34, dressed.toBuilder().setX(2.5).setGesture(attack).build()));
        assertSame(replacement, model(root, 8));
        assertEquals(stride, replacement.getChild("left-leg").getLocalRotation());
        assertNotEquals(armedSwing, replacement.getChild("right-arm").getLocalRotation());
        assertEquals(new Vector3f(2.5f, 0, -1.5f), holder.getLocalTranslation());

        var block = attack.setKind(ActorGesture.Kind.BLOCK).setStartStep(33).setElapsed(.05).setDuration(.20);
        Quaternion neutralLeft = replacement.getChild("left-arm").getLocalRotation().clone();
        scene.render(view(34, dressed.toBuilder().setX(2.5).setGesture(block).build()));
        assertEquals(stride, replacement.getChild("left-leg").getLocalRotation());
        assertNotEquals(neutralLeft, replacement.getChild("left-arm").getLocalRotation());
        scene.render(view(34, dressed.toBuilder().setX(2.5).build()));
        assertEquals(neutralLeft, replacement.getChild("left-arm").getLocalRotation());
        assertEquals(armedSwing, replacement.getChild("right-arm").getLocalRotation());
        assertEquals(stride, replacement.getChild("left-leg").getLocalRotation());
    }

    /** Land from flight at confirmed ground coordinates, keep fire stationary, and remove it for a confirmed bite. */
    @Test
    void playsEveryDragonPhaseFromItsOwnConfirmedEpoch() {
        var root = new Node("dragon world");
        var scene = renderer(root);
        scene.render(view(22, dragon(5, "PATROL", 20, .10).build()));
        var body = model(root, 5);
        Quaternion walking = body.getChild("left-leg").getLocalRotation().clone();
        assertNotEquals(new Quaternion(), walking);
        assertEquals(0, body.getLocalTranslation().y);
        scene.render(view(25, dragon(5, "CHASING", 23, .10).build()));
        assertNotEquals(walking, body.getChild("left-leg").getLocalRotation());

        scene.render(view(29, dragon(5, "FLYING", 26, .15).build()));
        float airborne = body.getLocalTranslation().y;
        assertTrue(airborne > 0);
        scene.render(view(31, dragon(5, "LANDING", 30, .05).setAnimationDuration(.20).build()));
        assertTrue(body.getLocalTranslation().y < airborne && body.getLocalTranslation().y > 0);
        scene.animate(1, 0);
        assertEquals(0, body.getLocalTranslation().y);
        assertEquals(new Quaternion(), body.getChild("left-wing").getLocalRotation());

        var fire = dragon(5, "FIRE", 34, .05).setAnimationDuration(.20);
        scene.render(view(35, fire.build()));
        assertEquals(Spatial.CullHint.Inherit, body.getChild("fire").getLocalCullHint());
        assertEquals(0, body.getLocalTranslation().y);
        var original = body.getParent().getLocalTranslation().clone();
        scene.render(view(38, dragon(5, "BITE", 36, .10).setAnimationDuration(.30).build()));
        assertEquals(Spatial.CullHint.Always, body.getChild("fire").getLocalCullHint());
        assertNotEquals(new Quaternion(), body.getChild("dragon-jaw").getLocalRotation());
        assertEquals(original, body.getParent().getLocalTranslation());
        scene.animate(2, 0);
        assertEquals(new Quaternion(), body.getChild("dragon-jaw").getLocalRotation());
        assertEquals(original, body.getParent().getLocalTranslation());
    }

    /**
     * Compare the common pose and facing between two different personal appearance keys.
     * @param first earlier or less detailed dragon
     * @param second newly observed or more detailed dragon
     */
    private static void assertSamePose(Node first, Node second) {
        assertEquals(first.getParent().getLocalRotation(), second.getParent().getLocalRotation());
        assertEquals(first.getLocalTranslation(), second.getLocalTranslation());
        assertEquals(first.getChild("left-wing").getLocalRotation(), second.getChild("left-wing").getLocalRotation());
        assertEquals(first.getChild("right-wing").getLocalRotation(), second.getChild("right-wing").getLocalRotation());
    }

    /**
     * Create a headless world renderer using the packaged unshaded materials.
     * @param root isolated scene root for the observer
     * @return renderer with no active personal scene
     */
    private static PersonalViewScene renderer(Node root) {
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        return new PersonalViewScene(root, assets);
    }

    /**
     * Build one authorized dragon appearance on the fixed synthetic terrain.
     * @param key exact personal actor reference
     * @param phase confirmed animation phase
     * @param start phase start in simulation steps
     * @param elapsed phase age in seconds at the current area step
     * @return generated appearance builder
     */
    private static VisibleActor.Builder dragon(long key, String phase, long start, double elapsed) {
        return VisibleActor.newBuilder().setForm("npc").setAnimal("dragon").setReference(key).setName("Drache")
                .setX(2.5).setY(1.5).setHeading(.5).setAnimation(phase).setAnimationStartStep(start).setElapsed(elapsed);
    }

    /**
     * Build one complete test scene from the current authorized appearances and clock.
     * @param tick confirmed area step
     * @param actors currently visible appearances
     * @return scene accepted by a single renderer
     */
    private static Optional<PersonalViewState.Scene> view(long tick, VisibleActor... actors) {
        var tiles = Map.of(ViewWire.pair(1, 1), (int) '.', ViewWire.pair(2, 1), (int) '.');
        var terrain = new PersonalViewState.Terrain(0, ViewWire.pair(3, 3), 1.5, 1.5, tiles, tiles);
        var figures = Arrays.stream(actors).collect(Collectors.toMap(ViewWire::actorKey, actor -> actor));
        return Optional.of(new PersonalViewState.Scene(terrain, figures, Map.of(), List.of(), 0, tick));
    }

    /**
     * Find the replaceable body below one personal actor's stable holder.
     * @param root isolated desktop renderer root
     * @param key reference or anonymous observation as currently granted
     * @return animated model, without the actor holder's position
     */
    private static Node model(Node root, long key) {
        return (Node) ((Node) root.getChild("actor:" + key)).getChild(0);
    }
}
