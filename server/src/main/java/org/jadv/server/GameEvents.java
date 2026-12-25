package org.jadv.server;

import de.jadventure.world.Party;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** Synchronous, simulation-owned event dispatch. Level data never loads Java classes. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class GameEvents {
    /** Offered instances cannot participate in competing inventory transactions. */
    final Set<String> reserved=java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Server event payload. Implementations must be immutable. */
    public interface Signal {}

    /** @param order proposed action, before any write */
    public record Attempt(Party.Order order) implements Signal {}

    /** @param result committed private server fact */
    public record Committed(Party.Receipt result) implements Signal {}

    /** @param name namespaced local notification */
    public record Named(String name) implements Signal {
        /** Require an explicit namespace. */
        public Named {
            if (!name.matches("[a-z][a-z0-9_-]*:[a-z][a-z0-9_-]*"))
                throw new IllegalArgumentException("Ungültiges Ereignis.");
        }
    }

    /** @param key timer name local to the assignment */
    public record Alarm(String key) implements Signal {}

    /** @param origin first event
     * @param cause immediately preceding event or zero
     * @param id unique within the simulation
     * @param depth zero for the initial event
     * @param signal immutable payload */
    public record Event(long origin, long cause, long id, int depth, Signal signal) {}

    /** Areas claimed together within one decision. */
    public enum Area {
        /** Travel and positioning. */
        MOVEMENT,
        /** Turn toward a direction. */
        FACING,
        /** Fight actions. */
        COMBAT,
        /** Object and actor use. */
        INTERACTION,
        /** Spell activation. */
        CASTING,
        /** Dialogue and speech. */
        SPEECH
    }

    /** @param actor instance identity
     * @param assignment stable local identifier
     * @param parameters resolved, immutable values
     * @param step current simulation step */
    public record NpcContext(UUID actor, String assignment, Map<String,Object> parameters, long step) {}

    /** @param areas required areas, assigned atomically
     * @param next local event proposal, delivered after arbitration */
    public record Proposal(Set<Area> areas, Signal next) {
        /** Prevent mutable or forged kernel events. */
        public Proposal {
            areas = Set.copyOf(areas);
            Objects.requireNonNull(next);
            if (next instanceof Attempt || next instanceof Committed)
                throw new IllegalArgumentException("Reserviertes Ereignis.");
            if (next instanceof Alarm alarm && (alarm.key().isBlank() || alarm.key().length() > 80))
                throw new IllegalArgumentException("Timername fehlt.");
        }
    }

    /** @param delay steps from now, zero for direct delivery
     * @param proposal work for the same actor */
    public record Reaction(long delay, Proposal proposal) {
        /** Timers require at least one step. */
        public Reaction {
            if (delay < 0 || (delay > 0) != (proposal.next instanceof Alarm))
                throw new IllegalArgumentException("Ungültige Frist.");
        }
    }

    /** Extension contract implemented only by trusted server code. */
    public interface Behavior {
        /** @param context read-only context
         * @param attempt proposed transfer
         * @return whether the proposal passes this pure check */
        default boolean allows(NpcContext context, Attempt attempt) { return true; }

        /** @param context read-only context
         * @param event subscribed notification
         * @return proposals for validation by the simulation */
        List<Reaction> onEvent(NpcContext context, Event event);

        /** @param context read-only context
         * @param event interrupted decision
         * @param occupied areas already claimed by a higher priority assignment */
        default void interrupted(NpcContext context, Event event, Set<Area> occupied) {}
    }

    /** @param type allowed immutable Java scalar type
     * @param fallback optional default, null makes it mandatory
     * @param min inclusive integer limit
     * @param max inclusive integer limit */
    public record Parameter(Class<?> type, Object fallback, long min, long max) {
        /** Reject unsupported input even for unused defaults. */
        public Parameter {
            if (!Set.of(String.class, Boolean.class, Long.class, Double.class).contains(type) || min > max)
                throw new IllegalArgumentException("Parametervertrag ungültig.");
            if (fallback != null) check(type, fallback, min, max);
        }

        /** @param type expected type
         * @param value supplied or default scalar
         * @param min lower bound
         * @param max upper bound */
        private static void check(Class<?> type, Object value, long min, long max) {
            if (!type.isInstance(value) || value instanceof Long n && (n < min || n > max)
                    || value instanceof Double d && (!Double.isFinite(d) || d < min || d > max))
                throw new IllegalArgumentException("Parameter fehlt oder außerhalb des Bereichs.");
        }
    }

    /** @param name qualified class name
     * @param version supplied contract version */
    public record Implementation(String name, int version) {
        /** Reject missing versions. */
        public Implementation {
            if (name.isBlank() || version < 1) throw new IllegalArgumentException("Implementierung fehlt.");
        }
    }

    /** Level input.
     * @param id identity independent of implementation
     * @param implementation explicit trusted contract
     * @param priority arbitration rank
     * @param parameters provided overrides */
    public record Assignment(String id, Implementation implementation, int priority, Map<String,Object> parameters) {
        /** Snapshot configuration. */
        public Assignment {
            if (id.isBlank() || priority < 0 || priority > 100) throw new IllegalArgumentException("Zuordnung ungültig.");
            parameters = Map.copyOf(parameters);
        }
    }

    /** @param factory constructs fresh per-assignment state
     * @param parameters parameter schema
     * @param subscriptions exact event types */
    private record Contract(Supplier<? extends Behavior> factory, Map<String,Parameter> parameters,
                            Set<Class<? extends Signal>> subscriptions) {}

    /** @param actor instance
     * @param id assignment */
    private record Key(UUID actor, String id) {}

    /** @param key assignment owner
     * @param config immutable input
     * @param values resolved parameters
     * @param behavior isolated state */
    private record Listener(Key key, Assignment config, Map<String,Object> values, Behavior behavior) {}

    /** @param event current payload and cause
     * @param recipients permitted actors
     * @param only optional timer owner */
    private record Delivery(Event event, Set<UUID> recipients, Listener only) {}

    /** @param due absolute simulation step
     * @param target original assignment
     * @param signal expiration
     * @param parent event scheduling the alarm
     * @param budget shared by the root and all descendant alarms
     * @param order stable enqueue order for otherwise identical alarms */
    private record Timer(long due, Listener target, Alarm signal, Event parent, Budget budget, long order) {}

    /** A chain owns its allowance until the last timer is consumed or discarded. */
    private static final class Budget {
        /** Reactions remaining in the single-threaded dispatcher. */
        int remaining=256;

        /** Start one root delivery. */
        Budget() {}
    }

    /** @param listener accepted source
     * @param reaction validated proposal */
    private record Accepted(Listener listener, Reaction reaction) {}

    /** Deployment allowlist, with no reflection or file resolution. */
    private final Map<Implementation,Contract> contracts = new HashMap<>();
    /** Monotonic callback timing, replaceable by a deterministic test clock. */
    private final java.util.function.LongSupplier timer;
    /** Identity membership independent of provider equality. */
    private final Set<Behavior> attached = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** Active assignments. */
    private final Map<Key,Listener> listeners = new HashMap<>();
    /** Event type index per actor. */
    private final Map<UUID,Map<Class<?>,List<Listener>>> index = new HashMap<>();
    /** Assignment faults, three disable the assignment. */
    private final Map<Key,Integer> faults = new HashMap<>();
    /** Bounded scheduled work. */
    private final PriorityQueue<Timer> timers = new PriorityQueue<>(Comparator.comparingLong(Timer::due)
            .thenComparing(timer -> timer.target.key.actor).thenComparing(timer -> timer.target.key.id)
            .thenComparing(timer -> timer.signal.key).thenComparingLong(Timer::order));
    /** Enqueue order, independent of event delivery IDs. */
    private long timerOrder;
    /** Logical clock. */
    private long step;
    /** Event sequence. */
    private long sequence;
    /** Total failed calls or rejected chains. */
    private long failures;
    /** Time spent in trusted callbacks. */
    private long nanos;
    /** Last diagnostic excludes personal payloads. */
    private String diagnostic = "";
    /** Guard against direct recursion through captured references. */
    private boolean dispatching;

    /** New world with no registered code. */
    public GameEvents() { this(System::nanoTime); }

    /** Placement-specific changes to a type definition. */
    public enum Mode {
        /** Register another action. */
        ADD,
        /** Replace the existing action. */
        OVERRIDE,
        /** Change action settings. */
        CONFIGURE,
        /** Suppress the action. */
        DISABLE
    }

    /** @param mode requested operation
     * @param id referenced assignment
     * @param replacement full definition for add and override
     * @param parameters overrides for configure only */
    public record Edit(Mode mode, String id, Assignment replacement, Map<String,Object> parameters) {
        /** Reject conflicting representations. */
        public Edit {
            parameters = Map.copyOf(parameters);
            if (mode == null || (mode == Mode.ADD || mode == Mode.OVERRIDE) != (replacement != null)
                    || replacement != null && !id.equals(replacement.id)
                    || mode != Mode.CONFIGURE && !parameters.isEmpty())
                throw new IllegalArgumentException("Unpassende Änderung.");
        }
    }

    /** @param inherited type definitions
     * @param edits per-placement overrides
     * @return immutable effective assignments */
    public static List<Assignment> overlay(List<Assignment> inherited, List<Edit> edits) {
        var result = new java.util.LinkedHashMap<String,Assignment>();
        var touched = new HashSet<String>();
        for (var config : inherited)
            if (result.put(config.id, config) != null) throw new IllegalArgumentException("Doppelte Zuordnung.");
        for (var edit : edits) {
            var old = result.get(edit.id);
            if (!touched.add(edit.id) || (edit.mode == Mode.ADD) != (old == null))
                throw new IllegalArgumentException("Widersprüchliche Zuordnung.");
            switch (edit.mode) {
                case DISABLE -> result.remove(edit.id);
                case ADD, OVERRIDE -> result.put(edit.id, edit.replacement);
                case CONFIGURE -> {
                    var values = new HashMap<>(old.parameters);
                    values.putAll(edit.parameters);
                    result.put(edit.id, new Assignment(edit.id, old.implementation, old.priority, values));
                }
            }
        }
        return List.copyOf(result.values());
    }

    /** @param type trusted provider
     * @param version approved contract number
     * @param factory creates fresh instances of the approved class
     * @param schema parameter contract
     * @param signals exact event types
     * @return stable type and version for level references */
    public Implementation approve(Class<? extends Behavior> type, int version, Supplier<? extends Behavior> factory,
                                  Map<String,Parameter> schema, Set<Class<? extends Signal>> signals) {
        requireIdle();
        var key = new Implementation(type.getName(), version);
        if (contracts.putIfAbsent(key, new Contract(factory, Map.copyOf(schema), Set.copyOf(signals))) != null)
            throw new IllegalArgumentException("Vertrag doppelt.");
        return key;
    }

    /** @param actor instance
     * @param config level reference with parameters */
    public void attach(UUID actor, Assignment config) {
        requireIdle();
        var key = new Key(Objects.requireNonNull(actor), config.id);
        var contract = contracts.get(config.implementation);
        if (contract == null || listeners.containsKey(key) || !contract.parameters.keySet().containsAll(config.parameters.keySet()))
            throw new IllegalArgumentException("Zuordnung oder Vertrag unbekannt.");
        var values = new HashMap<String,Object>();
        contract.parameters.forEach((name, spec) -> {
            var value = config.parameters.getOrDefault(name, spec.fallback);
            Parameter.check(spec.type, value, spec.min, spec.max);
            values.put(name, value);
        });
        Behavior instance;
        dispatching=true;
        try {
            instance=contract.factory.get();
        } finally {
            dispatching=false;
        }
        if (instance == null || !instance.getClass().getName().equals(config.implementation.name)
                || !attached.add(instance))
            throw new IllegalArgumentException("Keine eigene Verhaltensinstanz.");
        var listener = new Listener(key, config, Map.copyOf(values), instance);
        listeners.put(key, listener);
        var byType = index.computeIfAbsent(actor, ignored -> new HashMap<>());
        for (var signal : contract.subscriptions) {
            var list = byType.computeIfAbsent(signal, ignored -> new ArrayList<>());
            list.add(listener);
            list.sort(Comparator.comparingInt((Listener l) -> l.config.priority).reversed().thenComparing(l -> l.key.id));
        }
    }

    /** @param actor retired instance whose timers must be cancelled */
    public void retire(UUID actor) {
        requireIdle();
        index.remove(actor);
        listeners.values().removeIf(listener -> {
            if (!listener.key.actor.equals(actor)) return false;
            attached.remove(listener.behavior);
            return true;
        });
        faults.keySet().removeIf(key -> key.actor.equals(actor));
        timers.removeIf(timer -> timer.target.key.actor.equals(actor));
    }

    /** @param actor selected recipient
     * @param signal payload
     * @return only the required subscribers, in deterministic order */
    private List<Listener> subscribers(UUID actor, Signal signal) {
        return index.getOrDefault(actor, Map.of()).getOrDefault(signal.getClass(), List.of());
    }

    /** @param listener target
     * @return restricted read context */
    private NpcContext context(Listener listener) {
        return new NpcContext(listener.key.actor, listener.key.id, listener.values, step);
    }

    /** @param listener assignment to quarantine along with its queued work */
    private void disable(Listener listener) {
        faults.put(listener.key,3);
        timers.removeIf(timer->timer.target==listener);
    }

    /** @param listener faulty assignment
     * @param reason failure category */
    private void fault(Listener listener, String reason) {
        failures++;
        if (faults.merge(listener.key,1,Integer::sum)>=3) disable(listener);
        diagnostic = listener.key.id + " " + listener.config.implementation + " " + reason;
    }

    /** @param order proposed transfer
     * @return false on veto or failed prerequisite */
    boolean allows(Party.Order order) {
        requireIdle();
        dispatching = true;
        try {
            return check(order);
        } finally {
            dispatching = false;
        }
    }

    /** Reject attempts to call the dispatcher or mutate subscriptions from a callback. */
    private void requireIdle() {
        if (dispatching) throw new IllegalStateException("Rekursiver Aufruf");
    }

    /** @param order verified intention
     * @return true only after all checks pass */
    private boolean check(Party.Order order) {
        var attempt = new Attempt(order);
        for (var listener : subscribers(order.hero(), attempt)) {
            if (faults.getOrDefault(listener.key, 0) >= 3) return false;
            long start = timer.getAsLong();
            try {
                if (!listener.behavior.allows(context(listener), attempt)) return false;
            } catch (RuntimeException failure) {
                fault(listener, failure.getClass().getSimpleName());
                return false;
            } finally {
                long elapsed = timer.getAsLong() - start;
                nanos += elapsed;
                if (elapsed > 50_000_000L) {
                    fault(listener,"Zeitlimit");
                    disable(listener);
                }
            }
            if (faults.getOrDefault(listener.key,0)>=3) return false;
        }
        return true;
    }

    /** @param signal post-action fact
     * @param recipients selected by trusted game logic */
    public void emit(Signal signal, Set<UUID> recipients) {
        if (signal instanceof Attempt || signal instanceof Alarm || signal instanceof Committed) throw new IllegalArgumentException("Reserviert.");
        deliver(signal, Set.copyOf(recipients), null,null,new Budget());
    }

    /** @param result committed receipt, emitted only by the transaction owner */
    void committed(Party.Receipt result) {
        deliver(new Committed(result), Set.of(result.order().hero()), null,null,new Budget());
    }

    /** @param signal root event
     * @param recipients explicit scope
     * @param only timer target or null
     * @param parent alarm origin or null for a new chain
     * @param budget remaining work for this origin */
    private void deliver(Signal signal, Set<UUID> recipients, Listener only,Event parent,Budget budget) {
        requireIdle();
        dispatching = true;
        try {
            var queue = new ArrayDeque<Delivery>();
            var initial=parent==null?new Event(++sequence,0,sequence,0,signal)
                    :new Event(parent.origin,parent.id,++sequence,parent.depth+1,signal);
            queue.add(new Delivery(initial,recipients,only));
            while (!queue.isEmpty()) {
                var delivery = queue.removeFirst();
                var event = delivery.event;
                for (var actor : new java.util.TreeSet<>(delivery.recipients)) {
                    for (var work : decide(actor, delivery)) {
                        if (faults.getOrDefault(work.listener.key,0)>=3) continue;
                        var response = work.reaction;
                        if (budget.remaining == 0 || event.depth >= 16) {
                            fault(work.listener, "Kettenlimit");
                            continue;
                        }
                        budget.remaining--;
                        if (response.proposal.next instanceof Alarm alarm) {
                            if (timers.size() >= 4096) fault(work.listener, "Timerlimit");
                            else timers.add(new Timer(step + response.delay, work.listener, alarm,event,budget,++timerOrder));
                        } else {
                            var next = new Event(event.origin, event.id, ++sequence, event.depth+1, response.proposal.next);
                            queue.addLast(new Delivery(next, Set.of(actor), null));
                        }
                    }
                }
            }
        } finally {
            dispatching = false;
        }
    }

    /** @param actor recipient
     * @param delivery event and optional timer target
     * @return winning proposals in priority order */
    private List<Accepted> decide(UUID actor, Delivery delivery) {
        var busy = EnumSet.noneOf(Area.class);
        var accepted = new ArrayList<Accepted>();
        for (var listener : subscribers(actor, delivery.event.signal)) {
            if (delivery.only != null && delivery.only != listener || faults.getOrDefault(listener.key, 0) >= 3) continue;
            long start = timer.getAsLong();
            try {
                var context = context(listener);
                var proposed=listener.behavior.onEvent(context,delivery.event);
                if (proposed.size()>256) throw new IllegalArgumentException("Zu viele Reaktionen");
                var reactions=new ArrayList<Reaction>();
                var requested = EnumSet.noneOf(Area.class);
                var subscriptions=contracts.get(listener.config.implementation).subscriptions;
                for (var reaction:proposed) {
                    if (reactions.size()>=256 || reaction.delay>Long.MAX_VALUE-step
                            || reaction.proposal.next instanceof Alarm && !subscriptions.contains(Alarm.class))
                        throw new IllegalArgumentException("Ungültige Folge");
                    reactions.add(reaction);
                    requested.addAll(reaction.proposal.areas);
                }
                if (timer.getAsLong()-start>50_000_000L) continue;
                if (java.util.Collections.disjoint(requested, busy)) {
                    busy.addAll(requested);
                    for (var reaction : reactions) accepted.add(new Accepted(listener, reaction));
                } else {
                    requested.retainAll(busy);
                    listener.behavior.interrupted(context, delivery.event, Set.copyOf(requested));
                }
            } catch (RuntimeException failure) {
                fault(listener, failure.getClass().getSimpleName());
            } finally {
                long elapsed = timer.getAsLong() - start;
                nanos += elapsed;
                if (elapsed > 50_000_000L) {
                    fault(listener,"Zeitlimit");
                    disable(listener);
                }
            }
        }
        return accepted;
    }

    /** @param now nondecreasing simulation step */
    void advance(long now) {
        requireIdle();
        if (now < step) throw new IllegalArgumentException("Zeit läuft rückwärts.");
        step = now;
        while (!timers.isEmpty() && timers.peek().due <= step) {
            var timer = timers.remove();
            deliver(timer.signal, Set.of(timer.target.key.actor), timer.target,timer.parent,timer.budget);
        }
    }

    /** @return aggregate diagnostics for operators */
    String report() {
        return "Ereignisse " + sequence + " Fehler " + failures + " Timer " + timers.size()
                + " Abonnements " + listeners.size() + " Laufzeit ns " + nanos + " " + diagnostic + "\n";
    }
}
