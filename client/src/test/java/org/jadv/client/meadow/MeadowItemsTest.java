package org.jadv.client.meadow;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.client.exploration.CameraRig;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.workspace.Desk;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.client.workspace.tools.Tools.Tool.EQUIPMENT;
import static org.jadv.client.workspace.tools.Tools.Tool.INVENTORY;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Exercise the local tool and ground controls without network, assets or a native window. */
@Tag("JADV-15")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class MeadowItemsTest {
    /** First copy of the shield. */
    private static final String SHIELD = "11111111-1111-4111-8111-111111111111";
    /** New copy with the same prefix that would sort before the existing one. */
    private static final String REFILL = "11111111-1111-4111-8111-111111111110";
    /** One two-handed sword. */
    private static final String LONG = "22222222-2222-4222-8222-222222222222";
    /** One one-handed sword. */
    private static final String SHORT = "33333333-3333-4333-8333-333333333333";
    /** Only Mira is wearing this piece. */
    private static final String CHEST = "44444444-4444-4444-8444-444444444444";
    /** Tool below the menu with space for all slots. */
    private static final Box PANEL = new Box(30, 60, 270, 320);
    /** Minimum tool body inside a 200 by 112 group. */
    private static final Box SMALL = new Box(30, 60, 196, 78);
    /** Left dock and menu are outside the viewport. */
    private static final Box WORLD = new Box(200, Desk.BAR, 600, 500);
    /** One connection's recorded intentions. */
    private final List<Command> sent = new ArrayList<>();
    /** One player's tools. */
    private final MeadowItems items = new MeadowItems(sent::add);
    /** World projection in a window with the left dock visible. */
    private final CameraRig camera = new CameraRig();

    /** Construct a translated view, deliberately placing the other actor first.
     * @param ground loose pieces
     * @param carried private inventory
     * @param worn local equipment
     * @return complete release
     */
    private Frame frame(Map<String, Point> ground, Set<String> carried, Set<String> worn) {
        var robin = new Actor("Robin", 10, 10, 0, "idle", 0, worn, null);
        var mira = new Actor("Mira", 12, 12, 0, "idle", 0, Set.of(CHEST), null, 0, 0, 2);
        camera.layout(800, 670, WORLD);
        camera.accept(robin, null);
        return new Frame(1, List.of(mira, robin), ground, Map.of(SHIELD, "shield", REFILL, "shield",
                LONG, "greatsword", SHORT, "sword", CHEST, "chest"), carried, "walk", "", "");
    }

    /** Exercise painting at the same origin as pointer input.
     * @param tool selected tab, null for ground labels
     * @param body available area
     * @return resulting overlay
     */
    private BufferedImage paint(Tool tool, Box body) {
        var image = new BufferedImage(800, 670, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            if (tool == null) items.draw(g);
            else items.content(g, tool, body);
        } finally {
            g.dispose();
        }
        return image;
    }

    /** A loose sword accepts the mesh and label, and loses both hit areas on withdrawal. */
    @Test @Tag("JADV-14") @Tag("JADV-19") void pickup() {
        var site = new Point(11, 10);
        var release = frame(Map.of(LONG, site), Set.of(), Set.of());
        assertTrue(items.update(release, camera));
        assertFalse(items.update(release, camera));
        var projected = camera.screen(site.x(), site.y(), Gear.Type.GREATSWORD.getHeight());
        int x = (int) Math.round(projected.x());
        int y = (int) Math.round(projected.y());
        var labels = paint(null, WORLD);
        int caption = java.util.stream.IntStream.range(WORLD.y(), y)
                .filter(row -> labels.getRGB(x, row) != 0).findFirst().orElseThrow();
        assertTrue(items.take(x, caption));
        assertTrue(items.take(x, y));
        assertTrue(items.take(x, y + 6));
        assertFalse(items.take(x - 70, y));
        assertEquals(3, sent.size());
        for (var command : sent) {
            assertEquals("take", command.op());
            assertEquals(LONG, command.item());
        }
        assertEquals(3, sent.stream().map(Command::requestId).distinct().count());
        camera.zoom(5, x, y);
        assertTrue(items.update(release, camera));
        assertFalse(items.take(x, y));
        var zoomed = camera.screen(site.x(), site.y(), Gear.Type.GREATSWORD.getHeight());
        int zx = (int) Math.round(zoomed.x());
        int zy = (int) Math.round(zoomed.y());
        assertTrue(items.take(zx, zy));
        assertTrue(items.update(frame(Map.of(), Set.of(), Set.of()), camera));
        assertFalse(items.take(zx, zy));
        assertEquals(0, paint(null, WORLD).getRGB(x, caption));
    }

    /** Ground labels use the released palette and clear their previous color on withdrawal. */
    @Test @Tag("JADV-169") void groundGrade() {
        var original=frame(Map.of(LONG,new Point(11,10)),Set.of(),Set.of());
        for (var grade:ItemGrade.values()) {
            var release=new Frame(original.revision(),original.actors(),original.ground(),original.types(),
                    original.inventory(),original.gait(),original.notice(),original.replyId(),Map.of(),Map.of(LONG,grade));
            assertTrue(items.update(release,camera));
            var image=paint(null,WORLD);
            assertTrue(java.util.Arrays.stream(image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()))
                    .anyMatch(pixel->pixel==(0xff000000|grade.rgb())),grade.display());
        }
        assertTrue(items.update(original,camera));
        var fallback=paint(null,WORLD);
        assertFalse(java.util.Arrays.stream(fallback.getRGB(0,0,fallback.getWidth(),fallback.getHeight(),
                null,0,fallback.getWidth())).anyMatch(pixel->pixel==(0xff000000|ItemGrade.LEGENDARY.rgb())));
    }

    /** Appearance alone cannot be collected. Only the identity release grants a click. */
    @Test @Tag("JADV-149") void appearance() {
        var site = new Point(11, 10);
        var full = frame(Map.of(SHIELD, site), Set.of(), Set.of());
        String alias = "view-17-APPEARANCE";
        var partial = new Frame(1, full.actors(), Map.of(alias, site), Map.of(alias, "shield"),
                Set.of(), "walk", "", "");
        for (var release : List.of(partial, full, partial)) {
            items.update(release, camera);
            var point = camera.screen(site.x(), site.y(), Gear.Type.SHIELD.getHeight());
            assertEquals(release == full, items.take((int) Math.round(point.x()), (int) Math.round(point.y())));
        }
        assertEquals(List.of(SHIELD), sent.stream().map(Command::item).toList());
    }

    /** Every overlapping offer is accessible in the smallest world without changing zoom. */
    @Test @Tag("JADV-25") void crowded() {
        var positions = new java.util.HashMap<String, Point>();
        var types = new java.util.HashMap<String, String>();
        for (int i = 0; i < 12; i++) {
            var id = new java.util.UUID(0, i).toString();
            positions.put(id, new Point(8.3, 9.5));
            types.put(id, "shield");
        }
        var initial = frame(Map.of(), Set.of(), Set.of());
        var world = new Box(200, Desk.BAR, 200, 112);
        camera.layout(800, 670, world);
        camera.accept(initial.actors().getLast(), null);
        var frame = new Frame(1, initial.actors(), positions, types, Set.of(), "walk", "", "");
        items.update(frame, camera);
        var labels = items.ground();
        var seen = new java.util.HashSet<String>();
        for (int y = world.y(); y < world.y() + 22; y++) {
            for (int n = 0; n < positions.size(); n++) {
                String id = labels.hit(260, y);
                if (id != null) seen.add(id);
                if (!labels.rotate(260, y, 1)) break;
                assertFalse(labels.update(frame, camera));
            }
        }
        assertEquals(positions.keySet(), seen);
    }

    /** Two distant offers should still get separate labels when only one strip is free. */
    @Test @Tag("JADV-25") void separate() {
        var release = frame(Map.of(SHIELD, new Point(1.4, 13.2), REFILL, new Point(18.6, 13.2)), Set.of(), Set.of());
        var world = new Box(200, Desk.BAR, 600, 112);
        camera.layout(800, 670, world);
        camera.accept(release.actors().getLast(), null);
        items.update(release, camera);
        assertEquals(SHIELD, items.ground().hit(400, Desk.BAR + 10));
        assertEquals(REFILL, items.ground().hit(600, Desk.BAR + 10));
    }

    /** Two copies in the same position can be targeted independently by their labels. */
    @Test @Tag("JADV-25") void overlappingOffers() {
        var site = new Point(11, 10);
        items.update(frame(Map.of(SHIELD, site, REFILL, site), Set.of(), Set.of()), camera);
        var image = paint(null, WORLD);
        int x = (int) Math.round(camera.screen(site.x(), site.y(), 0).x());
        var seen = new java.util.HashSet<String>();
        for (int y = WORLD.y(); y < WORLD.y() + WORLD.height(); y++) {
            if (image.getRGB(x, y) == 0) continue;
            String id = items.ground().hit(x, y);
            if (id != null && seen.add(id)) assertTrue(items.take(x, y));
        }
        assertEquals(Set.of(SHIELD, REFILL), seen);
        assertEquals(Set.of(SHIELD, REFILL), Set.of(sent.getFirst().item(), sent.getLast().item()));
    }

    /** Docked groups consume clicks even when part of an item projects behind a dock. */
    @Test @Tag("JADV-44") void edge() {
        var site = new Point(4, 10);
        items.update(frame(Map.of(SHIELD, site), Set.of(), Set.of()), camera);
        int y = (int) Math.round(camera.screen(site.x(), site.y(), Gear.Type.SHIELD.getHeight()).y());
        assertFalse(items.take(199, y));
        assertTrue(items.take(200, y));
        var image = paint(null, WORLD);
        for (int row = 0; row < image.getHeight(); row++) assertEquals(0, image.getRGB(199, row));
    }

    /** The remote chest cannot be removed. Both hand rows identify the same greatsword. */
    @Test @Tag("JADV-07") @Tag("JADV-16") void bothHands() {
        items.update(frame(Map.of(), Set.of(LONG), Set.of(SHIELD, SHORT)), camera);
        items.click(EQUIPMENT, PANEL, 88, 96);
        assertTrue(sent.isEmpty());
        items.click(INVENTORY, PANEL, 88, 96);
        assertEquals("equip", sent.getFirst().op());
        assertEquals(LONG, sent.getFirst().item());
        items.click(EQUIPMENT, PANEL, 88, 184);
        items.click(EQUIPMENT, PANEL, 88, 228);
        assertEquals(SHORT, sent.get(1).item());
        assertEquals(SHIELD, sent.get(2).item());
        items.update(frame(Map.of(), Set.of(SHIELD, SHORT), Set.of(LONG)), camera);
        for (int y : new int[]{184, 228}) {
            items.click(EQUIPMENT, PANEL, 88, y);
            assertEquals("unequip", sent.getLast().op());
            assertEquals(LONG, sent.getLast().item());
        }
        items.update(frame(Map.of(), Set.of(SHIELD, SHORT, LONG), Set.of()), camera);
        items.click(EQUIPMENT, PANEL, 88, 228);
        assertEquals(5, sent.size());
    }

    /** Read the visible number and slot from the first inventory row.
     * @return rasterised detail line independent of the footer and summary
     */
    private int[] firstLine() {
        return paint(INVENTORY, SMALL).getRGB(38, 107, 111, 18, null, 0, 111);
    }

    /** Replenishment cannot change the first number or reuse it for a second piece. */
    @Test @Tag("JADV-25") @Tag("JADV-27") void copies() {
        items.update(frame(Map.of(), Set.of(SHIELD), Set.of()), camera);
        var original = firstLine();
        items.update(frame(Map.of(), Set.of(SHIELD, REFILL), Set.of()), camera);
        assertArrayEquals(original, firstLine());
        items.click(INVENTORY, SMALL, 50, 95);
        assertEquals(SHIELD, sent.getLast().item());
        items.scroll(INVENTORY, 1);
        assertFalse(java.util.Arrays.equals(original, firstLine()));
        items.click(INVENTORY, SMALL, 50, 95);
        assertEquals(REFILL, sent.getLast().item());
        items.update(frame(Map.of(), Set.of(SHIELD), Set.of(REFILL)), camera);
        assertArrayEquals(original, firstLine());
        items.click(INVENTORY, SMALL, 50, 95);
        assertEquals(SHIELD, sent.getLast().item());
    }

    /** Scrolling, arrows and Enter respect each sheet's bounds and never activate blank space. */
    @Test @Tag("JADV-45") void compact() {
        items.update(frame(Map.of(), Set.of(SHIELD, SHORT), Set.of(LONG)), camera);
        paint(EQUIPMENT, SMALL);
        paint(INVENTORY, SMALL);
        items.click(EQUIPMENT, SMALL, 212, 72);
        assertTrue(items.key(EQUIPMENT, SDLK_DOWN));
        assertTrue(items.key(EQUIPMENT, SDLK_RETURN));
        assertEquals(LONG, sent.getLast().item());
        assertTrue(items.key(INVENTORY, SDLK_RETURN));
        assertEquals(SHIELD, sent.getLast().item());
        items.scroll(INVENTORY, Integer.MAX_VALUE);
        assertTrue(items.key(INVENTORY, SDLK_KP_ENTER));
        assertEquals(SHORT, sent.getLast().item());
        assertTrue(items.key(INVENTORY, SDLK_UP));
        assertTrue(items.key(INVENTORY, SDLK_RETURN));
        assertEquals(SHIELD, sent.getLast().item());
        items.click(INVENTORY, SMALL, 29, 95);
        items.click(INVENTORY, SMALL, 50, 136);
        items.click(INVENTORY, PANEL, 50, 305);
        assertFalse(items.key(Tool.MAP, SDLK_DOWN));
        assertFalse(items.key(INVENTORY, SDLK_ESCAPE));
        assertEquals(4, sent.size());
    }
}
