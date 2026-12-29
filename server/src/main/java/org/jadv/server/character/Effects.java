package org.jadv.server.character;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Server-owned effect instances for one target. No wall clock reads during evaluation. */
public final class Effects {
    /** Time bases. */
    public enum Basis {
        /** Wall clock. */
        REAL,
        /** Time spent playing. */
        PLAY,
        /** World clock. */
        INSTANCE,
        /** Transient world clock. */
        VOLATILE
    }
    /** Reapplication policy per group. */
    public enum Repeat {
        /** Keep the first application. */
        IGNORE,
        /** Restart the duration. */
        REFRESH,
        /** Add time. */
        EXTEND,
        /** Install the new application. */
        REPLACE,
        /** Keep the stronger effect. */
        STRONGEST,
        /** Accumulate stacks. */
        STACK,
        /** Maintain separate applications. */
        INDEPENDENT
    }
    /** Competition boundary. */
    public enum Scope {
        /** One shared group. */
        GLOBAL,
        /** Group by originator. */
        PER_CASTER,
        /** Group by source object. */
        PER_SOURCE,
        /** Group by effect definition. */
        PER_DEFINITION,
        /** Separate group per application. */
        INDEPENDENT
    }
    /** Existing application policy when a protection starts. */
    public enum Immunity {
        /** Prevent application. */
        PREVENT_NEW,
        /** Suspend contributions. */
        SUPPRESS_EXISTING,
        /** End existing applications. */
        REMOVE_EXISTING
    }
    /** Cause of removal. */
    enum End {
        /** Duration elapsed. */
        EXPIRED,
        /** Explicit cancellation. */
        CANCELLED,
        /** Superseded by another effect. */
        REPLACED,
        /** Removed by a dispel. */
        DISPELLED,
        /** Recipient died. */
        DEATH,
        /** Source lost. */
        SOURCE,
        /** Instance ended. */
        INSTANCE
    }
    /** Dynamic execution state. */
    public enum State {
        /** Currently contributes. */
        ACTIVE,
        /** Temporarily ineffective. */
        SUPPRESSED,
        /** Processing paused. */
        SUSPENDED,
        /** Duration elapsed. */
        EXPIRED
    }

    /** @param key stable effect key
     * @param version definition revision
     * @param group stacking key
     * @param category category for immunity
     * @param basis running clock
     * @param duration milliseconds
     * @param interval milliseconds, zero for continuous effects
     * @param strength signed per-pulse or continuous contribution
     * @param repeat reapplication policy
     * @param scope competition rules
     * @param cap maximum stack count or duration multiplier
     * @param dependent remove on source loss
     * @param clearOnDeath remove when target dies
     * @param local confined to this instance */
    public record Rule(String key,long version,String group,String category,Basis basis,long duration,long interval,
                int strength,Repeat repeat,Scope scope,int cap,boolean dependent,boolean clearOnDeath,boolean local) {
        /** Bound timers, contributions and extension. */
        public Rule {
            if (key.isBlank() || group.isBlank() || category.isBlank() || version<1 || basis==null || repeat==null
                    || scope==null || duration<1 || interval<0 || cap<1 || cap>256)
                throw new IllegalArgumentException("Effektdefinition");
            Math.multiplyExact(duration,cap);
            Math.multiplyExact(strength,cap);
        }
    }

    /** @param target recipient
     * @param id application
     * @param source actual cause
     * @param key effect definition
     * @param amount amount to apply
     * @param due original scheduled instant */
    public record Pulse(UUID target,UUID id,UUID source,String key,int amount,long due) implements de.jadventure.world.simulation.Events.Signal {}
    /** @param target recipient
     * @param id application
     * @param reason specific termination */
    public record Ended(UUID target,UUID id,End reason) implements de.jadventure.world.simulation.Events.Signal {}
    /** Track activation and the pending pulse independently of refreshes.
     * @param id application
     * @param rule immutable version
     * @param caster original actor
     * @param source concrete source
     * @param started original application time on the rule clock
     * @param end inclusive deadline
     * @param next next periodic action, zero when none is representable
     * @param stacks count
     * @param paused suspended by unmet requirements */
    record Entry(UUID id,Rule rule,UUID caster,UUID source,long started,long end,long next,int stacks,boolean paused) {
        /** @return combined potency */
        int magnitude() { return Math.multiplyExact(rule.strength,stacks); }
    }

