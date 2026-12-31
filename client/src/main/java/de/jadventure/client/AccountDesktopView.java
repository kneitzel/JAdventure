package de.jadventure.client;

import com.jme3.asset.AssetManager;
import com.jme3.scene.Node;
import de.jadventure.client.view.PersonalViewScene;
import de.jadventure.client.view.PersonalViewState;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CombatAbility;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Transport;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.facade.game.client.protocol.WizardGround;
import de.jadventure.facade.game.client.protocol.WizardGroundObject;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Coordinate the ordinary personal scene and visit-local tools for a native desktop.
 *
 * <p>Call {@link #update(long)} on the render thread to consume account replies and schedule
 * the next operation. Pushed observations are applied on this same thread and
 * confirmed by the account worker. The polled profile follows the same reducer.
 * The view feeds observations to
 * {@link de.jadventure.client.view.PersonalViewState} and delegates drawing to
 * {@link de.jadventure.client.view.PersonalViewScene}. Keyboard and pointer handlers stage
 * commands here. A command changes the displayed durable state through a confirmed reply
 * or a later observation.
 * When a visit is withdrawn, clear its scene and tools before presenting another visit.
 * Per-tool rules for proposals and receipts belong to the corresponding tool state.</p>
 */
final class AccountDesktopView {
    /** Minimum time between view polls. */
    private static final long POLL_INTERVAL = TimeUnit.MILLISECONDS.toNanos(50);
    /** Minimum time between reads of the authorized social projection. */
    private static final long SOCIAL_INTERVAL = TimeUnit.MILLISECONDS.toNanos(250);
    /** Minimum time between reads of the authorized quest projection. */
    private static final long QUEST_INTERVAL = TimeUnit.MILLISECONDS.toNanos(300);
    /** Interval between ordinary refreshes of carrying and storage access. */
    private static final long INVENTORY_INTERVAL = TimeUnit.MILLISECONDS.toNanos(450);
    /** Round-robin order for explicitly submitted actions across the same worker. */
    private static final List<Exchange> ACTIONS = List.of(
            Exchange.PLAY, Exchange.SOCIAL_ACTION, Exchange.QUEST_ACTION, Exchange.INVENTORY_ACTION, Exchange.TRANSACTION,
            Exchange.CAREER, Exchange.LOOT);
    /** Already authenticated account connection exclusively used by this window while it is open. */
    private final AccountLink account;
    /** Exact visit and release accepted opening this window. */
    private long visit;
    /** Exact scope of the window's authorized observation. */
    private long release;
    /** Confirmed generated frame consumer. */
    private final PersonalViewState state = new PersonalViewState();
    /** Private editor state shares the exact lifecycle of this admitted visit. */
    private WizardDesktopState wizard = new WizardDesktopState();
    /** Group and chat state for this exact desktop visit. */
    private DesktopSocialState social = new DesktopSocialState();
    /** Only the full native account desktop presents social data and consumes live messages. */
    private boolean socialEnabled;
    /** Quest journal and contact state for this exact desktop visit. */
    private DesktopQuestState quest = new DesktopQuestState();
    /** Only the full account desktop provides a quest tool and its actions. */
    private boolean questEnabled;
    /** Personal inventory and possession actions bound to this exact account visit. */
    private DesktopInventoryState inventory = new DesktopInventoryState();
    /** Native contact, work and payment previews sharing the exact current visit. */
    private final DesktopTransactions transactions = new DesktopTransactions();
    /** Personal class tool and its action grant barrier for this exact admission. */
    private final DesktopCareer career = new DesktopCareer();
    /** Current own loot list, collection and original receipt for the exact admission. */
    private final DesktopLoot loot = new DesktopLoot();
    /** Whether the native tools consume the carrying projection. */
    private boolean inventoryEnabled;
    /** Owner state and confirmed feedback for the latest authorized combat view. */
    private final DesktopCombatState combat = new DesktopCombatState();
    /** Untextured jME terrain and object markers. */
    private final PersonalViewScene scene;
    /** Shared V1-derived camera pointed at the server's confirmed observer. */
    private final CameraRig camera;
    /** One blocking network caller keeps the SDL/render loop independent of socket waits. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /** At most one command waiting to be dispatched. */
    private Account.Builder intent;
    /** Exact identifying reference bound to a queued action, or zero for other commands. */
    private long intendedTarget;
    /** At most one asynchronous account round trip. */
    private Future<Transport> pending;
    /** One applied or discarded observation awaiting feedback on the account worker. */
    private ViewFeedback feedback;
    /** Kind of the last request, including the current outstanding request. */
    private Exchange requested;
    /** Earliest next poll of the confirmed scene. */
    private long nextPoll;
    /** Earliest next poll of the social projection. */
    private long nextSocialPoll;
    /** Earliest next poll of the quest projection. */
    private long nextQuestPoll;
    /** Earliest next ordinary inventory refresh. */
    private long nextInventoryPoll;
    /** Last confirmed location and combat condition relevant to storage access. */
    private StoragePosition storagePosition;
    /** Next action source to try first under contention. */
    private int nextAction;
    /** Currently chosen identified actor, or zero. */
    private long target;
    /** Read-only overlap chooser, kept separate from first-person controls. */
    private final DesktopTargetChoice targetChoice = new DesktopTargetChoice();
    /** Whether an earlier selection lost its identifying grant before the player chose again. */
    private boolean targetWithdrawn;
    /** Exact generated order awaiting the matching account reply. */
    private CombatOrder outstandingCombat;
    /** Local command outcome exposed in the window title. */
    private String notice = "CONNECTING";
    /** Whether the GUI is waiting to return its exclusive link to the account flow. */
    private boolean leaving;
    /** Remaining duration of the local demonstration gesture in seconds. */
    private float gesturing;
    /** Local animation time in seconds. */
    private double sceneTime;
    /** Whether the connection has failed and the visual grant has been withdrawn. */
    private boolean failed;

    /**
     * Attach a scene only after the account adapter admitted a personal session.
     * @param account authenticated connection with the feature pair and an admitted visit
     * @param root application scene root
     * @param assets packaged jME material loader
     * @param camera reused desktop camera
     * @throws IllegalStateException if the account connection has no personal visit
     */
    AccountDesktopView(AccountLink account, Node root, AssetManager assets, CameraRig camera) {
        if (!account.personal() || account.visit() <= 0 || account.release() <= 0) {
            throw new IllegalStateException("A personal account visit must be active before opening the window");
        }
        this.account = account;
        this.camera = camera;
        scene = new PersonalViewScene(root, assets);
        visit = account.visit();
        release = account.release();
        camera.clearTerrain();
        state.enter(visit, release);
    }

    /** Enable live social polling for the native account desktop that can show the replies. */
    void enableSocial() {
        socialEnabled = true;
    }

    /** {@return social display state and controls confined to the render thread} */
    DesktopSocialState social() {
        return social;
    }

    /** Enable quest reads for the desktop that displays the confirmed private journal. */
    void enableQuest() {
        questEnabled = true;
    }

    /** {@return view-bound quest display state and controls confined to the render thread} */
    DesktopQuestState quest() {
        return quest;
    }

    /** Enable inventory reads for the desktop that displays personal carrying state. */
    void enableInventory() {
        inventoryEnabled = true;
    }

    /** {@return visit-bound inventory state and controls confined to the render thread} */
    DesktopInventoryState inventory() {
        return inventory;
    }

    /**
     * Open a quest conversation with the exact selected actor from the confirmed view.
     * @param reference personally identified NPC reference
     */
    void talkQuest(long reference) {
        if (questEnabled && !failed && !leaving && !wizard.snapshot().open()) {
            quest.talk(reference);
        }
    }

    /** @return current native transaction controls and private presentation */
    DesktopTransactions transactions() {
        return transactions;
    }

    /** {@return career status and ordered class controls for the exact current visit} */
    DesktopCareer career() {
        return career;
    }

    /** {@return allowed loot controls and latest private owner results for this visit} */
    DesktopLoot loot() {
        return loot;
    }

    /**
     * Apply completed network work on the graphical owner and schedule at most one next operation.
     * @param now monotonic desktop time
     * @return window title derived from the current local selection and confirmation
     */
    String update(long now) {
        if (!failed && pending != null && pending.isDone()) {
            receive();
        }
        if (!failed && (!account.available() || !transactions.blocksPlay()
                && (account.visit() != visit || account.release() != release))) {
            withdraw();
        }
        if (!failed && !leaving && !transactions.blocksPlay() && account.pushed()) {
            receivePersonalView();
        }
        var frame = confirmed();
        var own = frame == null ? null : frame.actors().values().stream().filter(VisibleActor::getOwn).findFirst().orElse(null);
        long contact = transactions.snapshot().contact();
        transactions.observe(own, contact == 0 ? null : DesktopTargetChoice.authorized(frame, contact), System.currentTimeMillis());
        quest.observe(frame, System.currentTimeMillis());
        if (inventoryEnabled && !leaving) {
            inventory.observe(frame == null ? null : frame.inventoryRevision());
            updateStoragePosition(frame);
        }
        scene.markQuestSuppliers(quest.suppliers());
        targetChoice.refresh(confirmed());
        var chosen = selected();
        if (chosen == null && target != 0) {
            targetWithdrawn = true;
            target = 0;
        }
        if (!failed && !leaving && pending == null) {
            dispatch(now);
        }
        return "JAdventure V2 - " + notice + (chosen == null ? "" : " - " + chosen.getName());
    }

    /**
     * Hide storage rows immediately if the confirmed cell or combat state changes.
     * @param frame confirmed personal view or null during rebuilding
     */
    private void updateStoragePosition(PersonalViewState.Scene frame) {
        StoragePosition updated = null;
        if (frame != null) {
            for (var actor : frame.actors().values()) {
                if (actor.getOwn()) {
                    updated = new StoragePosition((int) Math.floor(actor.getX()), (int) Math.floor(actor.getY()),
                            actor.getCombatLocked() || "DEFEATED".equals(actor.getAnimation()));
                    break;
                }
            }
        }
        if (!Objects.equals(storagePosition, updated)) {
            storagePosition = updated;
            inventory.storageChanged();
        }
    }

    /**
     * Schedule one exact command on the sole account worker.
     * @param now monotonic desktop time used for ordinary view polls
     */
    private void dispatch(long now) {
        if (transactions.blocksPlay()) {
            var travel = transactions.next(now);
            if (travel != null) {
                issue(Exchange.TRANSACTION, travel);
            }
            return;
        }
        if (intendedTarget > 0 && (intendedTarget != target || selected() == null)) {
            intent = null;
            intendedTarget = 0;
        }
        WizardGround order = account.wizard() ? wizard.next() : null;
        if (order != null) {
            issue(Exchange.WIZARD, Account.newBuilder().setOperation(WizardDesktopState.OPERATION).setWizardGround(order));
            return;
        }
        boolean afterPoll = requested == Exchange.VIEW || requested == Exchange.SOCIAL_READ
                || requested == Exchange.QUEST_READ || requested == Exchange.INVENTORY_READ;
        if (afterPoll && dispatchPlayerAction(now)) {
            return;
        }
        if (dispatchPoll(now) || !afterPoll && dispatchPlayerAction(now)) {
            return;
        }
        if (feedback != null) {
            var control = feedback;
            feedback = null;
            requested = Exchange.VIEW_CONTROL;
            pending = worker.submit(() -> {
                sendFeedback(control);
                return null;
            });
        }
    }

    /**
     * Poll the oldest due projection so a slow request cannot starve the other feed.
     * @param now monotonic desktop time
     * @return whether a poll was handed to the account worker
     */
    private boolean dispatchPoll(long now) {
        if (requested == null) {
            nextPoll = now;
            nextSocialPoll = now;
            nextQuestPoll = now;
            nextInventoryPoll = now;
        }
        long due = now;
        Exchange oldest = null;
        if (!account.pushed() && now >= nextPoll) {
            oldest = Exchange.VIEW;
            due = nextPoll;
        }
        if (socialEnabled && now >= nextSocialPoll && (oldest == null || nextSocialPoll < due)) {
            oldest = Exchange.SOCIAL_READ;
            due = nextSocialPoll;
        }
        long questDue = quest.readRequested() ? Math.min(nextQuestPoll, now) : nextQuestPoll;
        if (questEnabled && quest.canRead() && now >= questDue && (oldest == null || questDue < due)) {
            oldest = Exchange.QUEST_READ;
            due = questDue;
        }
        long inventoryDue = inventory.readRequested() ? Math.min(nextInventoryPoll, now) : nextInventoryPoll;
        if (inventoryEnabled && inventory.canRead() && now >= inventoryDue && (oldest == null || inventoryDue < due)) {
            oldest = Exchange.INVENTORY_READ;
        }
        if (oldest == null) {
            return false;
        }
        Account.Builder command = switch (oldest) {
            case VIEW -> state.frameRequest(1).getRequest().toBuilder();
            case SOCIAL_READ -> social.next(true);
            case QUEST_READ -> quest.next(true);
            case INVENTORY_READ -> inventory.next(true);
            default -> throw new IllegalStateException("Expected a polling route");
        };
        if (command == null) {
            return false;
        }
        switch (oldest) {
            case VIEW -> nextPoll = now + POLL_INTERVAL;
            case SOCIAL_READ -> nextSocialPoll = now + SOCIAL_INTERVAL;
            case QUEST_READ -> nextQuestPoll = now + QUEST_INTERVAL;
            case INVENTORY_READ -> nextInventoryPoll = now + INVENTORY_INTERVAL;
            default -> throw new IllegalStateException("Expected a polling route");
        }
        issue(oldest, command);
        return true;
    }

    /**
     * Rotate between normal player controls and modal requests sharing the same account link.
     * @param now monotonic time for pending receipt and directed offer checks
     * @return whether a queued player action was dispatched
     */
    private boolean dispatchPlayerAction(long now) {
        for (int offset = 0; offset < ACTIONS.size(); offset++) {
            int index = (nextAction + offset) % ACTIONS.size();
            var kind = ACTIONS.get(index);
            var command = switch (kind) {
                case SOCIAL_ACTION -> socialEnabled ? social.next(false) : null;
                case QUEST_ACTION -> questEnabled ? quest.next(false) : null;
                case INVENTORY_ACTION -> inventoryEnabled && !wizard.snapshot().open() ? inventory.next(false) : null;
                case TRANSACTION -> transactions.next(now);
                case CAREER -> confirmed() != null ? career.next() : null;
                case LOOT -> confirmed() != null ? loot.next() : null;
                default -> takePlayAction();
            };
            if (command != null) {
                nextAction = (index + 1) % ACTIONS.size();
                issue(kind, command);
                return true;
            }
        }
        return false;
    }

    /** {@return exact pending action for the playing surface, or null} */
    private Account.Builder takePlayAction() {
        var command = intent;
        intent = null;
        intendedTarget = 0;
        if (command != null && command.getPlay().hasCombatOrder()) {
            if (career.blocksAbilities() && command.getPlay().getCombatOrder().hasBinding()) {
                return null;
            }
            var order = command.getPlay().getCombatOrder();
            boolean current = switch (order.getOperation()) {
                case CANCEL -> combat.pending(order.getOrderId());
                case REVIVE -> combat.readyToRevive(order.getOrderId());
                default -> true;
            };
            if (!current) {
                return null;
            }
        }
        return command;
    }

    /**
     * Hand one command to the sole worker without allowing it to use a newer visit.
     * @param kind exact route expected in the reply
     * @param command generated account command
     */
    private void issue(Exchange kind, Account.Builder command) {
        requested = kind;
        outstandingCombat = kind == Exchange.PLAY && command.getPlay().hasCombatOrder() ? command.getPlay().getCombatOrder() : null;
        var control = feedback;
        feedback = null;
        long currentVisit = visit;
        long currentRelease = release;
        boolean detached = kind == Exchange.TRANSACTION && transactions.detachedTravel();
        pending = worker.submit(() -> {
            if (detached) {
                return account.requestEnvelope(command);
            }
            sendFeedback(control);
            return account.requestEnvelope(command, currentVisit, currentRelease);
        });
    }

    /**
     * Send feedback from the sole account worker, without using a command sequence.
     * @param control previously applied or discarded observation, or null
     * @throws java.io.IOException if the control message cannot be written
     * @throws InterruptedException if waiting for transmission is interrupted
     */
    private void sendFeedback(ViewFeedback control) throws java.io.IOException, InterruptedException {
        if (control != null) {
            account.personalFeedback(visit, release, control.sequence(), control.rebuild());
        }
    }

    /** Apply one scoped observation and queue feedback once the renderer has its confirmed state. */
    private void receivePersonalView() {
        Transport observation = account.takePersonalView(visit, release);
        if (observation != null) {
            var result = state.apply(observation);
            var frame = observation.getUpdate().getPlay();
            displayObservation(result, frame);
            if (result == PersonalViewState.Outcome.APPLIED || result == PersonalViewState.Outcome.REBUILD) {
                feedback = new ViewFeedback(frame.getSequence(), result == PersonalViewState.Outcome.REBUILD);
            }
        }
    }

    /** Adopt the completed network result on the render thread or withdraw an invalidated scene. */
    private void receive() {
        try {
            Transport message = pending.get();
            if (requested == Exchange.VIEW_CONTROL) {
                return;
            }
            boolean activeTravel = requested == Exchange.TRANSACTION && transactions.travelExchange();
            if (!activeTravel && (message.getVisit() != visit || message.getRelease() != release)
                    || "ACCOUNT_REQUIRED".equals(message.getResponse().getMessage())) {
                withdraw();
                return;
            }
            if (leaving) {
                return;
            }
            if (requested == Exchange.TRANSACTION) {
                boolean arrival = transactions.receive(message.getResponse(), message.getVisit() > 0);
                if (arrival && (message.getVisit() != visit || message.getRelease() != release)) {
                    adoptArrival(message);
                } else if (activeTravel && transactions.blocksPlay()) {
                    suspendSource();
                }
                return;
            }
            if (requested == Exchange.LOOT) {
                loot.receive(message.getResponse());
                return;
            }
            if (requested == Exchange.CAREER) {
                career.receive(message.getResponse());
                return;
            }
            if (requested == Exchange.WIZARD) {
                if (account.wizard()) {
                    wizard.receive(message.getResponse());
                } else {
                    wizard.revoke();
                }
                return;
            }
            if (requested == Exchange.SOCIAL_READ || requested == Exchange.SOCIAL_ACTION) {
                social.receive(message.getResponse());
                return;
            }
            if (requested == Exchange.QUEST_READ || requested == Exchange.QUEST_ACTION) {
                quest.receive(message.getResponse());
                return;
            }
            if (requested == Exchange.INVENTORY_READ || requested == Exchange.INVENTORY_ACTION) {
                inventory.receive(message.getResponse());
                return;
            }
            var response = message.getResponse();
            if (requested == Exchange.VIEW) {
                displayObservation(state.applyFrameReply(message), response.getPlay());
            } else if (requested == Exchange.PLAY) {
                receivePlay(response);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            withdraw();
        } catch (ExecutionException unavailable) {
            withdraw();
        } finally {
            pending = null;
            outstandingCombat = null;
        }
    }

    /** Clear the old area when a charged journey has no current arrival authority yet. */
    private void suspendSource() {
        state.withdraw();
        scene.render(state.scene());
        camera.clearTerrain();
        combat.clear();
        intent = null;
        intendedTarget = 0;
        target = 0;
        targetChoice.close();
        feedback = null;
        wizard.revoke();
        social.revoke();
        quest.revoke();
        inventory.revoke();
    }

    /**
     * Bind subsequent scene updates and controls to the exact authorized arrival.
     * @param arrived correlated travel reply carrying the destination's visit and release
     */
    private void adoptArrival(Transport arrived) {
        suspendSource();
        visit = arrived.getVisit();
        release = arrived.getRelease();
        state.enter(visit, release);
        wizard = new WizardDesktopState();
        social = new DesktopSocialState();
        quest = new DesktopQuestState();
        inventory = new DesktopInventoryState();
        career.reset();
        loot.reset();
        camera.centrePlayer();
        nextPoll = nextSocialPoll = nextQuestPoll = nextInventoryPoll = 0;
        storagePosition = null;
        notice = "TRAVEL_CONFIRMED";
    }

    /**
     * Reconcile visible state with a matched scene observation from either negotiated profile.
     * @param result outcome of the personal view reducer
     * @param frame wire state containing the owner's combat projection
     */
    private void displayObservation(PersonalViewState.Outcome result, Play frame) {
        if (result == PersonalViewState.Outcome.APPLIED) {
            combat.frame(frame.hasCombatState() ? frame.getCombatState() : null);
            if (frame.hasCombatState()) {
                career.observe(frame.getCombatState().getStep());
            }
            var terrain = state.scene().orElseThrow().terrain();
            camera.accept(terrain.eyeX(), terrain.eyeY(), ViewWire.x(terrain.extent()) + 1,
                    ViewWire.y(terrain.extent()) + 1);
            if ("CONNECTING".equals(notice) || "RESYNC".equals(notice)) {
                notice = "READY";
            }
        } else if (result == PersonalViewState.Outcome.REBUILD) {
            notice = "RESYNC";
            combat.clear();
            gesturing = 0;
            intent = null;
            intendedTarget = 0;
            targetWithdrawn |= target != 0;
            target = 0;
            targetChoice.close();
            camera.clearTerrain();
            wizard.close();
        } else if (result == PersonalViewState.Outcome.WITHDRAWN) {
            withdraw();
        }
        scene.render(state.scene());
    }

    /**
     * Apply the exact pending action result while its personal view is still active.
     * @param response generated reply correlated by the account link to the current request
     */
    private void receivePlay(Account response) {
        var play = response.getPlay();
        if (outstandingCombat != null) {
            if (play.hasCombatState()) {
                var state = play.getCombatState();
                if (combat.reply(outstandingCombat, state)) {
                    notice = state.getDecision();
                }
            } else if (!response.getMessage().isBlank()) {
                notice = response.getMessage();
                combat.refusal(outstandingCombat, notice);
            }
            return;
        }
        if (inventoryEnabled && play.hasReceipt()) {
            inventory.confirmedRevision(play.getReceipt().getRevision());
        }
        notice = play.hasReceipt() ? play.getReceipt().getMessage() : response.getMessage();
        combat.other(notice);
    }

    /** Drop the local grant when the connection or visit ends. */
    private void withdraw() {
        failed = true;
        feedback = null;
        intent = null;
        intendedTarget = 0;
        combat.clear();
        target = 0;
        targetWithdrawn = false;
        gesturing = 0;
        targetChoice.close();
        camera.clearTerrain();
        notice = "DISCONNECTED";
        wizard.revoke();
        social.revoke();
        quest.revoke();
        inventory.revoke();
        transactions.revoke();
        career.reset();
        loot.reset();
        state.withdraw();
        scene.render(state.scene());
    }

    /**
     * Choose an identified figure without changing location, pick up a visible piece or walk.
     * @param screenX display coordinate from the left
     * @param screenY display coordinate from the top
     */
    void click(double screenX, double screenY) {
        var current = state.scene();
        if (current.isEmpty() || intent != null) {
            return;
        }
        var point = camera.ground(screenX, screenY);
        var options = scene.targets(point.x(), point.y());
        if (options.size() > 1) {
            targetChoice.open(options, false, current.get());
            return;
        }
        if (options.size() == 1) {
            select(options.getFirst().getReference());
            return;
        }
        select(0);
        int east = (int) Math.floor(point.x());
        int north = (int) Math.floor(point.y());
        for (var item : current.orElseThrow().items().values()) {
            if ((int) Math.floor(item.getX()) == east && (int) Math.floor(item.getY()) == north) {
                queue(Play.newBuilder().setAction("pickup").setActionId(UUID.randomUUID().toString()).setItem(item.getId()));
                return;
            }
        }
        queue(Play.newBuilder().setAction("move").setX(point.x()).setY(point.y()));
    }

    /**
     * Open explicit choices for a stationary secondary click on overlapping targets.
     * @param screenX display coordinate from the left
     * @param screenY display coordinate from the top
     */
    void chooseOverlapActions(double screenX, double screenY) {
        var current = confirmed();
        if (current != null) {
            var point = camera.ground(screenX, screenY);
            var options = scene.targets(point.x(), point.y());
            if (options.size() > 1) {
                targetChoice.open(options, true, current);
            }
        }
    }

    /** {@return choices still released at the original pointer cell} */
    DesktopTargetChoice.View targetChoices() {
        return targetChoice.view();
    }

    /**
     * Move the cursor in the modal choice list without moving the player.
     * @param step signed row increment
     */
    void moveTargetChoice(int step) {
        targetChoice.move(step);
    }

    /**
     * Resolve the exact row again before selecting its actor.
     * @param reference originally displayed reference
     */
    void selectTargetChoice(long reference) {
        if (targetChoice.choose(reference, confirmed())) {
            select(reference);
        }
    }

    /** Discard overlap and secondary action controls. */
    void closeTargetChoices() {
        targetChoice.close();
    }

    /**
     * Approach an actor selected through an explicit secondary action.
     * @param reference exact previously chosen reference
     */
    void approachFromChoice(long reference) {
        targetChoice.refresh(confirmed());
        var actor = targetChoice.view().action();
        if (actor != null && actor.getReference() == reference) {
            approach(reference);
        }
        targetChoice.close();
    }

    /** Cycle confirmed selectable targets without issuing a movement or combat order. */
    void cycleTarget() {
        var choices = state.scene().stream().flatMap(view -> view.actors().values().stream())
                .filter(PersonalViewState::selectable)
                .map(VisibleActor::getReference).sorted().toList();
        if (!choices.isEmpty()) {
            select(choices.get((choices.indexOf(target) + 1) % choices.size()));
        }
    }

    /**
     * Record a deliberate selection and dismiss any prior withdrawal notice.
     * @param reference identified actor selected from the current view, or zero to clear
     */
    private void select(long reference) {
        target = reference;
        targetWithdrawn = false;
    }

    /** Approach the last selected actor if its identifying grant still exists. */
    void approach() {
        approach(target);
    }

    /**
     * Bind a visible UI action to its exact still-current selection.
     * @param reference exact identifying reference from the displayed action
     */
    void approach(long reference) {
        if (reference > 0 && reference == target && selected() != null) {
            queue(Play.newBuilder().setAction("approach").setItem(Long.toString(reference)), reference);
        }
    }

    /**
     * Set the next action without adding to an unbounded input queue.
     * @param play next player intent
     */
    private void queue(Play.Builder play) {
        queue(play, 0);
    }

    /**
     * Queue one command with the reference that must still be authorized at dispatch.
     * @param play next player intent
     * @param reference exact target, or zero for commands without one
     */
    private void queue(Play.Builder play, long reference) {
        if (confirmed() != null && intent == null && !wizard.snapshot().open()) {
            intent = Account.newBuilder().setOperation("play").setPlay(play);
            intendedTarget = reference;
        }
    }

    /** {@return whether the current visit has a confirmed role and private scene for the editor} */
    boolean wizardAvailable() {
        return !failed && !leaving && state.scene().isPresent() && account.wizard()
                && account.visit() == visit && account.release() == release;
    }

    /**
     * Start the independent wizard display at a supplied map location.
     * @param x west origin of the requested wizard region
     * @param y north origin of the requested wizard region
     */
    void openWizard(int x, int y) {
        if (wizardAvailable() && x >= 0 && y >= 0) {
            intent = null;
            intendedTarget = 0;
            targetChoice.close();
            quest.closeConversation();
            inventory.interrupt();
            wizard.open(x, y);
        }
    }

    /** Close the wizard display and cancel a prospective server draft. */
    void closeWizard() {
        wizard.close();
    }

    /**
     * Remember one deliberately selected object for a move across camera windows.
     * @param object exact published object, or null to clear the selection
     */
    void wizardSelect(WizardGroundObject object) {
        if (wizardAvailable()) {
            wizard.select(object);
        }
    }

    /**
     * Queue one explicit wizard control input for the exact authorized visit.
     * @param request typed area inspection or object operation
     */
    void wizardRequest(WizardGround request) {
        if (wizardAvailable()) {
            wizard.request(request);
        }
    }

    /** {@return current read-only wizard display state} */
    WizardDesktopState.Snapshot wizard() {
        return wizard.snapshot();
    }

    /** {@return whether the exact personal scene has lost its authority} */
    boolean failed() {
        return failed;
    }

    /** {@return the latest confirmed scene or null during rebuilding or loss} */
    PersonalViewState.Scene confirmed() {
        return leaving || failed ? null : state.scene().orElse(null);
    }

    /** {@return confirmed private feedback for the current personal frame} */
    List<DesktopCombatState.Event> combatEvents() {
        return confirmed() == null ? List.of() : combat.events();
    }

    /** {@return whether the scene withdrew a previously chosen exact target} */
    boolean targetWithdrawn() {
        return !leaving && !failed && targetWithdrawn;
    }

    /** {@return exact actor selected in the current released scene, or null} */
    VisibleActor selected() {
        return DesktopTargetChoice.authorized(confirmed(), target);
    }

    /** {@return last local command status} */
    String notice() {
        return notice;
    }

    /**
     * Request equipment only for an item still carried in the authorized scene.
     * @param item exact private piece key
     */
    void equip(String item) {
        if (inventoryEnabled) {
            var current = inventory.snapshot().carrying();
            if (!wizard.snapshot().open() && current != null && inventory.begin(item, current.getRevision())) {
                inventory.move(DesktopInventoryState.Action.EQUIP, "");
            }
        } else {
            state.scene().filter(view -> view.carried().contains(item)).ifPresent(view ->
                    queue(Play.newBuilder().setAction("equip").setActionId(UUID.randomUUID().toString()).setItem(item)
                            .setInventoryRevision(view.inventoryRevision())));
        }
    }

    /** {@return confirmed personal combat appearance and recent release results} */
    CombatState combat() {
        return confirmed() == null ? CombatState.getDefaultInstance() : combat.current();
    }

    /** {@return the ranked shortcut rows confirmed for the current authorized visit} */
    List<DesktopCombatState.Shortcut> combatShortcuts() {
        return confirmed() == null || career.blocksAbilities() ? List.of() : combat.shortcuts();
    }

    /** {@return the owner-only practice values from the latest authorized frame} */
    Map<String, Integer> weaponPractice() {
        return confirmed() == null ? Map.of() : combat.practice();
    }

    /**
     * Capture the exact rendered ability for this visit's shortcut.
     * @param shortcut currently displayed candidate
     */
    void bindCombatShortcut(DesktopCombatState.Shortcut shortcut) {
        if (confirmed() != null && !career.blocksAbilities()) {
            combat.bind(shortcut);
        }
    }

    /**
     * Submit a bound ability using the current identified target or the legal default self target.
     * @param key exact numeric shortcut key
     * @param expected source for the already rendered control, or null for a keyboard invocation
     */
    void useCombatShortcut(int key, CombatAbility expected) {
        CombatAbility binding = combat.binding(key);
        if (confirmed() == null || career.blocksAbilities() || binding == null || expected != null && !expected.equals(binding)) {
            return;
        }
        var targetActor = selected();
        long reference = targetActor == null || binding.getSelfAllowed() && targetActor.getRace().isBlank()
                ? 0 : targetActor.getReference();
        if (reference > 0 || binding.getSelfAllowed()) {
            var order = CombatOrder.newBuilder().setOperation(CombatOrder.Operation.SUBMIT).setOrderId(UUID.randomUUID().toString())
                    .setTechnique(binding.getTechnique()).setBinding(binding);
            if (reference > 0) {
                order.setTarget(reference);
            }
            queue(Play.newBuilder().setCombatOrder(order), reference);
        }
    }

    /**
     * Request a normal attack with the exact still released personal target.
     * @param followup whether to queue or replace the next pending attack
     */
    void attack(boolean followup) {
        attack(target, followup);
    }

    /**
     * Start a normal attack from the exact selected actor rendered by the control.
     * @param reference exact current identifying reference
     * @param followup whether to queue or replace the next pending attack
     */
    void attack(long reference, boolean followup) {
        if (reference > 0 && reference == target && selected() != null) {
            queue(Play.newBuilder().setCombatOrder(CombatOrder.newBuilder().setOperation(CombatOrder.Operation.SUBMIT)
                    .setOrderId(UUID.randomUUID().toString()).setTechnique("combat-action:attack")
                    .setTarget(reference).setFollowup(followup)), reference);
        }
    }

    /** Cancel the latest confirmed own pending action through the keyboard shortcut. */
    void cancelAttack() {
        cancelAttack(DesktopCombatState.latestPending(combat()));
    }

    /**
     * Cancel the exact own action presented by the control when it remains pending.
     * @param orderId confirmed order identity captured by the input control
     */
    void cancelAttack(String orderId) {
        if (combat.pending(orderId)) {
            queue(Play.newBuilder().setCombatOrder(CombatOrder.newBuilder().setOperation(CombatOrder.Operation.CANCEL)
                    .setOrderId(orderId)));
        }
    }

    /** Request the available revival through the keyboard shortcut. */
    void revive() {
        revive(combat().getRevivalOffer());
    }

    /**
     * Use the same exact revival offer as the rendered control, once the server allows it.
     * @param offer exact offer identity captured by the input control
     */
    void revive(String offer) {
        if (combat.readyToRevive(offer)) {
            queue(Play.newBuilder().setCombatOrder(CombatOrder.newBuilder().setOperation(CombatOrder.Operation.REVIVE)
                    .setOrderId(offer)));
        }
    }

    /** Play an arm gesture in the scene. The account connection receives no command. */
    void gesture() {
        if (state.scene().stream().flatMap(view -> view.actors().values().stream()).anyMatch(actor ->
                actor.getOwn() && !"DEFEATED".equals(actor.getAnimation()))) {
            gesturing = .4f;
        }
    }

    /**
     * Render purely presentational motion for confirmed actors and the local gesture.
     * @param seconds elapsed render time
     */
    void animate(float seconds) {
        sceneTime += seconds;
        gesturing = Math.max(0, gesturing - seconds);
        scene.animate(sceneTime, gesturing / .4f);
        long highlighted = targetChoice.view().highlighted();
        scene.select(highlighted == 0 ? selected() : DesktopTargetChoice.authorized(confirmed(), highlighted));
    }

    /**
     * Detach and release the synchronous link only between requests.
     * @return whether no worker is using it and no new work was queued
     */
    boolean canReturnLink() {
        return pending == null && intent == null && !transactions.blocksPlay();
    }

    /** Stop sending new view polls while returning control to the account pane. */
    void stopPolling() {
        if (transactions.blocksPlay()) {
            return;
        }
        transactions.close();
        career.reset();
        loot.reset();
        leaving = true;
        intent = null;
        intendedTarget = 0;
        select(0);
        targetChoice.close();
        wizard.revoke();
        social.revoke();
        quest.revoke();
        inventory.revoke();
        combat.clear();
        gesturing = 0;
    }

    /** Stop the network caller before returning exclusive account link ownership to the terminal. */
    void close() {
        stopPolling();
        camera.clearTerrain();
        scene.close();
        worker.shutdownNow();
        try {
            if (!worker.awaitTermination(6, TimeUnit.SECONDS)) {
                account.close();
            }
        } catch (InterruptedException interrupted) {
            account.close();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Personal position and combat lock that can withdraw private storage access.
     * @param x confirmed east cell
     * @param y confirmed north cell
     * @param locked combat or defeated state
     */
    private record StoragePosition(int x, int y, boolean locked) {
    }

    /**
     * Control result from consuming one observation on the render thread.
     * @param sequence issued view confirmed or discarded by this window
     * @param rebuild whether a new filtered baseline is needed
     */
    private record ViewFeedback(long sequence, boolean rebuild) { }

    /** Distinguish the kind of reply expected from the single account worker. */
    private enum Exchange {
        /** Personal-view refresh. */
        VIEW,
        /** Standalone acknowledgement with no matching account reply. */
        VIEW_CONTROL,
        /** Wizard editor operation. */
        WIZARD,
        /** Social authority and live inbox refresh. */
        SOCIAL_READ,
        /** Explicit group or chat action. */
        SOCIAL_ACTION,
        /** Refresh of the private quest journal and hints. */
        QUEST_READ,
        /** Explicit quest choice, pin, contact or receipt operation. */
        QUEST_ACTION,
        /** Refresh of the private carrying and storage projection. */
        INVENTORY_READ,
        /** Exact user inventory mutation with its captured revision. */
        INVENTORY_ACTION,
        /** Exact ordered market, barter, workshop or travel action. */
        TRANSACTION,
        /** Private class, point allocation or exercise request. */
        CAREER,
        /** Private loot list, collection or original receipt lookup. */
        LOOT,
        /** Explicit playing-surface action. */
        PLAY
    }
}
