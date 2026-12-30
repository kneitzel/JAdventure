package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.LootBatchResult;
import de.jadventure.facade.game.client.protocol.LootEntry;
import de.jadventure.facade.game.client.protocol.LootExchange;
import de.jadventure.facade.game.client.protocol.LootExchange.Command;
import de.jadventure.facade.game.client.protocol.Play;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Manage the native personal loot list, explicit collection and the original owner-only result.
 *
 * <p>Every request uses the currently admitted character through {@link AccountDesktopView}. The GUI first selects
 * a released claim or previews a bounded collection, then explicitly submits its stable order. If confirmation is
 * absent, {@link #retry()} sends the same order and the same original selection. A separate read-only receipt
 * lookup queries the server's original booking for the current authorized owner. Unknown or foreign receipts cannot
 * confirm a collection. The server owns the confirmed balances, pieces and rest notice.</p>
 */
final class DesktopLoot {
    /** Whether the personal loot tool owns the native input. */
    private boolean open;
    /** Last list page that the server released on the active visit. */
    private LootExchange list;
    /** Exact still-released single claim chosen for confirmation. */
    private LootEntry selection;
    /** Whether the displayed proposal is to claim the first authorized server batch. */
    private boolean firstBatch;
    /** Most recent original attempt captured by the active owner profile. */
    private Remembered remembered;
    /** Last authoritative collection result or an independently looked-up original receipt. */
    private LootBatchResult receipt;
    /** Remaining-claims indication from the latest confirmed owner list or newest original settlement. */
    private boolean more;
    /** Next queued operation on the sole authenticated worker. */
    private Request queued;
    /** Request already sent and eligible to consume the next correlated reply. */
    private Request sent;
    /** Localized keys distinguish missing confirmation, confirmed rejection and unavailable lookup. */
    private String notice = "";

    /**
     * Open the owner list and remember an attempt already made by the same exact local profile.
     * @param previous original request and actual confirmation state of the current figure, when remembered
     */
    void open(Remembered previous) {
        open = true;
        remembered = previous;
        page(0);
    }

    /** {@return the latest original attempt and confirmation state to remember under the active profile} */
    Remembered remembered() {
        return remembered;
    }

    /** Close the idle native tool, leaving its confirmed state visit-local. */
    void close() {
        if (!busy()) {
            open = false;
            clearSelection();
        }
    }

    /** Discard all released rows, grants and receipts when this visit or ownership ends. */
    void reset() {
        open = false;
        list = null;
        clearSelection();
        remembered = null;
        receipt = null;
        more = false;
        queued = null;
        sent = null;
        notice = "";
    }

    /**
     * Read one current page using the existing authenticated collection route.
     * @param page original server-bounded page number
     */
    void page(int page) {
        if (open && !busy() && page >= 0) {
            clearSelection();
            queued = new Request(Command.LIST, page, "", List.of());
        }
    }

    /**
     * Preview an exact claim from the currently displayed page.
     * @param displayed exact released row supplied by the rendered control
     */
    void select(LootEntry displayed) {
        if (readyToSelect() && list.getEntriesList().contains(displayed)) {
            selection = displayed;
            firstBatch = false;
            notice = "LOOT_PREVIEW";
        }
    }

    /** Preview the first current collection batch within the server limit. */
    void selectBatch() {
        if (readyToSelect()) {
            clearSelection();
            firstBatch = true;
            notice = "LOOT_PREVIEW";
        }
    }

    /**
     * Queue a new collection for the selected original piece or visible batch terms after explicit confirmation.
     * @param displayed exact previously displayed row, or null for a server-selected batch
     * @param batch whether the displayed confirmation described the first eligible batch
     * @return request identity to remember for this figure, or null if no submission is allowed
     */
    Attempt confirm(LootEntry displayed, boolean batch) {
        if (!readyToSelect() || firstBatch != batch || (!batch && (displayed == null || !displayed.equals(selection)))) {
            return null;
        }
        var selected = batch ? List.<String>of() : List.of(displayed.getId());
        var attempt = new Attempt(UUID.randomUUID().toString(), selected);
        remembered = new Remembered(attempt, true);
        clearSelection();
        retry();
        return attempt;
    }

    /** Repeat the previously attempted collection with precisely its original order and selection. */
    void retry() {
        if (open && !busy() && unresolved()) {
            var attempt = remembered.attempt();
            queued = new Request(Command.CLAIM_BATCH, 0, attempt.order(), attempt.claims());
            notice = "LOOT_PENDING";
        }
    }

    /**
     * Inspect one known original owner receipt without collecting or changing the requested identity.
     * @param id original order entered by the current account owner
     */
    void lookup(String id) {
        if (!open || busy()) {
            return;
        }
        if (!canonicalId(id)) {
            notice = "LOOT_RECEIPT_MISSING";
            return;
        }
        clearSelection();
        queued = new Request(Command.BATCH_RECEIPT, 0, UUID.fromString(id).toString(), List.of());
    }

    /** {@return an authenticated read or collection command, or null when no request is queued} */
    Account.Builder next() {
        if (queued == null || sent != null) {
            return null;
        }
        sent = queued;
        queued = null;
        var exchange = LootExchange.newBuilder().setCommand(sent.command()).setPage(sent.page())
                .setOrder(sent.order()).addAllClaims(sent.claims());
        return Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setLoot(exchange));
    }

    /**
     * Consume a reply the account worker has already matched to the exact visit and request.
     * @param reply matched owner-only account response
     */
    void receive(Account reply) {
        if (sent == null) {
            return;
        }
        var request = sent;
        sent = null;
        var play = reply.getPlay();
        var exchange = play.getLoot();
        boolean exact = reply.getMessage().isEmpty() && play.hasLoot() && exchange.getCommand() == request.command();
        if (request.command() == Command.LIST) {
            receiveList(request, exchange, exact);
            return;
        }
        var result = exchange.getBatch();
        boolean lookup = request.command() == Command.BATCH_RECEIPT;
        if (!exact || !result.getOrder().equals(request.order())) {
            notice = lookup ? "LOOT_RECEIPT_MISSING" : "LOOT_UNCONFIRMED";
            return;
        }
        switch (result.getStatus()) {
            case "APPLIED" -> acceptResult(request, result, lookup);
            case "FULL", "UNAVAILABLE", "ORDER_MISMATCH" -> rejectResult(request, result, lookup);
            default -> notice = lookup ? "LOOT_RECEIPT_MISSING" : "LOOT_UNCONFIRMED";
        }
    }

    /**
     * Adopt only a booking with at least one exact piece and settle the matching original attempt.
     * @param request original query or collection request
     * @param result exact generated positive receipt
     * @param lookup whether the caller used the separate read-only route
     */
    private void acceptResult(Request request, LootBatchResult result, boolean lookup) {
        if (result.getClaimedCount() == 0
                || !request.claims().isEmpty() && !request.claims().containsAll(result.getClaimedList())) {
            notice = lookup ? "LOOT_RECEIPT_MISSING" : "LOOT_UNCONFIRMED";
            return;
        }
        receipt = result;
        notice = lookup ? "LOOT_ORIGINAL_RECEIPT" : "LOOT_CONFIRMED";
        boolean resolvedAttempt = settleAttempt(request.order());
        if (resolvedAttempt || !lookup) {
            more = result.getMore();
            page(0);
        }
    }

    /**
     * Close a definite refusal without creating an original receipt or allowing the rejected order to run again.
     * @param request original query or collection request
     * @param result typed refusal
     * @param lookup whether the caller only attempted to read an original
     */
    private void rejectResult(Request request, LootBatchResult result, boolean lookup) {
        if (lookup) {
            notice = "LOOT_RECEIPT_MISSING";
            return;
        }
        settleAttempt(request.order());
        receipt = null;
        notice = "FULL".equals(result.getStatus()) ? "LOOT_FULL" : "LOOT_REJECTED";
        page(0);
    }

    /**
     * Keep an already determined result from becoming a repeatable unresolved order on another visit.
     * @param order exact original UUID in the matched result
     * @return whether the result settled the currently pending attempt
     */
    private boolean settleAttempt(String order) {
        if (!unresolved() || !remembered.attempt().order().equals(order)) {
            return false;
        }
        remembered = new Remembered(remembered.attempt(), false);
        return true;
    }

    /** {@return whether the profile still needs the exact original collection result} */
    private boolean unresolved() {
        return remembered != null && remembered.unresolved();
    }

    /**
     * Adopt the complete owner list from the confirmed read, keeping its authoritative remaining hint.
     * @param request original list request and exact page
     * @param exchange matching generated response shape
     * @param exact whether the response belongs to that authorized command
     */
    private void receiveList(Request request, LootExchange exchange, boolean exact) {
        if (exact) {
            list = exchange.toBuilder().setPage(request.page()).build();
            more = exchange.hasMoreClaims() && exchange.getMoreClaims();
        } else {
            list = null;
            notice = "LOOT_UNREADABLE";
        }
    }

    /** {@return immutable rendering state for the current authorized visit} */
    Snapshot snapshot() {
        var attempt = remembered == null ? null : remembered.attempt();
        return new Snapshot(open, list, selection, firstBatch, attempt, receipt, unresolved(), more, busy(), notice);
    }

    /** {@return whether the current claim list has rows and no conflicting operation owns it} */
    private boolean readyToSelect() {
        return open && !busy() && !unresolved() && list != null && list.getEntriesCount() > 0;
    }

    /** Clear any proposal when a new page or original action gains the owner's focus. */
    private void clearSelection() {
        selection = null;
        firstBatch = false;
    }

    /** {@return whether the account worker owns a request from this tool} */
    private boolean busy() {
        return queued != null || sent != null;
    }

    /**
     * Check user-entered lookup data before it can reach the authorized request interface.
     * @param value original order text
     * @return whether the value is a canonical UUID of an original collection
     */
    private static boolean canonicalId(String value) {
        try {
            return value.toLowerCase(Locale.ROOT).equals(UUID.fromString(value).toString());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /**
     * Original collection details remembered under the owner's local profile by the native desktop.
     * @param order stable original order identity used on every repeat and lookup
     * @param claims exact original claim selection, empty when the server selects the first eligible batch
     */
    record Attempt(String order, List<String> claims) {
        /** Copy the original requested claim order so reopening the tool cannot modify it. */
        Attempt {
            claims = List.copyOf(claims);
        }
    }

    /**
     * Last collection known to one exact local profile, including whether retry remains necessary after a new visit.
     * @param attempt original order and exact selection
     * @param unresolved whether its original decision has not been confirmed
     */
    record Remembered(Attempt attempt, boolean unresolved) { }

    /**
     * Renderable private loot state for the current exact visit.
     * @param open whether the tool is visible
     * @param list last confirmed owner page, absent if unreadable
     * @param selection exact confirmed list entry currently selected as a proposal
     * @param firstBatch whether the proposed operation is the first authorized batch
     * @param attempt most recently attempted collection by this profile, when remembered
     * @param receipt confirmed original result, or null without positive authority
     * @param unresolved whether the owner still needs the original confirmation
     * @param more current confirmed remaining-claims hint
     * @param busy whether an in-flight command owns the tool
     * @param notice current confirmation, refusal or failure key
     */
    record Snapshot(boolean open, LootExchange list, LootEntry selection, boolean firstBatch, Attempt attempt,
                    LootBatchResult receipt, boolean unresolved, boolean more, boolean busy, String notice) { }

    /**
     * One queued exact request used to validate the reply before any displayed state changes.
     * @param command requested role of the original response
     * @param page requested page for a list observation
     * @param order identity expected in the exact original result
     * @param claims private original claim selection requested when collecting
     */
    private record Request(Command command, int page, String order, List<String> claims) { }
}
