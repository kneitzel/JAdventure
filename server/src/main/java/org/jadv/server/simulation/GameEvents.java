package org.jadv.server.simulation;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.simulation.model.TurnPhase;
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
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.jadv.server.character.Effects;
import org.jadv.server.content.Village;
import org.jadv.server.operations.EventTrace;

import static de.jadventure.world.simulation.Events.*;

/** Synchronous, simulation-owned event dispatch. Level data never loads Java classes. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class GameEvents {
    /** Offered instances cannot participate in competing inventory transactions. */
    private final Set<String> reserved;

    /** @return live read-only view, shared by nested event dispatchers */
    public Set<String> getReserved() { return java.util.Collections.unmodifiableSet(reserved); }

    /** @param item instance identifier
     * @return unavailable for a competing change */
    public boolean reserved(String item) { return reserved.contains(item); }

    /** @param items exact terms or material for a checked order */
    public void reserve(java.util.Collection<String> items) {
        synchronized (reserved) {
            if (items.stream().anyMatch(reserved::contains)) throw new IllegalArgumentException("Bereits reserviert");
            reserved.addAll(items);
        }
    }

    /** @param items prior terms or cancelled material */
    public void release(java.util.Collection<String> items) {
        synchronized (reserved) { reserved.removeAll(items); }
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
            if (!id.matches("[A-Za-z0-9_.-]{1,64}") || priority < 0 || priority > 100) throw new IllegalArgumentException("Zuordnung ungültig.");
            parameters = Map.copyOf(parameters);
        }
    }

    /** @param type exact implementation supplied by the trusted deployment
     * @param factory constructs fresh per-assignment state
     * @param parameters parameter schema
     * @param subscriptions exact event types
     * @param actions permitted types of proposals */
    private record Contract(Class<? extends Behavior> type, Supplier<? extends Behavior> factory, Map<String,Parameter> parameters,
                            Set<Class<? extends Signal>> subscriptions,Set<Class<? extends Signal>> actions) {}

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
     * @param only optional timer owner
     * @param budget shared by every branch, including timers */
    private record Delivery(Event event, Set<UUID> recipients, Listener only,Budget budget) {}

    /** @param due absolute simulation step
     * @param target original assignment
     * @param signal expiration
     * @param parent event scheduling the alarm
     * @param budget shared by the root and all descendant alarms
     * @param order stable enqueue order for otherwise identical alarms */
    private record Timer(long due, Listener target, Alarm signal, Event parent, Budget budget, long order) {}

    /**
     * Immutable, versioned transfer. The sending activation has already paid for this entire branch.
     * @param version wire contract
     * @param source authority of the sending character
     * @param target original receiving visit
     * @param origin original occurrence across every hop
     * @param cause direct parent in the sender
     * @param serial monotonic packet number for this sending activation
     * @param depth total chain depth
     * @param message unprivileged payload and remaining allowance
     */
    record Packet(int version,InstanceDirectory.Stay source,InstanceDirectory.Stay target,Reference origin,Reference cause,
                  long serial,int depth,Forward message) {}

    /** Only the coordinator transfers immutable packets between simulations. */
    final ArrayDeque<Packet> outgoing=new ArrayDeque<>();
    /** Last consumed serial per source activation, retained even on actor departure. */
    private final Map<InstanceDirectory.Activation,Long> received=new HashMap<>();
    /** Resolve immutable group addresses without reading another simulation. */
    private BiFunction<UUID,UUID,InstanceDirectory.Stay> route=(a,b)->null;
    /** Issued packet sequence. */
    private long serial;

    /** A chain owns its allowance until the last timer is consumed or discarded. */
    private static final class Budget {
        /** Reactions remaining in the single-threaded dispatcher. */
        int remaining=256;

        /** A local request awaiting arbitration, never transferred to another activation. */
        private java.util.concurrent.atomic.AtomicBoolean served;

        /** Start one root delivery. */
        Budget() {}

        /** Restore only the reserved allowance.
         * @param share pre-debited remote branch */
        Budget(int share) { remaining=share; }
    }

    /**
     * A proposal awaiting arbitration against all other deliveries for this actor.
     * @param listener requesting assignment
     * @param delivery triggering input
     * @param reaction validated proposal
     * @param elapsed measured callback time
     */
    private record Candidate(Listener listener,Delivery delivery,Reaction reaction,long elapsed) {}

    /** Pending local inputs for the next eligible intention phase. */
    private final ArrayDeque<Delivery> inbox=new ArrayDeque<>();
    /** Deployment metadata and clock values without a mutable world reference. */
    private Stamp stamp=new Stamp(UUID.randomUUID(),1,0,TurnPhase.INPUT);
    /** UTC sample for this turn. */
    private long utc;
    /** Controlled seed shared by deterministic reference runs. */
    private long seed;
    /** Number of recipients considered this step. */
    private int recipients;
    /** Calls attempted within the current step. */
    private int calls;
    /** All accepted candidates across every generation and decision in this step. */
    private int proposed;
    /** Root admissions counted against this step, including queued inputs at its start. */
    private int admitted;
    /** Largest open queue in this activation. */
    private int peak;
    /** Turns exceeding the measurement target. */
    private long slow;
    /** Accumulated callback time when the current step started. */
    private long startNanos;
    /** Per-activation diagnostic tree. */
    @lombok.Getter
    private final EventTrace trace=new EventTrace();
    /** Kernel-owned execution, absent in a dispatcher with signals only. */
    private BiFunction<UUID,Action,Fact> execute=(actor,command)->null;
    /** Ongoing, non-interruptible areas supplied by the kernel for this decision. */
    private final Map<UUID,Set<Area>> running=new HashMap<>();
    /** Callback interval published to an independent progress observer. */
    private volatile Long entered;
    /** A blocked writer cannot resume extension work after being fenced. */
    private volatile boolean fenced;
    /** A running activation never lets user-supplied callbacks hold its writer indefinitely. */
    private boolean managed;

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
    /** Administrative suspension remains independent of individual callback failures. */
    private final Set<String> suspended=new java.util.HashSet<>();
    /** Counts aggregated by deployed assignment and implementation version. */
    private final Map<String,Counts> totals=new java.util.TreeMap<>();

    /** Cumulative per-version observations. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Counts {
        /** Started calls, elapsed nanoseconds and classified faults. */
        long calls,nanos,errors;
        /** Maximum causal depth, currently due timers and inactive subscriptions. */
        int distance,due,blocked;
    }

    /** Keep this deployment's version dimensions independent of incarnations.
     * @param listener current subscription
     * @return cumulative counters */
    private Counts counts(Listener listener) {
        String key=listener.key.id+" v"+listener.config.implementation.version;
        return totals.computeIfAbsent(key,k->new Counts());
    }

    /** Invalidates outstanding approvals even if the quarantined actor disappears before the next sample. */
    private boolean quarantine;

    /** Consume fault transitions once at the control boundary.
     * @return whether the operator must review a new control revision */
    public boolean consumeQuarantine() {
        boolean changed=quarantine;
        quarantine=false;
        return changed;
    }

    /** Longest causal path since activation. */
    private int depth;

    /** Change a deployed assignment at a level boundary. Missing mandatory conditions stay closed.
     * @param id deployed assignment
     * @param stop suspend or explicitly clear quarantine after review
     * @throws IllegalArgumentException on a missing, already released or fenced assignment
     * @throws IllegalStateException during dispatch */
    void suspend(String id,boolean stop) {
        requireIdle();
        if (!assigned(id) || fenced || !stop && !inactive().contains(id)) throw new IllegalArgumentException("Zuordnung nicht verfügbar.");
        if (stop) {
            suspended.add(id);
            timers.removeIf(t->t.target.key.id.equals(id));
        } else {
            suspended.remove(id);
            faults.keySet().removeIf(k->k.id.equals(id));
        }
    }

    /** Check the deployment without revealing any NPC identity.
     * @param id assignment key
     * @return whether the assignment exists */
    public boolean assigned(String id) { return listeners.keySet().stream().anyMatch(k->k.id.equals(id)); }

    /** Find blocked prerequisites.
     * @return unique suspended or quarantined keys */
    public Set<String> inactive() {
        var result=new java.util.TreeSet<>(suspended);
        faults.forEach((key,count)->{ if (count>=3) result.add(key.id); });
        return result;
    }

    /** Assignment faults, three disable the assignment. */
    private final Map<Key,Integer> faults = new HashMap<>();
    /** Bounded scheduled work. */
    private final PriorityQueue<Timer> timers = new PriorityQueue<>(Comparator.comparingLong(Timer::due)
            .thenComparing(timer -> timer.target.key.actor).thenComparing(timer -> timer.target.key.id)
            .thenComparing(timer -> timer.signal.key()).thenComparingLong(Timer::order));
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

    /**
     * Creates an isolated authority with a replaceable callback timer.
     * @param timer monotonic nanoseconds
     */
    GameEvents(java.util.function.LongSupplier timer) {
        this(java.util.concurrent.ConcurrentHashMap.newKeySet(),timer);
    }

    /**
     * Creates a fresh dispatcher without copying timers, listeners or callback state.
     * @return activation-local dispatcher sharing only the ledger's item reservations
     */
    GameEvents activation() {
        var result=new GameEvents(reserved,timer);
        result.contracts.putAll(contracts);
        return result;
    }

    /**
     * Check whether mandatory behavior is still available.
     * @param actor current incarnation
     * @param id assignment key
     * @return true for a live assignment
     */
    public boolean enabled(UUID actor,String id) {
        var key=new Key(actor,id);
        return !fenced && !suspended.contains(id) && listeners.containsKey(key) && faults.getOrDefault(key,0)<3;
    }

    /** Check exact type subscriptions.
     * @param actor intended receiver
     * @param kind exact kernel payload
     * @return whether a transition needs to be computed */
    public boolean observes(UUID actor,Class<? extends Signal> kind) {
        var entries=index.get(actor);
        return entries!=null && entries.containsKey(kind);
    }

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
        return approve(type,version,factory,schema,signals,Set.of(Named.class,Alarm.class,Cancel.class));
    }

    /**
     * Install an explicit set of permitted proposal classes along with the subscriptions.
     * @param type exact trusted class
     * @param version supported version
     * @param factory constructs a fresh instance
     * @param schema declared scalar inputs
     * @param signals subscribed events
     * @param actions permitted proposals
     * @return stable type and version
     * @throws IllegalArgumentException on repeated or privileged registration
     */
    public Implementation approve(Class<? extends Behavior> type,int version,Supplier<? extends Behavior> factory,
                           Map<String,Parameter> schema,Set<Class<? extends Signal>> signals,Set<Class<? extends Signal>> actions) {
        return approve(new Implementation(type.getName(),version),type,factory,schema,signals,actions);
    }

    /**
     * Bind a stable content identifier independently of the Java package.
     * @param key deployed identifier and version
     * @param type exact implementation required from the factory
     * @param factory trusted constructor
     * @param schema allowed parameters
     * @param signals subscribed events
     * @param actions permitted proposals
     * @return registered key
     */
    public Implementation approve(Implementation key,Class<? extends Behavior> type,Supplier<? extends Behavior> factory,
                           Map<String,Parameter> schema,Set<Class<? extends Signal>> signals,Set<Class<? extends Signal>> actions) {
        requireIdle();
        if (actions.stream().anyMatch(Fact.class::isAssignableFrom)) throw new IllegalArgumentException("Reservierte Tatsache.");
        if (contracts.putIfAbsent(key, new Contract(type,factory, Map.copyOf(schema), Set.copyOf(signals),Set.copyOf(actions))) != null)
            throw new IllegalArgumentException("Vertrag doppelt.");
        return key;
    }

    /**
     * Resolve defaults after type and placement overlays, before constructing any Java instance.
     * @param config effective assignment
     * @return immutable checked inputs
     * @throws IllegalArgumentException naming the failing placement and key
     */
    public Map<String,Object> resolve(Assignment config) {
        var contract=contracts.get(config.implementation);
        if (contract==null) throw new IllegalArgumentException(config.id+".implementation · "+
                config.implementation.name+"@"+config.implementation.version);
        for (var name:new java.util.TreeSet<>(config.parameters.keySet()))
            if (!contract.parameters.containsKey(name)) throw new IllegalArgumentException(config.id+"."+name+" · unbekannt");
        var values=new HashMap<String,Object>();
        new java.util.TreeMap<>(contract.parameters).forEach((name,spec)->{
            var value=config.parameters.getOrDefault(name,spec.fallback);
            try { Parameter.check(spec.type,value,spec.min,spec.max); }
            catch (IllegalArgumentException invalid) { throw new IllegalArgumentException(config.id+"."+name+" · ungültig"); }
            values.put(name,value);
        });
        return Map.copyOf(values);
    }

    /** Construct a private listener after validating its contract.
     * @param actor instance
     * @param config level reference with parameters
     * @throws IllegalArgumentException on unknown, invalid or repeated assignment or a reused or invalid instance
     * @throws IllegalStateException on recursion, factory failure or a blocked activation */
    public void attach(UUID actor, Assignment config) {
        requireIdle();
        var key = new Key(Objects.requireNonNull(actor), config.id);
        var contract = contracts.get(config.implementation);
        if (listeners.containsKey(key)) throw new IllegalArgumentException(config.id+".id · doppelt");
        var values=resolve(config);
        Behavior instance;
        dispatching=true;
        try {
            instance=guarded(contract.factory);
        } finally {
            dispatching=false;
        }
        if (instance == null || instance.getClass()!=contract.type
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
        running.remove(actor);
        for (int i=inbox.size();i>0;i--) {
            var pending=inbox.removeFirst();
            if (!pending.recipients.contains(actor)) inbox.addLast(pending);
            else if (pending.recipients.size()>1) {
                var kept=new HashSet<>(pending.recipients);
                kept.remove(actor);
                inbox.addLast(new Delivery(pending.event,Set.copyOf(kept),pending.only,pending.budget));
            }
        }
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
     * @param occurrence stable sequence within this activation
     * @return restricted read context */
    private NpcContext context(Listener listener,long occurrence) {
        long draw=new java.util.SplittableRandom(seed^Long.rotateLeft(step,17)^occurrence^listener.key.id.hashCode()).nextLong();
        return new NpcContext(listener.key.actor,listener.key.id,listener.values,step,utc,draw);
    }

    /** @param listener assignment to quarantine along with its queued work */
    private void disable(Listener listener) {
        quarantine=true;
        faults.put(listener.key,3);
        timers.removeIf(timer->timer.target==listener);
    }

    /** @param listener faulty assignment
     * @param reason failure category */
    private void fault(Listener listener, String reason) {
        failures++;
        counts(listener).errors++;
        if (faults.merge(listener.key,1,Integer::sum)>=3) disable(listener);
        diagnostic = listener.key.id + " " + listener.config.implementation + " " + reason;
    }

    /**
     * Evaluate all subscribed prerequisites, failing closed on a broken or disabled assignment.
     * @param order checked inventory request
     * @return true only when every required callback grants the request
     */
    public boolean allows(InventoryOrder order) {
        requireIdle();
        dispatching=true;
        try {
            var attempt=new Attempt(order);
            for (var listener:subscribers(order.hero(),attempt)) {
                var input=context(listener,sequence);
                if (!invoke(listener,()->listener.behavior.allows(input,attempt),false)) return false;
            }
            return !fenced;
        } finally { dispatching=false; }
    }

    /** Refuse recursive input while executing trusted extension code.
     * @throws IllegalStateException inside an active callback */
    private void requireIdle() {
        if (dispatching) throw new IllegalStateException("Rekursiver Aufruf");
    }

    /**
     * Wait for at most half a second on the owning writer, even if a trusted callback ignores interruption.
     * Only the caller applies the return value. The worker receives immutable arguments and no scoped authority.
     * @param <T> callback result
     * @param work isolated invocation
     * @return completed result
     * @throws IllegalStateException on cancellation, failure or loss of this activation
     */
    private <T> T guarded(Supplier<T> work) {
        if (!managed) return work.get();
        if (fenced) throw new IllegalStateException("Aktivierung gesperrt.");
        var task=new java.util.concurrent.FutureTask<T>(work::get);
        Thread.ofVirtual().inheritInheritableThreadLocals(false).start(task);
        try {
            var result=task.get(500,java.util.concurrent.TimeUnit.MILLISECONDS);
            if (!fenced) return result;
        } catch (java.util.concurrent.ExecutionException failure) {
            throw new IllegalStateException("Verhaltensfehler");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.TimeoutException timeout) {
            // The assignment cannot be called again, even if it eventually returns.
        }
        fenced=true;
        task.cancel(true);
        throw new IllegalStateException("Aktivierung gesperrt.");
    }

    /**
     * Execute at most one bounded callback, recording only closed error categories.
     * @param <T> immutable result
     * @param listener selected assignment
     * @param work guarded callback
     * @param fallback fail-closed response
     * @return validated result or fallback
     * @throws IllegalStateException if the activation has been fenced
     */
    private <T> T invoke(Listener listener,Supplier<T> work,T fallback) {
        if (fenced || suspended.contains(listener.key.id) || faults.getOrDefault(listener.key,0)>=3) return fallback;
        if (calls>=8192) {
            diagnostic="Aufruflimit";
            return fallback;
        }
        var total=counts(listener);
        total.calls++;
        calls++;
        long start=timer.getAsLong();
        entered=start;
        T result;
        try {
            result=Objects.requireNonNull(guarded(work));
        } catch (RuntimeException failure) {
            fault(listener,"Aufruffehler");
            result=fallback;
        } finally {
            long elapsed=timer.getAsLong()-start;
            entered=null;
            nanos+=elapsed;
            total.nanos+=elapsed;
            if (elapsed>50_000_000L) {
                fault(listener,"Zeitlimit");
                disable(listener);
            }
        }
        if (fenced) throw new IllegalStateException("Aktivierung wegen blockierter Erweiterung gesperrt.");
        return suspended.contains(listener.key.id) || faults.getOrDefault(listener.key,0)>=3?fallback:result;
    }

    /**
     * Called by the independent scheduler without waiting for the actor lock.
     * @return whether the activation must remain stopped
     */
    public boolean stalled() {
        var start=entered;
        if (start!=null && timer.getAsLong()-start>=500_000_000L && entered==start) fenced=true;
        return fenced;
    }

    /**
     * Install an activation-specific command handler before publication.
     * @param activation immutable address
     * @param randomSeed controlled replay seed
     * @param kernel rechecks action authority and returns only confirmed facts
     * @throws IllegalStateException on recursive or repeated initialization
     */
    public void initialize(InstanceDirectory.Activation activation,long randomSeed,BiFunction<UUID,Action,Fact> kernel) {
        requireIdle();
        if (managed) throw new IllegalStateException("Bereits gebunden.");
        stamp=new Stamp(activation.instance().value(),activation.generation(),0,TurnPhase.INPUT);
        managed=true;
        seed=randomSeed;
        execute=kernel;
    }

    /**
     * Set the routing policy before the first turn.
     * @param lookup live authorized visit of the second character, or null
     */
    void routing(BiFunction<UUID,UUID,InstanceDirectory.Stay> lookup) { route=lookup; }

    /**
     * Verify the instance and its current generation without any direct world reference.
     * @param visit frozen delivery address
     * @return true only in the addressed activation
     */
    private boolean local(InstanceDirectory.Stay visit) {
        var address=visit.activation();
        return address.instance().value().equals(stamp.instance()) && address.generation()==stamp.generation();
    }

    /**
     * Consume one FIFO transfer at most once. Refused optional work cannot be retried after a change of authority.
     * @param packet trusted transport envelope
     * @return accepted local identifier or zero on rejection or replay
     */
    long receive(Packet packet) {
        requireIdle();
        var sender=packet.source.activation();
        if (packet.version!=1 || !local(packet.target) || packet.depth<1 || packet.depth>16
                || packet.serial<=received.getOrDefault(sender,0L)
                || received.size()>=4096 && !received.containsKey(sender)) return 0;
        received.put(sender,packet.serial);
        var from=packet.source.character().value();
        var to=packet.message.recipient();
        if (fenced || admitted>=4096 || inbox.size()>=4096 || !packet.target.equals(route.apply(from,to))
                || !packet.source.equals(route.apply(to,from))) return 0;
        long id=++sequence;
        var event=new Event(id,packet.cause.id(),id,packet.depth,packet.message.message(),stamp,packet.origin,packet.cause);
        admitted++;
        inbox.addLast(new Delivery(event,Set.of(to),null,new Budget(packet.message.share())));
        peak=Math.max(peak,inbox.size());
        return id;
    }

    /**
     * Update the coordinates recorded with future events.
     * @param phase current authoritative phase
     */
    void phase(TurnPhase phase) {
        stamp=new Stamp(stamp.instance(),stamp.generation(),step,phase);
    }

    /**
     * Capture one clock reading and reset deterministic per-step limits.
     * @param now logical step
     * @param wall wall-clock milliseconds
     * @throws IllegalArgumentException on a reversed clock
     * @throws IllegalStateException on a recursive call or blocked activation
     */
    public void begin(long now,long wall) {
        requireIdle();
        if (fenced) throw new IllegalStateException("Aktivierung gesperrt.");
        if (now<step) throw new IllegalArgumentException("Zeit läuft rückwärts.");
        if (now!=step) {
            if (nanos-startNanos>5_000_000L) slow++;
            calls=0;
            recipients=0;
            proposed=0;
            admitted=inbox.size();
            startNanos=nanos;
        }
        step=now;
        utc=wall;
        phase(TurnPhase.DEADLINES);
    }

    /**
     * Retain only non-interruptible channels at the next execution boundary.
     * @param actor affected actor
     * @param areas occupied channels, empty after completion
     */
    void occupied(UUID actor,Set<Area> areas) {
        requireIdle();
        if (areas.isEmpty()) running.remove(actor);
        else running.put(actor,Set.copyOf(areas));
    }

    /**
     * Run a pure contribution against the already selected dependencies.
     * @param actor current owner
     * @param id registered binding
     * @param values frozen dependency values
     * @return checked contribution or empty on failure
     */
    java.util.OptionalLong calculate(UUID actor,String id,ValueContext values) {
        requireIdle();
        var listener=listeners.get(new Key(actor,id));
        if (listener==null || !(listener.behavior instanceof Calculation formula)) return java.util.OptionalLong.empty();
        dispatching=true;
        try {
            Long result=invoke(listener,()->formula.calculate(values),null);
            return result==null?java.util.OptionalLong.empty():java.util.OptionalLong.of(result);
        } finally { dispatching=false; }
    }

    /**
     * Ask for a bounded change only within the caller's current damage phase.
     * @param actor owner of the source
     * @param id active binding
     * @param input current hit
     * @param phase current damage boundary
     * @return contribution, or zero when refused or recursively reflected
     */
    long adjust(UUID actor,String id,DamageContext input,Phase phase) {
        requireIdle();
        var listener=listeners.get(new Key(actor,id));
        if (listener==null || !(listener.behavior instanceof Adjustment rule)
                || input.reflected() && phase==Phase.REFLECTION) return 0;
        dispatching=true;
        try {
            return invoke(listener,()->{
                long amount=rule.adjust(input,phase);
                if (amount<0 || amount>input.amount()) throw new IllegalArgumentException("Schadensgrenze");
                return amount;
            },0L);
        } finally { dispatching=false; }
    }

    /**
     * Refuse a missing or disabled mandatory assignment even when the offer was previewed earlier.
     * @param actor current target
     * @param id deployed assignment
     * @param input immutable personal facts
     * @return true only after a successful condition check
     */
    public boolean permits(UUID actor,String id,ConditionContext input) {
        requireIdle();
        var listener=listeners.get(new Key(actor,id));
        if (listener==null || !(listener.behavior instanceof Condition condition)) return false;
        dispatching=true;
        try {
            var verdict=invoke(listener,()->condition.evaluate(input),null);
            if (verdict==Result.ERROR) fault(listener,"Prüffehler");
            return verdict==Result.PASSED;
        }
        finally { dispatching=false; }
    }

    /**
     * Dispatch a non-privileged signal in isolation.
     * @param signal trusted immutable signal
     * @param targets prefiltered recipients
     * @throws IllegalArgumentException on a forged command, timer or fact
     */
    public void emit(Signal signal,Set<UUID> targets) {
        if (signal instanceof Fact || signal instanceof Alarm || signal instanceof Action || signal instanceof Cancel || signal instanceof Forward)
            throw new IllegalArgumentException("Reserviert.");
        deliver(signal,targets);
    }

    /**
     * Only the durable writer may publish a transfer receipt.
     * @param result committed outcome
     */
    public void committed(InventoryReceipt result) {
        deliver(new Committed(result),Set.of(result.order().hero()));
    }

    /**
     * Admit an interruptible service request. Grant it only after the simulation has accepted Serve.
     * @param seller active incarnation
     * @param visitor customer with an eligible preview
     * @return single-use status queried after this intention batch
     * @throws IllegalStateException when the dispatcher cannot admit a mandatory check
     */
    java.util.function.BooleanSupplier service(UUID seller,UUID visitor) {
        if (!enabled(seller,Village.WORKSHOP) || post(new Requested(visitor),Set.of(seller))==0)
            throw new IllegalStateException("Handel nicht verfügbar.");
        var granted=new java.util.concurrent.atomic.AtomicBoolean();
        inbox.getLast().budget.served=granted;
        return granted::get;
    }

    /**
     * Queue a kernel event for the next eligible decision. Later phases cannot change settled damage.
     * @param signal confirmed occurrence
     * @param targets authorized recipients
     * @return local root ID or zero if there was no audience or optional capacity
     */
    public long post(Signal signal,Set<UUID> targets) {
        requireIdle();
        if (targets.isEmpty() || fenced) return 0;
        if (admitted>=4096 || inbox.size()>=4096 || targets.size()>4096) {
            diagnostic="Eingangslimit";
            return 0;
        }
        var delivery=root(signal,targets);
        admitted++;
        inbox.addLast(delivery);
        peak=Math.max(peak,inbox.size());
        return delivery.event.id();
    }

    /**
     * Create a fresh root only for work admitted by the simulation.
     * @param signal validated input
     * @param targets authorized recipients
     * @return queued root
     */
    private Delivery root(Signal signal,Set<UUID> targets) {
        var event=new Event(++sequence,0,sequence,0,signal,stamp,new Reference(stamp.instance(),stamp.generation(),sequence),null);
        return new Delivery(event,Set.copyOf(targets),null,new Budget());
    }

    /**
     * Deliver a signal that does not own any previously queued work.
     * @param signal accepted payload
     * @param targets selected recipients
     */
    private void deliver(Signal signal,Set<UUID> targets) {
        requireIdle();
        if (managed) {
            post(signal,targets);
            return;
        }
        if (targets.size()>4096 || fenced) return;
        var queue=new ArrayDeque<Delivery>();
        queue.add(root(signal,targets));
        drain(queue);
    }

    /**
     * Freeze one generation at a time. Later reactions cannot overtake their causes or a granted channel.
     * @param queue eligible work only
     */
    private void drain(ArrayDeque<Delivery> queue) {
        dispatching=true;
        var busy=new HashMap<UUID,Set<Area>>();
        running.forEach((id,areas)->busy.put(id,EnumSet.copyOf(areas)));
        try {
            while (!queue.isEmpty() && !fenced) {
                var candidates=new ArrayList<Candidate>();
                while (!queue.isEmpty()) collect(queue.removeFirst(),candidates);
                candidates.sort(Comparator.comparing((Candidate item)->!(item.delivery.event.signal() instanceof Attacked))
                        .thenComparing(Comparator.comparingInt((Candidate item)->item.listener.config.priority).reversed())
                        .thenComparing(item->item.listener.key.id)
                        .thenComparingLong(item->item.delivery.event.id()));
                for (var item:candidates) {
                    var listener=item.listener;
                    if (fenced || suspended.contains(listener.key.id) || faults.getOrDefault(listener.key,0)>=3) continue;
                    var claimed=busy.computeIfAbsent(listener.key.actor,ignored->EnumSet.noneOf(Area.class));
                    var areas=item.reaction.proposal().areas();
                    Verdict verdict;
                    if (!java.util.Collections.disjoint(areas,claimed)) {
                        var occupied=EnumSet.copyOf(areas);
                        occupied.retainAll(claimed);
                        var cause=item.delivery.event;
                        var input=context(listener,cause.id());
                        var denied=Set.copyOf(occupied);
                        invoke(listener,()->{
                            listener.behavior.interrupted(input,cause,denied);
                            return true;
                        },false);
                        verdict=Verdict.BUSY;
                    } else {
                        verdict=apply(item,queue);
                        if (verdict==Verdict.ACCEPTED) claimed.addAll(areas);
                    }
                    trace.record(item.delivery.event,listener.config,
                            item.reaction.proposal().next().getClass().getSimpleName(),verdict.label,item.elapsed);
                }
            }
        } finally { dispatching=false; }
    }

    /**
     * Validate the entire reply before making a single proposal eligible.
     * @param listener originating assignment
     * @param event delivered signal
     * @param input detached clock and actor data
     * @param contract registered capabilities
     * @return immutable proposed packages
     * @throws IllegalArgumentException on an undeclared or unbounded action
     */
    private static List<Reaction> proposals(Listener listener,Event event,NpcContext input,Contract contract) {
        List<Reaction> proposed;
        var timing=switch (event.signal()) {
            case Effects.Pulse pulse -> new EffectContext(pulse.id(),pulse.due());
            case Effects.Transition change -> new EffectContext(change.id(),change.at());
            case Effects.Ended end -> new EffectContext(end.id(),input.utc());
            default -> null;
        };
        if (timing!=null && listener.behavior instanceof Effect effect) proposed=effect.onEffect(timing,event);
        else proposed=listener.behavior.onEvent(input,event);
        if (proposed.size()>256) throw new IllegalArgumentException("Zu viele Reaktionen");
        var checked=new ArrayList<Reaction>();
        for (var reaction:proposed) {
            var next=reaction.proposal().next();
            var areas=reaction.proposal().areas();
            if (checked.size()>=256 || reaction.delay()>Long.MAX_VALUE-input.step() || !contract.actions.contains(next.getClass())
                    || next instanceof Switch && !areas.containsAll(Set.of(Area.COMBAT,Area.INTERACTION))
                    || next instanceof Help && !areas.contains(Area.SPEECH)
                    || next instanceof Serve && !areas.contains(Area.INTERACTION)
                    || next instanceof Alarm && !contract.subscriptions.contains(Alarm.class))
                throw new IllegalArgumentException("Ungültige Folge");
            checked.add(reaction);
        }
        return List.copyOf(checked);
    }

    /**
     * Gather the bounded fan-out across all recipients of one delivery.
     * @param delivery frozen event
     * @param candidates pending decision list
     */
    private void collect(Delivery delivery,List<Candidate> candidates) {
        int count=0;
        for (var actor:new java.util.TreeSet<>(delivery.recipients)) {
            if (recipients>=4096) {
                diagnostic="Empfängerlimit";
                return;
            }
            recipients++;
            for (var listener:subscribers(actor,delivery.event.signal())) {
                if (delivery.only!=null && delivery.only!=listener || suspended.contains(listener.key.id) || faults.getOrDefault(listener.key,0)>=3) continue;
                long before=nanos;
                var event=delivery.event;
                depth=Math.max(depth,event.depth());
                var version=counts(listener);
                version.distance=Math.max(version.distance,event.depth());
                var input=context(listener,event.id());
                var contract=contracts.get(listener.config.implementation);
                List<Reaction> proposals=invoke(listener,()->proposals(listener,event,input,contract),null);
                long elapsed=nanos-before;
                if (proposals==null || proposals.isEmpty()) {
                    trace.record(delivery.event,listener.config,proposals==null?"Fehler":"Empfangen",elapsed);
                    continue;
                }
                if (proposed+proposals.size()>4096) {
                    diagnostic="Vorschlagslimit";
                    trace.record(event,listener.config,diagnostic,elapsed);
                    continue;
                }
                if (count+proposals.size()>256) {
                    fault(listener,"Kettenlimit");
                    trace.record(delivery.event,listener.config,"Kettenlimit",elapsed);
                    continue;
                }
                count+=proposals.size();
                proposed+=proposals.size();
                for (var proposal:proposals) {
                    candidates.add(new Candidate(listener,delivery,proposal,elapsed));
                    elapsed=0;
                }
            }
        }
    }

    /** Closed decisions suitable for diagnostics even when an extension fails. */
    @lombok.RequiredArgsConstructor
    private enum Verdict {
        /** Committed locally or scheduled. */ ACCEPTED("Übernommen"),
        /** A competing command owns an area. */ BUSY("Bereich belegt"),
        /** Too many generations. */ DEPTH("Tiefenlimit"),
        /** The origin's branch allowance is exhausted. */ EXHAUSTED("Kettenlimit"),
        /** No valid group destination. */ ROUTE("Adresse oder Recht fehlt"),
        /** No remaining outbox capacity. */ FULL("Ausgangslimit"),
        /** No remaining timer capacity. */ TIMER("Timerlimit"),
        /** The current state does not allow this command. */ STALE("Voraussetzung fehlt");
        /** Fixed non-personal reason. */
        final String label;
    }

    /**
     * Charge the shared budget before scheduling or publishing any child.
     * @param item winning proposal
     * @param queue later consequences
     * @return the exact decision for this package
     */
    private Verdict apply(Candidate item,ArrayDeque<Delivery> queue) {
        var delivery=item.delivery;
        var event=delivery.event;
        var listener=item.listener;
        if (delivery.budget.remaining==0 || event.depth()>=16) {
            fault(listener,"Kettenlimit");
            return event.depth()>=16?Verdict.DEPTH:Verdict.EXHAUSTED;
        }
        delivery.budget.remaining--;
        var signal=item.reaction.proposal().next();
        if (signal instanceof Forward send) {
            var from=listener.key.actor;
            var target=route.apply(from,send.recipient());
            var source=route.apply(send.recipient(),from);
            if (target==null || source==null || !local(source)) return Verdict.ROUTE;
            if (outgoing.size()>=4096) return Verdict.FULL;
            if (delivery.budget.remaining<send.share()) {
                fault(listener,"Kettenlimit");
                return Verdict.EXHAUSTED;
            }
            delivery.budget.remaining-=send.share();
            outgoing.addLast(new Packet(1,source,target,event.root(),event.reference(),++serial,event.depth()+1,send));
        } else if (signal instanceof Cancel cancel) {
            cancel(listener,cancel.key());
        } else if (signal instanceof Alarm alarm) {
            if (alarm.replace()) cancel(listener,alarm.key());
            if (timers.size()>=4096) {
                diagnostic="Timerlimit";
                return Verdict.TIMER;
            }
            timers.add(new Timer(step+item.reaction.delay(),listener,alarm,event,delivery.budget,++timerOrder));
        } else {
            if (signal instanceof Action action) {
                if (action instanceof Serve sale && (!(event.signal() instanceof Requested request)
                        || !request.visitor().equals(sale.visitor()))) return Verdict.STALE;
                signal=execute.apply(listener.key.actor,action);
                if (signal instanceof Served && delivery.budget.served!=null) delivery.budget.served.set(true);
                if (signal==null) return Verdict.STALE;
            }
            var child=event.child(++sequence,signal,stamp);
            queue.addLast(new Delivery(child,Set.of(listener.key.actor),null,delivery.budget));
            peak=Math.max(peak,queue.size());
        }
        return Verdict.ACCEPTED;
    }

    /**
     * Remove only alarms owned by the same live assignment.
     * @param target original listener
     * @param key local alarm name
     */
    private void cancel(Listener target,String key) {
        timers.removeIf(alarm->alarm.target==target && alarm.signal.key().equals(key));
    }

    /**
     * Advance a standalone dispatcher with no external clock.
     * @param now logical simulation step
     */
    void advance(long now) {
        begin(now,utc);
        decide();
    }

    /** Dispatch due timers and all accepted triggers as one intention boundary. */
    public void decide() {
        requireIdle();
        phase(TurnPhase.INTENTIONS);
        while (!timers.isEmpty() && timers.peek().due<=step && inbox.size()<4096) {
            var due=timers.remove();
            var parent=due.parent;
            var child=parent.child(++sequence,due.signal,stamp);
            inbox.addLast(new Delivery(child,Set.of(due.target.key.actor),due.target,due.budget));
        }
        if (!inbox.isEmpty()) drain(inbox);
    }

    /** Summarize bounded dispatcher work.
     * @return aggregate counts and last sanitized fault, never actor data */
    public String report() {
        var summary=new StringBuilder("Zuordnungen gesperrt ").append(inactive()).append(" Kettentiefe ").append(depth)
                .append(" Fällige Wecker ").append(timers.stream().filter(t->t.due<=step).count()).append('\n');
        totals.values().forEach(count->{ count.due=0; count.blocked=0; });
        for (var timer:timers) if (timer.due<=step) counts(timer.target).due++;
        for (var listener:listeners.values()) {
            var count=counts(listener);
            if (suspended.contains(listener.key.id) || faults.getOrDefault(listener.key,0)>=3) count.blocked++;
        }
        totals.forEach((version,count)->summary.append(version).append(" Aufrufe ").append(count.calls)
                .append(" ns ").append(count.nanos).append(" Fehler ").append(count.errors)
                .append(" Kettentiefe ").append(count.distance).append(" Fällige Wecker ").append(count.due)
                .append(" Gesperrt ").append(count.blocked).append('\n'));
        return summary+"Ereignisse "+sequence+" Fehler "+failures+" Timer "+timers.size()
                +" Abonnements "+listeners.size()+" Laufzeit ns "+nanos+" "+diagnostic
                +" Vorschläge "+proposed+" Aufrufe "+calls+" Empfänger "+recipients+" Spitze "+peak+" Über 5 ms "+slow+"\n";
    }
}
