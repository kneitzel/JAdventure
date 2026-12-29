package de.jadventure.world.encounter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jadv.protocol.terrain.Obstacle;

/** Transient bodies and timed resources of one placed attempt. All events run in its simulation writer. */
public final class EncounterAssets {
    /** @param definition operation to execute @param attempt original attempt @param origin exact source body
     * @param due earliest completed step */
    private record Pending(EncounterPlan.Summon definition,UUID attempt,ResidentNpc origin,long due) {}

    /** @param definition approved positions and timing @param attempt original attempt @param origin exact source body
     * @param due next application step @param remaining applications including the next */
    private record Field(EncounterPlan.Pulse definition,UUID attempt,ResidentNpc origin,long due,int remaining) {}

    /** Ordered direct and indirect children, including the null anchor key. */
    private final Map<String,List<EncounterPlan.Summon>> children=new LinkedHashMap<>();
    /** Exact generated bodies, including corpses until the attempt ends. */
    private final Map<String,ResidentNpc> bodies=new LinkedHashMap<>();
    /** Confirmed generated collision volumes. */
    private final List<Obstacle> obstacles=new ArrayList<>();
    /** Delayed bodies and associated resources. */
    private final List<Pending> pending=new ArrayList<>();
    /** Timed area applications. */
    private final List<Field> fields=new ArrayList<>();
    /** Current owner of the queued operations. */
    private UUID attempt;

    /** @param definitions immutable validated dependency graph */
    public EncounterAssets(List<EncounterPlan.Summon> definitions) {
        for (var definition:definitions) children.computeIfAbsent(definition.parent(),ignored->new ArrayList<>()).add(definition);
    }

    /** @param key confirmed new attempt @param anchor exact original placed opponent @param step time of release */
    public void start(UUID key,ResidentNpc anchor,long step) {
        if (attempt!=null) throw new IllegalStateException("Beschwörungen des alten Versuchs sind noch aktiv");
        attempt=key;
        schedule(null,anchor,step);
    }

    /** @param key new body key or null for the anchor @param origin exact incarnation @param step accepted creation */
    private void schedule(String key,ResidentNpc origin,long step) {
        for (var child:children.getOrDefault(key,List.of())) pending.add(new Pending(child,attempt,origin,step+child.delaySteps()));
    }

    /** @param step simulation time @param admit authoritative placement and body creation, null while obstructed
     * @param scenery refresh the transient geometry after each successful admission */
    public void spawn(long step,Function<EncounterPlan.Summon,ResidentNpc> admit,Runnable scenery) {
        for (int index=0;index<pending.size();) {
            var event=pending.get(index);
            if (!event.attempt.equals(attempt) || !event.origin.alive()) {
                pending.remove(index);
                continue;
            }
            var body=event.due<=step?admit.apply(event.definition):null;
            if (body==null) {
                index++;
                continue;
            }
            pending.remove(index);
            var definition=event.definition;
            bodies.put(definition.key(),body);
            for (var obstacle:definition.obstacles()) obstacles.add(new Obstacle(obstacle.kind(),obstacle.x(),obstacle.y(),
                    obstacle.radius(),true,true));
            if (!definition.obstacles().isEmpty()) scenery.run();
            for (var pulse:definition.pulses()) fields.add(new Field(pulse,attempt,body,step+pulse.periodSteps(),pulse.count()));
            schedule(definition.key(),body,step);
        }
    }

    /** @param step simulation time @param apply existing combat settlement entry point for one application */
    public void pulse(long step,BiConsumer<ResidentNpc,EncounterPlan.Pulse> apply) {
        for (int i=0;i<fields.size();) {
            var field=fields.get(i);
            if (!field.attempt.equals(attempt) || !field.origin.alive()) {
                fields.remove(i);
                continue;
            }
            if (field.due>step) { i++; continue; }
            apply.accept(field.origin,field.definition);
            if (field.remaining==1) fields.remove(i);
            else {
                fields.set(i,new Field(field.definition,attempt,field.origin,step+field.definition.periodSteps(),field.remaining-1));
                i++;
            }
        }
    }

    /** @return exact generated bodies that still belong to this attempt */
    public List<ResidentNpc> bodies() { return List.copyOf(bodies.values()); }

    /** @return existing attempt collision volumes */
    public List<Obstacle> obstacles() { return List.copyOf(obstacles); }

    /** @param retire authoritative removal of actual bodies @return whether the collision overlay changed */
    public boolean close(Consumer<ResidentNpc> retire) {
        attempt=null;
        pending.clear();
        fields.clear();
        boolean changed=!obstacles.isEmpty();
        obstacles.clear();
        bodies.values().forEach(retire);
        bodies.clear();
        return changed;
    }
}
