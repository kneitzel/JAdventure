package org.jadv.server.content;

import com.google.protobuf.Struct;
import de.jadventure.world.simulation.Events;
import de.jadventure.world.simulation.facade.Party;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.simulation.GameEvents;
import org.jadv.server.trade.business.Smith;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.server.simulation.GameEvents.*;

/** Explicit deployment catalogue and fixed meadow placement. No name from a draft is executable. */
public final class Village {
    /** Stable placement assignment within an incarnation. */
    public static final String WORKSHOP="werkstatt";
    /** Published in existing drafts, releases and audit traces. Never load a class from this key. */
    public static final String SMITH="org.jadv.server.Smith";
    /** Current default for new, unconfigured activations. */
    private static final Implementation CURRENT=new Implementation(SMITH,2);
    /** Deployment versions, including the first editor's unversioned reference. */
    private static final List<Implementation> VERSIONS=List.of(new Implementation(SMITH,1),CURRENT);
    /** Typed numeric inputs are shared by the editor and activation checks. */
    private static final Map<String,Parameter> SCHEMA=Map.of("range",new Parameter(Long.class,3L,1,10),
            "grade",new Parameter(Long.class,0L,0,3));
    /** Exact subscriptions granted by deployment. */
    private static final Set<Class<? extends Events.Signal>> SIGNALS=Set.of(Events.Attacked.class,Events.Requested.class,
            Events.Paid.class,Events.Alarm.class,Events.Armed.class,Events.Heard.class,Events.Served.class);
    /** No permission to manufacture a death, a payment or a hit. */
    private static final Set<Class<? extends Events.Signal>> ACTIONS=Set.of(Events.Switch.class,Events.Help.class,
            Events.Serve.class,Events.Alarm.class,Events.Cancel.class);

    /** Deployment for private observations of the workshop threshold. */
    private static final Assignment WATCH=new Assignment("schwelle",new Implementation("org.jadv.server.Village$Watch",1),20,Map.of());

    /** Threshold signals contain no observer ID, location or continuously trackable target. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Watch implements Events.Behavior {
        @Override public List<Events.Reaction> onEvent(Events.NpcContext context,Events.Event event) {
            if (event.signal() instanceof Events.Crossing boundary && boundary.entered() && WORKSHOP.equals(boundary.key()))
                return List.of(new Events.Reaction(1,new Events.Proposal(Set.of(),new Events.Alarm("bell",true))));
            return List.of();
        }
    }

    /** Static deployment boundary. */
    private Village() {}

    /**
     * Register trusted factories on the account server before any level is started.
     * @param catalogue issuer of activation-local dispatchers
     */
    public static void install(GameEvents catalogue) {
        catalogue.approve(WATCH.implementation(),Watch.class,Watch::new,Map.of(),Set.of(Events.Crossing.class,Events.Combat.class,
                Events.Contact.class,Events.Alarm.class),Set.of(Events.Alarm.class));
        for (var version:VERSIONS)
            catalogue.approve(version,Smith.class,()->new Smith(Map.of()),SCHEMA,SIGNALS,ACTIONS);
    }

    /**
     * Present only metadata for the privileged editor.
     * @return versioned keys and allowed actions, never a provider or executable source
     */
    public static List<Struct> descriptions() {
        var parameters=new java.util.TreeMap<>(SCHEMA).entrySet().stream()
                .map(e->e.getKey()+"="+e.getValue().fallback()+" ("+e.getValue().min()+"…"+e.getValue().max()+")")
                .toList();
        return VERSIONS.stream().map(v->data("key",v.name()+"@"+v.version(),
                "description",String.join(", ",parameters)+" · Aktionen "+names(ACTIONS)+" · Ereignisse "+names(SIGNALS))).toList();
    }

    /**
     * Sort deployed names for repeatable display.
     * @param types registered types
     * @return public short names
     */
    private static String names(Set<Class<? extends Events.Signal>> types) {
        return String.join(", ",types.stream().map(Class::getSimpleName).sorted().toList());
    }

