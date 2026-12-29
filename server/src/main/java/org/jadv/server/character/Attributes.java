package org.jadv.server.character;

import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.jadv.server.content.model.Catalog.Type;
import static org.jadv.server.content.model.Catalog.Value;

/** One character or NPC's derived values. Only the authoritative simulation mutates sources. */
public final class Attributes {
    /** Ordered numeric stages. */
    enum Op {
        /** Add a fixed amount. */
        ADD,
        /** Add a percentage bonus. */
        PERCENT,
        /** Apply a factor. */
        MULTIPLY,
        /** Set an explicit value. */
        SET,
        /** Enforce a lower bound. */
        MINIMUM,
        /** Enforce an upper bound. */
        MAXIMUM
    }
    /** Source activation. */
    enum Scope {
        /** All possessions. */
        CARRIED,
        /** Inventory including containers. */
        IN_INVENTORY,
        /** Main inventory only. */
        DIRECT_INVENTORY,
        /** Currently worn gear. */
        EQUIPPED,
        /** Weapon in use. */
        ACTIVE_HAND
    }
    /** Repeated passive effects. */
    enum Mode {
        /** One matching contribution. */
        UNIQUE,
        /** Highest priority by strength. */
        STRONGEST,
        /** All contributions. */
        STACK,
        /** Up to the policy limit. */
        LIMITED,
        /** Count units individually. */
        PER_UNIT
    }

    /** @param initial fixed or fallback base
     * @param growth permanent development
     * @param low hard minimum
     * @param high hard maximum
     * @param dependencies declared inputs
     * @param formula trusted implementation for a derived base, null for a fixed base */
    record Definition(Value initial,long growth,Long low,Long high,Set<String> dependencies,
                      Function<Map<String,Value>,Value> formula) {
        /** Freeze declared read access. */
        Definition {
            dependencies=Set.copyOf(dependencies);
            if (low!=null && high!=null && low>high || formula==null && !dependencies.isEmpty()
                    || !numeric(initial) && (growth!=0 || low!=null || high!=null))
                throw new IllegalArgumentException("Wertebereich");
        }
    }

    /** @param source stable source and effect key
     * @param operation calculation stage
     * @param amount operand, in basis points for PERCENT
     * @param priority arbitration order
     * @param since activation sequence
     * @param hidden restricted attribution */
    record Change(String source,Op operation,Value amount,int priority,long since,boolean hidden) {
        /** Validate before ordering. */
        Change {
            if (source.isBlank() || operation==null || amount==null
                    || operation==Op.PERCENT && amount.type()!=Type.INTEGER)
                throw new IllegalArgumentException("Änderung");
        }
    }

    /** @param value public result
     * @param sources disclosable contributors */
    record Detail(Value value,List<Change> sources) {}

    /** @param type source item
     * @param scope eligible location
     * @param group competition key
     * @param mode multiplicity
     * @param maximum number of contributing instances for LIMITED
     * @param points flat bonus per contribution
     * @param hidden server-only cause */
    record Passive(String type,Scope scope,String group,Mode mode,int maximum,long points,boolean hidden) {
        /** Require an explicit finite limit. */
        Passive {
            if (type.isBlank() || mode==null || scope==null || group.isBlank() || maximum<1 || maximum>256) throw new IllegalArgumentException("Anzahl");
        }
    }

    /** Highest priority, most recent activation, then smallest stable key. */
    private static final Comparator<Change> ORDER=Comparator.comparingInt(Change::priority).reversed()
            .thenComparing(Comparator.comparingLong(Change::since).reversed()).thenComparing(Change::source);
    /** Immutable formula graph. */
    private final Map<String,Definition> definitions;
    /** Reverse dependencies, used only for targeted invalidation. */
    private final Map<String,Set<String>> readers=new HashMap<>();
    /** Active modifiers grouped by property. */
    private final Map<String,List<Change>> inputs=new HashMap<>();
    /** Derived numbers, never saved. */
    private final Map<String,Value> values=new HashMap<>();

    /** @param definitions all known properties with declared reads */
    Attributes(Map<String,Definition> definitions) {
        this.definitions=Map.copyOf(definitions);
        var visited=new HashMap<String,Integer>();
        for (String name:definitions.keySet()) visit(name,new HashSet<>(),visited);
    }

    /** @param key current vertex
     * @param path recursion stack
     * @param done completed subtree heights
     * @return height including the current vertex */
    private int visit(String key,Set<String> path,Map<String,Integer> done) {
        if (done.containsKey(key)) {
            int height=done.get(key);
            if (path.size()+height>64) throw new IllegalArgumentException("Abhängigkeit zu tief");
            return height;
        }
        int height=1;
        if (!path.add(key) || path.size()>64 || !definitions.containsKey(key))
            throw new IllegalArgumentException("Fehlende oder zyklische Abhängigkeit");
        for (var input:definitions.get(key).dependencies) {
            readers.computeIfAbsent(input,k->new HashSet<>()).add(key);
            height=Math.max(height,1+visit(input,path,done));
        }
        path.remove(key);
        done.put(key,height);
        return height;
    }

