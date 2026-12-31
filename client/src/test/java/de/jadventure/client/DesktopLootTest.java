package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.LootBatchResult;
import de.jadventure.facade.game.client.protocol.LootEntry;
import de.jadventure.facade.game.client.protocol.LootExchange;
import de.jadventure.facade.game.client.protocol.LootExchange.Command;
import de.jadventure.facade.game.client.protocol.Play;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Check that the ordinary desktop separates an absent confirmation from the owner-only result of the same loot order.
 * These tests verify generated intentions and the private view reducer without assuming successful delivery.
 */
class DesktopLootTest {
    /** Exact privately released synthetic claim identity. */
    private static final LootEntry CLAIM = LootEntry.newBuilder().setId("00000000-0000-0000-0000-000000000811")
            .setLabel("Übungszeichen").setUnits("1").build();

    /** Keep the authority pending after a dropped reply and reconcile the same exact order on explicit retry. */
    @Test
    void repeatsTheSameAttemptAfterMissingConfirmation() {
        var tool = new DesktopLoot();
        tool.open(null);
        assertEquals(Command.LIST, tool.next().getPlay().getLoot().getCommand());
        tool.receive(available(false));
        tool.select(CLAIM);
        var attempt = tool.confirm(CLAIM, false);
        var originalRequest = tool.next().getPlay().getLoot();
        assertEquals(attempt.order(), originalRequest.getOrder());
        assertEquals(attempt.claims(), originalRequest.getClaimsList());
        tool.receive(Account.getDefaultInstance());
        assertTrue(tool.snapshot().unresolved());
        assertEquals("LOOT_UNCONFIRMED", tool.snapshot().notice());
        assertNull(tool.snapshot().receipt());
        assertEquals(CLAIM, tool.snapshot().list().getEntries(0));
        tool.retry();
        assertEquals(originalRequest, tool.next().getPlay().getLoot());
        var receipt = LootBatchResult.newBuilder().setOrder(attempt.order()).addClaimed(CLAIM.getId()).setStatus("APPLIED").build();
        tool.receive(settlement(Command.CLAIM_BATCH, receipt));
        assertEquals(receipt, tool.snapshot().receipt());
        assertFalse(tool.snapshot().unresolved());
        assertEquals(Command.LIST, tool.next().getPlay().getLoot().getCommand());
    }

    /** Never treat a missing original receipt as collected, even when the owner knows its attempted order. */
    @Test
    void keepsReadOnlyLookupSeparateFromCollection() {
        var first = new DesktopLoot();
        first.open(null);
        first.next();
        first.receive(available(false));
        first.select(CLAIM);
        var firstAttempt = first.confirm(CLAIM, false);
        var second = new DesktopLoot();
        second.open(null);
        second.next();
        second.receive(available(false));
        second.lookup(firstAttempt.order());
        var inquiry = second.next();
        assertEquals("play", inquiry.getOperation());
        assertEquals(Command.BATCH_RECEIPT, inquiry.getPlay().getLoot().getCommand());
        assertTrue(inquiry.getPlay().getLoot().getClaimsList().isEmpty());
        var denied = LootBatchResult.newBuilder().setOrder(firstAttempt.order()).setStatus("UNAVAILABLE").build();
        second.receive(settlement(Command.BATCH_RECEIPT, denied));
        assertNull(second.snapshot().receipt());
        assertNull(second.snapshot().attempt());
        assertEquals("LOOT_RECEIPT_MISSING", second.snapshot().notice());
    }

    /** Keep the last confirmed hint while rows remain and replace it only with the next confirmed outcome. */
    @Test
    void preservesTheRemainingHintDuringRefreshAndOriginalRetry() {
        var tool = new DesktopLoot();
        tool.open(null);
        tool.next();
        tool.receive(available(true));
        assertTrue(tool.snapshot().more());
        tool.selectBatch();
        var attempt = tool.confirm(null, true);
        assertTrue(attempt.claims().isEmpty());
        tool.next();
        tool.receive(Account.getDefaultInstance());
        assertTrue(tool.snapshot().more());
        tool.page(0);
        tool.next();
        tool.receive(available(true));
        assertTrue(tool.snapshot().more());
        tool.retry();
        tool.next();
        var completed = LootBatchResult.newBuilder().setOrder(attempt.order()).setStatus("APPLIED").addClaimed(CLAIM.getId()).build();
        tool.receive(settlement(Command.CLAIM_BATCH, completed));
        assertFalse(tool.snapshot().more());
    }

