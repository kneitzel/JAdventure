package org.jadv.protocol.sync;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.terrain.Point;

/** Exact sender comparisons without retaining a frame or rebuilding predicted actors.
 * The common case visits unchanged keys in the same order. Only changes in membership
 * or order require an index of the remaining keys. */
final class Tracks {
    /** Column data is immutable after publication. */
    private final double[] x,y,heading,elapsed;
    /** Visit-local keys. Borrowed keys confer no interaction rights. */
    private final long[] observations,references;
    /** Confirmed positional discontinuities per tracked observation. */
    private final long[] corrections;
    /** Public stance. */
    private final int[] attitudes;
    /** Immutable labels shared with the last release. */
    private final String[] names,actions;
    /** Released cosmetic form, if identified. */
    private final BodyForm[] forms;
    /** Released class per tracked identity, empty at lower detail. */
    private final String[] vocations;
    /** Released animal family and separately granted personal details. */
    private final AnimalAppearance[] animals;
    /** Level, life and current personal action grant, absent at lower detail. */
    private final Actor.Inspection[] inspections;
    /** Protected recovery for personally identified subjects, if present. */
    private final Actor.Recovery[] recoveries;
    /** Personally released settlement service and quest marker. */
    private final Actor.ServiceRole[] services;
    private final Actor.QuestHint[] hints;
    private final boolean[] questSuppliers;
    /** Slot bindings in the same release as the visible gear handles. */
    private final List<Map<String,String>> slots;
    /** Released immutable base grades for tracked trial gear. */
    private final List<Map<String,ItemGrade>> gearGrades;
    /** Equipment and destinations share existing immutable references. */
    private final List<Set<String>> worn;
    /** Permitted destinations, usually absent. */
    private final Point[] targets;
    /** Step at which this comparison was evaluated. */
    private final long tick;
    /** Whether a stationary release still needs an animation clock. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE) @lombok.experimental.Accessors(fluent=true)
    private final boolean active;

    /** Collect the minimum columns needed for bit-exact correction.
     * @param actors authorised rows in stable sender order
     * @param tick time of evaluation */
    Tracks(List<Actor> actors,long tick) {
        this.tick=tick;
        int n=actors.size();
        x=new double[n];
        y=new double[n];
        heading=new double[n];
        elapsed=new double[n];
        observations=new long[n];
        references=new long[n];
        corrections=new long[n];
        attitudes=new int[n];
        names=new String[n];
        actions=new String[n];
        forms=new BodyForm[n];
        vocations=new String[n];
        animals=new AnimalAppearance[n];
        inspections=new Actor.Inspection[n];
        recoveries=new Actor.Recovery[n];
        services=new Actor.ServiceRole[n];
        hints=new Actor.QuestHint[n];
        questSuppliers=new boolean[n];
        worn=new ArrayList<>(n);
        slots=new ArrayList<>(n);
        gearGrades=new ArrayList<>(n);
        targets=new Point[n];
        boolean animated=false;
        for (int i=0;i<n;i++) {
            var a=actors.get(i);
            x[i]=a.x();
            y[i]=a.y();
            heading[i]=a.heading();
            elapsed[i]=a.elapsed();
            observations[i]=a.observation();
            references[i]=a.reference();
            corrections[i]=a.correctionEpoch();
            attitudes[i]=a.attitude();
            names[i]=a.name();
            actions[i]=a.action();
            forms[i]=a.form();
            vocations[i]=a.vocation();
            animals[i]=a.animal();
            inspections[i]=a.inspection();
            recoveries[i]=a.recovery();
            services[i]=a.serviceRole();
            hints[i]=a.questHint();
            questSuppliers[i]=a.questSupplier();
            worn.add(a.equipped());
            slots.add(a.slots());
            gearGrades.add(a.gearGrades());
            targets[i]=a.target();
            animated|=!a.action().equals("idle") && !a.action().equals("dead");
        }
        active=animated;
    }

    /** Construct a temporary index only on departure, reordering or backpressure.
     * @param from first unmatched row
     * @return remaining old rows in their original order */
    private Map<String,Integer> remaining(int from) {
        var result=new LinkedHashMap<String,Integer>();
        for (int i=from;i<x.length;i++) result.put(Actor.key(names[i],observations[i]),i);
        return result;
    }

