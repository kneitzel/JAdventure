package de.jadventure.client;

import de.jadventure.client.view.PersonalViewState.Scene;
import de.jadventure.client.view.PersonalViewState.Terrain;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.FactionStanding;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.QuestChoice;
import de.jadventure.facade.game.client.protocol.QuestDecision;
import de.jadventure.facade.game.client.protocol.QuestExchange;
import de.jadventure.facade.game.client.protocol.QuestExchange.Choice;
import de.jadventure.facade.game.client.protocol.QuestExchange.Command;
import de.jadventure.facade.game.client.protocol.QuestGuide;
import de.jadventure.facade.game.client.protocol.QuestLine;
import de.jadventure.facade.game.client.protocol.QuestOffer;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Check the dialogue proposal and journal state for one exact visit.
 *
 * <p>Move the observer, replace the offer or withhold the next authorized read to
 * verify stale requests cannot be confirmed. Compare this with the durable receipt
 * path, which can still report an already confirmed operation.</p>
 */
@Tag("JADV-227")
@Tag("JADV-232")
@Tag("JADV-236")
@Tag("JADV-236/D")
final class DesktopQuestStateTest {
    /** Observer's clock before movement, expiry or completion. */
    private static final long NOW = 1_000;
    /** Issued identifying reference of the synthetic quest giver. */
    private static final long SPEAKER = 21;
    /** Original preview identifier. */
    private static final String OFFER = "38a0a9ac-81ae-4a2d-936e-ae3659d2a03e";
    /** Original private run identifier. */
    private static final String RUN = "1697f86d-df78-4e98-9319-a43847c2a665";
    /** Unrelated order or offered identity. */
    private static final String OTHER = "c71716af-b46d-47f3-b73f-55e1386670bf";
    /** Public key of the synthetic assignment. */
    private static final String QUEST = "trail-watch";

    /** Validate the exact confirmation and separately permit a historical lookup without a speaker. */
    @Test
    void confirmsOnlyTheDisplayedOfferAndShowsItsOriginalDecision() {
        var state = ready();
        requestOffer(state);
        state.confirm(OTHER);
        assertNull(state.next(false));
        state.confirm(OFFER);
        var confirm = take(state, false);
        assertEquals(Command.CONFIRM, confirm.getCommand());
        assertEquals(OFFER, confirm.getOfferId());
        assertEquals(confirm.getOrder(), state.snapshot().receiptOrder());
        assertNull(state.snapshot().decision());

        var decision = QuestDecision.newBuilder().setOrder(confirm.getOrder())
                .setOffer(OFFER).setRun(RUN).setChoice(Choice.ACCEPT).build();
        state.receive(reply(QuestExchange.newBuilder().setDecision(decision)));
        assertEquals(decision, state.snapshot().decision());
        assertNull(state.snapshot().offer());
        assertFalse(state.snapshot().engaged());
        assertFalse(state.snapshot().authorized());
        assertTrue(state.snapshot().suppliers().isEmpty());

        assertEquals(Command.JOURNAL, take(state, true).getCommand());
        state.receive(journal());
        assertEquals(Command.CLOSE, take(state, false).getCommand());
        state.receive(reply(QuestExchange.newBuilder()));
        state.observe(scene(4.5, false, false), NOW + 100);
        state.receipt(confirm.getOrder());
        var lookup = take(state, false);
        assertEquals(Command.RECEIPT, lookup.getCommand());
        assertEquals(confirm.getOrder(), lookup.getOrder());
        state.receive(reply(QuestExchange.newBuilder().setDecision(decision)));
        assertEquals(decision, state.snapshot().decision());
    }

