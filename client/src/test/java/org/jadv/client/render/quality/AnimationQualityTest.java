package org.jadv.client.render.quality;

import com.jme3.anim.AnimComposer;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import com.jme3.system.NullRenderer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.exploration.Movement;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.workspace.VisitPanel;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Functional pose scheduler and scene checks driven entirely by artificial times. */
@Tag("JADV-10") @Tag("JADV-11") @Tag("JADV-12") @Tag("JADV-13")
@Tag("JADV-51") @Tag("JADV-97") @Tag("JADV-149")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class AnimationQualityTest {
    /** Actor held constant to keep the camera independent of the test clock. */
    private static final Actor OWN = new Actor("Asta", 18, 12, 0, "idle", 0, Set.of(), null);
    /** Client's verified artwork, shared by isolated scenes for these tests. */
    private final Models models = new Models(new DesktopAssetManager(true));

    /** Keep one independent local animation setting, with an explicit default on missing or bad input.
     * @param folder disposable test directory
     * @throws IOException if the test profile cannot be written
     */
    @Test void preference(@TempDir Path folder) throws IOException {
        var file = folder.resolve("animation-quality.txt");
        var model = folder.resolve("model-quality.txt");
        assertEquals(AnimationQuality.BALANCED, AnimationQuality.read(file));
        ModelQuality.HIGH.save(model);
        AnimationQuality.SIMPLE.save(file);
        assertEquals(AnimationQuality.SIMPLE, AnimationQuality.read(file));
        assertEquals(ModelQuality.HIGH, ModelQuality.read(model));
        assertEquals(AnimationQuality.HIGH, AnimationQuality.SIMPLE.next());
        Files.writeString(file, "SIMPLE\nHIGH");
        assertEquals(AnimationQuality.BALANCED, AnimationQuality.read(file));
    }

    /** Test exact budget boundaries and immediate sampling of a restart, selection and new key. */
    @Test void cadence() {
        for (int rate : new int[]{60, 30, 15}) {
            long interval = 1_000_000_000L / rate;
            var timing = new PoseTiming();
            assertTrue(timing.due(actor(2, 24, "run", 0), "run", rate, false, 0));
            for (int step = 1; step <= rate; step++) {
                long time = step * interval;
                var next = actor(2, 24, "run", time / 1e9);
                assertFalse(timing.due(next, "run", rate, false, time - 1));
                assertTrue(timing.due(next, "run", rate, false, time));
                assertFalse(timing.due(next, "run", rate, false, time));
            }
        }
        var timing = new PoseTiming();
        assertTrue(timing.due(actor(2, 24, "attack", .1), "attack", 15, false, 0));
        assertFalse(timing.due(actor(2, 24, "attack", .5), "attack", 15, false, 1));
        assertTrue(timing.due(actor(2, 24, "attack", .2), "attack", 15, false, 2));
        assertTrue(timing.due(actor(2, 24, "attack", .25), "attack", 60, true, 3));
        assertFalse(timing.due(actor(2, 24, "attack", .25), "attack", 60, true, 4));
        assertTrue(timing.due(actor(2, 24, "block", .05), "block", 60, true, 5));
        assertTrue(timing.due(actor(3, 24, "block", .08), "block", 15, false, 6));
    }

    /** All profiles draw identical interpolated movement but apply different numbers of skeleton poses. */
    @Test void movementAndSamples() {
        long[] expectedSamples = {5, 4, 3};
        int index = 0;
        for (var profile : AnimationQuality.values()) {
            var renderer = new RenderManager(new NullRenderer());
            var now = new AtomicLong();
            var view = camera();
            var motion = new Movement();
            var owner = new Hero(UUID.randomUUID(), OWN.name(), "human");
            try (var scene = new PersonalScene(models, renderer, now::get)) {
                scene.animationQuality(profile);
                frame(scene, owner, view, motion, now, release(1, 0, actor(2, 23.7, "attack", .2)), "");
                var person = stage(renderer).getChild("#2");
                var clock = composer(person);
                assertEquals(.2, clock.getTime(), 1e-8);
                var next = release(2, 1, actor(2, 23.9, "attack", .25));
                for (int step = 0; step < 5; step++) {
                    now.set(1_000_000L + step * 17_000_000L);
                    frame(scene, owner, view, motion, now, next, "");
                    double fraction = Math.min(1, step * 17 / 50.0);
                    assertEquals(23.7 + .2 * fraction, person.getWorldTranslation().x, .00001);
                    assertTrue(clock.getTime() <= .2 + .05 * fraction + 1e-9);
                }
                assertEquals(6, scene.frameCount());
                assertEquals(expectedSamples[index++], scene.poseCount(), profile.name());
                assertEquals(.25, clock.getTime(), 1e-8);
                now.incrementAndGet();
                frame(scene, owner, view, motion, now, release(3, 2, actor(2, 23.9, "block", .05)), "");
                assertEquals(.05, clock.getTime(), 1e-8);
                assertSame(clock.getAction("block"), clock.getCurrentAction());
            }
        }
    }

    /** Off-screen, removed and replacement actors cannot carry an older sampled phase. */
    @Test void visibility() {
        var renderer = new RenderManager(new NullRenderer());
        var now = new AtomicLong();
        var view = camera();
        view.accept(OWN, new Patch(0, 0, "?".repeat(Patch.SIDE * Patch.SIDE)));
        var motion = new Movement();
        var owner = new Hero(UUID.randomUUID(), OWN.name(), "human");
        try (var scene = new PersonalScene(models, renderer, now::get)) {
            frame(scene, owner, view, motion, now, release(1, 0, actor(2, 24, "walk", .2)), "");
            var person = stage(renderer).getChild("#2");
            assertEquals(2, scene.poseCount());
            view.pan(60, 0);
            now.incrementAndGet();
            var hidden = release(2, 0, actor(2, 24, "walk", .6));
            frame(scene, owner, view, motion, now, hidden, "");
            assertEquals(2, scene.poseCount());
            assertEquals(.2, composer(person).getTime(), 1e-8);
            view.centrePlayer();
            now.incrementAndGet();
            frame(scene, owner, view, motion, now, hidden, "#2");
            assertSame(person, stage(renderer).getChild("#2"));
            assertEquals(4, scene.poseCount());
            assertEquals(.6, composer(person).getTime(), 1e-8);
            person.setCullHint(Spatial.CullHint.Always);
            now.addAndGet(100_000_000L);
            var covered = release(3, 0, actor(2, 24, "walk", .61));
            frame(scene, owner, view, motion, now, covered, "");
            assertEquals(4, scene.poseCount());
            person.setCullHint(Spatial.CullHint.Inherit);
            frame(scene, owner, view, motion, now, covered, "");
            assertEquals(5, scene.poseCount());
            assertEquals(.61, composer(person).getTime(), 1e-8);
            frame(scene, owner, view, motion, now, release(4, 0), "");
            assertNull(person.getParent());
            frame(scene, owner, view, motion, now, release(5, 0, actor(3, 24, "walk", .7)), "");
            assertNotSame(person, stage(renderer).getChild("#3"));
            assertEquals(.7, composer(stage(renderer).getChild("#3")).getTime(), 1e-8);
            assertEquals(6, scene.poseCount());
            scene.hide();
            scene.rendered();
            assertEquals(7, scene.frameCount());
            frame(scene, owner, view, motion, now, release(1, 0, actor(3, 24, "walk", .7)), "");
            assertEquals(8, scene.poseCount());
        }
    }

    /** A distant hatchling in the simple profile still signals fire and bite immediately. */
    @Test void warnings() {
        var renderer = new RenderManager(new NullRenderer());
        var now = new AtomicLong();
        var owner = new Hero(UUID.randomUUID(), OWN.name(), "human");
        var motion = new Movement();
        var view = camera();
        try (var scene = new PersonalScene(models, renderer, now::get)) {
            scene.animationQuality(AnimationQuality.SIMPLE);
            frame(scene, owner, view, motion, now, release(1, 0, dragon("fly", .2)), "");
            var hatchling = (Node) stage(renderer).getChild("#3");
            var clock = composer(hatchling);
            var flames = hatchling.getChild("Funken");
            assertEquals(Spatial.CullHint.Always, flames.getCullHint());
            now.incrementAndGet();
            frame(scene, owner, view, motion, now, release(2, 0, dragon("fire", .5)), "");
            assertEquals(.5, clock.getTime(), 1e-8);
            assertNotEquals(Spatial.CullHint.Always, flames.getCullHint());
            var bite = List.of(OWN, dragon("attack", .15));
            now.incrementAndGet();
            frame(scene, owner, view, motion, now, release(3, 0, bite.getLast()), "");
            assertEquals("Biss!", VisitPanel.warning(bite));
            assertEquals(Spatial.CullHint.Always, flames.getCullHint());
            now.incrementAndGet();
            frame(scene, owner, view, motion, now, release(4, 0, dragon("land", .1)), "");
            assertEquals(.1, clock.getTime(), 1e-8);
            assertEquals(5, scene.poseCount());
            assertEquals(4, scene.frameCount());
        }
    }

    /** Prepare a viewport wide enough to show the far test actor.
     * @return camera following the controlled actor at 50 percent zoom
     */
    private static CameraRig camera() {
        var camera = new CameraRig();
        camera.layout(1000, 650, new Tools.Box(0, 0, 1000, 650));
        camera.accept(OWN, null);
        camera.zoom(-5, 500, 300);
        return camera;
    }

    /** Build the test's human with one exact observation.
     * @param key observation number
     * @param x position in metres east
     * @param state authoritative action
     * @param phase confirmed time within that action, in seconds
     * @return personal actor release
     */
    private static Actor actor(int key, double x, String state, double phase) {
        return new Actor("Robin", x, 12, 0, state, phase, Set.of(), null, key, 0);
    }

    /** Build the test's distant dragon.
     * @param action confirmed action
     * @param phase time within that action, in seconds
     * @return personal dragon release
     */
    private static Actor dragon(String action, double phase) {
        return new Actor(Game.ACCOUNT_DRAGON, 24, 12, 0, action, phase, Set.of(), null, 3, -1);
    }

    /** Create one validated projection with the persistent self actor.
     * @param sequence new view sequence and simulation tick
     * @param base acknowledged preceding view or zero for a discontinuity
     * @param others released nearby actors
     * @return authoritative state
     */
    private static Play release(long sequence, long base, Actor... others) {
        var actors = new ArrayList<>(List.of(others));
        actors.addFirst(OWN);
        var frame = new Frame(sequence, actors, Map.of(), Map.of(), Set.of(), "walk", "", "");
        return new Play(null, frame, sequence, base, List.of(), true, true, sequence, null, null,
                null, null, null, null, null, List.of());
    }

    /** Evaluate one displayed sample with a synthetic frame callback.
     * @param scene world graph under test
     * @param owner fixed player identity
     * @param camera prepared viewport
     * @param motion interpolator of the released action and positions
     * @param now artificial monotonic clock
     * @param play last approved release
     * @param selected authorised opponent key or empty
     */
    private static void frame(PersonalScene scene, Hero owner, CameraRig camera, Movement motion,
                              AtomicLong now, Play play, String selected) {
        scene.show(1000, 650, owner, play, camera, null, Map.of(), motion.sample(play, now.get()), null, selected);
        scene.update();
        scene.rendered();
    }

    /** Inspect this client's loaded world graph.
     * @param renderer owns the only viewport in the fixture
     * @return rendering root
     */
    private static Node stage(RenderManager renderer) {
        return (Node) renderer.getMainView("Aufenthalt").getScenes().getFirst();
    }

    /** Inspect the actual animation controller clock below an actor.
     * @param actor active body
     * @return unique composer of its skeleton
     * @throws java.util.NoSuchElementException if the registered body does not own a composer
     */
    private static AnimComposer composer(Spatial actor) {
        var found = new ArrayList<AnimComposer>();
        actor.depthFirstTraversal(piece -> {
            var clock = piece.getControl(AnimComposer.class);
            if (clock != null) found.add(clock);
        });
        return found.getFirst();
    }
}
