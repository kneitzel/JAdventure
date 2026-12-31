package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CraftExchange;
import de.jadventure.facade.game.client.protocol.MarketExchange;
import de.jadventure.facade.game.client.protocol.MarketSelection;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.SwapExchange;
import de.jadventure.facade.game.client.protocol.VisibleActor;

import java.util.Objects;
import java.util.UUID;

/**
 * Own the native desktop's staged market, swap, workshop and travel commands for one admitted visit.
 *
 * <p>The rendering thread proposes actions using confirmed observations and explicit displayed versions. The single
 * {@link AccountDesktopView} account worker sends the selected command, then hands back its correlated response here.
 * Changing the observed position or losing a selected contact withdraws quotes. A result can only authorize another
 * action within the same mode and generation. A confirmed travel awaiting an authorized arrival locks all play input.</p>
 */
final class DesktopTransactions {
    /** Public tools share one native modal surface. */
    enum Tool {
        /** Personally reachable merchant. */
        MARKET,
        /** Private terms between the caller and one exact visiting player. */
        SWAP,
        /** Reachable crafted work or gathering. */
        CRAFT,
        /** Current public exit and its original payment. */
        TRAVEL
    }

    /** Active foreground tool, or null when closed. */
    private Tool tool;
    /** Identified visible actor used to open a merchant or directed swap. */
    private long contact;
    /** Monotonic local dialog generation for late-response rejection. */
    private long generation;
    /** Exact requested command before dispatch. */
    private Command queued;
    /** Matching command held by the account worker. */
    private Command outstanding;
    /** Tile and personal combat availability from the latest confirmed view. */
    private Position position;
    /** Latest confirmed market catalog, plus distinct displayed quote. */
    private MarketExchange market;
    /** Exact merchant price and original piece currently available for explicit payment. */
    private MarketExchange quote;
    /** Latest confirmed swap proposal, terms and both current consents. */
    private SwapExchange swap;
    /** Current private workshop book or authored terms and exact staged work. */
    private CraftExchange craft;
    /** Checked original work order authorized only from its ready time until expiry. */
    private CraftExchange work;
    /** Exact currently visible route options and authorized proposed departure. */
    private Play exits;
    /** Exact original travel price and arrival available for explicit departure. */
    private Play travel;
    /** Confirmed original authorized response shown as a receipt. */
    private Account receipt;
    /** A historical read has no merchant, station, or current cell dependency. */
    private boolean receiptLookup;
    /** Last safe display result from the corresponding server command. */
    private String notice = "";
    /** Exact active source order being confirmed or held for a matching destination authority. */
    private String travelOrder = "";
    /** Whether the server has already accepted an ongoing journey. */
    private boolean departed;
    /** Settled original receipt authorizes a roster handoff instead of a scene when no visit is attached. */
    private boolean detachedTerminal;
    /** Earliest next pending journey poll in monotonic nanoseconds. */
    private long nextTravelPoll;
    /** Next active swap refresh; an earlier consent never survives a new revision. */
    private long nextSwapPoll;

    /**
     * Open the exact selected tool and read its initially available public or private choices.
     * @param selected authorizing native control
     * @param reference identified actor for a directed contact, or zero when absent
     */
    void open(Tool selected, long reference) {
        if (blocksPlay()) {
            return;
        }
        reset();
        tool = selected;
        contact = reference;
        nextSwapPoll = 0;
        switch (selected) {
            case MARKET -> market(MarketExchange.newBuilder().setCommand(MarketExchange.Command.BROWSE).setMerchant(reference));
            case SWAP -> swap(reference > 0 ? SwapExchange.newBuilder().setCommand(SwapExchange.Command.OPEN).setParticipant(reference)
                    : SwapExchange.newBuilder().setCommand(SwapExchange.Command.STATUS));
            case CRAFT -> craft(CraftExchange.newBuilder().setOperation(CraftExchange.Operation.STATUS));
            case TRAVEL -> queue(Play.newBuilder().setAction("travel-options"));
        }
    }

    /** Close the tools and revoke unfinished confirmations, retaining a dispatched journey until settled. */
    void close() {
        if (!blocksPlay()) {
            reset();
        }
    }

    /** Withdraw every draft, sent generation and visible result from the replaced or failed visit. */
    void revoke() {
        travelOrder = "";
        departed = false;
        detachedTerminal = false;
        reset();
        outstanding = null;
        position = null;
    }

    /** Clear the foreground generation and its unconfirmed choices. */
    private void reset() {
        generation++;
        tool = null;
        contact = 0;
        queued = null;
        market = null;
        quote = null;
        swap = null;
        craft = null;
        work = null;
        exits = null;
        travel = null;
        receipt = null;
        receiptLookup = false;
        notice = "";
    }