    /** @param target original recipient
     * @param utc real time at save
     * @param play active character clock
     * @param world active instance clock
     * @param entries permanent application records
     * @param gaps suppression intervals still relevant to undelivered pulses
     * @param history earlier stack counts still relevant to undelivered pulses
     * @param endings termination notices awaiting their first dispatch
     * @param protections durable category rules independent of live source grants */
    public record Snapshot(UUID target,long utc,long play,long world,List<Entry> entries,List<Gap> gaps,List<StackWindow> history,
                    List<Ended> endings,Map<String,Immunity> protections) {
        /** Freeze before storage. */
        public Snapshot {
            protections=protections==null?Map.of():Map.copyOf(protections);
            entries=List.copyOf(entries);
            gaps=gaps==null?List.of():List.copyOf(gaps);
            history=history==null?List.of():List.copyOf(history);
            endings=endings==null?List.of():List.copyOf(endings);
            for (var notice:endings) if (!target.equals(notice.target) || notice.id==null || notice.reason==null)
                throw new IllegalArgumentException("Ungültiges Effektende");
        }
    }

    /** Preserve the previous strength of overdue pulses.
     * @param id stacked timer
     * @param through last instant before the increment, inclusive
     * @param count previous stack count */
    record StackWindow(UUID id,long through,int count) {}

    /** Preserve an interval of ineligible pulses across a checkpoint.
     * @param id receiver of the suppression
     * @param after exclusive start
     * @param through inclusive end */
    record Gap(UUID id,long after,long through) {
        /** Reject empty or backward gaps. */
        Gap {
            if (after<0 || after>=through) throw new IllegalArgumentException("Impulslücke");
        }
    }

    /** @return approved live timers, independent of persistence and without origin keys */
    public List<String> visible() {
        var result=new java.util.ArrayList<String>();
        for (var entry:entries.values()) {
            String title=switch (entry.rule.category) {
                case "vision" -> "Sehstärke";
                case "blind" -> "Blindheit";
                case "heal" -> "Heilung";
                default -> "";
            };
            if (!title.isEmpty() && state(entry.id)==State.ACTIVE)
                result.add(title+" ×"+entry.stacks+" · "+Math.ceilDiv(Math.max(0,entry.end-time(entry.rule)),1000L)+" s");
        }
        return List.copyOf(result);
    }

    /** @return restorable independent timers without live aura or equipment sources */
    public Snapshot snapshot() {
        var saved=entries.values().stream()
                .filter(e->!e.rule.dependent && e.rule.basis!=Basis.VOLATILE).toList();
        var gaps=new ArrayList<Gap>();
        var history=new ArrayList<StackWindow>();
        for (var entry:saved) {
            var windows=suppressed.get(entry.id);
            if (windows!=null) windows.forEach((start,end)->gaps.add(new Gap(entry.id,start,end)));
        }
        for (var entry:saved) {
            var counts=stacks.get(entry.id);
            if (counts!=null) counts.forEach((until,n)->history.add(new StackWindow(entry.id,until,n)));
        }
        return new Snapshot(target,utc,play,world,saved,gaps,history,
                pending.stream().filter(Ended.class::isInstance).map(Ended.class::cast).toList(),protections);
    }

