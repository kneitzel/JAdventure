package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.CombatAbility;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.CombatOutcome;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.PendingCombatAction;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SequencedSet;

/**
 * Retain confirmed own combat state and ordered feedback for one personal visit.
 *
 * <p>Call {@link #frame(CombatState)} with observed status and {@link #reply(CombatOrder, CombatState)}
 * for the exact command that received a reply. Reply handling correlates the command with
 * the confirmed order. The bounded log suppresses repeated outcomes received through
 * both paths. Revive and cancel controls refer to the current exact offer or order.
 * Only ordered personal frames can update the available ability sources and invalidate local
 * shortcuts. A correlated order reply can update feedback, while the latest frame retains
 * authority for shortcuts. Call {@link #clear()} on withdrawal. Formatting and filter choices belong to
 * {@link DesktopCombatPresentation}.</p>
 */
final class DesktopCombatState {
    /** Maximum entries in the latest feedback, including ordinary command replies. */
    private static final int EVENT_LIMIT = 12;
    /** Keep more deduplication entries than the server's 48-row history window. */
    private static final int RECENT_LIMIT = 96;
    /** Latest authorized owner projection, absent until a personal frame is confirmed. */
    private CombatState current;
    /** Exact ranked abilities from the latest authorized frame. */
    private Map<Integer, CombatAbility> abilities = Map.of();
    /** Locally captured bindings for this visit only, indexed by the displayed shortcut key. */
    private final Map<Integer, CombatAbility> bound = new LinkedHashMap<>();
    /** Owner-only weapon ranks from the latest authorized frame. */
    private Map<String, Integer> practice = Map.of();
    /** Displayed feedback, newest first. */
    private final ArrayDeque<Event> events = new ArrayDeque<>();
    /** Recent results seen through either the view or its order-specific reply. */
    private final SequencedSet<CombatOutcome> outcomes = new LinkedHashSet<>();
    /** Recent command decisions already recorded as feedback. */
    private final SequencedSet<DecisionKey> decisions = new LinkedHashSet<>();

    /** {@return latest owner state, or an empty projection while authority is absent} */
    CombatState current() {
        return current == null ? CombatState.getDefaultInstance() : current;
    }

    /** {@return immutable personal feedback in display order} */
    List<Event> events() {
        return List.copyOf(events);
    }

    /**
     * Install an authorized view update. Prior account history seeds the first baseline without publishing it.
     * @param replacement latest generated owner projection, or null if absent from the confirmed frame
     */
    void frame(CombatState replacement) {
        if (replacement == null) {
            clear();
        } else if (current == null) {
            current = replacement;
            observeAbilities(replacement);
            replacement.getOutcomesList().forEach(outcome -> remember(outcomes, outcome));
        } else if (replacement.getStep() >= current.getStep()) {
            observeAbilities(replacement);
            observe(replacement);
        }
    }

    /** {@return the visit's currently confirmed weapon ranks without applying direct reply snapshots} */
    Map<String, Integer> practice() {
        return practice;
    }

    /** {@return captured shortcut rows in numeric key order} */
    List<Shortcut> shortcuts() {
        return abilities.entrySet().stream().map(entry -> new Shortcut(entry.getKey(), entry.getValue(),
                bound.containsKey(entry.getKey()))).toList();
    }

    /**
     * Bind only the exact available row rendered in the current personal view.
     * @param shortcut displayed row and exact confirmed ability value
     * @return whether the row was still available and could be bound
     */
    boolean bind(Shortcut shortcut) {
        if (!shortcut.ability().equals(abilities.get(shortcut.key()))) {
            return false;
        }
        bound.put(shortcut.key(), shortcut.ability());
        return true;
    }

    /**
     * Revalidate a shortcut before the current target alias is placed in an order.
     * @param key displayed numeric key
     * @return exact bound source or null when the user has not bound the current ability
     */
    CombatAbility binding(int key) {
        return bound.get(key);
    }

    /**
     * Install the authorized availability image and drop stale bindings without automatically rebinding them.
     * @param replacement latest accepted personal frame
     */
    private void observeAbilities(CombatState replacement) {
        var next = new LinkedHashMap<Integer, CombatAbility>();
        for (var ability : replacement.getAbilitiesList()) {
            int key = "combat-action:attack".equals(ability.getTechnique()) ? 1 : 2;
            next.putIfAbsent(key, ability);
        }
        abilities = next;
        bound.entrySet().removeIf(entry -> !entry.getValue().equals(abilities.get(entry.getKey())));
        practice = replacement.getWeaponPracticeMap();
    }

