package org.jadv.client.account;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.UUID;
import org.jadv.client.render.equipment.Gear;
import org.jadv.client.render.equipment.Outfit;
import org.jadv.client.render.model.ClassMarks;
import org.jadv.client.workspace.VisitPanel;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.model.Vocation;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.client.account.AccountForm.*;
import static org.junit.jupiter.api.Assertions.*;

/** The browsing state is pure UI data and holds no connection. */
@Tag("JADV-46") @Tag("JADV-47") @Tag("JADV-103")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class CharacterPickerTest {
    /** Server-published example. */
    private static final Race HUMAN = new Race("human", "Mensch", "", 180, 43, 100, 100, "human", true);
    /** Candidate for another model. */
    private static final Race OTHER = new Race("dragon", "Drache", "", 210, 80, 110, 130, "dragon", true);
    /** One stored class. */
    private static final Hero FIRST = new Hero(UUID.randomUUID(), "Falk", "human", "rogue");
    /** Confirmed character independent of the browsed row. */
    private static final Hero SECOND = new Hero(UUID.randomUUID(), "Luna", "human", "priest");
    /** Authorised roster at capacity. */
    private static final Roster FULL = new Roster("", "", SECOND.id(), List.of(FIRST, SECOND),
            List.of(HUMAN, OTHER), "level", "", 2);

    /** Every cosmetic change is independent of the immutable server selection. */
    @Test void browse() {
        var picker = new CharacterPicker(FULL, null, null);
        assertEquals(SECOND, picker.hero());
        assertFalse(picker.screen().controls().contains(NEW));
        assertEquals("priest", picker.vocation().key());
        assertTrue(picker.adjust(COLOR, 1));
        assertTrue(picker.adjust(BODY, -1));
        picker.adjust(GAIT, 1);
        assertEquals(new CharacterPicker.Look(1, 2, "walk", Outfit.BASE, BodyForm.HUMAN_MALE, "priest"), picker.look());
        picker.adjust(GAIT, 1);
        assertEquals("run", picker.look().clip());
        picker.adjust(POSE, 1);
        assertEquals("attack", picker.look().clip());
        picker.adjust(POSE, 1);
        assertEquals("block", picker.look().clip());
        picker.adjust(FORWARD, 1);
        assertEquals(new CharacterPicker.Look(0, 0, "idle", Outfit.BASE, BodyForm.HUMAN_MALE, "rogue"), picker.look());
        assertEquals("rogue", picker.vocation().key());
        assertEquals(FIRST, picker.hero());
        assertEquals(SECOND.id(), FULL.selected());
        picker.adjust(PREVIOUS, 1);
        assertEquals(SECOND, picker.hero());
    }

    /** Cycle all parts, mix two, equip a sample and switch characters without a write. */
    @Test @Tag("JADV-18") void mix() {
        var picker = new CharacterPicker(FULL, null, null);
        assertTrue(picker.screen().controls().containsAll(CharacterPicker.PREVIEW));
        for (var region : Outfit.Region.values()) {
            assertTrue(picker.caption(REGION).contains(region.getLabel()));
            for (var style : Outfit.Style.values()) {
                assertEquals(style, picker.look().outfit().style(region));
                picker.adjust(STYLE, 1);
            }
            picker.adjust(REGION, 1);
        }
        picker.adjust(SUIT, 1);
        picker.adjust(STYLE, 1);
        assertTrue(picker.caption(SUIT).contains("Gemischt"));
        picker.adjust(GEAR, 7);
        var chosen = picker.look().outfit();
        assertEquals(Outfit.Style.KNIGHT, chosen.style(Outfit.Region.CHEST));
        assertEquals(Outfit.Style.RANGER, chosen.style(Outfit.Region.BOOTS));
        assertEquals(java.util.Set.of(Gear.Type.GREATSWORD, Gear.Type.CHEST, Gear.Type.LEGS), chosen.equipment());
        picker.adjust(FORWARD, 1);
        assertEquals(Outfit.BASE, picker.look().outfit());
        assertEquals(SECOND.id(), FULL.selected());
    }

    /** Only the confirmed UUID can enter. A legacy choice remains reversible up to admission. */
    @Test @Tag("JADV-48") void entry() {
        var picker = new CharacterPicker(FULL, null, null);
        assertTrue(picker.screen().controls().contains(JOIN));
        assertFalse(picker.screen().controls().contains(TRAIN));
        picker.adjust(PREVIOUS, 1);
        assertFalse(picker.screen().controls().contains(JOIN));
        assertTrue(picker.screen().controls().contains(CHOOSE));
        var old = new Hero(FIRST.id(), FIRST.name(), FIRST.race(), "");
        var roster = new Roster("", "", old.id(), List.of(old), List.of(HUMAN), "drachenwiese", "", 1);
        picker = new CharacterPicker(roster, null, null);
        assertTrue(picker.screen().controls().contains(TRAIN));
        assertFalse(picker.screen().controls().contains(JOIN));
        picker.adjust(TRAIN, 1);
        assertTrue(picker.screen().controls().contains(ADOPT));
        assertEquals(DISCARD, picker.screen().escape());
        assertEquals(CLASS, picker.screen().controls().getFirst());
        picker.adjust(CLASS, -1);
        assertEquals("paladin", picker.vocation().key());
        assertEquals(old, picker.hero());
        picker.adjust(DISCARD, 1);
        assertNull(picker.vocation());
        assertTrue(picker.screen().controls().contains(TRAIN));
        assertFalse(picker.screen().controls().contains(ADOPT));
    }

    /** The workspace starts with the admitted identity and no stale display. */
    @Test @Tag("JADV-51") void withdrawal() {
        var panel = new VisitPanel(FULL);
        assertEquals(SECOND, panel.hero());
        assertNull(panel.camera());
    }

    /** Exercise every class, wrap in both directions and cancel a local draft. */
    @Test void classes() {
        var list = new Roster("", "", null, List.of(), List.of(HUMAN), "level");
        var picker = new CharacterPicker(list, null, null);
        assertTrue(picker.screen().controls().contains(NEW));
        assertFalse(picker.visible());
        picker.adjust(NEW, 1);
        assertTrue(picker.visible());
        assertEquals(DISCARD, picker.screen().escape());
        assertEquals(PUBLIC_NAME, picker.screen().controls().getFirst());
        for (var job : Vocation.HUMAN) {
            assertEquals(job, picker.vocation());
            assertTrue(picker.caption(CLASS).contains(job.name()));
            assertTrue(picker.caption(CLASS).contains(ClassMarks.label(job.key())));
            assertEquals(job.key(), picker.look().vocation());
            picker.adjust(CLASS, 1);
        }
        picker.adjust(CLASS, -1);
        assertEquals(Vocation.HUMAN.getLast(), picker.vocation());
        picker.adjust(DISCARD, 1);
        assertFalse(picker.visible());
        assertNull(picker.vocation());
        var retry = new CharacterPicker(list, null, Vocation.HUMAN.get(2));
        assertEquals(Vocation.HUMAN.get(2), retry.vocation());
    }

    /** Cycle all published forms, keep a rejected draft and reopen the same saved preview. */
    @Test @Tag("JADV-166") void forms() {
        var orc = new Race("orc", "Ork", "", 180, 43, 100, 100, "orc", true);
        var list = new Roster("", "", null, List.of(), List.of(HUMAN, OTHER, orc), "level");
        var picker = new CharacterPicker(list, null, null);
        picker.adjust(NEW, 1);
        assertTrue(picker.screen().controls().contains(FORM));
        for (var form : BodyForm.values()) {
            assertEquals(form, picker.form());
            assertEquals(form, picker.look().form());
            assertTrue(picker.caption(FORM).contains(form.label()));
            picker.adjust(FORM, 1);
        }
        picker.adjust(FORM, -1);
        assertEquals(BodyForm.ORC_FEMALE, picker.form());
        var retry = new CharacterPicker(list, null, picker.vocation(), picker.form());
        assertEquals(picker.look(), retry.look());
        var saved = new Hero(UUID.randomUUID(), "Mira", "orc", picker.vocation().key(), picker.form());
        var roster = new Roster("", "", saved.id(), List.of(saved), list.races(), "level");
        var selected = new CharacterPicker(roster, null, null);
        assertEquals(picker.look(), selected.look());
        assertTrue(selected.screen().controls().contains(JOIN));
        assertFalse(selected.screen().controls().contains(FORM));
    }

    /** A confirmation has exactly two actions and never reuses the previously browsed model. */
    @Test void confirmation() {
        var picker = new CharacterPicker(FULL, FIRST, null);
        assertEquals(List.of(KEEP, DELETE), picker.screen().controls());
        assertEquals(KEEP, picker.screen().escape());
        assertFalse(picker.visible());
        assertNull(picker.hero());
        var unsupported = new Roster("", "", null, List.of(), List.of(OTHER), "level");
        var empty = new CharacterPicker(unsupported, null, Vocation.HUMAN.getFirst());
        assertEquals(List.of(REFRESH, BACK), empty.screen().controls());
        assertFalse(empty.visible());
    }

    /** Keep all four preview buttons separate and reachable inside the design surface. */
    @Test void controls() {
        var picker = new CharacterPicker(FULL, null, null);
        var g = new BufferedImage(CharacterPicker.WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            for (var action : picker.screen().controls()) {
                int x = action.left() + 8;
                int y = action.getTop() + 20;
                assertTrue(x < CharacterPicker.WIDTH && y < HEIGHT);
                var targets = picker.screen().controls().stream().filter(c -> c.hit(x, y, false)).toList();
                assertEquals(List.of(action), targets);
                action.draw(g, null, picker.caption(action), true, false);
            }
            picker.draw(g, false);
        } finally {
            g.dispose();
        }
    }
}
