package de.jadventure.client;

import de.jadventure.client.DesktopCombatState.Event;
import de.jadventure.client.DesktopCombatState.Kind;
import de.jadventure.facade.game.client.protocol.CombatAbility;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.CombatOutcome;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.PendingCombatAction;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Check exact order correlation and the bounded desktop combat log.
 *
 * <p>Feed ordered generated replies and frame snapshots to the state reducer without
 * a render clock. The cases distinguish action acceptance from release and compare
 * cancellations, refusal and zero-effect outcomes. Duplicate or late confirmations
 * must not add an extra outcome or revive an old offer.</p>
 */
@Tag("JADV-225")
@Tag("JADV-232")
@Tag("JADV-245")
final class DesktopCombatStateTest {
    /** Original simulated order key. */
    private static final String ATTACK = "c0000000-0000-0000-0000-000000000001";
    /** Second simulated order key. */
    private static final String FOLLOWUP = "c0000000-0000-0000-0000-000000000002";
    /** Owner's exact simulated revival offer. */
    private static final String REVIVAL = "c0000000-0000-0000-0000-000000000003";
    /** The normal attack used by the desktop. */
    private static final String TECHNIQUE = "combat-action:attack";

    /** An accepted windup starts a warning, while only a confirmed outcome displays damage. */
    @Test
    void separatesAcceptanceFromReleaseAndEffectiveAmounts() {
        var model = new DesktopCombatState();
        var earlier = outcome(FOLLOWUP, 7, "ACCEPTED", 9, 0);
        model.frame(snapshot(8).addOutcomes(earlier).build());
        assertTrue(model.events().isEmpty());

        var submit = order(CombatOrder.Operation.SUBMIT, ATTACK);
        var accepted = snapshot(9).setOrderId(ATTACK).setDecision("ACCEPTED").setDueStep(12)
                .addPendingActions(pending(ATTACK, 12, false)).build();
        assertTrue(model.reply(submit, accepted));
        assertTrue(model.events().isEmpty());
        assertEquals(ATTACK, DesktopCombatState.latestPending(model.current()));
        assertTrue(model.pending(ATTACK));

        var release = outcome(ATTACK, 12, "ACCEPTED", 4, 2);
        var confirmed = snapshot(12).addOutcomes(earlier).addOutcomes(release).build();
        model.frame(confirmed);
        model.frame(confirmed);
        assertFalse(model.pending(ATTACK));
        assertEquals(List.of(Kind.HEAL, Kind.HIT, Kind.RELEASE), model.events().stream().map(Event::kind).toList());
        assertEquals(List.of(2, 4, 0), model.events().stream().map(Event::amount).toList());
        assertTrue(model.events().stream().allMatch(row -> ATTACK.equals(row.orderId()) && row.step() == 12));
    }

    /** Original cancellation clears only confirmed state and is deduplicated against later frames. */
    @Test
    void correlatesExactCancellationAndRejectsLateOrDifferentReplies() {
        var model = new DesktopCombatState();
        var active = snapshot(9).addPendingActions(pending(ATTACK, 12, false))
                .addPendingActions(pending(FOLLOWUP, 18, true)).build();
        var cancel = order(CombatOrder.Operation.CANCEL, FOLLOWUP);
        model.frame(active);
        assertTrue(model.pending(ATTACK));
        assertEquals(FOLLOWUP, DesktopCombatState.latestPending(model.current()));
        assertFalse(model.reply(cancel, snapshot(10).setOrderId(ATTACK).setDecision("CANCELLED").build()));
        assertFalse(model.reply(cancel, snapshot(8).setOrderId(FOLLOWUP).setDecision("CANCELLED").build()));
        assertEquals(active, model.current());
        assertTrue(model.events().isEmpty());

        var cancelled = snapshot(10).setOrderId(FOLLOWUP).setDecision("CANCELLED")
                .addPendingActions(pending(ATTACK, 12, false)).build();
        assertTrue(model.reply(cancel, cancelled));
        assertEquals(ATTACK, DesktopCombatState.latestPending(model.current()));
        assertTrue(model.pending(ATTACK));
        assertFalse(model.pending(FOLLOWUP));
        model.frame(snapshot(11).addPendingActions(pending(ATTACK, 12, false))
                .addOutcomes(outcome(FOLLOWUP, 10, "CANCELLED", 0, 0)).build());
        assertEquals(List.of(Kind.CANCEL), model.events().stream().map(Event::kind).toList());

        model.clear();
        assertFalse(model.reply(cancel, cancelled));
        assertEquals(CombatState.getDefaultInstance(), model.current());
        assertTrue(model.events().isEmpty());
        model.frame(snapshot(13).addOutcomes(outcome(FOLLOWUP, 10, "CANCELLED", 0, 0)).build());
        assertTrue(model.events().isEmpty());
    }

    /** Positional server refusals and zero-effect confirmed releases remain distinct. */
    @Test
    void reportsRefusalAndZeroEffectReleaseInDifferentCategories() {
        var model = new DesktopCombatState();
        model.frame(snapshot(8).build());
        var submit = order(CombatOrder.Operation.SUBMIT, ATTACK);
        var refused = snapshot(8).setOrderId(ATTACK).setDecision("PROTECTED").build();
        assertTrue(model.reply(submit, refused));
        assertTrue(model.reply(submit, refused));
        model.frame(snapshot(12).addOutcomes(outcome(FOLLOWUP, 12, "ACCEPTED", 0, 0)).build());
        assertEquals(List.of(Kind.RELEASE, Kind.FAILURE), model.events().stream().map(Event::kind).toList());
        assertEquals("PROTECTED", model.events().getLast().decision());
    }

