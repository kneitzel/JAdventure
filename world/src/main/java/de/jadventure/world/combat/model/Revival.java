package de.jadventure.world.combat.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;

/** A single life transition under the instance monitor. Only committed facts survive unloading. */
public final class Revival {
    /** Ordered states. */
    public enum Phase {
        /** Living character. */
        ALIVE,
        /** Death in progress. */
        DYING,
        /** Waiting for revival. */
        DEAD,
        /** Revival in progress. */
        REVIVING
    }

    /** @param death open death identity
     * @param accepted most recent successful offer
     * @param weakUntil reduced outgoing power until this UTC time
     * @param safeUntil ordinary return protection deadline */
    public record Saved(UUID death,UUID accepted,long weakUntil,long safeUntil) {}

    /** @param id server-generated choice
     * @param title origin and recovery terms
     * @param point approved destination
     * @param until exclusive expiry in server milliseconds
     * @param route restoration policy */
    public record Offer(UUID id,String title,Point point,long until,Route route) {
        /** @return percentages shown before acceptance */
        public String terms() {
            return "Leben "+route.life+" %, Mana "+route.mana+" %, Ausdauer "+route.stamina+
                    (route==Route.POINT || route==Route.PRAYER?" % · 60 s Schwäche":route==Route.RECALL?" % · 30 s Schwäche":" % · ohne Schwäche");
        }
    }

    /** Resource percentages by recovery path. */
    public enum Route {
        /** Return at the revival point. */
        POINT(50,50,50),
        /** Full temple restoration. */
        TEMPLE(100,100,100),
        /** Basic revival spell. */
        SPELL(30,20,30),
        /** Enhanced revival spell. */
        IMPROVED(60,40,60),
        /** Revival during combat. */
        COMBAT(20,10,20),
        /** Revival through prayer. */
        PRAYER(30,20,30),
        /** Return by recall. */
        RECALL(20,20,20);
        /** Life percentage. */
        final int life;
        /** Mana percentage. */
        final int mana;
        /** Stamina percentage. */
        final int stamina;

        /** @param life life
         * @param mana mana
         * @param stamina stamina */
        Route(int life,int mana,int stamina) {
            this.life=life;
            this.mana=mana;
            this.stamina=stamina;
        }
    }

    /** Current phase. */
    private Phase phase=Phase.ALIVE;
    /** Identity-specific durable state. */
    private Saved saved=new Saved(null,null,0,0);
    /** Earliest regular departure. */
    private long ready;
    /** Offers are transient. */
    private final LinkedHashMap<UUID,Offer> offers=new LinkedHashMap<>();

    /** @param prior previous checkpoint or absent on first entry */
    Revival(Saved prior) {
        if (prior!=null) saved=prior;
        if (saved.death!=null) phase=Phase.DEAD;
    }

    /** @return current transition */
    public Phase phase() { return phase; }
    /** @return persistent facts */
    public Saved saved() { return saved; }

    /** @param now wall time
     * @return true on first fatal settlement */
    public boolean fall(long now) {
        if (phase!=Phase.ALIVE) return false;
        phase=Phase.DYING;
        saved=new Saved(UUID.randomUUID(),null,0,0);
        ready=now+10000;
        offers.clear();
        return true;
    }

    /** End of durable death transition. */
    public void confirmed() {
        if (phase==Phase.DYING) phase=Phase.DEAD;
    }

    /** An offensive action forfeits ordinary protection. */
    public void hostile() {
        if (saved.safeUntil!=0) saved=new Saved(saved.death,saved.accepted,saved.weakUntil,0);
    }

    /** @param now server time
     * @param source verified origin
     * @param point body location
     * @param route cost already committed by issuer
     * @return temporary choice */
    public Offer offer(long now,String source,Point point,Route route) {
        offers.values().removeIf(o->o.until<=now);
        if (phase!=Phase.DEAD || route==Route.POINT || offers.size()>=16)
            throw new IllegalArgumentException("Keine Wiederbelebung möglich");
        var offer=new Offer(UUID.randomUUID(),source,point,now+60000,route);
        offers.put(offer.id,offer);
        return offer;
    }

    /** @param now wall time
     * @return space for another paid offer */
    public boolean space(long now) { return phase==Phase.DEAD && offers.values().stream().filter(o->o.until>now).count()<16; }

    /** @param id offer to decline */
    public void decline(UUID id) { offers.remove(id); }

    /** @param now server clock
     * @param locked current encounter restriction
     * @param fighting in combat
     * @param origin valid level fallback
     * @return eligible choices for this body only */
    public List<Offer> choices(long now,boolean locked,boolean fighting,Point origin) {
        if (phase!=Phase.DEAD) return List.of();
        offers.values().removeIf(o->o.until<=now);
        var choices=new java.util.ArrayList<Offer>();
        if (now>=ready && !locked && !fighting) choices.add(new Offer(saved.death,"Rückkehr zum Levelstart",origin,Long.MAX_VALUE,Route.POINT));
        for (var o:offers.values()) if (!(locked || fighting) || o.route==Route.COMBAT || o.route==Route.RECALL) choices.add(o);
        return List.copyOf(choices);
    }

    /** @param current current ledger
     * @param choice revalidated offer
     * @param now server clock
     * @return tentative restoration, never modify the live body before durable success */
    public Abilities restore(Abilities current,Offer choice,long now) {
        var next=new Abilities(current.save(now,false),now);
        next.getLife().phase=Phase.REVIVING;
        Route route=choice.route;
        String[] keys={"Leben","Mana","Ausdauer"};
        int[] values={route.life,route.mana,route.stamina};
        for (int i=0;i<keys.length;i++) {
            var key=keys[i];
            if (i==1 && !next.primary().equals(key)) {
                if (next.primary().equals("Wut")) next.adjust("Wut",-next.amount("Wut"),now);
                else next.adjust("Kombopunkte",-next.amount("Kombopunkte"),now);
                continue;
            }
            int value=(int)((long)next.maximum(key)*values[i]/100);
            next.adjust(key,Math.max(i==0?1000:0,value)-next.amount(key),now);
        }
        next.getLife().saved=new Saved(null,choice.id,route==Route.POINT || route==Route.PRAYER?now+60000:route==Route.RECALL?now+30000:0,route==Route.POINT?now+3000:0);
        next.getLife().phase=Phase.ALIVE;
        return next;
    }
}