    /** A late preview from a lost contact cannot reopen the conversation or introduce a target action. */
    @Test
    void fencesAPreviewAfterTheObserverMovesAndRejectsAnOldOfferAtDeadline() {
        var state = ready();
        var choice = talk(state);
        state.preview(choice);
        assertEquals(Command.PREVIEW, take(state, false).getCommand());
        state.observe(scene(0.5, true, false), NOW + 100);
        state.receive(offer(choice));
        assertNull(state.snapshot().offer());
        assertFalse(state.snapshot().engaged());
        assertEquals("QUEST_CONTACT_LOST", state.snapshot().notice());
        assertEquals(Command.CLOSE, take(state, false).getCommand());
        state.receive(reply(QuestExchange.newBuilder()));
        state.confirm(OFFER);
        assertNull(state.next(false));

        state.observe(scene(1.5, true, false), NOW + 200);
        requestOffer(state);
        state.observe(scene(1.5, true, false), NOW + 500);
        assertNull(state.snapshot().offer());
        assertEquals("QUEST_OFFER_EXPIRED", state.snapshot().notice());
        state.confirm(OFFER);
        assertEquals(Command.CLOSE, take(state, false).getCommand());
    }

    /** An authority read can remove a clicked run or all cues before a pending action dispatches. */
    @Test
    void withdrawsExactRunActionsAndPersonalGuidanceOnFailedRead() {
        var state = ready();
        assertEquals(Set.of(SPEAKER), state.snapshot().suppliers());
        assertEquals(1, state.snapshot().guides().size());
        assertEquals(Command.JOURNAL, take(state, true).getCommand());
        state.pin(RUN, false);
        state.receive(reply(QuestExchange.newBuilder()));
        assertNull(state.next(false), "A clicked row cannot send an action after its exact run was removed");

        assertEquals(Command.JOURNAL, take(state, true).getCommand());
        state.receive(journal());
        var choice = talk(state);
        assertEquals(Command.JOURNAL, take(state, true).getCommand());
        state.preview(choice);
        state.receive(Account.newBuilder().setOperation("play").setMessage("QUEST_UNAVAILABLE").build());
        var snapshot = state.snapshot();
        assertFalse(snapshot.authorized());
        assertTrue(snapshot.guides().isEmpty());
        assertTrue(snapshot.journal().isEmpty());
        assertTrue(snapshot.suppliers().isEmpty());
        assertTrue(snapshot.options().isEmpty());
        assertEquals(Command.CLOSE, take(state, false).getCommand());
        state.receive(reply(QuestExchange.newBuilder()));
        assertNull(state.next(false));
    }

    /** A local expiry or movement takes away the old controls while a dispatched booking can return its receipt. */
    @Test
    void preservesAnInFlightOriginalReceiptAfterLocalOfferWithdrawal() {
        for (boolean expired : List.of(false, true)) {
            var state = ready();
            requestOffer(state);
            state.confirm(OFFER);
            var confirm = take(state, false);
            assertEquals(Command.CONFIRM, confirm.getCommand());

            state.observe(scene(expired ? 1.5 : 0.5, true, false), expired ? NOW + 500 : NOW + 100);
            assertFalse(state.snapshot().engaged());
            assertTrue(state.snapshot().options().isEmpty());
            assertNull(state.snapshot().offer());
            assertTrue(state.snapshot().suppliers().isEmpty());
            assertEquals(expired ? "QUEST_OFFER_EXPIRED" : "QUEST_CONTACT_LOST", state.snapshot().notice());

            var original = decision(confirm.getOrder());
            state.receive(reply(QuestExchange.newBuilder().setDecision(original)));
            assertEquals(original, state.snapshot().decision());
            assertEquals(confirm.getOrder(), state.snapshot().receiptOrder());
            assertFalse(state.snapshot().engaged());
            assertTrue(state.snapshot().options().isEmpty());
            assertNull(state.snapshot().offer());
        }

        var ended = ready();
        requestOffer(ended);
        ended.confirm(OFFER);
        var confirm = take(ended, false);
        ended.revoke();
        ended.receive(reply(QuestExchange.newBuilder().setDecision(decision(confirm.getOrder()))));
        assertNull(ended.snapshot().decision(), "An old visit must not display even an original receipt");
    }