    /** @param key affected property
     * @param changes current complete set of sources */
    void replace(String key,List<Change> changes) {
        var definition=definitions.get(key);
        if (definition==null || changes.size()>1024) throw new IllegalArgumentException("Eigenschaft");
        var unique=new HashSet<String>();
        for (var change:changes) {
            if (!unique.add(change.source) || (change.operation==Op.SET ?
                    change.amount.type()!=definition.initial.type() :
                    !numeric(change.amount) || !numeric(definition.initial)))
                throw new IllegalArgumentException("Quelle oder Typ");
        }
        var sorted=changes.stream().sorted(ORDER).toList();
        if (!sorted.equals(inputs.put(key,sorted))) invalidate(key);
    }

    /** @param key affected node */
    private void invalidate(String key) {
        if (values.remove(key)!=null) readers.getOrDefault(key,Set.of()).forEach(this::invalidate);
    }

    /** @param value scalar
     * @return whether arithmetic applies */
    private static boolean numeric(Value value) { return value.type()==Type.INTEGER || value.type()==Type.FLOAT; }

    /** @param n signed base
     * @return typed integer */
    static Value integer(long n) { return new Value(Type.INTEGER,Long.toString(n)); }

    /** @param key declared property
     * @return cached or recomputed effective scalar */
    Value get(String key) {
        if (values.containsKey(key)) return values.get(key);
        var def=definitions.get(key);
        if (def==null) throw new IllegalArgumentException("Eigenschaft fehlt");
        var context=new HashMap<String,Value>();
        for (var read:def.dependencies) context.put(read,get(read));
        var base=def.formula==null ? def.initial : def.formula.apply(Map.copyOf(context));
        if (base.type()!=def.initial.type()) throw new IllegalArgumentException("Formeltyp");
        var list=inputs.getOrDefault(key,List.of());
        var result=numeric(base) ? calculate(base,def,list) : list.isEmpty() ? base : list.getFirst().amount;
        values.put(key,result);
        return result;
    }

    /** @param base evaluated property
     * @param def hard bounds and development
     * @param changes ordered causes
     * @return one final rounded value */
    private static Value calculate(Value base,Definition def,List<Change> changes) {
        var sum=new BigDecimal(base.text()).add(BigDecimal.valueOf(def.growth));
        var percent=BigDecimal.ZERO;
        var factor=BigDecimal.ONE;
        BigDecimal set=null;
        BigDecimal low=def.low==null ? null : BigDecimal.valueOf(def.low);
        BigDecimal high=def.high==null ? null : BigDecimal.valueOf(def.high);
        for (int i=0;i<changes.size();i++) {
            var change=changes.get(i);
            var n=new BigDecimal(change.amount.text());
            switch (change.operation) {
                case ADD -> sum=sum.add(n);
                case PERCENT -> percent=percent.add(n);
                case MULTIPLY -> factor=factor.multiply(n);
                case SET -> { if (set==null) set=n; }
                case MINIMUM -> {
                    if (high!=null) n=n.min(high);
                    low=low==null ? n : low.max(n);
                }
                case MAXIMUM -> {
                    if (low!=null) n=n.max(low);
                    high=high==null ? n : high.min(n);
                }
            }
            // Lower priorities must respect an already representable winning interval.
            if (base.type()==Type.INTEGER && (i+1==changes.size() || changes.get(i+1).priority!=change.priority)) {
                if (low!=null) low=low.setScale(0,RoundingMode.CEILING);
                if (high!=null) high=high.setScale(0,RoundingMode.FLOOR);
                if (low!=null && high!=null && low.compareTo(high)>0)
                    throw new IllegalArgumentException("Kein ganzzahliger Wert im Intervall");
            }
        }
        var value=set==null ? sum.multiply(BigDecimal.ONE.add(percent.movePointLeft(4))).multiply(factor) : set;
        if (low!=null) value=value.max(low);
        if (high!=null) value=value.min(high);
        return base.type()==Type.INTEGER ? integer(value.setScale(0,RoundingMode.HALF_UP).longValueExact())
                : new Value(Type.FLOAT,Double.toString(value.doubleValue()));
    }

    /** @param key disclosed result
     * @param privileged verified technical view
     * @return result with only allowed causes */
    Detail inspect(String key,boolean privileged) {
        return new Detail(get(key),inputs.getOrDefault(key,List.of()).stream()
                .filter(c->privileged || !c.hidden).toList());
    }

