package de.jadventure.client;

import de.jadventure.client.view.PersonalViewState.Scene;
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
import de.jadventure.facade.game.client.protocol.VisibleActor;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Retain the journal, dialogue offers and quest guidance released for a personal visit.
 *
 * <p>Feed the current scene to {@link #observe(Scene, long)} so interactions are tied to
 * visible contacts. Stage dialogue choices, previews or journal actions, then take
 * the next generated request with {@link #next(boolean)}. Consume the reply with
 * {@link #receive(Account)} before showing confirmed journal state.
 * A preview binds a proposed action before confirmation. If the scene no longer
 * authorizes the contact or the visit is withdrawn, clear the affected interaction.
 * Separately requested receipts can still describe the server's confirmed outcome.</p>
 */
final class DesktopQuestState {
    /** Feedback when an expected grant or result is unavailable. */
    private static final String UNAVAILABLE = "QUEST_UNAVAILABLE";
    /** Current confirmed journal and cue grants, or null until confirmed. */
    private Journal journal;
    /** Latest confirmed personal scene. */
    private Scene scene;
    /** Wall-clock observation for exclusive deadlines. */
    private long wallTime;
    /** One explicit client action awaiting the worker. */
    private QuestExchange queued;
    /** Exact request already handed to the account worker. */
    private QuestExchange pending;
    /** Whether the pending result may still affect the displayed controls. */
    private boolean discardPending;
    /** Whether to close a prior contact before starting another interaction. */
    private boolean closeRequested;
    /** Whether an explicit refresh is needed at the next opportunity. */
    private boolean readRequested = true;
    /** Terminal fence when the account visit ends. */
    private boolean ended;
    /** Requested zero-based faction page. */
    private int page;
    /** Exact identified speaker and the observed cells that authorized the local conversation. */
    private Contact contact;
    /** Current authorized choices for the exact contact. */
    private List<QuestChoice> options = List.of();
    /** Unconfirmed preview bound to a specific choice and exclusive expiry. */
    private QuestOffer offer;
    /** Most recent original decision explicitly confirmed or looked up by the player. */
    private QuestDecision decision;
    /** Recovery key shown as soon as the exact confirmation enters the local queue. */
    private String receiptOrder = "";
    /** Feedback for the last explicit action or failed authority refresh. */
    private String notice = "";

    /**
     * Reconcile quest actions with the newest confirmed view and wall-clock time.
     * @param scene currently released terrain and actors, or null while rebuilding
     * @param now wall-clock time in milliseconds
     */
    void observe(Scene scene, long now) {
        if (ended) {
            return;
        }
        this.scene = scene;
        wallTime = now;
        if (scene == null) {
            if (journal != null || contact != null || queued != null || offer != null) {
                withdrawRead();
            }
        } else if (contact != null && !contact.equals(contact(scene, contact.reference()))) {
            invalidateInteraction();
            notice = "QUEST_CONTACT_LOST";
        } else if (offer != null && offer.getUntilMs() <= now) {
            invalidateInteraction();
            notice = "QUEST_OFFER_EXPIRED";
        }
    }

    /**
     * Check whether a confirmed NPC is an adjacent living conversation candidate.
     * @param current current personal scene
     * @param reference exact identifying grant
     * @return whether the client can request a conversation
     */
    static boolean canTalk(Scene current, long reference) {
        return contact(current, reference) != null;
    }

    /**
     * Stage a conversation with a currently released contact.
     * @param reference exact observed NPC reference selected for the new conversation
     */
    void talk(long reference) {
        var selected = contact(scene, reference);
        if (selected == null) {
            notice = "QUEST_CONTACT_LOST";
            return;
        }
        if (enqueue(command(Command.TALK).setSpeaker(reference))) {
            contact = selected;
            options = List.of();
            offer = null;
            decision = null;
        }
    }

    /**
     * Request the preview for one choice already released by the server.
     * @param choice exact displayed option to preview from the current conversation
     */
    void preview(QuestChoice choice) {
        if (contact == null || offer != null || !options.contains(choice)) {
            notice = UNAVAILABLE;
            return;
        }
        var request = command(Command.PREVIEW).setChoice(choice.getChoice()).setSpeaker(contact.reference());
        if (choice.getChoice() == Choice.ACCEPT) {
            request.setQuest(choice.getQuest());
        } else if (choice.getChoice() == Choice.COMPLETE || choice.getChoice() == Choice.DELIVER) {
            request.setRun(choice.getRun());
        } else {
            notice = UNAVAILABLE;
            return;
        }
        enqueue(request);
    }

    /**
     * Prepare the abandonment of an exact run from the confirmed journal.
     * @param run chosen private task run whose abandonment is to be previewed
     */
    void abandon(String run) {
        if (!activeRun(run) || offer != null) {
            notice = UNAVAILABLE;
            return;
        }
        if (enqueue(command(Command.PREVIEW).setChoice(Choice.ABANDON).setRun(run))) {
            contact = null;
            options = List.of();
            decision = null;
        }
    }

    /**
     * Submit the exact visible offer once after explicit user confirmation.
     * @param id original preview identifier
     */
    void confirm(String id) {
        if (offer == null || !offer.getId().equals(id) || offer.getUntilMs() <= wallTime) {
            notice = UNAVAILABLE;
            return;
        }
        String order = UUID.randomUUID().toString();
        if (enqueue(command(Command.CONFIRM).setOfferId(id).setOrder(order))) {
            receiptOrder = order;
        }
    }

    /** Discard an unconfirmed interaction and revoke the current contact and its offer. */
    void closeConversation() {
        invalidateInteraction();
        decision = null;
        notice = "";
    }

    /**
     * Change the pin on the currently confirmed exact run.
     * @param run exact private task run
     * @param pinned whether to retain a guide for this task
     */
    void pin(String run, boolean pinned) {
        if (!activeRun(run)) {
            notice = UNAVAILABLE;
            return;
        }
        enqueue(command(pinned ? Command.PIN : Command.UNPIN).setRun(run));
    }

    /**
     * Request the recorded result of an earlier quest order.
     * @param order exact original order for a historical receipt lookup
     */
    void receipt(String order) {
        String key = order.strip();
        if (!uuid(key)) {
            notice = "QUEST_RECEIPT_REQUIRED";
            return;
        }
        if (enqueue(command(Command.RECEIPT).setOrder(key))) {
            decision = null;
        }
    }

    /**
     * Stage a read of one page of confirmed faction standings.
     * @param page zero-based faction page to request without mutating standings
     */
    void factionPage(int page) {
        if (page >= 0 && this.page != page) {
            this.page = page;
            readRequested = true;
        }
    }

    /** {@return whether the worker can request a journal from a confirmed view} */
    boolean canRead() {
        return !ended && scene != null && pending == null;
    }

    /** {@return whether changed state needs a read before waiting for the normal polling interval} */
    boolean readRequested() {
        return readRequested;
    }

    /**
     * Pick a stable command for the next single correlated exchange.
     * @param read whether this slot is reserved for a journal read
     * @return request for the packet or null if that kind of request is not due
     */
    Account.Builder next(boolean read) {
        if (!canRead()) {
            return null;
        }
        if (read) {
            var request = command(Command.JOURNAL);
            if (page > 0) {
                request.setFactionPage(page);
            }
            pending = request.build();
            readRequested = false;
        } else if (closeRequested) {
            closeRequested = false;
            pending = command(Command.CLOSE).build();
        } else {
            var request = queued;
            queued = null;
            if (request == null || !stillAvailable(request)) {
                return null;
            }
            pending = request;
        }
        discardPending = false;
        return Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setAction("quest").setQuest(pending));
    }

    /**
     * Check mutable authority again before handing a queued action to the worker.
     * @param request exact action captured from the UI
     * @return whether it is still authorized by the current confirmed projection
     */
    private boolean stillAvailable(QuestExchange request) {
        if (journal == null) {
            return request.getCommand() == Command.RECEIPT;
        }
        return switch (request.getCommand()) {
            case PREVIEW -> request.getChoice() == Choice.ABANDON ? activeRun(request.getRun()) : contact != null;
            case TALK -> contact != null && request.getSpeaker() == contact.reference();
            case CONFIRM -> offer != null && offer.getId().equals(request.getOfferId()) && offer.getUntilMs() > wallTime;
            case PIN, UNPIN -> activeRun(request.getRun());
            default -> true;
        };
    }

    /**
     * Adopt only a matched response from the exact visit and release checked by the account controller.
     * @param response correlated response to the pending request
     */
    void receive(Account response) {
        var request = pending;
        pending = null;
        if (request == null || ended || discardPending) {
            return;
        }
        if (!"play".equals(response.getOperation()) || !response.getPlay().hasQuest()) {
            reject(request);
            return;
        }
        var play = response.getPlay();
        var result = play.getQuest();
        switch (request.getCommand()) {
            case JOURNAL, PIN, UNPIN -> applyJournal(request, play);
            case TALK -> {
                options = result.getOptionsList();
                notice = "QUEST_TALK";
            }
            case PREVIEW -> previewResult(request, result);
            case CONFIRM, RECEIPT -> recordDecision(request, result);
            case CLOSE -> { }
            default -> reject(request);
        }
    }

    /**
     * Replace the private projection only with a matched confirmed journal or pin reply.
     * @param request command identifying the faction page
     * @param play generated reply with the complete guide list
     */
    private void applyJournal(QuestExchange request, Play play) {
        var result = play.getQuest();
        if (result.hasOffer() || result.hasDecision() || result.getOptionsCount() > 0) {
            reject(request);
            return;
        }
        int appliedPage = request.getFactionPage();
        journal = new Journal(result.getJournalList(), result.getFactionsList(), play.getQuestGuidesList(),
                Set.copyOf(result.getSuppliersList()), appliedPage,
                result.hasNextFactionPage() ? result.getNextFactionPage() : null);
        readRequested |= appliedPage != page;
        if (request.getCommand() != Command.JOURNAL) {
            notice = "QUEST_PINS_SAVED";
        }
    }

    /**
     * Keep an offer only if it answers the exact previous choice and its deadline remains open.
     * @param request explicit choice sent by the previous preview
     * @param result typed correlated answer
     */
    private void previewResult(QuestExchange request, QuestExchange result) {
        var candidate = result.getOffer();
        var choice = candidate.getOption();
        if (!result.hasOffer() || !uuid(candidate.getId()) || request.getChoice() != choice.getChoice()
                || !request.getRun().equals(choice.getRun())
                || request.getChoice() == Choice.ACCEPT && !request.getQuest().equals(choice.getQuest())) {
            reject(request);
        } else if (candidate.getUntilMs() <= wallTime) {
            invalidateInteraction();
            notice = "QUEST_OFFER_EXPIRED";
        } else {
            offer = candidate;
            notice = "QUEST_PREVIEW";
        }
    }

    /**
     * Publish an immutable original decision after confirmation or historical lookup.
     * @param request exact previous offer or order
     * @param result typed response containing the original receipt
     */
    private void recordDecision(QuestExchange request, QuestExchange result) {
        boolean confirmation = request.getCommand() == Command.CONFIRM;
        var original = result.getDecision();
        boolean matches = confirmation ? request.getOfferId().equals(original.getOffer())
                : request.getOrder().equals(original.getOrder());
        if (!result.hasDecision() || !matches || !uuid(original.getOrder())) {
            reject(request);
            return;
        }
        decision = original;
        receiptOrder = original.getOrder();
        if (confirmation) {
            invalidateInteraction();
            journal = null;
            readRequested = true;
            notice = "QUEST_CONFIRMED";
        } else {
            notice = "QUEST_RECEIPT";
        }
    }

    /**
     * Remove affected commands on a denied or unreadable response.
     * @param request exact operation that failed
     */
    private void reject(QuestExchange request) {
        switch (request.getCommand()) {
            case JOURNAL, PIN, UNPIN, CONFIRM -> withdrawRead();
            case TALK, PREVIEW -> invalidateInteraction();
            default -> { }
        }
        notice = UNAVAILABLE;
    }

    /** Drop the book and guidance until a filtered read and remove every affected control. */
    private void withdrawRead() {
        journal = null;
        if (queued != null && (queued.getCommand() != Command.RECEIPT || scene == null || ended)) {
            queued = null;
        }
        invalidateInteraction();
        if (pending != null && pending.getCommand() != Command.CONFIRM) {
            discardPending = true;
        }
        notice = UNAVAILABLE;
    }

    /** Permanently invalidate the old controller and suppress any late responses. */
    void revoke() {
        ended = true;
        withdrawRead();
        decision = null;
        receiptOrder = "";
        scene = null;
    }

    /** Withdraw interactive dialog controls and order any required close ahead of later actions. */
    private void invalidateInteraction() {
        closeRequested |= contact != null || offer != null || interactive(pending);
        if (interactive(queued)) {
            queued = null;
        }
        if (pending != null && pending.getCommand() == Command.CONFIRM) {
            // The server might already have booked this exact order. Its matched receipt stays readable.
            journal = null;
            readRequested = true;
        } else if (interactive(pending)) {
            discardPending = true;
        }
        contact = null;
        options = List.of();
        offer = null;
    }

    /**
     * Enqueue a user action for this visit without superseding an outstanding action.
     * @param action exact typed request
     * @return whether the local action was admitted
     */
    private boolean enqueue(QuestExchange.Builder action) {
        if (ended || scene == null || journal == null && action.getCommand() != Command.RECEIPT) {
            notice = UNAVAILABLE;
            return false;
        }
        if (busy()) {
            notice = "QUEST_BUSY";
            return false;
        }
        queued = action.build();
        notice = "";
        return true;
    }

    /** {@return whether an explicit quest action is queued or already sent} */
    private boolean busy() {
        return queued != null || pending != null && pending.getCommand() != Command.JOURNAL
                && pending.getCommand() != Command.CLOSE;
    }

    /**
     * Check the deadline and phase of an exact known run.
     * @param run private run identifier selected by the player
     * @return whether a pin or abandonment can be started for this run
     */
    private boolean activeRun(String run) {
        return journal != null && journal.lines().stream().anyMatch(line -> line.getRun().equals(run)
                && line.getDeadlineMs() > wallTime && ("ACTIVE".equals(line.getPhase()) || "READY".equals(line.getPhase())));
    }

    /**
     * Identify operations that cease being usable when their conversation or preview closes.
     * @param request typed queued or pending request, or null
     * @return whether closing a dialogue invalidates it
     */
    private static boolean interactive(QuestExchange request) {
        return request != null && switch (request.getCommand()) {
            case TALK, PREVIEW, CONFIRM -> true;
            default -> false;
        };
    }

    /**
     * Load the exact currently identified living contact, without inferring an identity from map cells.
     * @param current currently released scene
     * @param ref selected exact NPC reference
     * @return local contact fence, or null when no conversation may begin
     */
    private static Contact contact(Scene current, long ref) {
        var npc = DesktopTargetChoice.authorized(current, ref);
        if (npc == null || !"npc".equals(npc.getForm()) || npc.hasCorpseAnimal() || defeated(npc)) {
            return null;
        }
        boolean blocked = current.actors().values().stream().anyMatch(actor ->
                actor.getOwn() && (actor.getCombatLocked() || defeated(actor)));
        int x = (int) Math.floor(current.terrain().eyeX());
        int y = (int) Math.floor(current.terrain().eyeY());
        int npcX = (int) Math.floor(npc.getX());
        int npcY = (int) Math.floor(npc.getY());
        return blocked || Math.abs(x - npcX) + Math.abs(y - npcY) > 1
                ? null : new Contact(ref, npc.getName(), x, y, npcX, npcY);
    }

    /**
     * Check whether the released appearance confirms defeat.
     * @param actor currently released appearance
     * @return whether the actor is defeated
     */
    private static boolean defeated(VisibleActor actor) {
        return "DEFEATED".equals(actor.getAnimation()) || actor.hasInspection() && actor.getInspection().hasLifePercent()
                && actor.getInspection().getLifePercent() == 0;
    }

    /**
     * Build the generated request for one operation.
     * @param command exact operation
     * @return generated builder with the discriminator set
     */
    private static QuestExchange.Builder command(Command command) {
        return QuestExchange.newBuilder().setCommand(command);
    }

    /**
     * Check the canonical server representation of a durable order or ephemeral offer.
     * @param value exact presented key
     * @return whether the key is syntactically valid
     */
    private static boolean uuid(String value) {
        try {
            return UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /** {@return confirmed supplier grants, independent of temporary target selection} */
    Set<Long> suppliers() {
        return journal == null ? Set.of() : journal.suppliers();
    }

    /** {@return immutable display state for independently docked quest tools} */
    Snapshot snapshot() {
        var book = journal == null ? Journal.EMPTY : journal;
        return new Snapshot(journal != null, busy(), contact != null, contact == null ? 0 : contact.reference(),
                contact == null ? "" : contact.name(), options, offer, decision, book.lines(), book.factions(),
                book.guides(), book.suppliers(), book.page(), book.nextPage(), notice, receiptOrder);
    }

    /**
     * Exact local fence from the last confirmed personal observation.
     * @param reference personally identified NPC
     * @param name displayed speaker
     * @param playerX observed player column
     * @param playerY observed player row
     * @param npcX observed speaker column
     * @param npcY observed speaker row
     */
    private record Contact(long reference, String name, int playerX, int playerY, int npcX, int npcY) { }

    /**
     * Private read whose guides and factions belong to this exact journal view.
     * @param lines active assignments and bounded history
     * @param factions current confirmed faction page
     * @param guides released pin guides
     * @param suppliers released exact NPC references
     * @param page actual page returned
     * @param nextPage next page, or null
     */
    private record Journal(List<QuestLine> lines, List<FactionStanding> factions, List<QuestGuide> guides,
                           Set<Long> suppliers, int page, Integer nextPage) {
        /** Empty display values before the first confirmed projection. */
        private static final Journal EMPTY = new Journal(List.of(), List.of(), List.of(), Set.of(), 0, null);
    }

    /**
     * Immutable current data consulted by the native UI.
     * @param authorized whether the journal is currently confirmed
     * @param busy whether an explicit quest action is waiting
     * @param engaged whether the exact NPC is the current conversation partner
     * @param speaker exact reference of that partner, or zero
     * @param speakerName currently confirmed display name, or empty
     * @param options available choices from that conversation
     * @param offer exact proposed consequences, or null
     * @param decision original confirmed decision, or null
     * @param journal owned active or recent lines
     * @param factions current page of known standings
     * @param guides exact or coarse markers for owned pins
     * @param suppliers exact confirmed personal supplier references
     * @param factionPage current confirmed faction page
     * @param nextFactionPage next page requested by the server, or null
     * @param notice most recent result or local rejection
     * @param receiptOrder last confirmation or confirmed lookup order for recovery
     */
    record Snapshot(boolean authorized, boolean busy, boolean engaged, long speaker, String speakerName,
                    List<QuestChoice> options, QuestOffer offer, QuestDecision decision, List<QuestLine> journal,
                    List<FactionStanding> factions, List<QuestGuide> guides, Set<Long> suppliers, int factionPage,
                    Integer nextFactionPage, String notice, String receiptOrder) { }
}