    /** Test for a reduction in visible detail or interrupted movement.
     * @param changed replacement rows
     * @param strides old displacement per step
     * @return whether skipping these rows requires withdrawal */
    boolean critical(List<Actor> changed,Map<String,Point> strides) {
        if (changed.isEmpty()) return false;
        var index=remaining(0);
        for (var a:changed) {
            var i=index.get(a.key());
            if (i==null || strides.containsKey(a.key()) || !names[i].equals(a.name())
                    || references[i]!=a.reference() || !actions[i].equals(a.action()) || forms[i]!=a.form()
                    || corrections[i]!=a.correctionEpoch() || (recoveries[i]!=null)!=a.returning()
                    || services[i]!=a.serviceRole() || hints[i]!=a.questHint() || questSuppliers[i] && !a.questSupplier()
                    || animals[i]!=a.animal() || inspections[i]!=null && a.inspection()==null
                    || harmfulTarget(i) && !a.harmfulTarget()
                    || !vocations[i].equals(a.vocation()) || !slots.get(i).equals(a.slots()) || !gearGrades.get(i).equals(a.gearGrades())
                    || !worn.get(i).equals(a.equipped()) || targets[i]!=null && a.target()==null) return true;
        }
        return false;
    }

    /** @param i previous index @return whether the last release allowed a directed harmful action */
    private boolean harmfulTarget(int i) {
        return references[i]>0 && recoveries[i]==null && (inspections[i]==null?attitudes[i]!=0:inspections[i].attackable());
    }

    /** Compare one established key against the next issued tick.
     * @param i previous index
     * @param a replacement
     * @param stride last per-step displacement or null
     * @param step new tick
     * @return true only when the receiver will reconstruct the exact row */
    private boolean matches(int i,Actor a,Point stride,long step) {
        long steps=step-tick;
        return Double.compare(steps==0 || stride==null?x[i]:x[i]+stride.x()*steps,a.x())==0
                && Double.compare(steps==0 || stride==null?y[i]:y[i]+stride.y()*steps,a.y())==0
                && Double.compare(heading[i],a.heading())==0
                && Double.compare(Updates.phase(names[i],elapsed[i],steps),a.elapsed())==0
                && actions[i].equals(a.action()) && references[i]==a.reference()
                && observations[i]==a.observation() && attitudes[i]==a.attitude() && forms[i]==a.form()
                && corrections[i]==a.correctionEpoch() && Objects.equals(recoveries[i],a.recovery())
                && services[i]==a.serviceRole() && hints[i]==a.questHint() && questSuppliers[i]==a.questSupplier()
                && animals[i]==a.animal() && Objects.equals(inspections[i],a.inspection())
                && vocations[i].equals(a.vocation()) && slots.get(i).equals(a.slots()) && gearGrades.get(i).equals(a.gearGrades())
                && names[i].equals(a.name()) && worn.get(i).equals(a.equipped())
                && Objects.equals(targets[i],a.target());
    }

    /** One immutable sender transition.
     * @param changed new and corrected rows
     * @param removed absent keys
     * @param strides derived displacements */
    record Transition(List<Actor> changed,List<String> removed,Map<String,Point> strides) {}

    /** Compare exact columns and update displacement in the same pass.
     * @param rows current personal rows
     * @param strides prior offsets, absent after a stationary reuse
     * @param previous step of the previous issued message
     * @param step current simulation time
     * @return ordered replacements, removals and new motion */
    Transition compare(List<Actor> rows,Map<String,Point> strides,long previous,long step) {
        var changed=new ArrayList<Actor>();
        var next=new HashMap<String,Point>();
        Map<String,Integer> index=null;
        int cursor=0;
        for (var actor:rows) {
            int i;
            if (index==null && cursor<x.length && observations[cursor]==actor.observation()
                    && (observations[cursor]!=0 || names[cursor].equals(actor.name()))) i=cursor++;
            else {
                if (index==null) index=remaining(cursor);
                var match=index.remove(actor.key());
                if (match==null) {
                    changed.add(actor);
                    continue;
                }
                i=match;
            }
            var old=strides.isEmpty()?null:strides.get(actor.key());
            if (!matches(i,actor,old,step)) changed.add(actor);
            if (actions[i].equals(actor.action()) && actor.elapsed()>=Updates.phase(names[i],elapsed[i],previous-tick)) {
                var stride=Updates.stride(old,actor.x()-x[i],actor.y()-y[i],step-previous);
                if (stride!=null) next.put(actor.key(),stride);
            }
        }
        if (index==null && cursor<x.length) index=remaining(cursor);
        return new Transition(List.copyOf(changed),index==null?List.of():List.copyOf(index.keySet()),Map.copyOf(next));
    }
}