    /**
     * Revoke confirmations when current observed movement, combat or contact makes their basis stale.
     * @param self latest confirmed personal actor, or null during a view gap
     * @param actor currently identified contact matching this dialog, or null
     * @param now authoritative client wall reading for exclusive offer deadlines
     */
    void observe(VisibleActor self, VisibleActor actor, long now) {
        var next = self == null ? null : new Position(tile(self.getX()), tile(self.getY()), self.getCombatLocked());
        boolean contactLost = contact > 0 && (actor == null || next == null
                || Math.abs(next.x() - tile(actor.getX())) + Math.abs(next.y() - tile(actor.getY())) > 1);
        if (!blocksPlay() && !receiptLookup && (contactLost || next == null || (position != null && !position.equals(next)))) {
            if (tool == Tool.MARKET && !receiptOpen()) {
                close();
            } else if (tool != null && !receiptOpen()) {
                generation++;
                queued = null;
                quote = null;
                swap = null;
                work = null;
                travel = null;
                exits = null;
                notice = "CONTACT_CHANGED";
            }
        }
        if (quote != null && quote.getUntilMs() <= now) {
            quote = null;
        }
        if (travel != null && travel.hasLocalPassage() && travel.getLocalPassage().getQuoteUntilMs() <= now) {
            travel = null;
        }
        if (work != null && work.getExpiresMs() != 0 && work.getExpiresMs() <= now) {
            work = null;
        }
        if (swap != null && swap.getUntilMs() <= now) {
            swap = null;
        }
        position = next;
    }

    /**
     * Identify a locally reachable merchant candidate without assuming that every visible figure can trade.
     * @param self latest confirmed personal actor
     * @param actor selected identified living resident, when available
     * @return whether the native toolbar may ask that candidate for a checked market catalog
     */
    static boolean canMarket(VisibleActor self, VisibleActor actor) {
        return self != null && !self.getCombatLocked() && !"DEFEATED".equals(self.getAnimation())
                && actor != null && actor.getReference() > 0 && "npc".equals(actor.getForm())
                && !actor.hasCorpseAnimal() && !"DEFEATED".equals(actor.getAnimation())
                && Math.abs(tile(self.getX()) - tile(actor.getX())) + Math.abs(tile(self.getY()) - tile(actor.getY())) <= 1;
    }

    /**
     * Convert a confirmed position to its feature contact cell.
     * @param coordinate metric position from the server
     * @return containing grid coordinate
     */
    private static int tile(double coordinate) {
        return (int) Math.floor(coordinate);
    }

    /**
     * Select an exact offered or owned piece for a merchant quote.
     * @param direction checked buy, sell or repurchase operation
     * @param piece original currently authorized piece ID
     */
    void quote(MarketSelection.Direction direction, String piece) {
        if (tool == Tool.MARKET && market != null && contact > 0) {
            market(MarketExchange.newBuilder().setCommand(MarketExchange.Command.PREVIEW).setMerchant(contact)
                    .addSelections(MarketSelection.newBuilder().setDirection(direction).setPiece(piece)));
        }
    }

    /**
     * Confirm the exact original cart quote using a retained private receipt identity.
     * @param originalOrder exact newly attempted operation identity
     */
    void confirmMarket(String originalOrder) {
        if (quote != null) {
            market(MarketExchange.newBuilder().setCommand(MarketExchange.Command.CONFIRM).setQuote(quote.getQuote())
                    .setOrder(originalOrder));
        }
    }

    /**
     * Send one exact directed proposal action through its typed play payload.
     * @param command authorized current barter intent
     */
    void swap(SwapExchange.Builder command) {
        queue(Play.newBuilder().setSwap(command));
    }

    /**
     * Send the selected workshop action using the exact current authored and ownership revisions.
     * @param command generated workshop operation
     */
    void craft(CraftExchange.Builder command) {
        queue(Play.newBuilder().setCraft(command));
    }

    /**
     * Read one current market operation on its authorized visit.
     * @param command original typed order for the merchant
     */
    private void market(MarketExchange.Builder command) {
        queue(Play.newBuilder().setMarket(command));
    }

    /**
     * Preview one named route using only the currently released exact server identity.
     * @param route source area and contact from the ordinary authorized list
     */
    void previewTravel(String route) {
        if (tool == Tool.TRAVEL && exits != null && exits.getPublicExitsList().stream().anyMatch(exit -> exit.getRoute().equals(route))) {
            queue(Play.newBuilder().setAction("travel-preview").setItem(route).setActionId(UUID.randomUUID().toString()));
        }
    }

    /**
     * Confirm a currently displayed exact travel quote and lock the native playing surface.
     * @return original receipt identity, or empty when no confirmation was queued
     */
    String depart() {
        if (travel == null || busy()) {
            return "";
        }
        var command = Play.newBuilder().setAction("travel").setActionId(travel.getActionId()).setItem(travel.getItem());
        if (travel.hasLocalPassage()) {
            command.setPassageQuote(travel.getLocalPassage().getQuote());
        }
        queue(command);
        travelOrder = travel.getActionId();
        return travelOrder;
    }