    /** @param saved stored causes
     * @param now current wall time
     * @return restored timers without replaying missed real-time actions
     * @throws IllegalArgumentException for negative clocks, invalid entries or exceeded capacity */
    public static Effects restore(Snapshot saved,long now) {
        var state=new Effects(saved.target,saved.utc);
        if (saved.play<0 || saved.world<0) throw new IllegalArgumentException("Negative Laufzeit");
        state.protections.putAll(saved.protections);
        state.play=saved.play;
        state.world=saved.world;
        for (var entry:saved.entries) {
            if (entry.rule.dependent || entry.rule.basis==Basis.VOLATILE || entry.stacks<1
                    || entry.stacks>entry.rule.cap || state.entries.size()>=LIVE+PERIODIC
                    || state.entries.putIfAbsent(entry.id,entry)!=null)
                throw new IllegalArgumentException("Ungültige Effektquelle");
        }
        if (state.live()>LIVE || state.periodic()>PERIODIC) throw new IllegalArgumentException("Zu viele Effekte");
        for (var gap:saved.gaps) {
            var entry=state.entries.get(gap.id);
            if (entry==null || entry.next==0 || gap.through<entry.next || gap.through>entry.end
                    || gap.through>state.time(entry.rule)) throw new IllegalArgumentException("Impulslücke");
            state.suppressed.computeIfAbsent(gap.id,key->new java.util.TreeMap<>()).put(gap.after,gap.through);
        }
        for (var window:saved.history) {
            var entry=state.entries.get(window.id);
            if (entry==null || entry.rule.repeat!=Repeat.STACK || entry.next==0 || window.through<entry.next
                    || window.through>state.time(entry.rule) || window.through>=entry.end
                    || window.count<1 || window.count>=entry.stacks)
                throw new IllegalArgumentException("Stapelverlauf");
            var counts=state.stacks.computeIfAbsent(window.id,key->new java.util.TreeMap<>());
            if (!counts.isEmpty() && (counts.lastKey()>=window.through || counts.lastEntry().getValue()>=window.count))
                throw new IllegalArgumentException("Stapelreihenfolge");
            counts.put(window.through,window.count);
        }
        state.pending.addAll(saved.endings);
        state.pending.addAll(state.advance(now,0,false,false));
        return state;
    }

    /** Actor receiving the effects. */
    private final UUID target;
    /** Stable insertion order. */
    private final Map<UUID,Entry> entries=new LinkedHashMap<>();
    /** Disjoint intervals (start, end] still relevant to undelivered pulses, by weaker source. */
    private final Map<UUID,java.util.TreeMap<Long,Long>> suppressed=new HashMap<>();
    /** Inclusive cutoffs, bounded by the stack cap, retained only while pulses are overdue. */
    private final Map<UUID,java.util.TreeMap<Long,Integer>> stacks=new HashMap<>();
    /** Active protections per category. */
    private final Map<String,Immunity> protections=new HashMap<>();
    /** Pending notifications, drained once per simulation step. */
    private final List<de.jadventure.world.simulation.Events.Signal> pending=new ArrayList<>();
    /** Real time. */
    private long utc;
    /** Maximum simultaneous applications per target. */
    private static final int LIVE=256;
    /** Reserve a delivery slot for each periodic source until its last pulse has drained. */
    private static final int PERIODIC=512;
    /** Active character time. */
    private long play;
    /** Active instance time. */
    private long world;

    /** @param target character or NPC
     * @param utc current UTC milliseconds
     * @throws IllegalArgumentException for times before the epoch */
    public Effects(UUID target,long utc) {
        if (utc<0) throw new IllegalArgumentException("UTC vor Epoche");
        this.target=target;
        this.utc=utc;
    }

    /** Count occupied live slots independently of pulse backlog.
     * @return number of live applications including suppressed and suspended ones */
    private long live() {
        return entries.values().stream().filter(e->e.end>time(e.rule)).count();
    }

    /** Count periodic sources that still require delivery capacity.
     * @return pulse reservations, including those of expired timers */
    private long periodic() {
        return entries.values().stream().filter(e->e.rule.interval>0).count();
    }

    /** @param rule definition
     * @return reading of the associated clock */
    private long time(Rule rule) {
        return switch (rule.basis) {
            case REAL -> utc;
            case PLAY -> play;
            case INSTANCE,VOLATILE -> world;
        };
    }

    /** @param entry current application
     * @param rule new effect
     * @param caster actor
     * @param source object or zone
     * @return whether the applications compete */
    private boolean competes(Entry entry,Rule rule,UUID caster,UUID source) {
        if (!entry.rule.group.equals(rule.group) || entry.rule.scope!=rule.scope) return false;
        return switch (rule.scope) {
            case GLOBAL -> true;
            case PER_CASTER -> entry.caster.equals(caster);
            case PER_SOURCE -> entry.source.equals(source);
            case PER_DEFINITION -> entry.rule.key.equals(rule.key) && entry.rule.version==rule.version;
            case INDEPENDENT -> false;
        };
    }