    /** A failed book read preserves exact receipt lookup without restoring any mutation or world cue. */
    @Test
    void looksUpAnOriginalReceiptWithACurrentVisitAndAnUnreadableJournal() {
        var state = ready();
        assertEquals(Command.JOURNAL, take(state, true).getCommand());
        state.receipt(OTHER);
        state.receive(Account.newBuilder().setOperation("play").setMessage("QUEST_UNAVAILABLE").build());
        assertFalse(state.snapshot().authorized());
        assertEquals(Command.RECEIPT, take(state, false).getCommand());
        state.receive(reply(QuestExchange.newBuilder().setDecision(decision(OTHER))));
        assertEquals(decision(OTHER), state.snapshot().decision());
        assertFalse(state.snapshot().authorized());
        assertTrue(state.snapshot().journal().isEmpty());
        assertTrue(state.snapshot().guides().isEmpty());
        assertTrue(state.snapshot().suppliers().isEmpty());

        state.talk(SPEAKER);
        state.pin(RUN, true);
        state.abandon(RUN);
        assertNull(state.next(false));
        state.receipt(OTHER);
        var lookup = take(state, false);
        assertEquals(Command.RECEIPT, lookup.getCommand());
        assertEquals(OTHER, lookup.getOrder());
    }

    /** Pin and faction operations carry only the fields of the actual generated server command. */
    @Test
    void sendsScopedPinsAndKeepsTheActualFactionPageUntilAnExactRead() {
        var state = ready();
        state.factionPage(1);
        assertEquals(0, state.snapshot().factionPage());
        var page = take(state, true);
        assertTrue(page.hasFactionPage());
        assertEquals(1, page.getFactionPage());
        state.receive(journal());
        assertEquals(1, state.snapshot().factionPage());
        state.pin(RUN, false);
        var pin = take(state, false);
        assertEquals(Command.UNPIN, pin.getCommand());
        assertEquals(RUN, pin.getRun());
        assertFalse(pin.hasFactionPage());
        state.receive(journal());
        assertEquals(0, state.snapshot().factionPage());
        assertTrue(state.readRequested(), "The active faction page gets a new explicit read");
    }

    /** Abandon only an owned run after a distinct preview and withdraw its supplier and guide. */
    @Test
    void abandonsOnlyThePreviewedOwnedRunAndWithdrawsItsGuidance() {
        var state = ready();
        state.abandon(OTHER);
        assertNull(state.next(false));
        state.abandon(RUN);
        var preview = take(state, false);
        assertEquals(Command.PREVIEW, preview.getCommand());
        assertEquals(Choice.ABANDON, preview.getChoice());
        assertEquals(RUN, preview.getRun());
        assertEquals(0, preview.getSpeaker());
        state.receive(offer(QuestChoice.newBuilder().setChoice(Choice.ABANDON).setRun(RUN).build()));
        assertTrue(state.snapshot().authorized());
        assertFalse(state.snapshot().guides().isEmpty());

        state.confirm(OFFER);
        var confirmation = take(state, false);
        var original = decision(confirmation.getOrder()).toBuilder().setChoice(Choice.ABANDON).build();
        state.receive(reply(QuestExchange.newBuilder().setDecision(original)));
        assertEquals(original, state.snapshot().decision());
        assertTrue(state.snapshot().guides().isEmpty());
        assertTrue(state.snapshot().suppliers().isEmpty());
    }

    /** Require the personally identified living adjacent NPC and fence delayed data after visit loss. */
    @Test
    void suppressesInvalidContactsAndIgnoresAReadAfterRevocation() {
        var state = ready();
        assertTrue(DesktopQuestState.canTalk(scene(1.5, true, false), SPEAKER));
        assertFalse(DesktopQuestState.canTalk(scene(1.5, true, true), SPEAKER));
        assertFalse(DesktopQuestState.canTalk(scene(1.5, false, false), SPEAKER));
        assertFalse(DesktopQuestState.canTalk(scene(0.5, true, false), SPEAKER));
        assertFalse(DesktopQuestState.canTalk(scene(1.5, true, false), SPEAKER + 1));
        assertEquals(Command.JOURNAL, take(state, true).getCommand());
        state.revoke();
        state.receive(journal());
        assertFalse(state.snapshot().authorized());
        assertTrue(state.snapshot().guides().isEmpty());
        assertNull(state.next(true));
    }

    /** {@return confirmed controller in the synthetic owner's visit} */
    private static DesktopQuestState ready() {
        var state = new DesktopQuestState();
        state.observe(scene(1.5, true, false), NOW);
        assertEquals(Command.JOURNAL, take(state, true).getCommand());
        state.receive(journal());
        return state;
    }