    /**
     * Display only a receipt-entry form for the chosen family before the user sends its exact key.
     * @param kind original workflow selected for read-only access
     */
    void receiptForm(Tool kind) {
        if (!blocksPlay()) {
            reset();
            tool = kind;
            receiptLookup = true;
            nextSwapPoll = Long.MAX_VALUE;
        }
    }

    /**
     * Request the durable original receipt for the tool and exact authenticated owner.
     * @param kind original workflow
     * @param order exact original booking identity retained by the window or entered by the owner
     */
    void receipt(Tool kind, String order) {
        if (blocksPlay()) {
            return;
        }
        reset();
        tool = kind;
        receiptLookup = true;
        nextSwapPoll = Long.MAX_VALUE;
        switch (kind) {
            case MARKET -> market(MarketExchange.newBuilder().setCommand(MarketExchange.Command.RECEIPT).setOrder(order));
            case SWAP -> swap(SwapExchange.newBuilder().setCommand(SwapExchange.Command.RECEIPT).setOrder(order));
            case CRAFT -> craft(CraftExchange.newBuilder().setOperation(CraftExchange.Operation.RECEIPT).setOrder(order));
            case TRAVEL -> queue(Play.newBuilder().setAction("travel-receipt").setActionId(order));
        }
    }

    /**
     * Retain at most one explicit command while preserving the original generation.
     * @param play validated typed operation
     */
    private void queue(Play.Builder play) {
        if (!busy()) {
            queued = new Command(generation, play.build());
        }
    }

    /**
     * Take the selected foreground command or one already pending authoritative recheck.
     * @param now monotonic network scheduling time
     * @return generated account command to dispatch, or null
     */
    Account.Builder next(long now) {
        if (outstanding != null || detachedTerminal) {
            return null;
        }
        if (queued == null && departed && now >= nextTravelPoll) {
            nextTravelPoll = now + 500_000_000L;
            queue(Play.newBuilder().setAction("travel-receipt").setActionId(travelOrder));
        } else if (queued == null && tool == Tool.SWAP && !receiptOpen() && now >= nextSwapPoll) {
            nextSwapPoll = now + 1_000_000_000L;
            swap(SwapExchange.newBuilder().setCommand(SwapExchange.Command.STATUS));
        }
        outstanding = queued;
        queued = null;
        return outstanding == null ? null : Account.newBuilder().setOperation("play").setPlay(outstanding.play());
    }

    /** @return whether the worker request can carry a change of visit or an ongoing travel status */
    boolean travelExchange() {
        return outstanding != null && travelBlocked() && ("travel".equals(outstanding.play().getAction())
                || "travel-receipt".equals(outstanding.play().getAction()));
    }

    /** @return whether this view owns a queued, dispatched or accepted pending departure */
    boolean travelBlocked() {
        return !travelOrder.isEmpty();
    }

    /** @return whether pending travel or terminal handoff currently owns the playing surface */
    boolean blocksPlay() {
        return travelBlocked() || detachedTerminal;
    }

    /** @return whether a response is expected on detached authority solely for a pending travel receipt */
    boolean detachedTravel() {
        return departed && travelBlocked();
    }

    /**
     * Adopt exactly one correlated account decision and return whether the pending travel confirmed its arrival.
     * @param response original account response matched by the connection worker
     * @param admitted whether the same reply grants a current authorized visit
     * @return whether this is the authorized original pending travel result
     */
    boolean receive(Account response, boolean admitted) {
        var requested = outstanding;
        outstanding = null;
        if (requested == null || requested.generation() != generation) {
            return false;
        }
        Play input = requested.play();
        notice = response.getMessage();
        if (input.hasMarket()) {
            receiveMarket(input.getMarket(), response);
        } else if (input.hasSwap()) {
            receiveSwap(response);
        } else if (input.hasCraft()) {
            receiveCraft(input.getCraft(), response);
        } else {
            return receiveTravel(input, response, admitted);
        }
        return false;
    }

    /**
     * Keep browse results and quotes separate from the original merchant receipt.
     * @param input exact issued merchant command
     * @param response matched result
     */
    private void receiveMarket(MarketExchange input, Account response) {
        if (!response.getPlay().hasMarket()) {
            market = null;
            quote = null;
            return;
        }
        var result = response.getPlay().getMarket();
        switch (input.getCommand()) {
            case BROWSE -> market = result;
            case PREVIEW -> quote = result;
            case CONFIRM, RECEIPT -> {
                quote = null;
                receipt = response;
            }
            default -> { }
        }
    }

