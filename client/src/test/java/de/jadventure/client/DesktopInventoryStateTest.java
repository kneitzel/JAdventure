package de.jadventure.client;

import de.jadventure.client.DesktopInventoryState.Action;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CarryingState;
import de.jadventure.facade.game.client.protocol.HeldPiece;
import de.jadventure.facade.game.client.protocol.InventoryResult;
import de.jadventure.facade.game.client.protocol.Play;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify possession actions against an exact released piece and inventory revision.
 *
 * <p>Drive the reducer with generated reads and receipts. Check that the selected bag
 * slot or loss confirmation cannot outlive its revision, and that recovery from
 * withdrawn storage access preserves the separately released carried view.</p>
 */
@Tag("JADV-222")
@Tag("JADV-232")
@Tag("JADV-244")
final class DesktopInventoryStateTest {
    /** First regular piece carrying the authored weapon template. */
    private static final String FIRST = "f0000000-0000-0000-0000-000000000001";
    /** Other own piece carrying the same authored weapon template. */
    private static final String SECOND = "a0000000-0000-0000-0000-000000000002";
    /** Exact equipped bag selected as a destination. */
    private static final String BAG = "00000000-0000-0000-0000-000000000003";
    /** Authored type usable as an explicit shortcut binding. */
    private static final String TEMPLATE = "item:training-sword";

    /** Verify both directions preserve the exact source and bag and send the originally captured revision. */
    @Test
    void packsAndUnpacksTheExactPieceAndBag() {
        var state = ready(8, sword(FIRST, "carried"), bag());
        assertTrue(state.begin(FIRST, 8));
        assertFalse(state.canMove(Action.PACK, SECOND));
        assertFalse(state.move(Action.PACK, SECOND));
        assertTrue(state.move(Action.PACK, BAG));
        Play pack = take(state, false);
        assertEquals("pack", pack.getAction());
        assertEquals(FIRST, pack.getItem());
        assertEquals(BAG, pack.getCarryingOrder().getTarget());
        assertTrue(pack.hasInventoryRevision());
        assertEquals(8, pack.getInventoryRevision());
        assertEquals("carried", state.snapshot().carrying().getPieces(0).getWhere());

        state.receive(receipt(pack.getActionId(), "pack", 9, "APPLIED"));
        assertEquals("INVENTORY_APPLIED", state.snapshot().notice());
        assertNull(state.snapshot().carrying());
        assertTrue(state.readRequested());
        read(state, 9, sword(FIRST, "contained").toBuilder().setParent(BAG).build(), bag());
        assertTrue(state.begin(FIRST, 9));
        assertFalse(state.canMove(Action.UNPACK, SECOND));
        assertTrue(state.move(Action.UNPACK, ""));
        Play unpack = take(state, false);
        assertEquals("unpack", unpack.getAction());
        assertEquals(FIRST, unpack.getItem());
        assertEquals(BAG, unpack.getCarryingOrder().getTarget());
        assertEquals(9, unpack.getInventoryRevision());
    }

    /** Confirm exact bag slots and explicitly send the zero revision of a first inventory. */
    @Test
    void equipsOnlyTheRequestedBagSlotAtRevisionZero() {
        var carriedBag = bag().toBuilder().setWhere("carried").clearSlots().build();
        var state = ready(0, carriedBag);
        assertTrue(state.begin(BAG, 0));
        assertFalse(state.move(Action.EQUIP, ""));
        assertFalse(state.move(Action.EQUIP_BAG, "PRIMARY_HAND"));
        assertTrue(state.move(Action.EQUIP_BAG, "BAG_3"));
        var order = take(state, false);
        assertEquals("equipBag", order.getAction());
        assertEquals(BAG, order.getItem());
        assertTrue(order.hasInventoryRevision());
        assertEquals(0, order.getInventoryRevision());
        assertEquals("BAG_3", order.getCarryingOrder().getSlot());
        state.receive(receipt(order.getActionId(), "equip_bag", 1, "APPLIED"));
        assertEquals("INVENTORY_APPLIED", state.snapshot().notice());
    }

    /** Require the exact rendered loss confirmation and invalidate it on a newer frame. */
    @Test
    void invalidatesLossFromAnOldFrameOrAReplacedModal() {
        var state = ready(4, sword(FIRST, "carried"));
        assertTrue(state.begin(FIRST, 4));
        assertTrue(state.move(Action.DROP, ""));
        var superseded = state.snapshot().loss();
        assertNull(state.next(false));
        state.cancel();
        assertTrue(state.begin(FIRST, 4));
        assertTrue(state.move(Action.DROP, ""));
        assertFalse(state.confirmLoss(superseded));
        assertNull(state.next(false));

        var old = state.snapshot().loss();
        state.observe(5L);
        assertFalse(state.confirmLoss(old));
        assertNull(state.snapshot().loss());
        assertEquals("INVENTORY_STALE", state.snapshot().notice());
        assertFalse(state.begin(FIRST, 4));
        assertNull(state.next(false));
        read(state, 5, sword(FIRST, "carried"));
        assertTrue(state.begin(FIRST, 5));
        assertTrue(state.move(Action.DESTROY, ""));
        assertTrue(state.confirmLoss(state.snapshot().loss()));
        var confirmed = take(state, false);
        assertEquals("destroy", confirmed.getAction());
        assertEquals(FIRST, confirmed.getItem());
        assertEquals(5, confirmed.getInventoryRevision());
        assertTrue(confirmed.getCarryingOrder().getAcceptLoss());
    }

