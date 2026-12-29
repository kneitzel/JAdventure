package org.jadv.client.exploration;

import com.jme3.anim.SkinningControl;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.NullRenderer;
import java.util.Map;
import org.jadv.client.render.equipment.Human;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.protocol.message.Game;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.client.exploration.GraphicsReference.*;
import static org.junit.jupiter.api.Assertions.*;

/** Jump directly to a few reference instants, without pacing or measuring the renderer. */
@Tag("JADV-51")
@Tag("JADV-132")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class GraphicsReferenceTest {
    /** Check the three actor counts and stable release and camera outputs at exact boundaries. */
    @Test void confirmedSnapshots() {
        for (var tier : Tier.values()) {
            var reference = new GraphicsReference(tier);
            for (long instant : new long[]{0,39_999,40_000,41_000,60_000,79_999,80_000,86_000,89_000,119_999}) {
                var image = reference.snapshot(instant,Visibility.INDIVIDUAL);
                var frame = image.play().frame();
                var actors = frame.actors();
                assertEquals(tier.actors, actors.size());
                assertEquals(tier.actors, actors.stream().map(a -> a.observation()).distinct().count());
                for (int i=0;i<actors.size();i++) {
                    for (int j=0;j<i;j++) {
                        var first=actors.get(i);
                        var second=actors.get(j);
                        assertTrue(Math.hypot(first.x()-second.x(),first.y()-second.y())>.72,
                                () -> tier+" "+instant+" overlapping "+first.name()+" and "+second.name());
                    }
                }
                assertEquals(tier.actors - 1, actors.stream().filter(Human::visible).count());
                assertEquals(Game.ACCOUNT_DRAGON,actors.getLast().name());
                assertEquals(HERO.name(),actors.getFirst().name());
                assertEquals(instant/50+1,frame.revision());
                assertEquals(image,reference.snapshot(instant,Visibility.INDIVIDUAL));
                var camera=image.rig();
                assertEquals(image.camera().x(),camera.centre().x(),.00001);
                assertEquals(image.camera().y(),camera.centre().y(),.00001);
                assertEquals(50,camera.percent());
                for (var actor:actors) {
                    var screen=camera.screen(actor.x(),actor.y(),1);
                    assertTrue(screen.x()>30 && screen.x()<WIDTH-30,
                            () -> tier+" "+instant+" "+actor.name()+" "+screen);
                    assertTrue(screen.y()>30 && screen.y()<HEIGHT-30,
                            () -> tier+" "+instant+" "+actor.name()+" "+screen);
                }
            }
            assertEquals(Phase.MOVEMENT, reference.snapshot(39_999,Visibility.INDIVIDUAL).phase());
            assertEquals(Phase.COMBAT, reference.snapshot(40_000,Visibility.INDIVIDUAL).phase());
            assertEquals(Phase.FLIGHT, reference.snapshot(80_000,Visibility.INDIVIDUAL).phase());
            var attack=reference.snapshot(40_000,Visibility.INDIVIDUAL).play().frame().actors().getFirst();
            var block=reference.snapshot(41_000,Visibility.INDIVIDUAL).play().frame().actors().getFirst();
            var switched=reference.snapshot(60_000,Visibility.INDIVIDUAL).play().frame().actors().getFirst();
            assertEquals("attack",attack.action());
            assertEquals("block",block.action());
            assertTrue(block.equipped().contains("reference-shield"));
            assertEquals(java.util.Set.of("reference-greatsword"),switched.equipped());
            for (var pair:Map.of(80_000L,"fly",86_000L,"fire",89_000L,"land").entrySet())
                assertEquals(pair.getValue(),reference.snapshot(pair.getKey(),Visibility.INDIVIDUAL).play().frame().actors().getLast().action());
            assertNotEquals(reference.snapshot(0,Visibility.INDIVIDUAL).camera(),
                    reference.snapshot(23_000,Visibility.INDIVIDUAL).camera());
            assertThrows(IllegalArgumentException.class,()->reference.snapshot(120_000,Visibility.INDIVIDUAL));
        }
    }

    /** Exercise real local scene construction, grouping and privacy with four short snapshots. */
    @Test void separateVisibility() {
        var reference=new GraphicsReference(Tier.TEN);
        var manager=new RenderManager(new NullRenderer());
        var assets=new DesktopAssetManager(true);
        var clock=new java.util.concurrent.atomic.AtomicLong();
        try (var scene=new PersonalScene(new Models(assets),manager,clock::get)) {
            var view=manager.getMainView("Aufenthalt");
            var stage=(Node)view.getScenes().getFirst();
            show(reference,scene,clock,0,Visibility.INDIVIDUAL);
            assertEquals(10, actorRigs(stage));
            assertNotNull(stage.getChild("#2"));
            assertNotNull(stage.getChild("#3"));

            var grouped=show(reference,scene,clock,50,Visibility.GROUPED);
            var pair=grouped.play().frame().actors().subList(1,3);
            assertTrue(Math.hypot(pair.getFirst().x()-pair.getLast().x(),pair.getFirst().y()-pair.getLast().y())<.72);
            assertEquals(10, actorRigs(stage));

            show(reference,scene,clock,100,Visibility.CONCEALED);
            assertNull(stage.getChild("#2"));
            assertNull(stage.getChild("#3"));
            assertNotNull(stage.getChild("#1000"));
            assertEquals(8, actorRigs(stage));

            show(reference,scene,clock,80_250,Visibility.INDIVIDUAL);
            assertNull(stage.getChild("#1000"));
            assertNotNull(stage.getChild("#999"));
            assertEquals(10, actorRigs(stage));
        }
    }

    /** Count independently animated rigs in an actual scene graph, ignoring terrain and equipment.
     * @param stage current released scene
     * @return number of armature-bearing bodies
     */
    private static int actorRigs(Node stage) {
        int[] count={0};
        stage.depthFirstTraversal(spatial -> {
            if (spatial.getControl(SkinningControl.class)!=null) count[0]++;
        });
        return count[0];
    }

    /** Advance an artificial timestamp and apply one approved snapshot.
     * @param reference deterministic scene producer
     * @param scene personal scene under test
     * @param clock all synthetic pose times
     * @param millis chosen sample time
     * @param visibility independently selected view
     * @return applied fixture
     */
    private static Snapshot show(GraphicsReference reference,PersonalScene scene,java.util.concurrent.atomic.AtomicLong clock,
                                 long millis,Visibility visibility) {
        clock.set(millis*1_000_000);
        var sample=reference.snapshot(millis,visibility);
        sample.applyTo(scene);
        return sample;
    }
}
