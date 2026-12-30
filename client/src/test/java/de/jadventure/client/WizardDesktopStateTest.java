package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.WizardGround;
import de.jadventure.facade.game.client.protocol.WizardGround.Action;
import de.jadventure.facade.game.client.protocol.WizardGroundObject;
import de.jadventure.facade.game.client.protocol.WizardGroundProposal;
import de.jadventure.facade.game.client.protocol.WizardGroundView;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify that privileged ground-tool requests stay in the exact wizard generation.
 *
 * <p>Model open, prepare, close, region refresh and explicit commit using typed replies.
 * Late or mismatched responses cannot restore a previous view. A valid commit
 * receipt remains available while the current region refreshes.</p>
 */
@Tag("JADV-232")
@Tag("JADV-232/H")
final class WizardDesktopStateTest {
    /** Scope held by the test wizard connection. */
    private static final String AREA = "instance:wizard-test";
    /** One exact released ground object. */
    private static final String PIECE = "c1c47acd-45a6-451c-aeab-53f69179201f";
    /** Original explicitly prepared edit. */
    private static final String ORDER = "a52d72a8-e020-485b-81b3-c16a5c96bf4f";
    /** Latest confirmed area revision. */
    private static final long REVISION = 4;

    /** Discard a delayed region when the window was closed and immediately reopened. */
    @Test
    void openingAgainDoesNotAdoptThePreviousGeneration() {
        var state = new WizardDesktopState();
        state.open(1, 2);
        assertEquals(1, state.next().getX());
        state.close();
        assertFalse(state.snapshot().open());
        state.open(17, 18);
        assertNull(state.next());
        state.receive(reply("WIZARD_GROUND_REGION", region(1, 2)));
        assertNull(state.snapshot().region());
        assertEquals(17, state.next().getX());
        state.receive(reply("WIZARD_GROUND_REGION", region(17, 18)));
        assertEquals(17, state.snapshot().region().getX());
        assertFalse(state.snapshot().busy());
    }

    /** A late accepted draft is cancelled before the new editor can send any other wizard command. */
    @Test
    void closingDuringPrepareCancelsBeforeOpeningTheNextRegion() {
        var state = showRegion();
        state.request(move());
        assertEquals(Action.PREPARE_MOVE, state.next().getAction());
        state.close();
        state.open(17, 18);
        state.receive(reply("WIZARD_CONFIRM_REQUIRED", proposal(true)));
        assertNull(state.snapshot().preview());
        assertEquals(Action.CANCEL, state.next().getAction());
        state.receive(reply("WIZARD_CANCELLED", WizardGroundView.getDefaultInstance()));
        assertEquals(Action.REGION, state.next().getAction());
        state.receive(reply("WIZARD_GROUND_REGION", region(17, 18)));
        assertNull(state.next());
    }

    /** An explicit exact confirm refreshes the map while keeping the original committed receipt. */
    @Test
    void requiresAnExactExplicitConfirmationAndKeepsTheReceiptDuringRefresh() {
        var state = showRegion();
        state.request(move().toBuilder().setRevision(REVISION - 1).build());
        assertNull(state.next());
        state.request(move());
        assertEquals(Action.PREPARE_MOVE, state.next().getAction());
        state.receive(reply("WIZARD_CONFIRM_REQUIRED", proposal(true)));
        var confirm = WizardGround.newBuilder().setAction(Action.CONFIRM).setArea(AREA).setProposal(ORDER).build();
        state.request(confirm.toBuilder().setArea("instance:foreign").build());
        state.request(confirm.toBuilder().setProposal(PIECE).build());
        assertNull(state.next());
        assertEquals(ORDER, state.snapshot().preview().getId());
        state.request(confirm);
        assertEquals(confirm, state.next());
        state.receive(reply("WIZARD_APPLIED", proposal(false)));
        assertNull(state.snapshot().preview());
        assertNull(state.snapshot().region());
        assertEquals(ORDER, state.snapshot().receipt().getId());
        var refresh = state.next();
        assertEquals(Action.REGION, refresh.getAction());
        assertEquals(AREA, refresh.getArea());
        state.receive(reply("WIZARD_GROUND_REGION", region(0, 0).toBuilder().setRevision(REVISION + 1).build()));
        assertEquals(REVISION + 1, state.snapshot().region().getRevision());
        assertEquals(ORDER, state.snapshot().receipt().getId());
        assertNull(state.next());
    }

