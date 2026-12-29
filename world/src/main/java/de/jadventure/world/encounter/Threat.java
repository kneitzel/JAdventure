package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.movement.Navigation;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import org.jadv.protocol.terrain.Point;

/** Current enemies only. No observation history survives removal of a combat link. */
public final class Threat {
    /** One active relationship. */
    private static final class Entry {
        /** Threat units, scaled like damage. */
        long value;
        /** Last step of usable contact. */
        long contact;
        /** Remember the first observation.
         * @param tick step of first contact */
        Entry(long tick) { contact=tick; }
    }

    /** Observation without source identity or coordinates.
     * @param intensity strength of the noise
     * @param expires end of the observation in world steps */
    record Sound(int intensity,long expires) {}

    /** @param receiver alert recipient
     * @param depth forwarding distance */
    private record Alert(Npc receiver,int depth) {}

    /** Owner of this list. */
    private final Npc npc;
    /** Fixed anchor for pursuit. */
    private Point home;
    /** Stable insertion order. */
    private final Map<Body,Entry> enemies=new LinkedHashMap<>();
    /** Selected opponent. */
    private Body selected;
    /** Only the last accepted taunt can be active. */
    private Body forced;
    /** Exclusive expiry. */
    private long release;
    /** Alarm without a target. */
    private long alertUntil;
    /** Returning to the original patrol origin. */
    @lombok.Getter @lombok.Setter
    private boolean returning;

    /** @param npc observing actor */
    public Threat(Npc npc) { this.npc=npc; home=npc.getPosition(); }

    /** @param point new placement after an explicit relocation */
    public void anchor(Point point) {
        enemies.clear();
        selected=forced=null;
        home=point;
        returning=false;
        npc.getPath().clear();
        npc.getActions().cancel();
    }

    /** @param sound anonymous sound
     * @param tick receipt step */
    void hear(Sound sound,long tick) {
        if (sound.intensity>0 && sound.expires>tick) alertUntil=Math.max(alertUntil,sound.expires);
    }

    /** @param tick current step
     * @return whether attention is temporarily raised */
    boolean alert(long tick) { return tick<alertUntil; }

    /** @return whether pursuit or return needs simulation */
    public boolean busy() { return !enemies.isEmpty() || returning; }

    /** @return return destination */
    public Point home() { return home; }

    /** @param enemy active combatant
     * @return current threat or zero */
    public long amount(Body enemy) {
        var entry=enemies.get(enemy);
        return entry==null?0:entry.value;
    }

    /** @param enemy current contributor
     * @return whether the entry was reduced without cancelling a forced target */
    public boolean feint(Body enemy) {
        var entry=enemies.get(enemy);
        if (entry==null) return false;
        entry.value-=Math.ceilDiv(entry.value,4);
        return true;
    }

    /** @param enemy target leaving the instance */
    public void forget(Body enemy) {
        if (enemies.remove(enemy)==null) return;
        if (forced==enemy) forced=null;
        if (selected==enemy) selected=null;
        if (npc.getActions().target()==enemy) npc.getActions().cancel();
        if (enemies.isEmpty()) {
            release=alertUntil=0;
            returning=true;
            npc.getActions().cancel();
            npc.getPath().clear();
            npc.lostOpponents();
        }
    }

    /** @param blocked opponents now separated from this NPC by protected ground */
    public void revoke(Predicate<Body> blocked) {
        for (var enemy:List.copyOf(enemies.keySet())) if (blocked.test(enemy)) forget(enemy);
    }

    /** @param enemy recognised opponent
     * @param amount added threat
     * @param tick event step */
    public void add(Body enemy,long amount,long tick) {
        if (amount<=0 || enemy==npc || !enemy.alive() || npc.returning()) return;
        if (enemies.isEmpty()) npc.getPath().clear();
        returning=false;
        var entry=enemies.computeIfAbsent(enemy,k->new Entry(tick));
        entry.value=Math.addExact(entry.value,amount);
    }

    /** @param enemy permitted provocateur
     * @param tick accepted step
     * @param duration full allowed steps, zero means immune
     * @return whether the taunt was applied */
    public boolean provoke(Body enemy,long tick,int duration) {
        if (duration<=0 || enemy==npc || !enemy.alive() || !npc.alive() || npc.returning()) return false;
        long max=enemies.values().stream().mapToLong(e->e.value).max().orElse(1);
        add(enemy,Math.max(1,max)-amount(enemy),tick);
        release=forced==enemy?Math.max(release,tick+duration):tick+duration;
        forced=enemy;
        return true;
    }