    /**
     * Validate the exact type and version, with a single explicit alias for earlier releases.
     * @param id location in the draft
     * @param reference approved name with version
     * @return registered implementation
     * @throws IllegalArgumentException on an unknown reference
     */
    private static Implementation resolve(String id,String reference) {
        if (reference.equals(SMITH)) return VERSIONS.getFirst();
        for (var candidate:VERSIONS)
            if ((candidate.name()+"@"+candidate.version()).equals(reference)) return candidate;
        throw new IllegalArgumentException(id+".implementation · Klasse oder Version unbekannt");
    }

    /**
     * Parse the legacy range or a strict list of named integer overrides.
     * @param id location in the draft
     * @param reference exact deployed version
     * @param raw data-only placement parameters
     * @return validated assignment with explicit overrides only
     * @throws IllegalArgumentException naming an invalid or repeated field
     */
    public static Assignment assignment(String id,String reference,String raw) {
        var type=resolve(id,reference);
        if (raw.length()>96) throw new IllegalArgumentException(id+".parameter");
        var supplied=new HashMap<String,Object>();
        if (raw.matches("[0-9]+")) raw="range="+raw;
        if (!raw.isEmpty()) for (var pair:raw.split(",",-1)) {
            var fields=pair.trim().split("=",-1);
            String key=fields[0];
            if (!key.matches("[a-z]{1,24}")) throw new IllegalArgumentException(id+".parameter");
            var spec=SCHEMA.get(key);
            if (spec==null) throw new IllegalArgumentException(id+"."+key+" · unbekannt");
            if (fields.length!=2 || !fields[1].matches("[0-9]{1,2}")) throw new IllegalArgumentException(id+"."+key);
            long value=Long.parseLong(fields[1]);
            if (value<spec.min() || value>spec.max() || supplied.putIfAbsent(key,value)!=null)
                throw new IllegalArgumentException(id+"."+key+" · ungültig oder doppelt");
        }
        return new Assignment(id,type,70,supplied);
    }

    /**
     * Bind the released data for the real smith placement. Resolve the closest value first.
     * @param definitions validated release, never a mutable draft
     * @return effective type and placement overrides for this activation
     */
    public static Assignment workshop(Map<String,Studio.Entry> definitions) {
        var current=definitions.get(WORKSHOP);
        // Earlier catalogues allowed every kind and the bare class at this key. Only an explicit version opts in.
        if (current==null || !current.kind().equals("NPC") || !current.implementation().contains("@"))
            return new Assignment(WORKSHOP,CURRENT,70,Map.of());
        return effective(current,definitions);
    }

    /**
     * Resolve only parameters from the nearest compatible implementation.
     * @param current selected definition
     * @param definitions validated acyclic catalogue
     * @return pin and explicitly supplied values
     */
    private static Assignment effective(Studio.Entry current,Map<String,Studio.Entry> definitions) {
        var id=current.id();
        var values=new HashMap<String,Object>();
        Implementation type=null;
        while (current!=null) {
            if (!current.implementation().isEmpty()) {
                var part=assignment(current.id(),current.implementation(),current.parameter());
                if (type==null) type=part.implementation();
                if (type.equals(part.implementation())) part.parameters().forEach(values::putIfAbsent);
            }
            current=definitions.get(current.base());
        }
        return type==null?null:new Assignment(id,type,70,values);
    }

    /**
     * Describe the same parameters that will be applied by the activation.
     * @param selected validated entry
     * @param definitions editor catalogue
     * @return effective type, parameter values and inheritance sources
     */
    public static String describe(Studio.Entry selected,Map<String,Studio.Entry> definitions) {
        if (!Set.of("NPC","BEHAVIOUR").contains(selected.kind())) return "";
        var effective=effective(selected,definitions);
        if (effective==null) return "";
        var type=effective.implementation();
        var result=new StringBuilder(type.name()).append('@').append(type.version());
        for (String key:List.of("range","grade")) {
            String origin="Vorgabe";
            for (var entry=selected;entry!=null;entry=definitions.get(entry.base())) {
                if (entry.implementation().isEmpty()) continue;
                var source=assignment(entry.id(),entry.implementation(),entry.parameter());
                if (source.implementation().equals(type) && source.parameters().containsKey(key)) {
                    origin=entry.id();
                    break;
                }
            }
            result.append(key.equals("range")?" · Reichweite ":" · Rufstufe ")
                    .append(effective.parameters().getOrDefault(key,SCHEMA.get(key).fallback()))
                    .append(" (").append(origin).append(')');
        }
        if (selected.id().equals(WORKSHOP) && !selected.implementation().contains("@"))
            result.append(" · Vorlage ohne Platzierung");
        return result.toString();
    }