    /** A revival for a closed start or a different exact offer cannot be issued from its display. */
    @Test
    void acceptsOnlyTheCurrentServerReadyRevival() {
        var model = new DesktopCombatState();
        model.frame(snapshot(13).setHealth(0).setRevivalOffer(REVIVAL).setRevivalStep(12).setRevivalReady(false).build());
        assertFalse(model.readyToRevive(REVIVAL));
        model.frame(snapshot(14).setHealth(0).setRevivalOffer(REVIVAL).setRevivalStep(12).setRevivalReady(true).build());
        assertTrue(model.readyToRevive(REVIVAL));
        assertFalse(model.readyToRevive(ATTACK));
        model.frame(null);
        assertFalse(model.readyToRevive(REVIVAL));
        assertFalse(model.pending(ATTACK));
    }

    /** A prolonged run retains only recent display entries, separated from ordinary feedback. */
    @Test
    void boundsTheCombinedPresentedFeed() {
        var model = new DesktopCombatState();
        model.frame(snapshot(1).build());
        for (int step = 2; step <= 20; step++) {
            model.frame(snapshot(step).addOutcomes(outcome(ATTACK, step, "ACCEPTED", 1, 0)).build());
        }
        model.other("ITEM_APPLIED");
        var visible = model.events();
        assertEquals(12, visible.size());
        assertEquals(Kind.OTHER, visible.getFirst().kind());
        assertEquals(Kind.HIT, visible.get(1).kind());
        assertEquals(20, visible.get(1).step());
        assertTrue(visible.stream().skip(1).allMatch(event -> event.step() >= 15));
    }

    /** Confirm each source and rank change invalidates a local binding until explicitly captured again. */
    @Test
    @Tag("JADV-232/V")
    void ignoresDelayedRepliesAndInvalidatesSourceRankAndEquipment() {
        var model = new DesktopCombatState();
        var sword = CombatAbility.newBuilder().setTechnique(TECHNIQUE).setSource("SWORD")
                .setEquipment("first-piece").setRankTenths(150).build();
        var mage = CombatAbility.newBuilder().setTechnique("combat-action:fireball").setSource("MAGE/fire")
                .setRankTenths(20).build();
        model.frame(snapshot(5).addAbilities(sword).addAbilities(mage).putWeaponPractice("SWORD", 150).build());
        var first = model.shortcuts().getFirst();
        assertTrue(model.bind(first));
        assertTrue(model.bind(model.shortcuts().getLast()));
        assertEquals(sword, model.binding(1));

        var next = sword.toBuilder().setRankTenths(151).build();
        var frost = mage.toBuilder().setSource("MAGE/frost").build();
        model.frame(snapshot(6).addAbilities(next).addAbilities(frost).putWeaponPractice("SWORD", 151).build());
        assertNull(model.binding(1));
        assertNull(model.binding(2));
        assertFalse(model.bind(first));

        var late = snapshot(6).setOrderId(ATTACK).setDecision("ACCEPTED").addAbilities(sword)
                .addAbilities(mage).putWeaponPractice("SWORD", 150).build();
        assertTrue(model.reply(order(CombatOrder.Operation.SUBMIT, ATTACK), late));
        assertEquals(next, model.shortcuts().getFirst().ability());
        assertEquals(151, model.practice().get("SWORD"));
        assertNull(model.binding(1));
        assertTrue(model.bind(model.shortcuts().getFirst()));
        model.frame(snapshot(7).addAbilities(next.toBuilder().setEquipment("another-piece")).build());
        assertNull(model.binding(1));
        assertFalse(model.shortcuts().getFirst().bound());
        model.frame(null);
        assertTrue(model.shortcuts().isEmpty());
        assertTrue(model.practice().isEmpty());
    }

    /**
     * Make a resource projection at one exact synthetic server step.
     * @param step confirmed area step
     * @return generated private resource image builder
     */
    private static CombatState.Builder snapshot(long step) {
        return CombatState.newBuilder().setStep(step).setHealth(20).setHealthLimit(20).setAvailable(6).setCapacity(9);
    }

    /**
     * Build one exact active or waiting server phase.
     * @param id original order key
     * @param due earliest server step of its next release
     * @param followup whether the phase is waiting behind the current order
     * @return generated own pending row
     */
    private static PendingCombatAction pending(String id, long due, boolean followup) {
        return PendingCombatAction.newBuilder().setOrderId(id).setTechnique(TECHNIQUE).setDueStep(due).setFollowup(followup).build();
    }

    /**
     * Build the original command needed to correlate an ordered private response.
     * @param operation operation being answered
     * @param id original order key
     * @return generated private command
     */
    private static CombatOrder order(CombatOrder.Operation operation, String id) {
        return CombatOrder.newBuilder().setOperation(operation).setOrderId(id).setTechnique(TECHNIQUE).build();
    }

    /**
     * Make an outcome published by a synthetic completed server phase.
     * @param id original order key
     * @param step actual release step
     * @param decision confirmed result
     * @param damage applied health damage
     * @param healing effective health restored
     * @return generated private outcome
     */
    private static CombatOutcome outcome(String id, long step, String decision, int damage, int healing) {
        return CombatOutcome.newBuilder().setOrderId(id).setTechnique(TECHNIQUE).setStep(step).setDecision(decision)
                .setDamage(damage).setHealing(healing).build();
    }
}
