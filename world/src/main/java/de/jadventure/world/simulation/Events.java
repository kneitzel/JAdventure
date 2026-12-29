package de.jadventure.world.simulation;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.simulation.model.TurnPhase;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Immutable vocabulary for trusted extensions. No access to actors, storage or connections. */
public final class Events {
    /** Contracts only. */
    private Events() {}

    /** Only the kernel may publish these inputs. */
    public sealed interface Fact extends Signal permits Attempt,Committed,Attacked,Requested,Paid,Armed,Heard,Served,
            Crossing,Contact,Combat {}

    /** Entry or departure without tracking data.
     * @param key registered area, without movement details
     * @param entered true on entry, false on exit */
    public record Crossing(String key,boolean entered) implements Fact {}

    /** Personal visibility transition.
     * @param placement visible placement, without any tracking reference
     * @param visible newly identified or no longer seen */
    public record Contact(String placement,boolean visible) implements Fact {}

    /** Change of combat participation.
     * @param active true on joining a combat, false on leaving */
    public record Combat(boolean active) implements Fact {}

    /** Record the confirmed attack and current phase.
     * @param attacker confirmed responsible actor
     * @param encounter snapshot of the attacked body */
    public record Attacked(UUID attacker,EncounterContext encounter) implements Fact {
        /** Create an initial encounter notification.
         * @param attacker first attack on a fresh, living body */
        public Attacked(UUID attacker) { this(attacker,new EncounterContext(0,true)); }
    }

    /** Service request after an eligible preview.
     * @param visitor customer requesting service */
    public record Requested(UUID visitor) implements Fact {}

    /** Physical interaction approved for the payment checks.
     * @param visitor customer whose contact is still permitted */
    public record Served(UUID visitor) implements Fact {}

    /** Newly committed sale.
     * @param order durable payment identity */
    public record Paid(UUID order) implements Fact {}

    /** Committed phase and equipment transition.
     * @param strength effective strength after successful equipment publication */
    public record Armed(int strength) implements Fact {}

    /** Completed local call for help.
     * @param count guards that actually heard this call */
    public record Heard(int count) implements Fact {}

    /** Commands are proposals only. The recipient validates them just before execution. */
    public sealed interface Action extends Signal permits Switch,Help,Serve {}

    /** Propose one atomic equipment and phase transition.
     * @param weapon requested carried weapon type
     * @param phase proposed encounter phase conditional on success */
    public record Switch(String weapon,int phase) implements Action {}

    /** Request a local warning.
     * @param attacker subject of the warning */
    public record Help(UUID attacker) implements Action {}

    /** Request service for one customer.
     * @param visitor intended recipient */
    public record Serve(UUID visitor) implements Action {}

    /** Frozen directed relationship inputs.
     * @param grade visitor's current directed relationship from -3 to 3
     * @param threshold configured minimum grade */
    public record ConditionContext(int grade,int threshold) {}

    /** Result of a pure eligibility check. Errors never grant permission. */
    public enum Result {
        /** Allowed by this condition. */ PASSED,
        /** Not eligible. */ FAILED,
        /** Invalid input or evaluation failure. */ ERROR
    }

    /** A role with no action channel.
     */
    @FunctionalInterface
    public interface Condition {
        /** Determine eligibility without changing state.
         * @param context declared inputs
         * @return checked verdict */
        Result evaluate(ConditionContext context);
    }

    /** Declared calculation inputs.
     * @param values declared numeric dependencies only */
    public record ValueContext(Map<String,Long> values) {
        /** Isolate dependencies from the mutable evaluator. */
        public ValueContext { values=Map.copyOf(values); }
    }

    /** Pure numeric contribution with no fresh draw. */
    @FunctionalInterface
    public interface Calculation {
        /** Evaluate the declared dependencies.
         * @param context input values
         * @return contribution in the property's unit */
        long calculate(ValueContext context);
    }

    /** Context for a single scheduled effect.
     * @param source specific effect instance
     * @param due scheduled time in milliseconds */
    public record EffectContext(UUID source,long due) {}

    /** Reactions to effect transitions. */
    @FunctionalInterface
    public interface Effect {
        /** Propose actions for the current transition.
         * @param context scheduling inputs
         * @param event subscribed transition
         * @return proposed reactions */
        List<Reaction> onEffect(EffectContext context,Event event);
    }

    /** Read-only state at the damage boundary.
     * @param amount amount before this adjustment
     * @param reflected whether already reflected */
    public record DamageContext(long amount,boolean reflected) {}

    /** Limited point at which a damage contribution is applicable. */
    public enum Phase {
        /** Incoming mitigation. */ MITIGATION,
        /** Response after settlement. */ REFLECTION
    }

    /** Pure contribution in a specific damage phase. */
    @FunctionalInterface
    public interface Adjustment {
        /** Compute a bounded contribution.
         * @param context current hit
         * @param phase permitted point of intervention
         * @return proposed amount */
        long adjust(DamageContext context,Phase phase);
    }

    /** Frozen state for an encounter decision.
     * @param phase confirmed encounter phase
     * @param alive whether the incarnation still lives */
    public record EncounterContext(int phase,boolean alive) {}

    /** Propose a phase transition together with the required weapon change. */
    @FunctionalInterface
    public interface Encounter {
        /** Evaluate the current encounter.
         * @param context confirmed state
         * @param event cause of the proposed transition
         * @return conditional action */
        Switch onEncounter(EncounterContext context,Event event);
    }

    /** Server event payload. Implementations must be immutable. */
    public interface Signal {}

    /** Pure check before admission.
     * @param order proposed action, before any write */
    public record Attempt(InventoryOrder order) implements Fact {}

