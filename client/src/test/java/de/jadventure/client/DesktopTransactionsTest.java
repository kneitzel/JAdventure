package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CraftExchange;
import de.jadventure.facade.game.client.protocol.LocalPassage;
import de.jadventure.facade.game.client.protocol.MarketExchange;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.PublicExit;
import de.jadventure.facade.game.client.protocol.SwapExchange;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercise contact loss, stale commands and confirmed movement in the native transaction controller. */
class DesktopTransactionsTest {
    /** A view-bound exact test merchant reference. */
    private static final long MERCHANT = 12;
    /** Original checkout route in the synthetic world. */
    private static final String ROUTE = "zone:old/arch";

    /** Withdraw the previous market authority and ignore its late private reply. */
    @Test
    @Tag("JADV-231/F")
    void dropsAQuoteWhenTheMerchantLeavesThePersonalView() {
        var state = new DesktopTransactions();
        var self = VisibleActor.newBuilder().setOwn(true).setX(1.5).setY(1.5).build();
        var contact = VisibleActor.newBuilder().setReference(MERCHANT).setX(2.5).setY(1.5).build();
        state.observe(self, contact, 0);
        state.open(DesktopTransactions.Tool.MARKET, MERCHANT);
        assertEquals(MERCHANT, state.next(0).getPlay().getMarket().getMerchant());
        state.observe(self, null, 5);
        state.receive(reply(Play.newBuilder().setMarket(MarketExchange.newBuilder().setQuote("stale")), ""), true);
        assertNull(state.snapshot().tool());
        assertNull(state.snapshot().quote());
        assertNull(state.next(11));
    }

    /** A new confirmed proposal revision replaces both old consents and old offer rows. */
    @Test
    @Tag("JADV-231/F")
    void replacesBothConsentsWhenTheOtherParticipantChangesTerms() {
        var state = new DesktopTransactions();
        state.open(DesktopTransactions.Tool.SWAP, 0);
        assertEquals(SwapExchange.Command.STATUS, state.next(0).getPlay().getSwap().getCommand());
        state.receive(reply(Play.newBuilder().setSwap(SwapExchange.newBuilder().setProposal("exact").setRevision(4)
                .setOwnConsent(true).setTheirConsent(true)), ""), true);
        assertTrue(state.snapshot().swap().getOwnConsent());
        state.swap(SwapExchange.newBuilder().setCommand(SwapExchange.Command.OFFER).setProposal("exact").setRevision(4));
        assertEquals(4, state.next(1).getPlay().getSwap().getRevision());
        state.receive(reply(Play.newBuilder().setSwap(SwapExchange.newBuilder().setProposal("exact").setRevision(5)), ""), true);
        assertEquals(5, state.snapshot().swap().getRevision());
        assertFalse(state.snapshot().swap().getOwnConsent());
        assertFalse(state.snapshot().swap().getTheirConsent());
    }

    /** Hold gameplay until both the original journey and its new visit are confirmed. */
    @Test
    @Tag("JADV-230/F")
    void continuesPrivatePendingReceiptReadsWithoutRepeatingDeparture() {
        var state = new DesktopTransactions();
        state.open(DesktopTransactions.Tool.TRAVEL, 0);
        assertEquals("travel-options", state.next(0).getPlay().getAction());
        state.receive(reply(Play.newBuilder().setAction("travel-options")
                .addPublicExits(PublicExit.newBuilder().setRoute(ROUTE)), ""), true);
        state.previewTravel(ROUTE);
        var preview = state.next(1).getPlay();
        String order = preview.getActionId();
        state.receive(reply(Play.newBuilder().setItem(ROUTE).setActionId(order)
                .setLocalPassage(LocalPassage.newBuilder().setQuote("original").setQuoteUntilMs(99)), "TRAVEL_QUOTED"), true);
        assertEquals(order, state.depart());
        assertTrue(state.snapshot().travelBlocked());
        assertEquals("travel", state.next(2).getPlay().getAction());
        assertFalse(state.receive(reply(Play.newBuilder().setActionId(order), "TRAVEL_PENDING"), false));
        state.close();
        state.open(DesktopTransactions.Tool.CRAFT, 0);
        assertEquals(DesktopTransactions.Tool.TRAVEL, state.snapshot().tool());
        assertEquals("travel-receipt", state.next(3).getPlay().getAction());
        assertFalse(state.receive(reply(Play.newBuilder().setActionId(order), "TRAVEL_PENDING"), false));
        assertTrue(state.snapshot().travelBlocked());
        assertEquals(order, state.next(1_000_000_004).getPlay().getActionId());
        assertTrue(state.receive(reply(Play.newBuilder().setActionId(order), "TRAVEL_CONFIRMED"), true));
        assertFalse(state.snapshot().travelBlocked());
        assertNotNull(state.snapshot().receipt());
        assertNull(state.next(1_000_000_005));
    }