    /** @param rule versioned rule
     * @param caster original actor
     * @param source actual source of this effect
     * @return application UUID or null when immune
     * @throws IllegalArgumentException when the live or periodic limit is exhausted
     * @throws ArithmeticException when the deadline cannot be represented */
    public UUID apply(Rule rule,UUID caster,UUID source) {
        if (protections.containsKey(rule.category)) return null;
        long now=time(rule);
        Entry replaced=null;
        long next=rule.interval==0 || rule.interval>Long.MAX_VALUE-now ? 0 : now+rule.interval;
        for (var entry:entries.values()) {
            if (entry.end<=time(entry.rule) || !competes(entry,rule,caster,source)) continue;
            if (entry.rule.basis!=rule.basis || entry.rule.repeat!=rule.repeat)
                throw new IllegalArgumentException("Unvereinbare Effektgruppe");
            if (rule.repeat==Repeat.INDEPENDENT || rule.repeat==Repeat.STRONGEST && !entry.source.equals(source)) continue;
            if (rule.repeat==Repeat.IGNORE) return entry.id;
            if (rule.repeat==Repeat.REPLACE) {
                replaced=entry;
                break;
            }
            if (!entry.rule.equals(rule)) throw new IllegalArgumentException("Effektversion");
            long end;
            if (rule.repeat==Repeat.EXTEND) {
                long cap=rule.duration>(Long.MAX_VALUE-now)/rule.cap?Long.MAX_VALUE:now+rule.duration*rule.cap;
                end=entry.end+Math.min(rule.duration,cap-entry.end);
            } else end=Math.addExact(now,rule.duration);
            int count=rule.repeat==Repeat.STACK ? Math.min(rule.cap,entry.stacks+1) : entry.stacks;
            if (count>entry.stacks && entry.next>0 && entry.next<=now)
                stacks.computeIfAbsent(entry.id,k->new java.util.TreeMap<>()).putIfAbsent(now,entry.stacks);
            entries.put(entry.id,new Entry(entry.id,rule,entry.caster,entry.source,entry.started,end,entry.next,count,entry.paused));
            return entry.id;
        }
        if (replaced==null && live()>=LIVE) throw new IllegalArgumentException("Zu viele Effekte");
        if (rule.interval>0 && (replaced==null || replaced.rule.interval==0) && periodic()>=PERIODIC)
            throw new IllegalArgumentException("Zu viele Impulsquellen");
        long end=Math.addExact(now,rule.duration);
        if (replaced!=null) remove(replaced.id,End.REPLACED);
        var id=UUID.randomUUID();
        entries.put(id,new Entry(id,rule,caster,source,now,end,next,1,false));
        return id;
    }

    /** @param entry effect to classify
     * @return whether it is blocked by immunity */
    private boolean blocked(Entry entry) {
        return protections.get(entry.rule.category)==Immunity.SUPPRESS_EXISTING;
    }

    /** @param id effect identity
     * @return current eligibility */
    State state(UUID id) {
        var entry=entries.get(id);
        if (time(entry.rule)>=entry.end) return State.EXPIRED;
        if (entry.paused) return State.SUSPENDED;
        if (blocked(entry)) return State.SUPPRESSED;
        return winnerEnd(entry)>time(entry.rule)?State.SUPPRESSED:State.ACTIVE;
    }

    /** Compare source priority independently of the due instant.
     * @param entry weaker candidate
     * @param other potential winner
     * @return whether the competitor has precedence on their shared clock */
    private boolean wins(Entry entry,Entry other) {
        return entry.rule.repeat==Repeat.STRONGEST && other.rule.basis==entry.rule.basis
                && !other.paused && !blocked(other) && competes(other,entry.rule,entry.caster,entry.source)
                && (other.magnitude()>entry.magnitude() || other.magnitude()==entry.magnitude()
                && other.id.compareTo(entry.id)<0);
    }