    /**
     * Accept a direct reply only for the exact submitted command while the personal frame remains active.
     * @param sent original generated combat command given to the ordered account link
     * @param replacement confirmed response for the command
     * @return whether the response matched the exact present view and command
     */
    boolean reply(CombatOrder sent, CombatState replacement) {
        if (current == null || sent.getOrderId().isBlank() || !sent.getOrderId().equals(replacement.getOrderId())
                || replacement.getStep() < current.getStep()) {
            return false;
        }
        observe(replacement);
        String decision = replacement.getDecision();
        if ("CANCELLED".equals(decision)) {
            if (replacement.getOutcomesList().stream().noneMatch(outcome -> outcome.getOrderId().equals(sent.getOrderId())
                    && "CANCELLED".equals(outcome.getDecision()))) {
                recordDecision(sent, decision, Kind.CANCEL);
            }
        } else if ("REVIVED".equals(decision)) {
            recordDecision(sent, decision, Kind.OTHER);
        } else if (!"ACCEPTED".equals(decision) && !"RELEASE_RECORDED".equals(decision)) {
            refusal(sent, decision);
        }
        return true;
    }

    /**
     * Record an exact transport refusal that did not carry a private state image.
     * @param sent original command from the matching ordered connection response
     * @param decision confirmed refusal status
     */
    void refusal(CombatOrder sent, String decision) {
        if (current != null) {
            recordDecision(sent, decision, Kind.FAILURE);
        }
    }

    /**
     * Keep an ordinary confirmed play result in the unfiltered feedback.
     * @param decision issued response status, empty when there is no feedback
     */
    void other(String decision) {
        if (!decision.isBlank()) {
            add(new Event(Kind.OTHER, "", "", current().getStep(), decision, 0));
        }
    }

    /**
     * Prefer the latest confirmed action, including a queued follow-up behind an active phase.
     * @param state current private combat snapshot
     * @return the exact action for the cancel control, or an empty identity
     */
    static String latestPending(CombatState state) {
        return state.getPendingActionsList().reversed().stream().map(PendingCombatAction::getOrderId)
                .filter(id -> !id.isBlank()).findFirst().orElse("");
    }

    /**
     * Revalidate a rendered cancellation against the authoritative current queue.
     * @param id captured exact action key
     * @return whether the action still exists in this private projection
     */
    boolean pending(String id) {
        return !id.isBlank() && current().getPendingActionsList().stream().anyMatch(action -> action.getOrderId().equals(id));
    }

    /**
     * Verify the exact offer and its confirmed readiness without predicting the clock between frames.
     * @param offer captured exact revival key
     * @return whether this offer is currently available to submit
     */
    boolean readyToRevive(String offer) {
        var snapshot = current();
        return snapshot.getRevivalOffer().equals(offer) && revivalAvailable(snapshot);
    }

    /**
     * Use the server's admission decision for a dead character and its exact offer.
     * @param state current private combat snapshot
     * @return whether the server currently confirms availability
     */
    static boolean revivalAvailable(CombatState state) {
        return state.getHealthLimit() > 0 && state.getHealth() == 0
                && !state.getRevivalOffer().isBlank() && state.getRevivalReady();
    }

    /** Discard resources, warnings, offers and history before the next authorized baseline. */
    void clear() {
        current = null;
        abilities = Map.of();
        bound.clear();
        practice = Map.of();
        events.clear();
        outcomes.clear();
        decisions.clear();
    }

    /**
     * Read new private outcomes. The server orders them from oldest to newest.
     * @param replacement confirmed private state in the current personal view
     */
    private void observe(CombatState replacement) {
        current = replacement;
        for (var outcome : replacement.getOutcomesList()) {
            if (remember(outcomes, outcome) && !outcome.getOrderId().isBlank() && !outcome.getDecision().isBlank()) {
                publish(outcome);
            }
        }
    }

