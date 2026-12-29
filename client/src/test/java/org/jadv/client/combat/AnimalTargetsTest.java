package org.jadv.client.combat;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.BodyForm;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLKeycode.SDLK_DOWN;
import static org.lwjgl.sdl.SDLKeycode.SDLK_F;
import static org.lwjgl.sdl.SDLKeycode.SDLK_RETURN;

/** Personal target selection and displayed relative difficulty use only the ordinary release. */
@Tag("JADV-174")
final class AnimalTargetsTest {
    /** Reference observer above every tested negative difficulty boundary. */
    private static final Actor SELF = new Actor("Una", 22.5, 19, 0, "idle", 0, Set.of(), null, 0, 0, 0,
            BodyForm.HUMAN_FEMALE, "warrior", Map.of(), Map.of(), null, new Actor.Inspection(8, 100, false));

    /** Assert every inclusive boundary and use the exact same color in the drawn inspection label. */
    @Test
    void displaysAllInclusiveLevelBoundaries() {
        int[][] expected = {
                {-6, 0xa9bbc0}, {-5, 0xa9bbc0}, {-4, 0x82e0a1}, {-2, 0x82e0a1},
                {-1, 0xffda73}, {0, 0xffda73}, {1, 0xffda73}, {2, 0xffa66d},
                {3, 0xffa66d}, {4, 0xff8383}, {5, 0xff8383}
        };
        var camera = camera();
        for (var edge : expected) {
            int level = 8 + edge[0];
            var color = new Color(edge[1]);
            assertEquals(color, TargetMap.levelColor(8, level), "delta " + edge[0]);
            var rabbit = rabbit(40, 40, level, "idle");
            var map = project(List.of(SELF, rabbit), camera);
            var row = map.rows().getLast();
            assertEquals("St. " + level, row.levelText());
            assertEquals(color, row.levelInk());
            var image = new BufferedImage(960, 600, BufferedImage.TYPE_INT_RGB);
            var canvas = image.createGraphics();
            try {
                map.draw(canvas, rabbit.key());
            } finally {
                canvas.dispose();
            }
            assertTrue(Arrays.stream(image.getRGB(0, 0, 960, 600, null, 0, 960))
                    .anyMatch(rgb -> rgb == color.getRGB()), "painted delta " + edge[0]);
        }
        var anonymous = new Actor("Gestalt · 90", 18, 16, 0, "idle", 0, Set.of(), null, 0, 0, 90);
        var map = project(List.of(SELF, anonymous), camera);
        assertEquals("", map.rows().getLast().levelText());
        assertNull(map.rows().getLast().levelInk());
    }

    /** Overlapping namesakes are separately selected, and pending or pinned attacks never follow a replacement. */
    @Test
    void selectsEachNamesakeAndDropsTheOldActionAtDeath() {
        var camera = camera();
        var first = rabbit(1, 1, 6, "idle");
        var second = rabbit(2, 2, 9, "idle");
        var human = new Actor("Hase", 18, 16, 0, "idle", 0, Set.of(), null, 3, 0, 3,
                BodyForm.HUMAN_MALE, "warrior");
        var alive = List.of(SELF, first, second, human);
        var panel = new TargetPanel(SELF.name());
        assertTrue(panel.update(alive, camera));
        var map = project(alive, camera);
        var group = map.groups().stream().filter(g -> g.members().size() == 3).findFirst().orElseThrow();
        assertEquals(3L, group.members().stream().map(TargetMap.Row::name).distinct().count());
        int plateX = group.plate().x() + group.plate().width() / 2;
        int plateY = group.plate().y();
        int lineHeight = group.plate().height() / group.lines().size();
        for (int line = 0; line < group.lines().size(); line++) {
            assertTrue(panel.click(plateX, plateY + line * lineHeight + 2, false));
            assertFalse(panel.popup());
            assertEquals(group.lines().get(line).row().key(), panel.selected());
        }
        var body = group.bodies().getFirst();
        int x = body.x() + body.width() / 2;
        int y = body.y() + body.height() / 2;
        var choices = map.choices(x, y);
        assertEquals(List.of(first.key(), second.key(), human.key()),
                choices.stream().map(hit -> hit.row().key()).toList());

        choose(panel, x, y, 0, false);
        assertEquals(first.key(), panel.selected());
        assertEquals(first.reference(), panel.attack());
        choose(panel, x, y, 1, false);
        assertEquals(second.key(), panel.selected());
        assertEquals(second.reference(), panel.attack());
        choose(panel, x, y, 2, false);
        assertEquals(human.key(), panel.selected());
        assertEquals(0, panel.attack());

        choose(panel, x, y, 1, true);
        assertTrue(panel.popup());
        assertTrue(panel.key(SDLK_RETURN, false));
        choose(panel, x, y, 1, true);
        assertTrue(panel.key(SDLK_DOWN, false));
        assertTrue(panel.key(SDLK_RETURN, false));
        assertFalse(panel.popup());

        var corpse = rabbit(0, 2, 9, "dead");
        assertTrue(panel.update(List.of(SELF, first, corpse, human), camera));
        assertNull(panel.target());
        assertEquals(0, panel.requestedAttack());
        panel.key(SDLK_F, true);
        assertEquals("", panel.selected());

        assertTrue(panel.update(List.of(SELF, first, human), camera));
        var returned = rabbit(4, 4, 9, "idle");
        assertTrue(panel.update(List.of(SELF, first, returned, human), camera));
        assertNull(panel.target());
        assertEquals(0, panel.attack());
    }

    /** Select one row through the actual overlap choice and optional action page.
     * @param panel target interface
     * @param x design column over the shared body
     * @param y design row over the shared body
     * @param index desired row in the overlap choice
     * @param context whether to open the context page */
    private static void choose(TargetPanel panel, int x, int y, int index, boolean context) {
        assertTrue(panel.click(x, y, context));
        assertTrue(panel.popup());
        for (int step = 0; step < index; step++) assertTrue(panel.key(SDLK_DOWN, false));
        assertTrue(panel.key(SDLK_RETURN, false));
    }

    /** @param reference current personal interaction permission
     * @param key observation identity
     * @param level fixed relative difficulty input
     * @param action visible pose
     * @return controlled personally identified animal release */
    private static Actor rabbit(long reference, long key, int level, String action) {
        return new Actor("Hase", 18, 16, 0, action, 0, Set.of(), null, reference, 0, key,
                null, "", Map.of(), Map.of(), AnimalAppearance.HARE,
                new Actor.Inspection(level, reference > 0 ? 100 : 0, reference > 0));
    }

    /** @return camera framing the fixture at the normal game projection */
    private static CameraRig camera() {
        var camera = new CameraRig();
        camera.layout(960, 600, new Tools.Box(0, 0, 960, 600));
        camera.accept(SELF, null);
        return camera;
    }

    /** @param rows current released observations
     * @param camera current viewport and projection
     * @return nameplates and marker hit areas for the complete release */
    private static TargetMap project(List<Actor> rows, CameraRig camera) {
        var targets = new Targets(SELF.name());
        targets.update(rows);
        return TargetMap.project(rows, targets, camera);
    }
}