    /** Drop a reserved intent before dispatch and preserve a matching stale server result when a race wins. */
    @Test
    void protectsAnIntentBeforeAndAfterDispatch() {
        var state = ready(1, sword(FIRST, "carried"));
        assertTrue(state.begin(FIRST, 1));
        assertTrue(state.move(Action.EQUIP, ""));
        state.observe(2L);
        assertNull(state.next(false));
        assertEquals("INVENTORY_STALE", state.snapshot().notice());
        read(state, 2, sword(FIRST, "carried"));
        assertTrue(state.begin(FIRST, 2));
        assertTrue(state.move(Action.EQUIP, ""));
        var equip = take(state, false);
        state.receive(receipt(equip.getActionId(), "equip", 3, "STALE"));
        assertEquals("INVENTORY_STALE", state.snapshot().notice());
        assertNull(state.snapshot().carrying());
        read(state, 2, sword(FIRST, "carried"));
        assertNull(state.snapshot().carrying());
        read(state, 3, sword(FIRST, "carried"));
        assertEquals(3, state.snapshot().carrying().getRevision());
    }

    /** Unavailable exact bindings never substitute, while explicit types use only current carried gear. */
    @Test
    void resolvesOnlyAnExplicitTypeSubstituteFromTheCurrentPrivateProjection() {
        var state = ready(0, sword(FIRST, "carried"), sword(SECOND, "carried"));
        var exact = new DesktopPreferences.Shortcut(FIRST, false);
        var type = new DesktopPreferences.Shortcut(TEMPLATE, true);
        assertEquals(FIRST, state.available(exact).orElseThrow().getId());
        assertEquals(SECOND, state.available(type).orElseThrow().getId());

        state.observe(1L);
        read(state, 1, sword(SECOND, "carried"));
        assertTrue(state.available(exact).isEmpty());
        assertFalse(state.invoke(exact));
        assertEquals("INVENTORY_SHORTCUT_UNAVAILABLE", state.snapshot().notice());
        assertNull(state.next(false));
        assertTrue(state.invoke(type));
        var order = take(state, false);
        assertEquals("equip", order.getAction());
        assertEquals(SECOND, order.getItem());
        assertTrue(order.hasInventoryRevision());
        assertEquals(1, order.getInventoryRevision());

        var otherVisit = ready(1, sword(SECOND, "stored"));
        assertTrue(otherVisit.available(type).isEmpty());
        assertFalse(otherVisit.invoke(exact));
    }

    /** A reserved or otherwise unavailable matching piece cannot mask an eligible alternative. */
    @Test
    void skipsAnIneligibleMatchingPieceAtTheSameRevision() {
        var ineligible = sword(SECOND, "carried").toBuilder().setHandEquipAvailable(false).build();
        var state = ready(6, sword(FIRST, "carried"), ineligible);
        var exact = new DesktopPreferences.Shortcut(SECOND, false);
        var type = new DesktopPreferences.Shortcut(TEMPLATE, true);
        assertTrue(state.available(exact).isEmpty());
        assertEquals(FIRST, state.available(type).orElseThrow().getId());
        assertTrue(state.invoke(type));
        assertEquals(FIRST, take(state, false).getItem());
    }

    /** Apparel uses the exact ordinary equip and unequip orders and remains outside the hand shortcuts. */
    @Test
    @Tag("JADV-244/I")
    void usesServerConfirmedClothingSlotsWithVersionedEquipmentOrders() {
        var robe = HeldPiece.newBuilder().setId(FIRST).setKind("MATERIAL").setWhere("carried")
                .setTemplate("item:starter-robe").setClothingEquipAvailable(true).build();
        var state = ready(6, robe);
        assertTrue(state.available(new DesktopPreferences.Shortcut(FIRST, false)).isEmpty());
        assertTrue(state.begin(FIRST, 6));
        assertTrue(state.move(Action.EQUIP, ""));
        var order = take(state, false);
        assertEquals("equip", order.getAction());
        assertEquals(FIRST, order.getItem());
        assertEquals(6, order.getInventoryRevision());
        state.receive(receipt(order.getActionId(), "equip", 7, "APPLIED"));
        read(state, 7, robe.toBuilder().setWhere("equipped").clearClothingEquipAvailable().addSlots("CHEST").build());
        assertTrue(state.begin(FIRST, 7));
        assertTrue(state.move(Action.UNEQUIP, ""));
        var remove = take(state, false);
        assertEquals("unequip", remove.getAction());
        assertEquals(FIRST, remove.getItem());
        assertEquals(7, remove.getInventoryRevision());
    }

