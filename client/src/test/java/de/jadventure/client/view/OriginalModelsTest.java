package de.jadventure.client.view;

import com.jme3.anim.AnimComposer;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.scene.Node;
import de.jadventure.facade.game.client.protocol.ActorGesture;
import de.jadventure.facade.game.client.protocol.SceneDecoration;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.VisibleItem;
import de.jadventure.facade.game.client.protocol.VisualEquipment;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * Load the bundled original figures, equipment and scenery through the desktop asset path.
 *
 * <p>Check that expected clips and attachments are usable and that wardrobe changes
 * preserve the sampled gait. The courtyard coverage checks that each shared
 * placement key produces its intended form.</p>
 */
@Tag("JADV-249")
final class OriginalModelsTest {
    /** Stateless test instance. */
    OriginalModelsTest() { }

    /** Each animal has its own skinned art and real authored clips at the confirmed phase time. */
    @Test
    void samplesTheFourAnimalExportsAndBothDragonLevels() {
        var assets = new DesktopAssetManager(true);
        var actors = new ArrayList<Node>();
        for (String species : List.of("hare", "rat", "wolf", "alpha")) {
            var actor = VisibleActor.newBuilder().setForm("npc").setReference(1).setAnimal(species)
                    .setAnimation("HIT").setElapsed(.1).setAnimationDuration(.25).build();
            var model = FigureModel.observed(assets, actor);
            var controller = clock(model);
            assertEquals(species, model.getName());
            assertEquals(controller.action("hit"), controller.getCurrentAction());
            assertEquals(controller.action("hit").getLength() * .4, controller.getTime(), 1e-8);
            assertEquals(7, controller.getAnimClips().size());
            var corpse = actor.toBuilder().clearAnimal().clearReference().setCorpseAnimal(species).setObservation(2)
                    .setAnimation("DEATH").setAnimationDuration(.6).build();
            assertEquals("death", ((com.jme3.anim.tween.action.ClipAction) clock(FigureModel.observed(assets, corpse))
                    .getCurrentAction()).getAnimClip().getName());
            actors.add(model);
        }
        assertNotSame(clock(actors.getFirst()), clock(actors.get(1)));
        for (long reference : List.of(0L, 3L)) {
            var dragon = VisibleActor.newBuilder().setForm("npc").setReference(reference).setAnimal("dragon")
                    .setAnimation("FLYING").setElapsed(.3).build();
            var model = FigureModel.observed(assets, dragon);
            assertEquals(clock(model).action("fly"), clock(model).getCurrentAction());
            assertNotNull(model.getChild("Funken"));
        }
    }

    /** An authored hit phase requires its original exact clip and reports unavailable mappings. */
    @Test
    void reportsTheExactAnimalAuthorMapping() {
        var assets = new DesktopAssetManager(true);
        var wolf = AnimalAuthorPreview.verifiedAnimal(assets, "wolf", "HIT");
        assertTrue(OriginalModels.pose(wolf, VisibleActor.newBuilder().setAnimation("HIT").setAnimationDuration(1).build(),
                .5, 0, 0));
        assertEquals(clock(wolf).action("hit"), clock(wolf).getCurrentAction());
        var missing = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> AnimalAuthorPreview.verifiedAnimal(assets, "dragon", "HIT"));
        assertTrue(missing.getMessage().contains("dragon / HIT"));
    }

    /** The four bodies load genuine rigs plus original item geometry and independent gait and block. */
    @Test
    void loadsOriginalBodiesAndSlotsWithoutReplacingTheGait() {
        var assets = new DesktopAssetManager(true);
        for (String race : List.of("human", "orc")) {
            for (String body : List.of("male", "female")) {
                assertNotNull(clock(FigureModel.preview(assets, race, body, "WARRIOR")).getCurrentAction());
            }
        }
        var actor = VisibleActor.newBuilder().setReference(1).setForm("player").setRace("orc").setBody("female")
                .setAnimation("WALK").setElapsed(.4).setGesture(ActorGesture.newBuilder()
                        .setKind(ActorGesture.Kind.BLOCK).setDuration(.6).setElapsed(.2))
                .addVisualEquipment(VisualEquipment.newBuilder().setKind("TWO_HANDED").setModelForm("SHORTBOW")
                        .addAllSlots(List.of("MAIN", "OFF")))
                .addVisualEquipment(VisualEquipment.newBuilder().setKind("MATERIAL").setModelForm("ROBE").setGrade(6)
                        .addSlots("CHEST")).build();
        var model = FigureModel.observed(assets, actor);
        assertEquals(clock(model).action("walk"), clock(model).getCurrentAction());
        assertEquals(clock(model).action("block"), clock(model).getCurrentAction("upper"));
        assertNotNull(model.getChild("bow_second"));
        assertNotNull(model.getChild("robe_worn_grade_6"));
        model.updateLogicalState(0);
        for (String form : List.of("CHEST_ARMOR", "LEG_ARMOR")) {
            var ground = FigureModel.piece(assets, VisibleItem.newBuilder().setType("MATERIAL").setModelForm(form).build());
            assertNotNull(ground.getChild(form.equals("CHEST_ARMOR") ? "chest" : "legs"));
        }
    }

    /** Every courtyard model and image and all seven landscape styles resolve to renderable geometry. */
    @Test
    void drawsTheCompleteCourtyardAndSceneryCatalogue() {
        var assets = new DesktopAssetManager(true);
        var keys = List.of("earth", "gravel", "paving", "rock", "mud", "shore", "flagstones", "planks",
                "straight-wall", "wall-corner", "passage", "doorframe", "door", "banner", "torch-holder", "niche",
                "humanwell", "timberhouse", "orcfire", "orcpalisade", "orchut", "tree", "boulder");
        var placements = keys.stream().map(key -> SceneDecoration.newBuilder().setArtwork(key).build()).toList();
        var scene = new CourtyardScene(assets).create(placements);
        assertEquals(keys.size(), scene.getQuantity());
    }

    /**
     * Find the imported glTF animation controller, failing if the renderer produced fallback geometry.
     * @param model displayed actor
     * @return the one rig's independent animation controller
     */
    private static AnimComposer clock(Node model) {
        var controls = new ArrayList<AnimComposer>();
        model.depthFirstTraversal(part -> {
            var clock = part.getControl(AnimComposer.class);
            if (clock != null) {
                controls.add(clock);
            }
        });
        assertEquals(1, controls.size(), model.getName());
        return controls.getFirst();
    }
}
