package org.jadv.client.inventory;

import com.google.protobuf.Struct;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.workspace.tools.Tools.Box;
import org.jadv.client.workspace.tools.Tools.Tool;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.client.workspace.tools.Tools.Tool.*;
import static org.jadv.protocol.extension.Wizard.data;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLKeycode.*;

/** Private controls in a minimal off-screen workspace, without a native window or account. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class AccountItemsTest {
    /** The smallest expanded group minus its borders and title. */
    private static final Box SMALL = new Box(40, 30, 196, 78);
    /** First shield in the inventory. */
    private static final String ONE = new UUID(0, 1).toString();
    /** Another shield differing only in its last digit. */
    private static final String TWO = new UUID(0, 2).toString();
    /** Equipped ammunition. */
    private static final String ARROWS = new UUID(0, 3).toString();
    /** Stored stack, absent from the live release. */
    private static final String STORED = new UUID(0, 4).toString();
    /** Direct operations submitted to the play channel. */
    private final List<Command> direct = new ArrayList<>();
    /** Operations submitted to the ordered management channel. */
    private final List<ItemOrder> orders = new ArrayList<>();
    /** Number of deliberate private detail requests. */
    private int reads;
    /** Visible refusals, kept apart from sent commands. */
    private final List<String> messages = new ArrayList<>();
    /** Shared number mapping knows only personal pieces. */
    private final AccountItems items = new AccountItems(direct::add,
            orders::add,
            id -> "#" + UUID.fromString(id).getLeastSignificantBits(), () -> reads++, messages::add);

    /** Project another actor first, plus a public item and a private stack.
     * @param revision inventory revision independent of the scene revision
     * @param inventory private shields
     * @return complete personal release
     */
    private static Play play(long revision, Set<String> inventory) {
        var stranger = new Actor("Ada", 1, 2, 0, "idle", 0, Set.of("worn-shield"), null, 0, 0, 2);
        var self = new Actor("Ada", 2, 3, 0, "idle", 0, Set.of(ARROWS), null);
        var frame = new Frame(87, List.of(stranger, self), Map.of("floor", new Point(2, 3)),
                Map.of("floor", "shield", "worn-shield", "shield", ONE, "shield", TWO, "shield", ARROWS, "arrow"),
                inventory, "walk", "", "", Map.of(ARROWS, 39));
        return new Play(null, frame, 17, 0, List.of(), true, true, 55, null, null, revision,
                null, null, null, null, List.of());
    }

    /** Create only owner fields used by the controls.
     * @param version private revision of the independent reply
     * @param bank contact status
     * @param detail protection text on the first piece
     * @return two shields with different warnings and a stored stack
     */
    private static Struct details(int version, boolean bank, String detail) {
        var first = data("id", ONE, "place", "Inventar", "type", "shield", "units", 1, "name", "Schild",
                "warning", "CONFIRMED", "detail", detail);
        var second = data("id", TWO, "place", "Inventar", "type", "shield", "units", 1, "name", "Schild",
                "warning", "VALUABLE", "detail", "");
        var stored = data("id", STORED, "type", "arrow", "name", "Pfeil", "units", 19, "place", "Lager");
        return data("items", List.of(first, second, stored), "version", "" + version,
                "bank", bank ? "Lager zugänglich" : "Lager beim Dorfschmied");
    }

    /** Paint precisely the coordinates used for pointer events.
     * @param tool active controls
     */
    private void draw(Tool tool) {
        var g = new BufferedImage(300, 160, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            assertTrue(items.content(g, tool, SMALL));
        } finally {
            g.dispose();
        }
    }

    /** Dispatch a primary click relative to the minimum inventory tool.
     * @param x local column
     * @param y local row
     */
    private void click(int x, int y) {
        items.click(INVENTORY, SMALL, SMALL.x() + x, SMALL.y() + y, false);
    }

    /** Personal quantity, self selection and exact identity survive namesakes and reordered rows. */
    @Test @Tag("JADV-25") @Tag("JADV-149") void personalPieces() {
        var release = play(7, Set.of(TWO));
        var projection = OwnedItems.read(release, null);
        assertEquals(1, projection.equipment().size());
        assertEquals(39, projection.equipment().getFirst().units());
        assertTrue(items.update(release, null));
        assertFalse(items.update(release, null));
        assertTrue(items.update(play(8, Set.of(ONE, TWO)), details(8, false, "")));
        draw(INVENTORY);
        click(23, 36);
        items.scroll(INVENTORY, -1);
        items.key(INVENTORY, SDLK_RETURN);
        draw(EQUIPMENT);
        items.click(EQUIPMENT, SMALL, SMALL.x() + 50, SMALL.y() + 36, false);
        assertEquals(List.of(TWO, ONE, ARROWS), direct.stream().map(Command::item).toList());
        assertEquals(List.of("equip", "equip", "unequip"), direct.stream().map(Command::op).toList());
        assertEquals(3, direct.stream().map(c -> UUID.fromString(c.requestId())).distinct().count());
        assertFalse(items.key(MAP, SDLK_RETURN));
        assertTrue(orders.isEmpty());
    }

    /** A click from the last paint cannot activate the replacement at the same index. */
    @Test @Tag("JADV-25") void replacement() {
        var body = new Box(0, 0, 276, 186);
        var g = new BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            items.update(play(7, Set.of(ONE)), null);
            assertTrue(items.content(g, INVENTORY, body));
            items.update(play(8, Set.of(TWO)), null);
            items.click(INVENTORY, body, 15, 36, false);
            assertTrue(direct.isEmpty());
            assertTrue(items.content(g, INVENTORY, body));
            items.click(INVENTORY, body, 15, 36, false);
            items.click(INVENTORY, body, 15, 36, false);
            assertEquals(List.of(TWO), direct.stream().map(Command::item).toList());
        } finally {
            g.dispose();
        }
    }

    /** A storage read without contact or at the wrong revision releases no rows. */
    @Test @Tag("JADV-82") void storage() {
        var release = play(4, Set.of(ONE));
        items.update(release, details(3, true, ""));
        items.key(INVENTORY, SDLK_L);
        draw(INVENTORY);
        click(85, 10);
        assertEquals(1, reads);
        items.key(INVENTORY, SDLK_RETURN);
        items.update(release, details(4, false, ""));
        draw(INVENTORY);
        items.key(INVENTORY, SDLK_RETURN);
        assertTrue(orders.isEmpty());
        items.key(INVENTORY, SDLK_R);
        assertEquals(2, reads);
        items.update(release, details(4, true, ""));
        draw(INVENTORY);
        click(70, 38);
        items.key(INVENTORY, SDLK_LEFT);
        draw(INVENTORY);
        click(70, 38);
        assertEquals(List.of("fetch", "store"), orders.stream().map(o -> o.intent().op()).toList());
        assertEquals(List.of(STORED, ONE), orders.stream().map(o -> o.intent().item()).toList());
        assertTrue(orders.stream().allMatch(o -> o.version() == 4 && o.consent().equals("NONE")));
        assertTrue(direct.isEmpty());
    }

    /** Clicking loss twice cannot accept. Explicit consent follows the exact warning and piece. */
    @Test @Tag("JADV-82") void explicitConsent() {
        items.update(play(4, Set.of(ONE, TWO)), details(4, false, ""));
        draw(INVENTORY);
        click(125, 35);
        draw(INVENTORY);
        click(125, 35);
        items.key(INVENTORY, SDLK_J);
        assertTrue(orders.isEmpty());
        items.key(INVENTORY, SDLK_B);
        draw(INVENTORY);
        click(144, 64);
        items.key(INVENTORY, SDLK_DOWN);
        draw(INVENTORY);
        click(170, 35);
        draw(INVENTORY);
        items.key(INVENTORY, SDLK_J);
        items.key(INVENTORY, SDLK_J);
        assertEquals(List.of("drop", "destroy"), orders.stream().map(o -> o.intent().op()).toList());
        assertEquals(List.of(ONE, TWO), orders.stream().map(o -> o.intent().item()).toList());
        assertEquals(List.of("CONFIRMED", "VALUABLE"), orders.stream().map(ItemOrder::consent).toList());
        assertEquals(2, orders.stream().map(o -> UUID.fromString(o.intent().requestId())).distinct().count());
        assertTrue(direct.isEmpty());
    }

    /** No unseen, protected, withdrawn or superseded question can submit a loss. */
    @Test @Tag("JADV-73") @Tag("JADV-82") void withdrawal() {
        var release = play(7, Set.of(ONE));
        for (Struct denied : List.of(details(7, false, "Geschützt"), details(8, true, ""), data("version", "7"))) {
            items.update(release, denied);
            items.key(INVENTORY, SDLK_DELETE);
            draw(INVENTORY);
            items.key(INVENTORY, SDLK_J);
        }
        items.update(release, details(7, true, ""));
        items.key(INVENTORY, SDLK_DELETE);
        items.key(INVENTORY, SDLK_J);
        for (Runnable dismiss : List.<Runnable>of(items::cancel, () -> items.scroll(INVENTORY, 1),
                () -> items.key(INVENTORY, SDLK_RETURN), () -> items.key(INVENTORY, SDLK_ESCAPE),
                () -> items.click(INVENTORY, SMALL, 184, 94, true),
                () -> items.update(play(8, Set.of(TWO)), details(8, true, "")), () -> items.update(null, null))) {
            items.key(INVENTORY, SDLK_DELETE);
            draw(INVENTORY);
            dismiss.run();
            items.key(INVENTORY, SDLK_J);
        }
        assertFalse(items.key(INVENTORY, SDLK_RETURN));
        assertTrue(orders.isEmpty());
        assertTrue(direct.isEmpty());
    }

    /** First attached container. */
    private static final String PACK = new UUID(0, 5).toString();
    /** Second attached container. */
    private static final String QUIVER = new UUID(0, 6).toString();

    /** Display two compatible stacks, a weight-reducing bag and an arrow-only container.
     * @param revision displayed private version
     * @return owner frame independent of the detail response
     */
    private static Play packed(long revision) {
        var self = new Actor("Mira", 2, 3, 0, "idle", 0, Set.of(PACK, QUIVER), null);
        var frame = new Frame(87, List.of(self), Map.of(),
                Map.of(ONE, "bread", TWO, "bread", ARROWS, "arrow", PACK, "pack", QUIVER, "quiver"),
                Set.of(ONE, TWO, ARROWS), "walk", "", "", Map.of(ONE, 7, TWO, 3, ARROWS, 5));
        return new Play(null, frame, 17, 0, List.of(), true, true, 55, null, null, revision,
                null, null, null, null, List.of());
    }

    /** Create approved rows including an active effect that may expire without a revision change.
     * @param revision owner version
     * @param effect released timer or empty
     * @return synthetic private projection
     */
    private static Struct packedDetails(int revision, String effect) {
        var bread = data("id", ONE, "type", "bread", "name", "Brot", "units", 7, "place", "Inventar",
                "warning", "CONFIRMED", "detail", "", "locked", false, "grade", "Gewöhnlich",
                "colour", "#ffffff", "mass", 700);
        var other = data("id", TWO, "type", "bread", "name", "Brot", "units", 3, "place", "Tasche 1",
                "warning", "CONFIRMED", "detail", "", "locked", false, "mass", 75);
        var arrows = data("id", ARROWS, "type", "arrow", "name", "Pfeil", "units", 5, "place", "Tasche 2",
                "warning", "CONFIRMED", "detail", "Geschützt", "locked", true, "mass", 100);
        var pack = data("id", PACK, "type", "pack", "name", "Leichter Rucksack", "units", 1,
                "place", "Angelegt", "bag", "Tasche 1", "grade", "Selten", "colour", "#529aff", "mass", 500);
        var quiver = data("id", QUIVER, "type", "quiver", "name", "Köcher", "units", 1,
                "place", "Angelegt", "bag", "Tasche 2");
        return data("items", List.of(arrows, other, bread, quiver, pack), "version", "" + revision,
                "bank", "Lager beim Dorfschmied", "load", "1 / 40 Plätze · 1875 / 30000 g", "strength", "Kraft 10",
                "sources", "Grundwert 10", "burden", "Normale Last", "effects", effect);
    }

    /** A matched private read supplies mass, grade, sources and time. Expiry clears even without an item change. */
    @Test @Tag("JADV-79") @Tag("JADV-80") @Tag("JADV-81") @Tag("JADV-143") void privateFacts() {
        var play = packed(8);
        var details = packedDetails(8, "Heilung ×1 · 2 s");
        var view = OwnedItems.read(play, details);
        assertEquals(List.of("1 / 40 Plätze", "1875 / 30000 g", "Normale Last", "Kraft 10", "Quellen", "Grundwert 10"),
                view.stats());
        assertEquals(List.of("Heilung ×1 · 2 s"), view.effects());
        assertEquals("Selten", view.bags().getFirst().grade());
        assertEquals(new java.awt.Color(0x529aff), view.bags().getFirst().colour());
        assertEquals(75, view.contents("Tasche 1").getFirst().mass());
        assertTrue(view.contents("Tasche 2").getFirst().locked());
        assertEquals("", view.contents("Tasche 2").getFirst().warning());
        assertTrue(items.update(play, details));
        draw(STATS);
        items.key(STATS, SDLK_DOWN);
        draw(STATS);
        items.key(STATS, SDLK_R);
        draw(EFFECTS);
        assertTrue(items.update(play, packedDetails(8, "")));
        draw(EFFECTS);
        assertTrue(OwnedItems.read(play, packedDetails(8, "")).effects().isEmpty());
        assertTrue(items.update(packed(9), details));
        var stale = OwnedItems.read(packed(9), details);
        assertTrue(stale.bags().isEmpty() && stale.effects().isEmpty() && stale.stats().isEmpty());
        assertEquals(-1, stale.inventory().getFirst().mass());
        assertTrue(items.update(null, null));
        assertFalse(items.key(STATS, SDLK_R));
        assertEquals(1, reads);
    }

    /** Keep each command conditional and preserve the intended destination even for identical stacks. */
    @Test @Tag("JADV-77") @Tag("JADV-78") @Tag("JADV-83") void transferKeys() {
        items.update(packed(4), packedDetails(4, ""));
        items.key(INVENTORY, SDLK_T);
        items.key(INVENTORY, SDLK_END);
        items.key(INVENTORY, SDLK_UP);
        items.key(INVENTORY, SDLK_RETURN);
        items.key(INVENTORY, SDLK_M);
        items.key(INVENTORY, SDLK_UP);
        items.key(INVENTORY, SDLK_RETURN);
        items.key(INVENTORY, SDLK_V);
        items.key(INVENTORY, SDLK_RIGHT);
        draw(INVENTORY);
        items.key(INVENTORY, SDLK_RETURN);
        assertEquals(List.of("Köcher nur für Pfeile"), messages);
        items.key(INVENTORY, SDLK_V);
        items.key(INVENTORY, SDLK_RETURN);
        items.key(BAGS, SDLK_V);
        items.key(BAGS, SDLK_RETURN);
        items.key(BAGS, SDLK_RIGHT);
        draw(BAGS);
        items.key(BAGS, SDLK_V);
        items.key(BAGS, SDLK_RIGHT);
        items.key(BAGS, SDLK_RETURN);
        items.key(BAGS, SDLK_S);
        assertEquals(List.of("split", "merge", "move", "move", "move", "lock"),
                orders.stream().map(o -> o.intent().op()).toList());
        assertEquals(List.of(ONE, ONE, ONE, TWO, ARROWS, ARROWS), orders.stream().map(o -> o.intent().item()).toList());
        assertEquals(List.of("", TWO, PACK, "", PACK, ""), orders.stream().map(ItemOrder::target).toList());
        assertEquals(List.of(6, 2, 1, 1, 1, 1), orders.stream().map(ItemOrder::units).toList());
        assertTrue(orders.stream().allMatch(o -> o.version() == 4 && o.consent().equals("NONE")));
        assertTrue(direct.isEmpty());
    }

    /** All commands remain accessible with the pointer at minimum size, without accepting stale targets. */
    @Test @Tag("JADV-83") void compactPointer() {
        items.update(packed(4), packedDetails(4, ""));
        draw(INVENTORY);
        click(125, 10);
        draw(INVENTORY);
        click(70, 38);
        draw(INVENTORY);
        click(180, 38);
        draw(INVENTORY);
        click(135, 62);
        draw(INVENTORY);
        click(125, 10);
        draw(INVENTORY);
        click(22, 38);
        draw(BAGS);
        draw(INVENTORY);
        click(90, 62);
        assertTrue(items.release(BAGS, SMALL, SMALL.x() + 40, SMALL.y() + 9));
        draw(INVENTORY);
        click(70, 62);
        assertTrue(items.release(BAGS, SMALL, SMALL.x() + 90, SMALL.y() + 62));
        draw(INVENTORY);
        click(136, 63);
        assertEquals(List.of("split", "lock", "move", "merge"), orders.stream().map(o -> o.intent().op()).toList());
        assertEquals(List.of("", "", PACK, TWO), orders.stream().map(ItemOrder::target).toList());
        assertEquals(List.of(2, 1, 1, 1), orders.stream().map(ItemOrder::units).toList());
    }

    /** The press revision is immutable even across a redraw. Lost capture or focus cannot resubmit a drag. */
    @Test @Tag("JADV-73") @Tag("JADV-83") void staleDrag() {
        items.update(packed(4), packedDetails(4, ""));
        draw(INVENTORY);
        click(90, 62);
        items.update(packed(5), packedDetails(5, ""));
        draw(BAGS);
        assertTrue(items.release(BAGS, SMALL, SMALL.x() + 40, SMALL.y() + 9));
        assertEquals(List.of("Inventar geändert. Ziehen abgebrochen."), messages);
        assertFalse(items.release(BAGS, SMALL, SMALL.x() + 40, SMALL.y() + 9));
        draw(INVENTORY);
        click(90, 62);
        assertTrue(items.release(null, null, -1, -1));
        draw(INVENTORY);
        click(90, 62);
        assertTrue(items.cancel());
        assertFalse(items.release(BAGS, SMALL, SMALL.x() + 40, SMALL.y() + 9));
        assertTrue(direct.isEmpty() && orders.isEmpty());
    }

    /** Whole-piece dragging uses the same direct commands as the keyboard. */
    @Test @Tag("JADV-83") void equipmentDrag() {
        items.update(play(4, Set.of(ONE)), details(4, false, ""));
        draw(EQUIPMENT);
        draw(INVENTORY);
        click(80, 66);
        assertTrue(items.release(EQUIPMENT, SMALL, SMALL.x() + 50, SMALL.y() + 33));
        draw(INVENTORY);
        items.click(EQUIPMENT, SMALL, SMALL.x() + 80, SMALL.y() + 66, false);
        assertTrue(items.release(INVENTORY, SMALL, SMALL.x() + 50, SMALL.y() + 33));
        assertEquals(List.of("equip", "unequip"), direct.stream().map(Command::op).toList());
        assertEquals(List.of(ONE, ARROWS), direct.stream().map(Command::item).toList());
        assertTrue(orders.isEmpty());
    }

    /** A pinned bag stays on its slot while the other dock changes its selection. */
    @Test @Tag("JADV-83") void independentBags() {
        items.update(packed(4), packedDetails(4, ""));
        for (var tool : List.of(BAGS, BAG2, BAG3, BAG4)) draw(tool);
        items.click(BAG2, SMALL, SMALL.x() + 80, SMALL.y() + 66, false);
        assertTrue(items.release(BAGS, SMALL, SMALL.x() + 50, SMALL.y() + 9));
        assertEquals(ARROWS, orders.getFirst().intent().item());
        assertEquals(PACK, orders.getFirst().target());
        items.key(BAGS, SDLK_RIGHT);
        items.key(BAGS, SDLK_LEFT);
        items.key(BAG2, SDLK_S);
        assertEquals(ARROWS, orders.getLast().intent().item());
        items.key(BAG3, SDLK_RETURN);
        items.key(BAG4, SDLK_RETURN);
        assertTrue(direct.isEmpty());
        items.update(packed(5), null);
        draw(BAG2);
        items.key(BAG2, SDLK_RETURN);
        assertTrue(direct.isEmpty());
    }

    /** Changing only the timer preserves a choice. A changed revision invalidates it and the queued Enter. */
    @Test @Tag("JADV-73") @Tag("JADV-83") void interruptedTransfer() {
        var play = packed(4);
        items.update(play, packedDetails(4, "Heilung ×1 · 1 s"));
        items.key(INVENTORY, SDLK_T);
        items.key(INVENTORY, SDLK_UP);
        items.update(play, packedDetails(4, ""));
        items.key(INVENTORY, SDLK_RETURN);
        assertEquals(2, orders.getFirst().units());
        items.key(INVENTORY, SDLK_T);
        items.update(packed(5), packedDetails(5, ""));
        draw(INVENTORY);
        items.key(INVENTORY, SDLK_RETURN);
        assertEquals(1, orders.size());
        assertTrue(direct.isEmpty());
        assertEquals(List.of("Inventar geändert. Auswahl abgebrochen."), messages);
    }

    /** A worn stack may receive arrows but cannot be a source. Storage has no lock control. */
    @Test @Tag("JADV-83") void unavailableActions() {
        var worn = data("id", ARROWS, "type", "arrow", "name", "Pfeil", "units", 39,
                "place", "Angelegt", "locked", false);
        var stored = data("id", STORED, "type", "arrow", "name", "Pfeil", "units", 19,
                "place", "Lager", "locked", false);
        items.update(play(4, Set.of()), data("items", List.of(worn, stored), "version", "4", "bank", "Lager zugänglich"));
        items.key(EQUIPMENT, SDLK_M);
        items.key(INVENTORY, SDLK_RIGHT);
        items.key(INVENTORY, SDLK_S);
        items.update(packed(5), packedDetails(5, ""));
        items.key(BAG2, SDLK_T);
        assertEquals(List.of("Erst ablegen.", "Erst aus dem Lager holen.", "Stapel geschützt."), messages);
        assertTrue(orders.isEmpty());
    }

    /** Reject an invalid lock field along with all private display and storage data. */
    @Test @Tag("JADV-82") @Tag("JADV-83") void invalidProtection() {
        var bad = data("id", ONE, "place", "Inventar", "type", "shield", "units", 1, "name", "Schild",
                "warning", "CONFIRMED", "detail", "", "locked", "false");
        var read = data("items", List.of(bad), "version", "4", "bank", "Lager zugänglich",
                "load", "2000 g", "effects", "Blindheit ×1 · 8 s");
        var owned = OwnedItems.read(play(4, Set.of(ONE)), read);
        assertTrue(owned.stats().isEmpty() && owned.effects().isEmpty());
        assertFalse(owned.access());
        assertTrue(owned.inventory().getFirst().warning().isEmpty());
        assertNull(owned.inventory().getFirst().locked());
    }
}