    /** Stop polling a detached terminal result while retaining its private receipt and input lock. */
    @Test
    @Tag("JADV-230/F")
    void settlesBothDetachedResultsWithoutReopeningOldControls() {
        for (String terminal : java.util.List.of("TRAVEL_CONFIRMED", "TRAVEL_REFUNDED")) {
            var state = new DesktopTransactions();
            state.open(DesktopTransactions.Tool.TRAVEL, 0);
            state.next(0);
            state.receive(reply(Play.newBuilder().addPublicExits(PublicExit.newBuilder().setRoute(ROUTE)), ""), true);
            state.previewTravel(ROUTE);
            String order = state.next(1).getPlay().getActionId();
            state.receive(reply(Play.newBuilder().setItem(ROUTE).setActionId(order), "TRAVEL_QUOTED"), true);
            assertEquals(order, state.depart());
            assertEquals("travel", state.next(2).getPlay().getAction());
            assertFalse(state.receive(reply(Play.newBuilder().setActionId(order), "TRAVEL_PENDING"), false));
            assertEquals("travel-receipt", state.next(3).getPlay().getAction());
            assertFalse(state.receive(reply(Play.newBuilder().setActionId(order), terminal), false));
            assertTrue(state.snapshot().detachedTerminal());
            assertFalse(state.snapshot().travelBlocked());
            assertTrue(state.blocksPlay());
            assertEquals(order, state.snapshot().receipt().getPlay().getActionId());
            assertEquals(terminal, state.snapshot().receipt().getMessage());
            state.open(DesktopTransactions.Tool.MARKET, MERCHANT);
            state.close();
            assertEquals(DesktopTransactions.Tool.TRAVEL, state.snapshot().tool());
            assertNull(state.next(Long.MAX_VALUE));
        }
    }

    /** Cancel unconfirmed work as soon as the observed user changes its actual cell. */
    @Test
    @Tag("JADV-237/K")
    void withdrawsWorkshopConfirmationWhenThePlayerMoves() {
        var state = new DesktopTransactions();
        state.observe(VisibleActor.newBuilder().setOwn(true).setX(1.5).build(), null, 0);
        state.open(DesktopTransactions.Tool.CRAFT, 0);
        state.next(0);
        state.receive(reply(Play.newBuilder().setCraft(CraftExchange.getDefaultInstance()), ""), true);
        state.craft(CraftExchange.newBuilder().setOperation(CraftExchange.Operation.BEGIN));
        state.next(1);
        state.receive(reply(Play.newBuilder().setCraft(CraftExchange.newBuilder().setOrder("first").setReadyMs(25).setExpiresMs(99)), ""), true);
        assertEquals("first", state.snapshot().work().getOrder());
        state.observe(VisibleActor.newBuilder().setOwn(true).setX(2.5).build(), null, 5);
        assertNull(state.snapshot().work());
        assertEquals("CONTACT_CHANGED", state.snapshot().notice());
    }

    /**
     * Wrap one synthetic correlated account response.
     * @param play checked private payload for the chosen workflow
     * @param notice matched server status
     * @return generated response supplied to the state reducer
     */
    private static Account reply(Play.Builder play, String notice) {
        return Account.newBuilder().setOperation("play").setPlay(play).setMessage(notice).build();
    }
}