    /** A failed refresh cannot turn an empty envelope into authoritative balances or clear the last confirmed hint. */
    @Test
    void missingListPayloadRetainsTheLastConfirmedHint() {
        var tool = new DesktopLoot();
        tool.open(null);
        tool.next();
        tool.receive(available(true));
        assertTrue(tool.snapshot().more());
        tool.page(0);
        tool.next();
        tool.receive(Account.getDefaultInstance());
        assertNull(tool.snapshot().list());
        assertEquals("LOOT_UNREADABLE", tool.snapshot().notice());
        assertTrue(tool.snapshot().more());
    }

    /** A definite full-inventory response is never an original receipt or a pending repeat on a later visit. */
    @Test
    void finishedRefusalDoesNotReopenAsAnUnconfirmedOrder() {
        var first = new DesktopLoot();
        first.open(null);
        first.next();
        first.receive(available(true));
        first.selectBatch();
        var attempt = first.confirm(null, true);
        first.next();
        var refusal = LootBatchResult.newBuilder().setOrder(attempt.order()).setStatus("FULL").setMore(true).build();
        first.receive(settlement(Command.CLAIM_BATCH, refusal));
        assertEquals("LOOT_FULL", first.snapshot().notice());
        assertNull(first.snapshot().receipt());
        assertFalse(first.snapshot().unresolved());
        assertTrue(first.snapshot().more());
        first.next();
        first.receive(available(true));
        first.lookup(attempt.order());
        first.next();
        var missing = LootBatchResult.newBuilder().setOrder(attempt.order()).setStatus("UNAVAILABLE").build();
        first.receive(settlement(Command.BATCH_RECEIPT, missing));
        assertEquals("LOOT_RECEIPT_MISSING", first.snapshot().notice());
        assertNull(first.snapshot().receipt());
        assertFalse(first.snapshot().unresolved());
        assertTrue(first.snapshot().more());
        var rejoined = new DesktopLoot();
        rejoined.open(first.remembered());
        rejoined.next();
        rejoined.receive(available(true));
        rejoined.retry();
        assertNull(rejoined.next());
        rejoined.select(CLAIM);
        assertFalse(rejoined.confirm(CLAIM, false).order().equals(attempt.order()));
    }

    /** A genuinely unconfirmed order remains repeatable after the same owner's exact visit is rebuilt. */
    @Test
    void unresolvedOrderSurvivesReentryWithTheSameExactSelection() {
        var first = new DesktopLoot();
        first.open(null);
        first.next();
        first.receive(available(false));
        first.select(CLAIM);
        first.confirm(CLAIM, false);
        var sent = first.next().getPlay().getLoot();
        var rejoined = new DesktopLoot();
        rejoined.open(first.remembered());
        rejoined.next();
        rejoined.receive(available(false));
        assertTrue(rejoined.snapshot().unresolved());
        rejoined.retry();
        assertEquals(sent, rejoined.next().getPlay().getLoot());
    }

    /**
     * Build an authenticated list of test claims rather than a collection or a receipt.
     * @param more current authoritative indication of outstanding claims after a prior collection
     * @return owner-only confirmed claim list and current hint
     */
    private static Account available(boolean more) {
        return Account.newBuilder().setPlay(Play.newBuilder().setLoot(LootExchange.newBuilder().setCommand(Command.LIST)
                .setMoreClaims(more).addEntries(CLAIM))).build();
    }

    /**
     * Attach a typed original operation result to its generated owner-only reply.
     * @param command exact meaning of this response
     * @param result original confirmed reply or typed unavailable result
     * @return framed generated account reply for the authorized operation
     */
    private static Account settlement(Command command, LootBatchResult result) {
        return Account.newBuilder().setPlay(Play.newBuilder().setLoot(LootExchange.newBuilder().setCommand(command).setBatch(result))).build();
    }
}