    /** Reject unsigned-looking or unrelated responses and do not republish a read crossing a frame gap. */
    @Test
    void ignoresUncorrelatedResultsAndReadsThatLostAuthority() {
        var state = ready(3, sword(FIRST, "carried"));
        assertTrue(state.begin(FIRST, 3));
        assertTrue(state.move(Action.EQUIP, ""));
        take(state, false);
        state.receive(receipt(SECOND, "equip", 25, "APPLIED"));
        assertEquals("INVENTORY_REJECTED", state.snapshot().notice());
        assertEquals(3, state.snapshot().carrying().getRevision());
        assertEquals("inventory", take(state, true).getAction());
        state.observe(null);
        assertNull(state.snapshot().carrying());
        state.observe(3L);
        state.receive(carrying(25, false, sword(SECOND, "carried")));
        assertNull(state.snapshot().carrying());
        read(state, 3, sword(FIRST, "carried"));
        assertEquals(FIRST, state.snapshot().carrying().getPieces(0).getId());
        take(state, true);
        state.revoke();
        state.receive(carrying(4, false, sword(FIRST, "carried")));
        assertNull(state.snapshot().carrying());
        assertNull(state.next(true));
    }

    /** Withdraw private storage rows and their exact gesture immediately on a confirmed scope change. */
    @Test
    void storageAccessWithdrawalClearsOnlyStorageAndItsGesture() {
        var state = new DesktopInventoryState();
        state.observe(6L);
        take(state, true);
        state.receive(carrying(6, true, sword(FIRST, "carried"), sword(SECOND, "stored")));
        assertTrue(state.begin(SECOND, 6));
        assertTrue(state.canMove(Action.RETRIEVE, ""));
        state.storageChanged();
        assertNull(state.snapshot().selection());
        assertEquals("INVENTORY_PIECE_UNAVAILABLE", state.snapshot().notice());
        assertFalse(state.snapshot().carrying().getStorageOpen());
        assertEquals(FIRST, state.snapshot().carrying().getPieces(0).getId());
        assertTrue(state.readRequested());
        assertNull(state.next(false));
    }

    /**
     * Initialize a visit with its first confirmed carrying projection.
     * @param revision initial personal frame and inventory revision
     * @param pieces released own pieces
     * @return ready visit
     */
    private static DesktopInventoryState ready(long revision, HeldPiece... pieces) {
        var state = new DesktopInventoryState();
        state.observe(revision);
        read(state, revision, pieces);
        return state;
    }

    /**
     * Pass a complete private carrying reply to a waiting read.
     * @param state visit under test
     * @param revision carrying revision
     * @param pieces confirmed pieces
     */
    private static void read(DesktopInventoryState state, long revision, HeldPiece... pieces) {
        assertEquals("inventory", take(state, true).getAction());
        state.receive(carrying(revision, false, pieces));
    }

    /**
     * Fetch an action or read that must be queued.
     * @param state desktop visit
     * @param poll whether to dispatch a read
     * @return typed possession request
     */
    private static Play take(DesktopInventoryState state, boolean poll) {
        var command = state.next(poll);
        assertNotNull(command);
        assertEquals("play", command.getOperation());
        return command.getPlay();
    }

    /**
     * Construct a generated carrying reply for the authorized visit.
     * @param revision inventory revision
     * @param storage whether the private storage contact is released
     * @param pieces all released own pieces
     * @return generated account reply
     */
    private static Account carrying(long revision, boolean storage, HeldPiece... pieces) {
        return Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setCarryingState(CarryingState.newBuilder()
                .setRevision(revision).setStorageOpen(storage).addAllPieces(java.util.List.of(pieces)))).build();
    }

    /**
     * Construct a possession result matching the request where supplied.
     * @param id request correlation
     * @param action receipt action
     * @param revision server inventory revision
     * @param result disposition status
     * @return generated account reply
     */
    private static Account receipt(String id, String action, long revision, String result) {
        return Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setReceipt(InventoryResult.newBuilder()
                .setRequest(id).setAction(action).setRevision(revision).setMessage(result))).build();
    }

    /**
     * Construct an exact own sword row.
     * @param id private piece UUID
     * @param place confirmed current location
     * @return generated held piece
     */
    private static HeldPiece sword(String id, String place) {
        return HeldPiece.newBuilder().setId(id).setWhere(place).setKind("SWORD").setTemplate(TEMPLATE)
                .setHandEquipAvailable("carried".equals(place)).build();
    }

    /** {@return an explicit equipped bag in slot one} */
    private static HeldPiece bag() {
        return HeldPiece.newBuilder().setId(BAG).setWhere("equipped").setKind("BAG").addSlots("BAG_1").build();
    }
}