    /** Even a successful status is refused if its edited location does not match the proposal. */
    @Test
    void clearsPrivilegedContentAfterAMismatchedPreview() {
        var state = showRegion();
        state.request(move());
        assertEquals(move(), state.next());
        var forged = proposal(true).toBuilder().setProposal(proposal(true).getProposal().toBuilder().setY(9)).build();
        state.receive(reply("WIZARD_CONFIRM_REQUIRED", forged));
        assertNull(state.snapshot().region());
        assertNull(state.snapshot().preview());
        assertNull(state.snapshot().receipt());
        assertEquals("WIZARD_UNAVAILABLE", state.snapshot().status());
    }

    /** Deliberate selection remains usable across a pan but expires after a revision change. */
    @Test
    void carriesAnExplicitSelectionOnlyAcrossCameraWindowsOfTheSameRevision() {
        var state = showRegion();
        var exposed = state.snapshot().region().getObjects(0);
        state.select(exposed.toBuilder().setX(5).build());
        panToEmptyWindow(state, REVISION);
        state.request(move());
        assertNull(state.next());

        state = showRegion();
        state.select(state.snapshot().region().getObjects(0));
        panToEmptyWindow(state, REVISION);
        state.request(move());
        assertEquals(move(), state.next());

        state = showRegion();
        state.select(state.snapshot().region().getObjects(0));
        panToEmptyWindow(state, REVISION + 1);
        state.request(move().toBuilder().setRevision(REVISION + 1).build());
        assertNull(state.next());
    }

    /**
     * Display a different camera region that does not contain the original target.
     * @param state editor performing the pan
     * @param revision authoritative revision of the newly displayed region
     */
    private static void panToEmptyWindow(WizardDesktopState state, long revision) {
        state.request(WizardGround.newBuilder().setAction(Action.REGION).setArea(AREA).setX(16).setY(16).build());
        assertEquals(Action.REGION, state.next().getAction());
        var other = region(16, 16).toBuilder().clearObjects().setRevision(revision).build();
        state.receive(reply("WIZARD_GROUND_REGION", other));
    }

    /** Withdrawal drops both any visual reply and queued cleanup for the previous visit. */
    @Test
    void losingTheVisitDiscardsQueuedOperationsAndLateReplies() {
        var state = showRegion();
        state.request(move());
        assertEquals(move(), state.next());
        state.revoke();
        state.receive(reply("WIZARD_CONFIRM_REQUIRED", proposal(true)));
        assertFalse(state.snapshot().open());
        assertFalse(state.snapshot().busy());
        assertNull(state.snapshot().region());
        assertNull(state.snapshot().preview());
        assertNull(state.next());
    }

    /** {@return an editor for a visit with one confirmed loose object in its first region} */
    private static WizardDesktopState showRegion() {
        var state = new WizardDesktopState();
        state.open(0, 0);
        assertTrue(state.snapshot().busy());
        assertEquals(Action.REGION, state.next().getAction());
        state.receive(reply("WIZARD_GROUND_REGION", region(0, 0)));
        return state;
    }

    /**
     * Build a bounded confirmed area projection.
     * @param x current camera origin
     * @param y current camera origin
     * @return one checked test region
     */
    private static WizardGroundView region(int x, int y) {
        return WizardGroundView.newBuilder().setArea(AREA).setWidth(40).setHeight(40).setX(x).setY(y)
                .setRevision(REVISION).addRows("....").addObjects(WizardGroundObject.newBuilder()
                        .setId(PIECE).setPieceId(PIECE).setX(2).setY(3).setTemplate("item:staff").setUnits("1")).build();
    }

    /** {@return exact existing ground move in the first confirmed area revision} */
    private static WizardGround move() {
        return WizardGround.newBuilder().setAction(Action.PREPARE_MOVE).setArea(AREA).setRevision(REVISION)
                .setTarget(PIECE).setX(5).setY(6).build();
    }

    /**
     * Build the private view for a candidate or its committed counterpart.
     * @param draft whether a confirmation deadline remains
     * @return exact proposal or durable receipt for the active area
     */
    private static WizardGroundView proposal(boolean draft) {
        var value = WizardGroundProposal.newBuilder().setAction(Action.PREPARE_MOVE).setId(ORDER).setTarget(PIECE)
                .setX(5).setY(6);
        if (draft) {
            value.setUntil("2026-12-30T12:00:30Z");
        }
        return WizardGroundView.newBuilder().setArea(AREA).setProposal(value).build();
    }

    /**
     * Build the typed response delivered on the current wizard request.
     * @param status safe response code
     * @param view current private response
     * @return matching account frame
     */
    private static Account reply(String status, WizardGroundView view) {
        return Account.newBuilder().setOperation(WizardDesktopState.OPERATION).setMessage(status)
                .setWizard(true).setWizardGroundView(view).build();
    }
}