    /** Find when the strongest competing source stops suppressing this effect.
     * @param entry effect on its own clock
     * @return last inclusive deadline among currently eligible stronger causes */
    private long winnerEnd(Entry entry) {
        long end=-1;
        if (entry.rule.repeat==Repeat.STRONGEST)
            for (var other:entries.values()) if (wins(entry,other)) end=Math.max(end,other.end);
        return end;
    }

    /** Record eligibility only for newly elapsed time, before the bounded delivery pass.
     * @param entry periodic source
     * @param previous clock before advancement
     * @param present whether the recipient can receive new pulses */
    private void remember(Entry entry,long previous,boolean present) {
        long last=Math.min(time(entry.rule),entry.end);
        long start=Math.max(previous,entry.next-1);
        if (start>=last) return;
        long end=!present || entry.paused || blocked(entry)?last:Math.min(last,winnerEnd(entry));
        if (start>=end) return;
        var windows=suppressed.computeIfAbsent(entry.id,key->new java.util.TreeMap<>());
        var tail=windows.lastEntry();
        if (tail!=null && tail.getValue()==start) start=tail.getKey();
        windows.put(start,end);
    }

    /** @param category continuous modifier group
     * @return sum of active contributions */
    public long bonus(String category) {
        long amount=0;
        for (var entry:entries.values()) if (entry.rule.interval==0 && entry.rule.category.equals(category)
                && state(entry.id)==State.ACTIVE) amount=Math.addExact(amount,entry.magnitude());
        return amount;
    }

    /** @param utcNow UTC milliseconds
     * @param elapsed simulated milliseconds
     * @param present whether the target participates
     * @param running whether the simulation is active
     * @return ordered pulse and termination notifications
     * @throws IllegalArgumentException if UTC or elapsed time is negative
     * @throws ArithmeticException if a running clock would overflow */
    public List<de.jadventure.world.simulation.Events.Signal> advance(long utcNow,long elapsed,boolean present,boolean running) {
        if (utcNow<0 || elapsed<0) throw new IllegalArgumentException("Zeitschritt");
        long oldUtc=utc,oldPlay=play,oldWorld=world;
        long nextWorld=running?Math.addExact(world,elapsed):world;
        long nextPlay=present && running?Math.addExact(play,elapsed):play;
        utc=Math.max(utc,utcNow);
        world=nextWorld;
        play=nextPlay;
        int budget=256;
        var schedule=new java.util.PriorityQueue<Entry>(Comparator
                .comparingLong((Entry e)->e.next-time(e.rule)).thenComparing(Entry::id));
        for (var entry:entries.values()) {
            if (entry.next>0 && entry.next<=time(entry.rule)) {
                long previous=switch (entry.rule.basis) {
                    case REAL -> oldUtc;
                    case PLAY -> oldPlay;
                    case INSTANCE,VOLATILE -> oldWorld;
                };
                remember(entry,previous,present && running);
            }
            schedule.add(entry);
        }
        var expired=new ArrayList<UUID>();
        while (!schedule.isEmpty()) {
            var entry=schedule.remove();
            var rule=entry.rule;
            long now=time(rule);
            long cursor=entry.next;
            long last=Math.min(now,entry.end);
            if (rule.interval>0 && cursor>0 && cursor<=last) {
                var history=suppressed.get(entry.id);
                var gap=history==null?null:history.lowerEntry(cursor);
                long skip=gap==null?-1:gap.getValue();
                // remember() already excluded the offline interval. Keep earlier earned pulses.
                if ((!running || !present) && cursor>skip) continue;
                if (cursor<=skip) {
                    cursor+=((skip-cursor)/rule.interval)*rule.interval;
                } else {
                    if (budget==0) continue;
                    var counts=stacks.get(entry.id);
                    var past=counts==null?null:counts.ceilingEntry(cursor);
                    int amount=past==null?entry.magnitude():Math.multiplyExact(rule.strength,past.getValue());
                    pending.add(new Pulse(target,entry.id,entry.source,rule.key,amount,cursor));
                    budget--;
                }
                // Zero denotes an unrepresentable next instant. Keep the application until its own end.
                cursor=rule.interval>Long.MAX_VALUE-cursor ? 0 : cursor+rule.interval;
                var changed=new Entry(entry.id,rule,entry.caster,entry.source,entry.started,entry.end,cursor,
                        entry.stacks,entry.paused);
                entries.put(entry.id,changed);
                var counts=stacks.get(entry.id);
                if (counts!=null) {
                    counts.headMap(cursor).clear();
                    if (cursor==0 || counts.isEmpty()) stacks.remove(entry.id);
                }
                var windows=suppressed.get(entry.id);
                if (windows!=null) {
                    while (!windows.isEmpty() && windows.firstEntry().getValue()<cursor) windows.pollFirstEntry();
                    if (windows.isEmpty() || cursor==0) suppressed.remove(entry.id);
                }
                if (cursor>0 && cursor<=last) schedule.add(changed);
            }
            if (now>=entry.end && (rule.interval==0 || cursor==0 || cursor>entry.end)) expired.add(entry.id);
        }
        expired.forEach(id->remove(id,End.EXPIRED));
        var events=List.copyOf(pending);
        pending.clear();
        return events;
    }

