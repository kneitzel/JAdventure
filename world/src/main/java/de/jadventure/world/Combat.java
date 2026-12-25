package de.jadventure.world;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import org.jadv.protocol.Point;

/** Individual participations and one uninterrupted group lock across concurrent encounters. */
final class Combat {
    /** Default and optional retaliation behaviour. */
    enum Stance {
        /** Avoid initiating a fight. */
        PASSIVE,
        /** Respond to attack. */
        DEFENSIVE
    }

    /** @param protectedArea no harmful actions in either direction
     * @param allies current group relation
     * @param pvp explicit deployment choice */
    record Policy(Predicate<Point> protectedArea,BiPredicate<UUID,UUID> allies,boolean pvp) {
        /** @param source current source
         * @param target potential target
         * @return whether a new harmful effect may reach this body */
        boolean allows(Body source,Body target) {
            return source.alive() && residual(source,target);
        }

        /** @param source original caster of an existing harmful effect
         * @param target original recipient
         * @return whether that effect may still tick after its caster died */
        boolean residual(Body source,Body target) {
            if (source==target || target.shielded || !target.alive()
                    || protectedArea.test(source.position) || protectedArea.test(target.position)) return false;
            var a=source.responsible();
            var b=target.responsible();
            if (a==b || protectedArea.test(a.position) || protectedArea.test(b.position)) return false;
            return a.hero==null || b.hero==null || pvp && !allies.test(a.hero,b.hero);
        }
    }

    /** Individual opponent deadlines in server ticks. */
    private final Map<Body,Long> opponents=new LinkedHashMap<>();
    /** Stable across recovery and new links. */
    private UUID session;
    /** End of five seconds after last link. */
    private long release;
    /** First step of permitted ordinary logout. */
    private long logout;
    /** Next voluntary stance change. */
    private long switchAt;
    /** Ordinary entrants do not answer automatically. */
    private Stance stance=Stance.PASSIVE;

    /** New out-of-combat state. */
    Combat() {}

    /** @param tick authoritative step
     * @param enemy active threat */
    void engage(long tick,Body enemy) {
        if (session==null) session=UUID.randomUUID();
        opponents.put(enemy,tick+100);
        logout=tick+200;
    }

    /** @param tick current step
     * @param enemy active encounter owner */
    void hold(long tick,Body enemy) {
        if (session==null) session=UUID.randomUUID();
        opponents.put(enemy,tick+100);
    }

    /** @param tick end of one participation
     * @param enemy opponent lost, killed or escaped */
    void end(long tick,Body enemy) {
        if (opponents.remove(enemy)!=null && opponents.isEmpty()) release=tick+100;
    }

    /** @param tick current step
     * @param helped ally who received effective support */
    void assist(long tick,Combat helped) {
        if (helped==this) return;
        for (var enemy:helped.opponents.keySet()) engage(tick,enemy);
    }

    /** @param tick current simulation step */
    void step(long tick) {
        if (session==null) return;
        if (opponents.entrySet().removeIf(e->!e.getKey().alive() || tick>=e.getValue()) && opponents.isEmpty())
            release=tick+100;
        if (opponents.isEmpty() && tick>=release) session=null;
    }

    /** @return combat identity including recovery, or null */
    UUID session() { return session; }

    /** @param tick server step
     * @return whether a normal sign-out is allowed */
    boolean canLeave(long tick) { return session==null || tick>=logout; }

    /** @param tick server step
     * @param next future behaviour */
    void stance(long tick,Stance next) {
        if (tick<switchAt) throw new IllegalArgumentException("Haltungswechsel noch gesperrt");
        stance=next;
        switchAt=tick+20;
    }

    /** @return whether to retaliate when idle */
    boolean defensive() { return stance==Stance.DEFENSIVE; }
}