    /**
     * Convert one actual release outcome into the applicable filter entries.
     * @param outcome one confirmed phase or cancellation from the owner stream
     */
    private void publish(CombatOutcome outcome) {
        switch (outcome.getDecision()) {
            case "ACCEPTED" -> {
                add(event(Kind.RELEASE, outcome, 0));
                if (outcome.getDamage() > 0) {
                    add(event(Kind.HIT, outcome, outcome.getDamage()));
                }
                if (outcome.getHealing() > 0) {
                    add(event(Kind.HEAL, outcome, outcome.getHealing()));
                }
            }
            case "CANCELLED" -> addDecision(CombatOrder.Operation.CANCEL, event(Kind.CANCEL, outcome, 0));
            case "INTERRUPTED", "REPLACED" -> add(event(Kind.CANCEL, outcome, 0));
            default -> add(event(Kind.FAILURE, outcome, 0));
        }
    }

    /**
     * Store one original decision for the operation and order. The admission itself never represents a release.
     * @param sent original command
     * @param decision exact status from the ordered response
     * @param kind available filter category for the decision
     */
    private void recordDecision(CombatOrder sent, String decision, Kind kind) {
        if (!decision.isBlank()) {
            addDecision(sent.getOperation(), new Event(kind, sent.getOrderId(), sent.getTechnique(), current().getStep(), decision, 0));
        }
    }

    /**
     * Preserve one status when it arrives through both the original reply and a later frame.
     * @param operation original order operation
     * @param event confirmed event row
     */
    private void addDecision(CombatOrder.Operation operation, Event event) {
        if (remember(decisions, new DecisionKey(event.orderId(), operation, event.decision()))) {
            add(event);
        }
    }

    /**
     * Format a typed display row without including any target or source identity.
     * @param kind filter category
     * @param outcome exact owner's confirmed result
     * @param amount actual affected points for a hit or healing event
     * @return immutable row
     */
    private static Event event(Kind kind, CombatOutcome outcome, int amount) {
        return new Event(kind, outcome.getOrderId(), outcome.getTechnique(), outcome.getStep(), outcome.getDecision(), amount);
    }

    /**
     * Add the newest entry while retaining only the display capacity.
     * @param event one confirmed feedback entry
     */
    private void add(Event event) {
        if (events.size() == EVENT_LIMIT) {
            events.removeLast();
        }
        events.addFirst(event);
    }

    /**
     * Remember a seen item across the recent reply and frame windows.
     * @param <T> exact value used for deduplication
     * @param recent ordered set whose first value is the oldest
     * @param value value from a confirmed reply
     * @return whether the value had not been seen in the retained window
     */
    private static <T> boolean remember(SequencedSet<T> recent, T value) {
        if (!recent.add(value)) {
            return false;
        }
        if (recent.size() > RECENT_LIMIT) {
            recent.removeFirst();
        }
        return true;
    }

    /**
     * Current candidate for one numeric key in the combat status tool.
     * @param key shortcut key
     * @param ability exact confirmed source and available rank
     * @param bound whether that exact source is already bound to the key
     */
    record Shortcut(int key, CombatAbility ability, boolean bound) { }

    /** Categories available for the filter in the desktop event tool. */
    enum Kind {
        /** A confirmed release, even if it had no effective health change. */
        RELEASE,
        /** A cancellation, interruption or replacement by a confirmed decision. */
        CANCEL,
        /** Actual confirmed health damage. */
        HIT,
        /** Actual confirmed healing. */
        HEAL,
        /** A confirmed admission refusal or failed release. */
        FAILURE,
        /** Earlier general command feedback visible in the unfiltered list. */
        OTHER
    }

    /**
     * Private feedback independent of selection or target identity.
     * @param kind filter category
     * @param orderId exact own command identity, or empty for unrelated commands
     * @param technique registered action when provided by the confirmed result
     * @param step last known server step for this event
     * @param decision exact server status
     * @param amount confirmed damage or healing points, zero for other events
     */
    record Event(Kind kind, String orderId, String technique, long step, String decision, int amount) { }

    /**
     * Correlation needed to suppress a repeated direct decision independently from release rows.
     * @param id original order ID
     * @param operation original operation on that order
     * @param decision exact confirmed result
     */
    private record DecisionKey(String id, CombatOrder.Operation operation, String decision) { }
}
