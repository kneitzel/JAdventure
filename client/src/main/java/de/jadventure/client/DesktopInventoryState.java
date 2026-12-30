package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CarryingOrder;
import de.jadventure.facade.game.client.protocol.CarryingState;
import de.jadventure.facade.game.client.protocol.HeldPiece;
import de.jadventure.facade.game.client.protocol.InventoryResult;
import de.jadventure.facade.game.client.protocol.Play;
import java.util.Comparator;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Track released inventory and exact piece operations for the current desktop visit.
 *
 * <p>Use {@link #observe(Long)} with the possession revision carried by a personal frame.
 * The state decides when a refresh is needed and what still belongs to the confirmed
 * ownership view. Stage an action from a released row and send it through
 * {@link #next(boolean)}. Apply the matched result with {@link #receive(Account)}.
 * Actions with irreversible loss require a distinct confirmation. A changed revision
 * or revoked visit invalidates the relevant rows and staged interactions. A displayed
 * piece, pending shortcut, or local drag never substitutes for the server's receipt.</p>
 */
final class DesktopInventoryState {
    /** Equipment kinds accepted by the ordinary hand slots. */
    private static final Set<String> HAND_GEAR = Set.of("SHIELD", "SWORD", "OFF_HAND_BLADE", "TWO_HANDED");
    /** Additional displayed apparel slots authorized by the server's possession rules. */
    private static final Set<String> CLOTHING_SLOTS = Set.of("FEET", "BACK", "CHEST", "LEGS");
    /** Kinds that can equip into a bag slot. */
    private static final Set<String> CONTAINERS = Set.of("BAG", "PACK", "QUIVER");
    /** Slot names accepted by the account command. */
    private static final Set<String> BAG_SLOTS = Set.of("BAG_1", "BAG_2", "BAG_3", "BAG_4");

    /** Revision from the last confirmed personal frame, absent during rebuilding. */
    private Long sceneRevision;
    /** Highest possession revision observed in this visit from any accepted source. */
    private long revisionFloor;
    /** Last confirmed carrying projection, hidden when superseded. */
    private CarryingState carrying;
    /** Exact piece and revision captured before choosing a destination. */
    private Selection selection;
    /** Explicit local loss confirmation bound to its original selection. */
    private PendingLoss loss;
    /** Exact mutation waiting for the account worker. */
    private Change queued;
    /** Exact mutation in flight on the account worker. */
    private Change outstanding;
    /** Whether the account worker holds a carrying read. */
    private boolean reading;
    /** Whether a new confirmed frame or receipt calls for an earlier inventory read. */
    private boolean readRequested;
    /** Whether a frame gap invalidated the current in-flight inventory response. */
    private boolean discardReply;
    /** Whether the view has permanently lost authority for this visit. */
    private boolean revoked;
    /** Outcome of the most recent interaction or release change. */
    private String notice = "";

    /** {@return an immutable view of the current inventory, gesture and result} */
    Snapshot snapshot() {
        return new Snapshot(carrying, selection, loss, busy(), notice);
    }

    /**
     * Track confirmation from the current personal scene or remove private controls during a frame gap.
     * @param revision confirmed inventory revision or null while the personal frame is absent
     */
    void observe(Long revision) {
        if (revoked || Objects.equals(sceneRevision, revision)) {
            return;
        }
        sceneRevision = revision;
        if (revision == null) {
            clearProjection("INVENTORY_UNAVAILABLE");
            notice = "INVENTORY_UNAVAILABLE";
            readRequested = false;
            discardReply = reading || outstanding != null;
        } else if (increaseFloor(revision) || carrying == null) {
            readRequested = true;
        }
    }

    /**
     * Fence inventory after an exact possession receipt on the shared playing surface.
     * @param revision revision confirmed by the possession service
     */
    void confirmedRevision(long revision) {
        if (canRead() && increaseFloor(revision)) {
            readRequested = true;
        }
    }

    /** Hide storage-only rows until renewed authorization from the carrying read. */
    void storageChanged() {
        if (carrying != null && carrying.getStorageOpen()) {
            var visible = carrying.getPiecesList().stream().filter(row -> !at(row, "stored")).toList();
            carrying = carrying.toBuilder().setStorageOpen(false).clearPieces().addAllPieces(visible).build();
            checkReleasedPieces();
            if (queued != null && queued.action() == Action.STORE) {
                invalidate("INVENTORY_UNAVAILABLE");
            }
            readRequested = true;
        }
    }

    /** Discard unactioned gestures and queued commands when another modal takes over. */
    void interrupt() {
        cancel();
        queued = null;
    }

    /** {@return whether the current visit has a confirmed frame and may request inventory} */
    boolean canRead() {
        return !revoked && sceneRevision != null;
    }

    /** {@return whether a fresh read should take priority over the ordinary interval} */
    boolean readRequested() {
        return readRequested;
    }

    /**
     * Begin a keyboard or pointer gesture using the exact row shown at activation.
     * @param piece rendered exact piece ID
     * @param revision rendered projection revision
     * @return whether the selection was captured
     */
    boolean begin(String piece, long revision) {
        if (busy()) {
            return reject("INVENTORY_BUSY");
        }
        cancel();
        if (!canRead()) {
            return reject("INVENTORY_UNAVAILABLE");
        }
        if (carrying == null || revision != carrying.getRevision()) {
            return reject("INVENTORY_STALE");
        }
        if (piece(piece) == null) {
            return reject("INVENTORY_PIECE_UNAVAILABLE");
        }
        selection = new Selection(piece, revision);
        notice = "";
        return true;
    }

    /** Cancel a local gesture or proposal while leaving a submitted mutation alone. */
    void cancel() {
        selection = null;
        loss = null;
        if ("INVENTORY_CONFIRM_LOSS".equals(notice)) {
            notice = "";
        }
    }

    /**
     * Check a destination for the selected piece.
     * @param action requested type of movement
     * @param target exact container or bag slot, or empty
     * @return whether this action can currently be requested
     */
    boolean canMove(Action action, String target) {
        return selection != null && canMove(piece(selection.piece()), action, target);
    }

    /**
     * Check a destination for a row from the current projection.
     * @param row exact piece and location as shown
     * @param action requested type of movement
     * @param target exact container or bag slot, or empty
     * @return whether this action can currently be requested
     */
    boolean canMove(HeldPiece row, Action action, String target) {
        return canRead() && !busy() && row != null && row.equals(piece(row.getId()))
                && allowed(row, action, target == null ? "" : target);
    }

    /**
     * Finish an armed keyboard or drag gesture at its chosen destination.
     * @param action requested operation
     * @param target exact container or bag slot, or empty
     * @return whether an action or a local loss proposal was accepted
     */
    boolean move(Action action, String target) {
        if (selection == null || loss != null) {
            return false;
        }
        if (!canMove(action, target)) {
            return reject("INVENTORY_INVALID_DESTINATION");
        }
        if (action.loss()) {
            loss = new PendingLoss(selection.piece(), selection.revision(), action);
            notice = "INVENTORY_CONFIRM_LOSS";
        } else {
            String destination = target == null ? "" : target;
            queue(action, action == Action.UNPACK ? piece(selection.piece()).getParent() : destination);
        }
        return true;
    }

    /**
     * Confirm the exact last rendered loss proposal.
     * @param expected proposal from the displayed confirmation control
     * @return whether a loss command was prepared
     */
    boolean confirmLoss(PendingLoss expected) {
        if (expected == null || expected != loss || !canMove(expected.action(), "")) {
            return false;
        }
        queue(expected.action(), "");
        return true;
    }

    /** {@return whether the current loss proposal was confirmed} */
    boolean confirmLoss() {
        return confirmLoss(loss);
    }

    /**
     * Resolve a deliberately saved shortcut against this visit's current eligible items.
     * @param shortcut exact piece or deliberate template binding
     * @return eligible own item, or empty when that binding is unavailable
     */
    Optional<HeldPiece> available(DesktopPreferences.Shortcut shortcut) {
        if (carrying == null || shortcut == null) {
            return Optional.empty();
        }
        return carrying.getPiecesList().stream().filter(HeldPiece::getHandEquipAvailable)
                .filter(row -> HAND_GEAR.contains(row.getKind()) && at(row, "carried"))
                .filter(row -> shortcut.reference().equals(shortcut.byTemplate() ? row.getTemplate() : row.getId()))
                .min(Comparator.comparing(HeldPiece::getId));
    }

    /**
     * Apply the same exact-piece equip path as the inventory controls.
     * @param shortcut requested profile binding
     * @return whether the confirmed own item was queued for equip
     */
    boolean invoke(DesktopPreferences.Shortcut shortcut) {
        if (busy() || selection != null) {
            return reject("INVENTORY_BUSY");
        }
        var item = available(shortcut);
        if (item.isEmpty()) {
            return reject("INVENTORY_SHORTCUT_UNAVAILABLE");
        }
        return begin(item.orElseThrow().getId(), carrying.getRevision()) && move(Action.EQUIP, "");
    }

    /**
     * Take the next inventory read or exact user mutation for the single visit worker.
     * @param poll whether the visit scheduler selected the inventory projection
     * @return generated account command, or null when none is safe
     */
    Account.Builder next(boolean poll) {
        if (!canRead() || reading || outstanding != null) {
            return null;
        }
        if (poll) {
            reading = true;
            readRequested = false;
            return request(Play.newBuilder().setAction("inventory"));
        }
        if (queued == null) {
            return null;
        }
        var change = queued;
        queued = null;
        var row = piece(change.source().piece());
        if (carrying == null || change.source().revision() != carrying.getRevision() || row == null
                || !allowed(row, change.action(), change.target())) {
            reject("INVENTORY_STALE");
            return null;
        }
        outstanding = change;
        return request(change.command());
    }

    /**
     * Apply the next exact visit response, after the account adapter verifies the admission.
     * @param response generated reply returned to this connection
     */
    void receive(Account response) {
        boolean acceptable = canRead() && !discardReply;
        discardReply = false;
        if (reading) {
            reading = false;
            if (acceptable) {
                acceptRead(response);
            }
        } else if (outstanding != null) {
            var change = outstanding;
            outstanding = null;
            if (acceptable) {
                acceptChange(change, response);
            }
        }
    }

    /** Permanently withdraw every private field and interaction from the closed visit. */
    void revoke() {
        revoked = true;
        sceneRevision = null;
        clearProjection("INVENTORY_UNAVAILABLE");
        outstanding = null;
        reading = false;
        readRequested = false;
        notice = "";
    }

    /**
     * Apply the latest explicitly confirmed inventory at or above the observed revision floor.
     * @param response account response to the private inventory read
     */
    private void acceptRead(Account response) {
        if (!"play".equals(response.getOperation()) || !response.getPlay().hasCarryingState()) {
            clearProjection("INVENTORY_UNAVAILABLE");
            notice = "INVENTORY_UNAVAILABLE";
            return;
        }
        var updated = response.getPlay().getCarryingState();
        if (updated.getRevision() < revisionFloor) {
            return;
        }
        increaseFloor(updated.getRevision());
        carrying = updated;
        checkReleasedPieces();
    }

    /** Remove an exact gesture or command when its own piece has been withdrawn. */
    private void checkReleasedPieces() {
        if (selection != null && piece(selection.piece()) == null
                || queued != null && piece(queued.source().piece()) == null) {
            invalidate("INVENTORY_PIECE_UNAVAILABLE");
        }
    }

    /**
     * Adopt only a result correlated to the submitted request and possession action.
     * @param change dispatched exact operation
     * @param response generated possession receipt or request rejection
     */
    private void acceptChange(Change change, Account response) {
        readRequested = true;
        if (!"play".equals(response.getOperation()) || !response.getPlay().hasReceipt()) {
            notice = "INVENTORY_REJECTED";
            return;
        }
        InventoryResult receipt = response.getPlay().getReceipt();
        if (!change.id().equals(receipt.getRequest()) || !change.action().receipt().equals(receipt.getAction())
                || receipt.getRevision() < change.source().revision()) {
            notice = "INVENTORY_REJECTED";
            return;
        }
        increaseFloor(receipt.getRevision());
        notice = switch (receipt.getMessage()) {
            case "APPLIED" -> "INVENTORY_APPLIED";
            case "STALE" -> "INVENTORY_STALE";
            case "UNAVAILABLE" -> "INVENTORY_PIECE_UNAVAILABLE";
            default -> "INVENTORY_REJECTED";
        };
    }

    /**
     * Prevent rows and gestures from surviving a confirmed change to the inventory revision.
     * @param revision monotonic server revision just observed
     * @return whether it exceeds the last observed revision
     */
    private boolean increaseFloor(long revision) {
        if (revision <= revisionFloor) {
            return false;
        }
        revisionFloor = revision;
        clearProjection("INVENTORY_STALE");
        return true;
    }

    /**
     * Hide the carrying projection and invalidate any intent based on it.
     * @param reason outcome for a discarded selection or pending action
     */
    private void clearProjection(String reason) {
        carrying = null;
        invalidate(reason);
    }

    /**
     * Clear controls depending on a previously confirmed owning projection.
     * @param reason outcome for a discarded selection or pending action
     */
    private void invalidate(String reason) {
        if (selection != null || queued != null) {
            notice = reason;
        }
        selection = null;
        loss = null;
        queued = null;
    }

    /**
     * Arm one mutation against the original exact piece and inventory revision.
     * @param action selected mutation type
     * @param target validated container or slot argument
     */
    private void queue(Action action, String target) {
        queued = new Change(UUID.randomUUID().toString(), selection, action, target);
        cancel();
        notice = "";
    }

    /** {@return whether an exact mutation is waiting for the worker or receipt} */
    private boolean busy() {
        return queued != null || outstanding != null;
    }

    /**
     * Look up only rows released in the present carrying projection.
     * @param id exact private piece key
     * @return currently released row or null
     */
    private HeldPiece piece(String id) {
        return carrying == null ? null : carrying.getPiecesList().stream().filter(row -> row.getId().equals(id))
                .findFirst().orElse(null);
    }

    /**
     * Check immediate ownership and destination prerequisites before emitting any order.
     * @param row confirmed own piece
     * @param action kind of movement
     * @param target exact optional container or slot
     * @return whether present records permit the operation to be requested
     */
    private boolean allowed(HeldPiece row, Action action, String target) {
        return switch (action) {
            case PACK -> canPack(row, piece(target));
            case UNPACK -> at(row, "contained") && !row.getParent().isEmpty()
                    && (target.isEmpty() || target.equals(row.getParent())) && equippedBag(piece(row.getParent()));
            case EQUIP -> target.isEmpty() && at(row, "carried") && (row.getClothingEquipAvailable()
                    || HAND_GEAR.contains(row.getKind()) && (!row.hasHandEquipAvailable() || row.getHandEquipAvailable()));
            case UNEQUIP -> target.isEmpty() && at(row, "equipped") && (HAND_GEAR.contains(row.getKind())
                    || row.getSlotsList().stream().anyMatch(CLOTHING_SLOTS::contains));
            case EQUIP_BAG -> at(row, "carried") && CONTAINERS.contains(row.getKind()) && BAG_SLOTS.contains(target)
                    && carrying.getPiecesList().stream().filter(item -> item.getSlotsList().contains(target))
                            .allMatch(this::emptyBag);
            case UNEQUIP_BAG -> target.isEmpty() && equippedBag(row) && emptyBag(row);
            case DROP, DESTROY -> target.isEmpty() && at(row, "carried");
            case STORE -> target.isEmpty() && carrying.getStorageOpen() && at(row, "carried");
            case RETRIEVE -> target.isEmpty() && carrying.getStorageOpen() && at(row, "stored");
        };
    }

    /**
     * Check that a slot operation will preserve all contained items.
     * @param bag exact equipped container
     * @return whether the container is empty
     */
    private boolean emptyBag(HeldPiece bag) {
        return carrying.getPiecesList().stream()
                .noneMatch(item -> at(item, "contained") && item.getParent().equals(bag.getId()));
    }

    /**
     * Check a proposed carried piece and exact equipped bag before proposing their operation.
     * @param row currently selected piece
     * @param bag current exact destination
     * @return whether the kind is valid for this container
     */
    private static boolean canPack(HeldPiece row, HeldPiece bag) {
        return at(row, "carried") && !CONTAINERS.contains(row.getKind()) && equippedBag(bag)
                && (!"QUIVER".equals(bag.getKind()) || "AMMUNITION".equals(row.getKind()));
    }

    /**
     * Check an exact equipped container represented by a bag slot.
     * @param row confirmed piece, or null when unavailable
     * @return whether the row is one of the presently equipped bags
     */
    private static boolean equippedBag(HeldPiece row) {
        return row != null && at(row, "equipped") && CONTAINERS.contains(row.getKind())
                && row.getSlotsList().stream().anyMatch(BAG_SLOTS::contains);
    }

    /**
     * Test the confirmed placement of an exact piece.
     * @param row confirmed piece
     * @param place expected private location
     * @return whether the row has that location
     */
    private static boolean at(HeldPiece row, String place) {
        return place.equals(row.getWhere());
    }

    /**
     * Save a local refusal for the user to see without queuing a command.
     * @param reason stable desktop message key
     * @return false
     */
    private boolean reject(String reason) {
        notice = reason;
        return false;
    }

    /**
     * Wrap a possession operation for the authenticated account play route.
     * @param play generated request payload
     * @return generated account command
     */
    private static Account.Builder request(Play.Builder play) {
        return Account.newBuilder().setOperation("play").setPlay(play);
    }

    /** Exact operations offered by the desktop possession controls. */
    enum Action {
        /** Put into an equipped bag. */
        PACK("pack"),
        /** Take from the exact parent bag. */
        UNPACK("unpack"),
        /** Equip ordinary hand gear. */
        EQUIP("equip"),
        /** Return equipped hand gear to the carried list. */
        UNEQUIP("unequip"),
        /** Equip into an explicit bag slot. */
        EQUIP_BAG("equipBag"),
        /** Remove an empty equipped bag. */
        UNEQUIP_BAG("unequipBag"),
        /** Place a carried piece into the world. */
        DROP("drop"),
        /** Permanently dispose of a carried piece. */
        DESTROY("destroy"),
        /** Put a carried piece into available private storage. */
        STORE("store"),
        /** Retrieve a piece from available private storage. */
        RETRIEVE("retrieve");

        /** Wire action name recognized by the account play route. */
        private final String command;

        /**
         * Match this control to the account command vocabulary.
         * @param command exact generated play route action name
         */
        Action(String command) {
            this.command = command;
        }

        /** {@return whether this operation requires separate confirmation} */
        boolean loss() {
            return this == DROP || this == DESTROY;
        }

        /** {@return action spelling echoed by the server's receipt} */
        private String receipt() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Exact piece and revision captured when the player began the selection.
     * @param piece rendered private piece ID
     * @param revision rendered inventory revision
     */
    record Selection(String piece, long revision) {
    }

    /**
     * Immutable loss confirmation bound to the exact selected piece and revision.
     * @param piece selected piece ID
     * @param revision selected inventory revision
     * @param action drop or destroy
     */
    record PendingLoss(String piece, long revision, Action action) {
    }

    /**
     * Private inventory display and current gesture feedback.
     * @param carrying last confirmed carrying projection, or null while refreshing
     * @param selection exact armed source, or null
     * @param loss currently rendered confirmation, or null
     * @param busy whether a submitted mutation is waiting or in flight
     * @param notice most recent interaction or receipt result
     */
    record Snapshot(CarryingState carrying, Selection selection, PendingLoss loss, boolean busy, String notice) {
    }

    /**
     * One queued or dispatched possession request.
     * @param id request correlation UUID
     * @param source exact original piece and revision
     * @param action selected mutation
     * @param target exact optional destination argument
     */
    private record Change(String id, Selection source, Action action, String target) {

        /** {@return exact generated request based on the captured ownership revision} */
        private Play.Builder command() {
            var order = CarryingOrder.newBuilder();
            if (action == Action.PACK || action == Action.UNPACK) {
                order.setTarget(target);
            } else if (action == Action.EQUIP_BAG) {
                order.setSlot(target);
            } else if (action.loss()) {
                order.setAcceptLoss(true);
            }
            var play = Play.newBuilder().setAction(action.command).setActionId(id).setItem(source.piece())
                    .setInventoryRevision(source.revision());
            if (!order.getAllFields().isEmpty()) {
                play.setCarryingOrder(order);
            }
            return play;
        }
    }
}
