package de.jadventure.world.combat;

import de.jadventure.world.combat.model.CombatAftermath;
import de.jadventure.world.movement.SettlementProtection;
import de.jadventure.world.simulation.model.TurnPhase;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import org.jadv.protocol.terrain.Point;

/** Individual participations and one uninterrupted group lock across concurrent encounters. */
public final class Combat {
    /** Default and optional retaliation behaviour. */
    public enum Stance {
        /** Avoid initiating a fight. */
        PASSIVE,
        /** Respond to attack. */
        DEFENSIVE
    }

    /** @param protectedArea existing protected endpoints
     * @param allies current group relation
     * @param pvp explicit deployment choice
     * @param settlement authored protected area and its boundary
     * @param encounter authorization for new contact with a placed participant */
    public record Policy(Predicate<Point> protectedArea,BiPredicate<UUID,UUID> allies,boolean pvp,
                  SettlementProtection settlement,BiPredicate<Body,Body> encounter) {
        /** @param protectedArea existing protected endpoints
         * @param allies current group relation
         * @param pvp explicit deployment choice */
        public Policy(Predicate<Point> protectedArea,BiPredicate<UUID,UUID> allies,boolean pvp) {
            this(protectedArea,allies,pvp,SettlementProtection.NONE);
        }

        /** @param protectedArea legacy protection @param allies group relation @param pvp deployment rule
         * @param settlement authored protection */
        Policy(Predicate<Point> protectedArea,BiPredicate<UUID,UUID> allies,boolean pvp,SettlementProtection settlement) {
            this(protectedArea,allies,pvp,settlement,(source,target)->true);
        }

        /** @param point authoritative position
         * @return whether the character is in an existing or authored protected area */
        public boolean protectedAt(Point point) { return protectedArea.test(point) || settlement.contains(point); }

        /** @param source acting position
         * @param target affected position
         * @return whether the action stays outside authored protection */
        public boolean settlementAllows(Point source,Point target) {
            return !settlement.crosses(source,target,0);
        }

        /** @param source acting body
         * @param target affected body
         * @return whether their positions and those of their owners permit hostility */
        public boolean settlementAllows(Body source,Body target) {
            var a=source.responsible();
            var b=target.responsible();
            return settlementAllows(source.getPosition(),target.getPosition())
                    && (a==source && b==target || settlementAllows(a.getPosition(),b.getPosition())) && encounter.test(source,target);
        }

        /** @param actor actual body
         * @return whether the body and its responsible actor are both outside the settlement */
        public boolean outsideSettlement(Body actor) {
            return !settlement.contains(actor.getPosition()) && (actor==actor.responsible()
                    || !settlement.contains(actor.responsible().getPosition()));
        }

        /** @param source pursuing actor
         * @param target potential target
         * @return whether a pursuit may continue outside the settlement */
        public boolean tracks(Body source,Body target) {
            return source.alive() && eligible(source,target) && outsideSettlement(source) && outsideSettlement(target)
                    && encounter.test(source,target);
        }

        /** @param source current source
         * @param target potential target
         * @return whether a new harmful effect may reach this body */
        public boolean allows(Body source,Body target) {
            return source.alive() && residual(source,target);
        }

        /** @param source original caster of an existing harmful effect
         * @param target original recipient
         * @return whether that effect may still tick after its caster died */
        public boolean residual(Body source,Body target) {
            return residual(source,target,false);
        }

        /** @param source original caster of an existing harmful effect
         * @param target original recipient
         * @param poison effect is an individually applied periodic poison
         * @return whether the established effect may still tick */
        boolean residual(Body source,Body target,boolean poison) {
            return eligible(source,target) && (poison || settlementAllows(source,target));
        }

        /** @param target body with a previously committed independent effect
         * @return whether the living recipient can still receive the periodic application */
        public boolean personalResidual(Body target) {
            return target.alive() && !target.returning() && !target.isShielded()
                    && !target.combatProtected();
        }

        /** @param source attacker or original effect owner
         * @param target intended recipient
         * @return whether the existing rules, including shields, permit this relationship */
        private boolean eligible(Body source,Body target) {
            if (source==target || source.returning() || target.returning() || target.isShielded() || !target.alive()
                    || source.combatProtected() || target.combatProtected()
                    || protectedArea.test(source.getPosition()) || protectedArea.test(target.getPosition())) return false;
            var a=source.responsible();
            var b=target.responsible();
            if (a==b || protectedArea.test(a.getPosition()) || protectedArea.test(b.getPosition())) return false;
            return a.getHero()==null || b.getHero()==null || pvp && !allies.test(a.getHero(),b.getHero());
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
    public Combat() {}

    /** Clear this NPC's encounter and its own combat deadlines. */
    public void reset() {
        opponents.clear();
        session=null;
        release=logout=switchAt=0;
    }

    /** @param tick current step @param enemy one exact opponent @return whether that link is still active */
    public boolean linked(long tick,Body enemy) {
        return enemy.alive() && tick<opponents.getOrDefault(enemy,0L);
    }

    /** @param tick source step @return passive aftermath without any spatial opponent links */
    public CombatAftermath aftermath(long tick) {
        long remaining=session==null?0:active(tick)?100:Math.max(0,release-tick);
        if (remaining==0) return new CombatAftermath(null,0,0);
        return new CombatAftermath(session,remaining*TurnPhase.STEP_MILLIS,Math.max(0,logout-tick)*TurnPhase.STEP_MILLIS);
    }

    /** @param tick destination step @param aftermath confirmed personal timers */
    public void arrive(long tick,CombatAftermath aftermath) {
        opponents.clear();
        session=aftermath.session();
        release=tick+Math.ceilDiv(aftermath.releaseMillis(),TurnPhase.STEP_MILLIS);
        logout=tick+Math.ceilDiv(aftermath.logoutMillis(),TurnPhase.STEP_MILLIS);
    }

    /** @param tick step when an actual independent damage pulse landed */
    public void followUp(long tick) {
        if (session==null) session=UUID.randomUUID();
        release=Math.max(release,tick+100);
        logout=Math.max(logout,tick+100);
    }

    /** @param tick authoritative step
     * @param enemy active threat */
    public void engage(long tick,Body enemy) {
        if (session==null) session=UUID.randomUUID();
        opponents.put(enemy,tick+100);
        logout=tick+200;
    }

    /** @param tick current step
     * @param enemy active encounter owner */
    public void hold(long tick,Body enemy) {
        if (session==null) session=UUID.randomUUID();
        opponents.put(enemy,tick+100);
    }

    /** @param tick end of one participation
     * @param enemy opponent lost, killed or escaped */
    public void end(long tick,Body enemy) {
        if (opponents.remove(enemy)!=null && opponents.isEmpty()) release=tick+100;
    }

    /** @param tick current simulation step
     * @param blocked selects opponents separated by new protection */
    public void revoke(long tick,Predicate<Body> blocked) {
        if (opponents.keySet().removeIf(blocked) && opponents.isEmpty()) release=tick+100;
    }

    /** @param tick current step
     * @param helped ally who received effective support */
    void assist(long tick,Combat helped) {
        assist(tick,helped,body->true);
    }

    /** @param tick current step
     * @param helped ally who received effective support
     * @param permits whether this actor may join the fight against that enemy */
    public void assist(long tick,Combat helped,Predicate<Body> permits) {
        if (helped==this) return;
        for (var enemy:helped.opponents.keySet()) if (permits.test(enemy)) engage(tick,enemy);
    }

    /** @param tick current simulation step */
    public void step(long tick) {
        if (session==null) return;
        if (opponents.entrySet().removeIf(e->!e.getKey().alive() || tick>=e.getValue()) && opponents.isEmpty())
            release=tick+100;
        if (opponents.isEmpty() && tick>=release) session=null;
    }

    /** @return combat identity including recovery, or null */
    public UUID session() { return session; }

    /** @param tick current step
     * @return whether the participant still has a living active opponent */
    public boolean active(long tick) {
        return opponents.entrySet().stream().anyMatch(link->link.getKey().alive() && tick<link.getValue());
    }

    /** @param tick server step
     * @return whether a normal sign-out is allowed */
    public boolean canLeave(long tick) { return session==null || tick>=logout; }

    /** @param tick server step
     * @param next future behaviour */
    public void stance(long tick,Stance next) {
        if (tick<switchAt) throw new IllegalArgumentException("Haltungswechsel noch gesperrt");
        stance=next;
        switchAt=tick+20;
    }

    /** @return whether to retaliate when idle */
    public boolean defensive() { return stance==Stance.DEFENSIVE; }
}