    /**
     * A change in the availability of one effect at an observation boundary.
     * @param id instance
     * @param state new state
     * @param at basis-specific instant
     */
    public record Transition(UUID id,State state,long at) implements de.jadventure.world.simulation.Events.Signal {}

    /** Only subscribed instances need a comparison with the last announced state. */
    private final Map<UUID,State> announced=new HashMap<>();

    /**
     * Report first activation, suppression and resumption once, excluding completed effects.
     * @return detached transition signals
     */
    public List<Transition> transitions() {
        var result=new ArrayList<Transition>();
        announced.keySet().retainAll(entries.keySet());
        for (var entry:entries.values()) {
            var current=state(entry.id);
            if (current!=State.EXPIRED && announced.put(entry.id,current)!=current)
                result.add(new Transition(entry.id,current,time(entry.rule)));
        }
        return result;
    }

    /** Set a durable rule. Rebuild live aura and equipment sources separately.
     * @param category protected category
     * @param policy protection mode or null to end it */
    public void protect(String category,Immunity policy) {
        if (policy==null) protections.remove(category);
        else protections.put(category,policy);
        if (policy==Immunity.REMOVE_EXISTING) clear(e->e.rule.category.equals(category),End.DISPELLED);
    }

    /** @param id active application
     * @param suspended whether a temporary requirement is missing */
    void suspend(UUID id,boolean suspended) {
        entries.computeIfPresent(id,(key,e)->new Entry(key,e.rule,e.caster,e.source,e.started,e.end,e.next,e.stacks,suspended));
    }

    /** @param magic curse and magic rather than poison and disease
     * @param commit consume the selected application on confirmed release
     * @return whether an explicitly removable effect exists */
    public boolean dispel(boolean magic,boolean commit) {
        for (String category:magic?List.of("curse","magic.harmful"):List.of("disease","poison")) {
            for (var entry:entries.values()) if (entry.rule.category.equals(category) && state(entry.id)!=State.EXPIRED) {
                if (commit) remove(entry.id,End.DISPELLED);
                return true;
            }
        }
        return false;
    }

    /** @param id application
     * @param reason why it ended */
    void remove(UUID id,End reason) {
        var removed=entries.remove(id);
        if (removed!=null) {
            suppressed.remove(id);
            stacks.remove(id);
            pending.add(new Ended(target,id,reason));
        }
    }

    /** @param predicate removal filter
     * @param reason why it ended */
    private void clear(java.util.function.Predicate<Entry> predicate,End reason) {
        entries.values().stream().filter(predicate).map(Entry::id).toList().forEach(id->remove(id,reason));
    }

    /** End nonpersistent effects on death. */
    public void death() { clear(e->e.rule.clearOnDeath,End.DEATH); }
    /** End local and ephemeral effects on instance change. */
    public void leave() { clear(e->e.rule.local || e.rule.basis==Basis.VOLATILE,End.INSTANCE); }
    /** @param id departing source */
    public void lost(UUID id) { clear(e->e.source.equals(id) && e.rule.dependent,End.SOURCE); }
    /** @return true after the last removal has been delivered */
    public boolean empty() { return entries.isEmpty() && pending.isEmpty() && protections.isEmpty(); }
}