    /** @param source healer or protector
     * @param actual effective amount only
     * @param informed distinct informed opponents
     * @param tick current step */
    public static void support(Body source,long actual,List<Npc> informed,long tick) {
        if (actual<=0) return;
        var unique=informed.stream().distinct().toList();
        if (unique.isEmpty()) return;
        long threat=actual/2;
        for (int i=0;i<unique.size();i++)
            unique.get(i).getThreat().add(source,threat/unique.size()+(i<threat%unique.size()?1:0),tick);
    }

    /** @param tick current step
     * @param visible personal observation
     * @param accessible valid ability or reachable position
     * @return selected opponent or null */
    Body choose(long tick,Predicate<Body> visible,Predicate<Body> accessible) {
        return choose(tick,visible,accessible,enemy->true);
    }

    /** @param tick current step
     * @param visible personal observation
     * @param accessible valid ability or reachable position
     * @param mayAcquire whether an opponent can be newly selected
     * @return selected opponent or null */
    public Body choose(long tick,Predicate<Body> visible,Predicate<Body> accessible,Predicate<Body> mayAcquire) {
        return choose(tick,visible,accessible,mayAcquire,60);
    }

    /** @param tick current step
     * @param visible personal observation
     * @param accessible valid ability or reachable position
     * @param mayAcquire whether an opponent can be newly selected
     * @param chase maximum distance from the home in metres
     * @return selected opponent or null */
    public Body choose(long tick,Predicate<Body> visible,Predicate<Body> accessible,Predicate<Body> mayAcquire,double chase) {
        if (tick>=release) forced=null;
        var choices=new ArrayList<Body>();
        for (var enemy:List.copyOf(enemies.keySet())) {
            var entry=enemies.get(enemy);
            if (!enemy.alive() || !npc.alive() || Navigation.distance(npc.getPosition(),home)>chase
                    || npc instanceof ResidentNpc && Navigation.distance(enemy.getPosition(),home)>chase) {
                forget(enemy);
            } else if (visible.test(enemy) && accessible.test(enemy) && Navigation.distance(enemy.getPosition(),home)<=chase) {
                entry.contact=tick;
                if (enemy==selected || mayAcquire.test(enemy)) choices.add(enemy);
            } else if (tick-entry.contact>=100) forget(enemy);
        }
        if (choices.isEmpty()) return null;
        if (choices.contains(forced)) return selected=forced;
        Body best=choices.contains(selected)?selected:null;
        for (var candidate:choices) {
            if (best==null || amount(candidate)>amount(best)
                    || amount(candidate)==amount(best) && best!=selected
                    && Navigation.distance(npc.getPosition(),candidate.getPosition())<Navigation.distance(npc.getPosition(),best.getPosition()))
                best=candidate;
        }
        if (selected!=best && choices.contains(selected)) {
            int threshold=Navigation.distance(npc.getPosition(),best.getPosition())<=npc.getRadius()+best.getRadius()+3?110:130;
            // Compare the required increase without multiplying either total.
            long current=amount(selected);
            int extra=threshold-100;
            long increase=current/100*extra+Math.ceilDiv(current%100*extra,100);
            if (amount(best)-current<increase) return selected;
        }
        return selected=best;
    }

    /** @param victim attacked NPC
     * @param enemy attacker
     * @param neighbours nearby NPCs in stable order
     * @param canHelp independent permission and perception
     * @param tick attacked step
     * @param depth maximum allowed hops
     * @return number of informed neighbours without repeated alerts */
    public static int signal(Npc victim,Body enemy,List<Npc> neighbours,BiPredicate<Npc,Body> canHelp,long tick,int depth) {
        var seen=new HashSet<Npc>();
        var pending=new ArrayDeque<Alert>();
        seen.add(victim);
        pending.add(new Alert(victim,0));
        while (!pending.isEmpty()) {
            var call=pending.remove();
            if (call.depth>=Math.min(4,depth)) continue;
            for (var other:neighbours) {
                if (Navigation.distance(call.receiver.getPosition(),other.getPosition())>12 || !seen.add(other)) continue;
                other.getThreat().hear(new Sound(1,tick+40),tick);
                if (other.alive() && canHelp.test(other,enemy)) {
                    other.getThreat().add(enemy,Damage.ONE,tick);
                    pending.add(new Alert(other,call.depth+1));
                }
            }
        }
        return seen.size()-1;
    }
}