    /** @param current previous points
     * @param previous old maximum
     * @param next new maximum
     * @param combat maintain absolute points in combat
     * @return bounded new points */
    static long resize(long current,long previous,long next,boolean combat) {
        if (current<0 || previous<current || next<0) throw new IllegalArgumentException("Ressource");
        if (combat || previous==0) return Math.min(current,next);
        return BigDecimal.valueOf(current).multiply(BigDecimal.valueOf(next))
                .divide(BigDecimal.valueOf(previous),0,RoundingMode.HALF_UP).longValueExact();
    }

    /** @param item carried piece
     * @param scope activation
     * @return whether placement qualifies */
    private static boolean applies(ItemInstance item,Scope scope) {
        if (de.jadventure.world.inventory.Craft.inserted(item) || de.jadventure.world.inventory.Custody.stored(item)) return false;
        return switch (scope) {
            case CARRIED -> true;
            case IN_INVENTORY -> !item.equipped();
            case DIRECT_INVENTORY -> !item.equipped() && !Gear.inside(item);
            case EQUIPPED -> item.equipped();
            case ACTIVE_HAND -> item.equipped() && Gear.slots(item)
                    .stream().anyMatch(Set.of("main","off")::contains);
        };
    }

    /** @param rule passive definition
     * @param id stable source
     * @param units combined equivalent units */
    private record Candidate(Passive rule,String id,long units) {}

    /** @param stock ownership snapshot
     * @param owner player or NPC key
     * @param rules same-property effects
     * @return deterministic stack-independent contributions */
    static List<Change> inventory(ItemStock stock,String owner,List<Passive> rules) {
        var policies=new HashMap<String,Passive>();
        var unique=new HashSet<List<String>>();
        for (var rule:rules) {
            var old=policies.putIfAbsent(rule.group,rule);
            if (!unique.add(List.of(rule.group,rule.type)) || old!=null
                    && (old.mode!=rule.mode || old.maximum!=rule.maximum))
                throw new IllegalArgumentException("Unvereinbare Gruppenregeln");
        }
        var groups=new java.util.TreeMap<String,Map<List<String>,Candidate>>();
        for (var item:stock.loadout(owner).carried()) {
            for (var rule:rules) if (item.typeId().equals(rule.type) && applies(item,rule.scope)
                    && !(item.craft()!=null && rule.group.equals("luck"))) {
                var key=item.lot()==null ? List.of(item.id()) :
                        List.of(item.typeId(),Long.toString(item.lot().edition()),item.lot().properties());
                var group=groups.computeIfAbsent(rule.group,k->new HashMap<>());
                group.merge(key,new Candidate(rule,item.id(),item.units()),(a,b)->new Candidate(a.rule,
                        a.id.compareTo(b.id)<0 ? a.id : b.id,Math.addExact(a.units,b.units)));
            }
        }
        var result=new ArrayList<Change>();
        for (var group:groups.values()) {
            var ordered=group.values().stream().sorted(Comparator.comparingLong((Candidate c)->c.rule.points)
                    .reversed().thenComparing(Candidate::id)).toList();
            var policy=ordered.getFirst().rule;
            int limit=switch (policy.mode) {
                case UNIQUE,STRONGEST -> 1;
                case LIMITED -> policy.maximum;
                case STACK,PER_UNIT -> ordered.size();
            };
            for (var c:ordered.subList(0,Math.min(limit,ordered.size()))) {
                long n=Math.multiplyExact(c.rule.points,policy.mode==Mode.PER_UNIT ? c.units : 1);
                result.add(new Change(c.rule.group+"/"+c.id,Op.ADD,integer(n),0,0,c.rule.hidden));
            }
        }
        return List.copyOf(result);
    }

    /** @param stock proposed inventory
     * @param owner actor
     * @return carrying limits derived from independent sources */
    public static Packing.Limits limits(ItemStock stock,String owner) {
        return limits(stock,owner,System.currentTimeMillis(),0,0);
    }

    /** @param stock current gear
     * @param owner controlling actor
     * @param now UTC milliseconds
     * @param play active character time
     * @param instance simulated time
     * @return limits including only active variants */
    public static Packing.Limits limits(ItemStock stock,String owner,long now,long play,long instance) {
        var stats=new Attributes(Map.of("strength",new Definition(integer(10),0,0L,null,Set.of(),null)));
        var load=stock.loadout(owner);
        var changes=new ArrayList<Change>();
        String ring=load.plain().get("ring");
        if (ring!=null) changes.add(new Change("luck/"+ring,Op.ADD,integer(1),0,0,false));
        load.permanent().forEach((id,points)->changes.add(new Change("gear/"+id,Op.ADD,integer(points),0,0,false)));
        for (var item:load.timed()) {
            int points=item.craft().strength(now,play,instance);
            changes.add(new Change("gear/"+item.id(),Op.ADD,integer(points),0,0,false));
        }
        stats.replace("strength",changes);
        return new Packing.Limits(40,Integer.parseInt(stats.get("strength").text()));
    }
}