    /**
     * Construct one confirmed personal scene with an adjacent NPC or the result of withdrawing it.
     * @param playerX observed player column
     * @param seen whether the server identifies the quest NPC
     * @param combat whether the observer is in combat
     * @return released scene for the exact player
     */
    private static Scene scene(double playerX, boolean seen, boolean combat) {
        var body = VisibleActor.newBuilder().setOwn(true).setForm("player").setX(playerX).setY(1.5)
                .setCombatLocked(combat).build();
        var npc = VisibleActor.newBuilder().setReference(SPEAKER).setForm("npc").setName("Trail Keeper")
                .setX(2.5).setY(1.5).build();
        return new Scene(new Terrain(0, ViewWire.pair(4, 3), playerX, 1.5, Map.of(), Map.of()),
                seen ? Map.of(1L, body, SPEAKER, npc) : Map.of(1L, body), Map.of(), List.of(), 0);
    }

    /** {@return confirmed journal with an exact owned run, guide, supplier and bounded faction page} */
    private static Account journal() {
        var result = QuestExchange.newBuilder()
                .addJournal(QuestLine.newBuilder().setRun(RUN).setQuest(QUEST).setTitle("Trail Watch")
                        .setPhase("ACTIVE").setDeadlineMs(NOW + 900).setRequired(1).setPinned(true))
                .addFactions(FactionStanding.newBuilder().setFaction("trail"))
                .addSuppliers(SPEAKER).setNextFactionPage(2);
        return Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setQuest(result)
                .addQuestGuides(QuestGuide.newBuilder().setDirection(10))).build();
    }

    /**
     * Open the exact current contact and then see the matching server-approved choice.
     * @param state current authorized desktop state
     * @return released exact choice
     */
    private static QuestChoice talk(DesktopQuestState state) {
        state.talk(SPEAKER);
        var request = take(state, false);
        assertEquals(Command.TALK, request.getCommand());
        assertEquals(SPEAKER, request.getSpeaker());
        var choice = QuestChoice.newBuilder().setChoice(Choice.ACCEPT).setQuest(QUEST)
                .setTitle("Trail Watch").build();
        state.receive(reply(QuestExchange.newBuilder().addOptions(choice)));
        return choice;
    }

    /**
     * Arrange one valid visible preview after the player selects the matching offered choice.
     * @param state current authorized desktop state
     */
    private static void requestOffer(DesktopQuestState state) {
        var choice = talk(state);
        state.preview(choice);
        assertEquals(Command.PREVIEW, take(state, false).getCommand());
        state.receive(offer(choice));
        assertEquals(OFFER, state.snapshot().offer().getId());
    }

    /**
     * Produce one server reply bearing a preview for the exact offered choice.
     * @param choice released dialogue option
     * @return generated matched preview result
     */
    private static Account offer(QuestChoice choice) {
        return reply(QuestExchange.newBuilder().setOffer(QuestOffer.newBuilder().setId(OFFER)
                .setOption(choice).setUntilMs(NOW + 500).setText("Watch the trail.")));
    }

    /**
     * Produce the immutable decision returned for a valid synthetic order.
     * @param order exact original submitted order
     * @return matching private receipt
     */
    private static QuestDecision decision(String order) {
        return QuestDecision.newBuilder().setOrder(order).setOffer(OFFER).setRun(RUN).setChoice(Choice.ACCEPT).build();
    }

    /**
     * Supply one typed response under the existing play operation.
     * @param result generated operation-specific response
     * @return authorized response from the account path
     */
    private static Account reply(QuestExchange.Builder result) {
        return Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setQuest(result)).build();
    }

    /**
     * Read the exact generated request emitted from the controller.
     * @param state controller under test
     * @param read whether the current command should be a poll
     * @return original typed command
     */
    private static QuestExchange take(DesktopQuestState state, boolean read) {
        var request = state.next(read);
        assertNotNull(request);
        assertEquals("play", request.getOperation());
        assertEquals("quest", request.getPlay().getAction());
        return request.getPlay().getQuest();
    }
}