    /** Confirmed inventory receipt.
     * @param result committed private server fact */
    public record Committed(InventoryReceipt result) implements Fact {}

    /** Unprivileged local notification.
     * @param name namespaced local notification */
    public record Named(String name) implements Signal {
        /** Require an explicit namespace.
         * @throws IllegalArgumentException on an invalid event name */
        public Named {
            if (!name.matches("[a-z][a-z0-9_-]*:[a-z][a-z0-9_-]*"))
                throw new IllegalArgumentException("Ungültiges Ereignis.");
        }
    }

    /**
     * Offer a bounded part of the current chain to one verified group member.
     * @param recipient exact intended character
     * @param message unprivileged group notification
     * @param share additional reactions reserved exclusively for the recipient
     */
    public record Forward(UUID recipient,Named message,int share) implements Signal {
        /** Validate the data-only cross-activation contract.
         * @throws IllegalArgumentException on excessive allocation or a non-group message */
        public Forward {
            Objects.requireNonNull(recipient);
            if (share<0 || share>255 || !message.name().startsWith("group:") || message.name().length()>80)
                throw new IllegalArgumentException("Gruppenmeldung");
        }
    }

    /** Local wake-up owned by one assignment.
     * @param key timer name local to the assignment
     * @param replace replace this assignment's earlier alarms of the same name */
    public record Alarm(String key,boolean replace) implements Signal {
        /** Schedule an independent occurrence.
         * @param key timer name */
        public Alarm(String key) { this(key,false); }
    }

    /** Withdraw a named alarm.
     * @param key name of all pending alarms to cancel for this assignment */
    public record Cancel(String key) implements Signal {}


    /** Globally unambiguous cause within a deployment.
     * @param instance source instance
     * @param generation source activation
     * @param id event number in the source activation */
    public record Reference(UUID instance,long generation,long id) {}

    /** Occurrence with local and transferred causality.
     * @param origin first local occurrence of the chain
     * @param cause immediately preceding event or zero
     * @param id unique within the simulation
     * @param depth zero for the initial event
     * @param signal immutable payload
     * @param stamp authority and phase at creation
     * @param root original event across all transfers
     * @param parent direct cause including its activation, absent at the root */
    public record Event(long origin,long cause,long id,int depth,Signal signal,Stamp stamp,Reference root,Reference parent) {
        /** Identify this occurrence at its source.
         * @return an unambiguous cause for a later notification */
        public Reference reference() { return new Reference(stamp.instance(),stamp.generation(),id); }

        /** Continue this exact chain without granting a new origin.
         * @param sequence next local occurrence number
         * @param next follow-up signal
         * @param point authoritative creation time
         * @return linked event */
        public Event child(long sequence,Signal next,Stamp point) {
            return new Event(origin,id,sequence,depth+1,next,point,root,reference());
        }
    }

    /**
     * Coordinates of a local occurrence. A durable operation retains its identity in the payload.
     * @param instance level instance
     * @param generation activation number
     * @param step logical time
     * @param phase phase that produced this event
     */
    public record Stamp(UUID instance,long generation,long step,TurnPhase phase) {}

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

    /** Frozen inputs for one behavior callback.
     * @param actor instance identity
     * @param assignment stable local identifier
     * @param parameters resolved, immutable values
     * @param step current simulation step
     * @param utc wall time at admission
     * @param draw deterministic sample for this occurrence */
    public record NpcContext(UUID actor,String assignment,Map<String,Object> parameters,long step,long utc,long draw) {
        /** Retain only the resolved scalar inputs. */
        public NpcContext { parameters=Map.copyOf(parameters); }
    }

    /** One indivisible action package.
     * @param areas required areas, assigned atomically
     * @param next local event proposal, delivered after arbitration */
    public record Proposal(Set<Area> areas, Signal next) {
        /** Prevent mutable or forged kernel events.
         * @throws IllegalArgumentException on an attempt to publish a fact or invalid alarm */
        public Proposal {
            areas = Set.copyOf(areas);
            Objects.requireNonNull(next);
            if (next instanceof Fact)
                throw new IllegalArgumentException("Reserviertes Ereignis.");
            if (next instanceof Alarm alarm && (alarm.key().isBlank() || alarm.key().length() > 80))
                throw new IllegalArgumentException("Timername fehlt.");
        }
    }

    /** Immediate proposal or a scheduled alarm.
     * @param delay steps from now, zero for direct delivery
     * @param proposal work for the same actor */
    public record Reaction(long delay, Proposal proposal) {
        /** Timers require at least one step.
         * @throws IllegalArgumentException on a delayed non-alarm or an immediate alarm */
        public Reaction {
            if (delay < 0 || (delay > 0) != (proposal.next instanceof Alarm))
                throw new IllegalArgumentException("Ungültige Frist.");
        }
    }

    /** Extension contract implemented only by trusted server code. */
    public interface Behavior {
        /** Check a proposed transfer.
         * @param context read-only context
         * @param attempt proposed transfer
         * @return whether the proposal passes this pure check */
        default boolean allows(NpcContext context, Attempt attempt) { return true; }

        /** Plan a response without mutating the simulation.
         * @param context read-only context
         * @param event subscribed notification
         * @return proposals for validation by the simulation */
        List<Reaction> onEvent(NpcContext context, Event event);

        /** Report the conflict to the rejected assignment.
         * @param context read-only context
         * @param event interrupted decision
         * @param occupied areas already claimed by a higher priority assignment */
        default void interrupted(NpcContext context, Event event, Set<Area> occupied) {}
    }

}
