package org.jadv.client.wizard.model;

import java.util.UUID;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.client.wizard.model.WizardIntervention.Action.*;
import static org.junit.jupiter.api.Assertions.*;

/** Validate independent source and destination, catalogue choice and correlated intervention receipts. */
@Tag("JADV-60")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class WizardInterventionTest {
    /** A player reference includes its arrival and survives only movement within that visit. */
    @Test void selectedArrival() {
        var map = new WizardMap(Wizard.data("level", "Probe", "width", 32, "height", 25));
        String identity = UUID.randomUUID().toString();
        var player = new WizardMap.Entity("player", identity, "then", "Berta", new Point(5, 6), -1);
        var destination = new Point(12.5, 17.5);
        var proposal = new WizardIntervention(TELEPORT, player, destination, "");
        assertFalse(proposal.valid(map));
        map.replaceEntities(java.util.List.of(player));
        assertThrows(UnsupportedOperationException.class, () -> map.getEntities().clear());
        assertTrue(proposal.valid(map));
        assertEquals(Wizard.data("action", "teleport", "key", identity, "arrival", "then", "x", 12.5, "y", 17.5),
                proposal.body());
        assertEquals(identity, proposal.confirmed(Wizard.data("action", "teleport", "key", identity)));
        assertThrows(IllegalArgumentException.class,
                () -> proposal.confirmed(Wizard.data("action", "teleport", "key", UUID.randomUUID().toString())));
        map.replaceEntities(java.util.List.of(new WizardMap.Entity("player", identity, "then", "Berta", new Point(8, 6), -1)));
        assertTrue(proposal.valid(map));
        map.replaceEntities(java.util.List.of(new WizardMap.Entity("player", identity, "now", "Berta", new Point(8, 6), -1)));
        assertFalse(proposal.valid(map));
    }

    /** Unobservable and protected categories do not become local ground targets or arbitrary NPCs. */
    @Test void actionTargets() {
        var map = new WizardMap(Wizard.data("level", "Probe", "width", 32, "height", 25));
        var near = new Point(10, 15);
        var dragon = new WizardMap.Entity("npc", "dragon", "", "Drache", near, -1);
        var merchant = new WizardMap.Entity("npc", "Paula", "", "Paula", near, -1);
        var site = new WizardMap.Entity("vacant", "meadow-sword", "", "Schwert", near, 15);
        var piece = new WizardMap.Entity("item", UUID.randomUUID().toString(), "", "shield", near, -1);
        var hidden = new WizardMap.Entity("inventory", UUID.randomUUID().toString(), "", "shield", near, -1);
        map.replaceEntities(java.util.List.of(dragon, merchant, site, piece));
        assertTrue(new WizardIntervention(RELOCATE, dragon, near, "").valid(map));
        assertFalse(new WizardIntervention(RELOCATE, merchant, near, "").valid(map));
        assertTrue(new WizardIntervention(CREATE, null, near, "shield").valid(map));
        assertTrue(new WizardIntervention(MOVE, piece, near, "").valid(map));
        assertTrue(new WizardIntervention(CHANGE, piece, null, "sword").valid(map));
        assertTrue(new WizardIntervention(REMOVE, piece, null, "").valid(map));
        assertTrue(new WizardIntervention(REFILL, site, null, "").valid(map));
        assertFalse(new WizardIntervention(REMOVE, hidden, null, "").valid(map));
        assertFalse(new WizardIntervention(REFILL, piece, null, "").valid(map));
        assertFalse(new WizardIntervention(CREATE, null, near, "unknown").valid(map));
        assertFalse(new WizardIntervention(MOVE, piece, new Point(-0.5, 15), "").valid(map));
        assertFalse(new WizardIntervention(MOVE, piece, new Point(32, 15), "").valid(map));
        map.replaceEntities(java.util.List.of(dragon,merchant,site));
        assertFalse(new WizardIntervention(REMOVE, piece, null, "").valid(map));
    }
}
