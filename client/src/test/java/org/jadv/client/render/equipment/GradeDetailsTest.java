package org.jadv.client.render.equipment;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.renderer.RenderManager;
import com.jme3.scene.Node;
import com.jme3.system.NullRenderer;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.account.AccountForm;
import org.jadv.client.account.CharacterPicker;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.model.Models;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Validate only the two base-grade prototype families using their real packaged art. */
@Tag("JADV-170")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class GradeDetailsTest {
    /** Reviewed asset cache with no local replacement. */
    private final Models models = new Models(new DesktopAssetManager(true));

    /** Keep base meshes on all grades, with an independent optional detail in each intended placement.
     * @throws IOException if a packaged prop or rig cannot be loaded */
    @Test void grades() throws IOException {
        var gear = Gear.load(models);
        var body = Human.load(models, gear, BodyForm.ORC_FEMALE);
        for (var grade : ItemGrade.values()) {
            var dagger = (Node) gear.copy(Gear.Type.DAGGER, grade);
            var folded = (Node) gear.loose(Gear.Type.ROBE, grade);
            assertNotNull(dagger.getChild("dagger_art"));
            assertNotNull(dagger.getChild("dagger_grade_" + grade.number()));
            assertNotNull(folded.getChild("robe_art"));
            assertNotNull(folded.getChild("robe_folded_grade_" + grade.number()));
            var outfit = new Outfit(Map.of(), Set.of(Gear.Type.DAGGER, Gear.Type.ROBE),
                    Map.of("main", Gear.Type.DAGGER, "chest", Gear.Type.ROBE), Map.of("main", grade, "chest", grade));
            body.clothes().wear(outfit);
            var model = (Node) body.model();
            assertNotNull(model.getChild("robe_worn_grade_" + grade.number()));
            assertNotNull(model.getChild("dagger_grade_" + grade.number()));
        }
        var plain = new Gear(gear.pieces(), gear.garments(), new GradeDetails(Map.of()));
        var fallback = (Node) plain.copy(Gear.Type.DAGGER, ItemGrade.LEGENDARY);
        assertNotNull(fallback.getChild("dagger_art"));
        assertNull(fallback.getChild("dagger_grade_6"));
        var folded = (Node) plain.loose(Gear.Type.ROBE, ItemGrade.LEGENDARY);
        assertNotNull(folded.getChild("robe_art"));
        assertNull(folded.getChild("robe_folded_grade_6"));
        assertEquals(2, ((Node) gear.copy(Gear.Type.MACE, ItemGrade.LEGENDARY)).getChildren().size());
    }

    /** The preview cycles the exact existing text labels for both of the prototype pieces. */
    @Test void preview() {
        var races = List.of(new Race("human", "Mensch", "", 180, 43, 100, 100, "human", true));
        var picker = new CharacterPicker(new Roster("", "", null, List.of(), races, "level"), null, null);
        picker.adjust(AccountForm.NEW, 1);
        assertFalse(picker.screen().controls().contains(AccountForm.QUALITY));
        picker.adjust(AccountForm.GEAR, 8);
        for (var slot : List.of("main", "chest")) {
            assertTrue(picker.screen().controls().contains(AccountForm.QUALITY));
            var initial = picker.look().outfit().grade(slot);
            assertNotNull(initial);
            for (int step = 0; step < ItemGrade.values().length; step++) {
                var expected = ItemGrade.values()[(initial.ordinal() + step) % ItemGrade.values().length];
                assertEquals(expected, picker.look().outfit().grade(slot));
                assertTrue(picker.caption(AccountForm.QUALITY).endsWith(expected.display()));
                picker.adjust(AccountForm.QUALITY, 1);
            }
            if (slot.equals("main")) picker.adjust(AccountForm.GEAR, 6);
        }
    }

    /** A ground item gets an ornament only after the actual grade appears in its authorised release. */
    @Test void ground() {
        var id = UUID.randomUUID().toString();
        var position = new Point(15, 15);
        var owner = new Hero(UUID.randomUUID(), "Mira", "human");
        var self = new Actor(owner.name(), 15, 14, 0, "idle", 0, Set.of(), null);
        var camera = new CameraRig();
        camera.layout(900, 600, new Tools.Box(0, 0, 900, 600));
        camera.accept(self, null);
        var manager = new RenderManager(new NullRenderer());
        try (var scene = new PersonalScene(models, manager)) {
            var stage = (Node) manager.getMainView("Aufenthalt").getScenes().getFirst();
            for (int sequence = 1; sequence <= 3; sequence++) {
                var grades = sequence == 2 ? Map.of(id, ItemGrade.RARE) : Map.<String, ItemGrade>of();
                var frame = new Frame(sequence, List.of(self), Map.of(id, position), Map.of(id, "dagger"), Set.of(),
                        "walk", "", "", Map.of(), grades);
                var release = new Play(null, frame, sequence, 0, List.of(), true, true, sequence, null, null,
                        null, null, null, null, null, List.of());
                scene.show(900, 600, owner, release, camera, null, Map.of());
                var drop = (Node) stage.getChild("ground:" + id);
                assertNotNull(drop.getChild("dagger_art"));
                assertEquals(sequence == 2, drop.getChild("dagger_grade_4") != null);
            }
        }
    }
}