    /**
     * Accept only the new exact proposal revision, or the separately recorded original payment.
     * @param response matched result scoped to this participant
     */
    private void receiveSwap(Account response) {
        var result = response.getPlay().getSwap();
        if (result.getBooked()) {
            receipt = response;
            swap = null;
        } else {
            swap = result.getProposal().isEmpty() ? null : result;
        }
    }

    /**
     * Keep the displayed operation's terms, prepared work and original payment distinct.
     * @param input exact issued workshop command
     * @param response matched original response
     */
    private void receiveCraft(CraftExchange input, Account response) {
        if (!response.getPlay().hasCraft()) {
            if (!"WORK_TOO_EARLY".equals(notice)) {
                work = null;
            }
            return;
        }
        var result = response.getPlay().getCraft();
        switch (input.getOperation()) {
            case STATUS, LEARN, SITE -> craft = result;
            case BEGIN, UPGRADE_PREVIEW -> {
                if (result.getResultsCount() > 0) {
                    receipt = response;
                    work = null;
                } else {
                    work = result;
                }
            }
            case FINISH, RECEIPT -> {
                work = null;
                receipt = response;
            }
            case CANCEL -> work = null;
            default -> { }
        }
    }

    /**
     * Accept an awaited authorized travel decision and preserve the lock while it remains pending.
     * @param input exact generated departure or receipt query
     * @param response matched private result
     * @param admitted whether the exact destination has granted an active visit on this connection
     * @return whether the original journey reports a confirmed arrival
     */
    private boolean receiveTravel(Play input, Account response, boolean admitted) {
        var result = response.getPlay();
        switch (input.getAction()) {
            case "travel-options" -> exits = result;
            case "travel-preview" -> travel = "TRAVEL_QUOTED".equals(notice) ? result : null;
            case "travel", "travel-receipt" -> {
                boolean matchedJourney = result.getActionId().equals(travelOrder) && travelBlocked();
                if (matchedJourney && "TRAVEL_PENDING".equals(notice)) {
                    departed = true;
                    return false;
                }
                boolean settled = "TRAVEL_CONFIRMED".equals(notice) || "TRAVEL_REFUNDED".equals(notice);
                if (matchedJourney && settled) {
                    travelOrder = "";
                    departed = false;
                    detachedTerminal = !admitted;
                    travel = null;
                    receipt = response;
                    return admitted;
                }
                if (!departed) {
                    travelOrder = "";
                    if (!"CLOCK_PENDING".equals(notice)) {
                        travel = null;
                    }
                }
                if ("TRAVEL_CONFIRMED".equals(notice) || "TRAVEL_REFUNDED".equals(notice)) {
                    receipt = response;
                }
            }
            default -> { }
        }
        return false;
    }

    /** @return whether the tool currently presents an original order result */
    private boolean receiptOpen() {
        return receipt != null;
    }

    /** @return whether one explicit request is queued or awaiting the server */
    private boolean busy() {
        return queued != null || outstanding != null;
    }

    /** @return read-only display while the render thread draws the native pane */
    Snapshot snapshot() {
        return new Snapshot(tool, contact, market, quote, swap, craft, work, exits, travel, receipt, notice, busy(), travelBlocked(),
                detachedTerminal);
    }

    /**
     * Exact local geometry basis for contact-sensitive quotes.
     * @param x confirmed column
     * @param y confirmed row
     * @param combat whether ordinary transactions are currently prohibited by combat
     */
    private record Position(int x, int y, boolean combat) { }

    /**
     * One in-flight command bound to the generation visible when it was queued.
     * @param generation originating native dialog generation
     * @param play original generated authenticated action
     */
    private record Command(long generation, Play play) {
        /** Validate the originally selected payload. */
        private Command {
            Objects.requireNonNull(play);
        }
    }

    /**
     * Confirmed private display of the current native transaction tool.
     * @param tool active tool or null
     * @param contact exact personally identified contact
     * @param market authorized market stock and rights
     * @param quote separate current merchant confirmation
     * @param swap exact proposed directed trade and both consents
     * @param craft confirmed authored terms or private recipe book
     * @param work exact timed unit awaiting confirmation
     * @param exits currently available public departure routes
     * @param travel original quoted terms and deadline
     * @param receipt original read-only payment result
     * @param notice most recent authorized status or rejection
     * @param busy whether a command is waiting or in flight
     * @param travelBlocked whether the pending departure owns the play surface
     * @param detachedTerminal whether a settled journey must hand off to the signed-in roster without a current visit
     */
    record Snapshot(Tool tool, long contact, MarketExchange market, MarketExchange quote, SwapExchange swap,
                    CraftExchange craft, CraftExchange work, Play exits, Play travel, Account receipt, String notice,
                    boolean busy, boolean travelBlocked, boolean detachedTerminal) { }
}