    /** Active incarnation, independent of other worlds and of the next life at this location. */
    @lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
    public static final class Workshop {
        /** Serial dispatcher for this activation. */
        @lombok.Getter(lombok.AccessLevel.PUBLIC)
        @lombok.experimental.Accessors(fluent=true)
        private final GameEvents dispatcher;
        /** Immutable assignment pinned at activation time. */
        private final Assignment assignment;
        /** Validated effective schema. */
        private final Map<String,Object> parameters;
        /** Exact active body. */
        private UUID owner;
        /** Current set of permitted grades, rebuilt after each respawn. */
        private Set<Conditions.Grade> grades=Set.of();

        /**
         * Replace the previous binding before any new intention or alarm can run.
         * @param actor current incarnation or null on unload
         */
        public void bind(UUID actor) {
            if (java.util.Objects.equals(owner,actor)) return;
            if (owner!=null) dispatcher.retire(owner);
            owner=null;
            grades=Set.of();
            if (actor==null) return;
            dispatcher.attach(actor,assignment);
            dispatcher.attach(actor,WATCH);
            owner=actor;
            refresh();
        }

        /** Recompute mandatory conditions after rebinding or leaving administrative quarantine. */
        public void refresh() {
            if (owner==null) return;
            int threshold=Math.toIntExact((long)parameters.get("grade"));
            var permissions=java.util.EnumSet.noneOf(Conditions.Grade.class);
            for (var grade:Conditions.Grade.values()) {
                int value=grade.ordinal()-Conditions.Grade.NEUTRAL.ordinal();
                if (dispatcher.permits(owner,WORKSHOP,new Events.ConditionContext(value,threshold))) permissions.add(grade);
            }
            grades=Set.copyOf(permissions);
        }

        /** Install the local workshop boundary when this level contains a smith.
         * @param party prepared map */
        public void configure(Party party) {
            if (owner!=null) party.trigger(WORKSHOP,new org.jadv.protocol.terrain.Point(15.3,16),.01);
        }

        /**
         * Keep only the anonymous transition at the stable threshold, including when a visitor departs.
         * @param boundary confirmed local area event
         */
        public void crossing(Events.Crossing boundary) {
            if (owner!=null) dispatcher.post(boundary,Set.of(owner));
        }

        /** Bind private subscriptions for one visit.
         * @param visitor newly bound stay */
        public void observe(UUID visitor) {
            if (owner!=null) dispatcher.attach(visitor,WATCH);
        }

        /** Expose only current eligibility to the read-only dialogue snapshot.
         * @return granted grades or an empty set on isolation */
        public Set<Conditions.Grade> eligible() {
            return owner!=null && dispatcher.enabled(owner,WORKSHOP)?grades:Set.of();
        }

        /** Resolve the interaction distance once per activation.
         * @return maximum reach in metres */
        public double range() { return (long)parameters.get("range"); }

        /**
         * Post only to this incarnation.
         * @param actor addressed seller
         * @param event verified occurrence
         */
        public void post(UUID actor,Events.Fact event) {
            if (actor.equals(owner)) dispatcher.post(event,Set.of(owner));
        }
    }

    /**
     * Prepare the complete placement before publishing an activation.
     * @param events fresh dispatcher
     * @param pack released data from the same revision as encounter rules
     * @return pinned placement
     */
    public static Workshop prepare(GameEvents events,Sandbox.Bundle pack) {
        var assignment=workshop(pack.definitions());
        return new Workshop(events,assignment,events.resolve(assignment));
    }
}
