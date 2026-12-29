package de.jadventure.world.combat;

import de.jadventure.world.combat.model.Damage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static de.jadventure.world.combat.model.Damage.ONE;
import static de.jadventure.world.combat.model.Damage.scale;

/** Simultaneous health changes for one authoritative step. Internal amounts use Damage.ONE. */
public final class Settlement {
    /** @param protector live recipient
     * @param share percentage in basis points
     * @param started activation step */
    public record Link(Body protector,int share,long started) {
        /** Reject self-amplifying transfers. */
        public Link { if (share<=0 || share>ONE) throw new IllegalArgumentException("Ungültige Übernahme"); }
    }

    /** A remaining capacity belongs to one effect source. */
    public static final class Ward {
        /** Original caster. */
        @lombok.Getter
        private final Body source;
        /** Higher values first. */
        @lombok.Getter
        private final int priority;
        /** Exclusive step. */
        @lombok.Getter
        private final long end;
        /** Empty for all types. */
        @lombok.Getter
        private final Set<String> types;
        /** Live capacity in fixed units. */
        @lombok.Getter
        private long left;

        /** @param source caster
         * @param priority consumption priority
         * @param end exclusive step
         * @param types eligible types
         * @param units whole health points */
        public Ward(Body source,int priority,long end,Set<String> types,int units) {
            this(source,priority,end,types,(long)units*ONE);
        }

        /** @param source original caster @param priority absorption priority
         * @param end exclusive step @param types eligible types @param capacity remaining fixed-point units */
        private Ward(Body source,int priority,long end,Set<String> types,long capacity) {
            if (capacity<=0) throw new IllegalArgumentException("Ungültiger Schild");
            this.source=source;
            this.priority=priority;
            this.end=end;
            this.types=Set.copyOf(types);
            left=capacity;
        }

        /** Restore the exact unused fraction across a level transition.
         * @param source arriving owner @param priority absorption priority @param end exclusive step
         * @param types eligible damage types @param remaining unspent fixed-point capacity
         * @return restored protection */
        public static Ward restore(Body source,int priority,long end,Set<String> types,long remaining) {
            return new Ward(source,priority,end,types,remaining);
        }

        /** @param damage pending damage in fixed-point units
         * @return credited absorption, never exceeding this shield */
        long absorb(long damage) {
            if (damage<0) throw new IllegalArgumentException("Negativer Schaden");
            long used=Math.min(damage,left);
            left-=used;
            return used;
        }
    }

    /** @param source originator
     * @param target original receiver
     * @param hit mitigated typed result
     * @param drain life steal basis points
     * @param beneficiary recipient of actual drain
     * @param residual a pulse from an effect released earlier
     * @param contact optional weapon reaction on actual loss
     * @param appliedPower frozen power for an independent attached pulse, null for a current source */
    private record Strike(Body source,Body target,Damage.Hit hit,int drain,Body beneficiary,boolean residual,Runnable contact,
                          Integer appliedPower) {
        /** @return whether the application is bound to the receiver rather than its original source */
        boolean attached() { return appliedPower!=null; }
        /** @return whether this previously applied effect consists entirely of poison */
        boolean poison() {
            return residual && !hit.parts().isEmpty() && hit.parts().stream().allMatch(part->part.type().equals("poison"));
        }
    }
    /** @param source healer
     * @param points offered amount */
    private record Offer(Body source,long points) {}
    /** @param source credited participant
     * @param target actual recipient
     * @param kind effect classification
     * @param amount actual amount
     * @param excess uncredited portion
     * @param type actual damage school or empty for support
     * @param attached damage from a previously committed receiver-bound effect */
    public record Credit(Body source,Body target,String kind,long amount,long excess,String type,boolean attached) {
        /** @param source actor @param target recipient @param kind event @param amount actual effect
         * @param excess unused amount @param type damage school */
        Credit(Body source,Body target,String kind,long amount,long excess,String type) {
            this(source,target,kind,amount,excess,type,false);
        }

        /** @param source actor
         * @param target recipient
         * @param kind event
         * @param amount actual amount
         * @param excess unused amount */
        Credit(Body source,Body target,String kind,long amount,long excess) { this(source,target,kind,amount,excess,""); }
    }
    /** Per-recipient ledger before any death decision. */
    private static final class Account {
        /** Uncapped incoming damage. */
        long loss;
        /** Offered healing. */
        final List<Offer> offers=new ArrayList<>();
        /** Empty account. */
        Account() {}
    }

    /** Deterministic order from server action sequence. */
    private final List<Strike> strikes=new ArrayList<>();
    /** Insertion order also resolves exact ties. */
    private final Map<Body,Account> accounts=new LinkedHashMap<>();
    /** Tick-local credits. */
    private final List<Credit> credits=new ArrayList<>();

    /** Empty step. */
    public Settlement() {}

    /** @param source attacker
     * @param target original recipient
     * @param hit released damage
     * @param drain life steal basis points */
    public void hit(Body source,Body target,Damage.Hit hit,int drain) {
        if (drain<0 || drain>ONE) throw new IllegalArgumentException("Ungültiger Lebensraub");
        if (target.alive()) strikes.add(new Strike(source,target,hit,drain,source,false,null,null));
    }

    /** @param source physical attacker
     * @param target original receiver
     * @param hit independently defended weapon contact
     * @param drain optional life steal
     * @param actual callback once per weapon, never for a pulse */
    public void contact(Body source,Body target,Damage.Hit hit,int drain,Runnable actual) {
        if (target.alive()) strikes.add(new Strike(source,target,hit,drain,source,false,actual,null));
    }

    /** @param source priest
     * @param target original enemy
     * @param hit independently resolved hit
     * @param beneficiary eligible injured ally
     * @param share percentage in basis points */
    public void soul(Body source,Body target,Damage.Hit hit,Body beneficiary,int share) {
        if (target.alive()) strikes.add(new Strike(source,target,hit,share,beneficiary,false,null,null));
    }

    /** @param source original owner
     * @param target original receiver
     * @param hit pulse of a previously committed effect */
    public void residual(Body source,Body target,Damage.Hit hit) {
        if (target.alive()) strikes.add(new Strike(source,target,hit,0,source,true,null,null));
    }

    /** Queue a committed effect without taking a new spatial or weapon action.
     * @param source current original actor if present, otherwise the recipient itself for attribution only
     * @param target actual recipient
     * @param hit independently resolved damage
     * @param appliedPower outgoing power fixed at application */
    public void attached(Body source,Body target,Damage.Hit hit,int appliedPower) {
        if (target.alive()) strikes.add(new Strike(source,target,hit,0,source,true,null,appliedPower));
    }

    /** @param base whole healing
     * @param wisdom current value
     * @param factor attribute basis points
     * @param outgoing outgoing multiplier
     * @param incoming incoming multiplier
     * @param critical explicitly permitted critical result
     * @return fixed offered amount */
    static long healing(int base,int wisdom,int factor,int outgoing,int incoming,boolean critical) {
        long raw=Math.addExact((long)base*ONE,(long)wisdom*factor);
        long value=scale(scale(Math.max(0,raw),outgoing),incoming);
        return critical?scale(value,15000):value;
    }

    /** @param source credited healer
     * @param target living recipient
     * @param points fixed offered amount */
    public void heal(Body source,Body target,long points) {
        offer(source,target,scale(points,source.getPower()));
    }

    /** @param target receiving figure @param points committed personal renewal after applied power */
    public void personalHeal(Body target,long points) { offer(target,target,points); }

    /** @param source credited healer
     * @param target intended recipient
     * @param points amount after all power adjustments */
    private void offer(Body source,Body target,long points) {
        if (points>0 && target.alive()) accounts.computeIfAbsent(target,k->new Account()).offers.add(new Offer(source,points));
    }

    /** @param source original attacker
     * @param target actual recipient
     * @param type damage type
     * @param points amount after any transfer
     * @param step current simulation time
     * @param attached whether this damage continues an existing receiver-bound effect
     * @return credited loss after absorption and overkill */
    private long absorb(Body source,Body target,String type,long points,long step,boolean attached) {
        if (points<=0 || !target.alive()) return 0;
        var wards=target.getWards();
        wards.removeIf(w->w.getEnd()<=step || w.getLeft()<=0);
        wards.sort(Comparator.comparingInt((Ward w)->w.getPriority()).reversed()
                .thenComparing(w->w.getTypes().isEmpty()).thenComparingLong(w->w.getEnd()));
        for (var ward:wards) {
            if (points==0) break;
            if (!ward.getTypes().isEmpty() && !ward.getTypes().contains(type)) continue;
            long used=ward.absorb(points);
            points-=used;
            credits.add(new Credit(ward.getSource(),target,"absorb",used,0));
        }
        wards.removeIf(w->w.getLeft()==0);
        var account=accounts.computeIfAbsent(target,k->new Account());
        long credited=Math.min(points,Math.max(0,target.getBook().amount("Leben")*10L-account.loss));
        account.loss=Math.addExact(account.loss,points);
        if (points>0) credits.add(new Credit(source,target,"damage",credited,points-credited,type,attached));
        return credited;
    }

    /** @param strike active release
     * @param step current simulation step
     * @param policy live harmful permissions */
    private void apply(Strike strike,long step,Combat.Policy policy) {
        var target=strike.target;
        var link=strike.attached()?null:target.getLinks().stream().filter(l->l.protector!=target && l.protector.alive() && policy.allows(strike.source,l.protector))
                .min(Comparator.comparingInt(Link::share).reversed().thenComparingLong(Link::started)).orElse(null);
        boolean applied=false;
        for (var part:strike.hit.parts()) {
            long effective=scale(part.remaining(),strike.attached()?strike.appliedPower:strike.source.getPower());
            long moved=link==null?0:scale(effective,link.share);
            long loss=absorb(strike.source,target,part.type(),effective-moved,step,strike.attached());
            if (!strike.attached() && target.getReflect()>0 && loss>0 && policy.allows(target,strike.source))
                absorb(target,strike.source,part.type(),scale(loss,target.getReflect()),step,false);
            if (moved>0) {
                credits.add(new Credit(link.protector,target,"redirect",moved,0));
                loss+=absorb(strike.source,link.protector,part.type(),moved,step,false);
            }
            if (loss>0 && !strike.residual && part.type().equals("holy"))
                strike.source.holyHit(loss,step,policy,(recipient,amount)->offer(strike.source,recipient,amount));
            applied|=loss>0;
            if (loss>0 && strike.drain>0) offer(strike.source,strike.beneficiary,scale(loss,strike.drain));
        }
        if (applied && strike.contact!=null) strike.contact.run();
    }

    /** @param target participant
     * @param account aggregate
     * @param now real time for regeneration delay */
    private void settle(Body target,Account account,long now) {
        long before=target.getBook().amount("Leben")*10L;
        long remaining=before-account.loss;
        long offered=account.offers.stream().mapToLong(Offer::points).reduce(0,Math::addExact);
        long maximum=target.getBook().maximum("Leben")*10L;
        long effective=Math.min(offered,Math.subtractExact(maximum,remaining));
        if (offered>0) allocate(target,account.offers,effective,offered);
        long after=Math.clamp(remaining+effective,0L,maximum);
        if ((after+5)/10==0 && target.isRescue()) {
            target.setRescue(false);
            after=ONE;
        }
        int delta=Math.toIntExact((after+5)/10-before/10);
        target.getBook().adjust("Leben",delta,now);
        if (account.loss>0 && delta>=0) target.getBook().delay("Leben",now);
        if (!target.alive()) {
            target.getActions().cancel();
            target.getBook().cancel();
            target.getPath().clear();
            target.setTarget(null);
        }
    }

    /** @param target healed body
     * @param offers ordered offers
     * @param effective usable healing
     * @param total offered amount */
    private void allocate(Body target,List<Offer> offers,long effective,long total) {
        long unit=effective%ONE==0 && offers.stream().allMatch(o->o.points%ONE==0)?ONE:1;
        var denominator=java.math.BigInteger.valueOf(total);
        long[] shares=new long[offers.size()];
        long[] rest=new long[offers.size()];
        var order=new ArrayList<Integer>();
        long left=effective/unit;
        for (int i=0;i<offers.size();i++) {
            var ratio=java.math.BigInteger.valueOf(offers.get(i).points)
                    .multiply(java.math.BigInteger.valueOf(effective/unit)).divideAndRemainder(denominator);
            shares[i]=ratio[0].longValueExact();
            rest[i]=ratio[1].longValueExact();
            left-=shares[i];
            order.add(i);
        }
        order.sort(Comparator.comparingLong((Integer i)->rest[i]).reversed());
        for (int i=0;i<left;i++) shares[order.get(i)]++;
        for (int i=0;i<shares.length;i++) {
            var offer=offers.get(i);
            credits.add(new Credit(offer.source,target,"heal",shares[i]*unit,offer.points-shares[i]*unit));
        }
    }

    /** Withdraw effects queued during this step against or by an abandoning NPC.
     * @param body incarnation entering protected return */
    public void withdraw(Body body) {
        strikes.removeIf(strike->strike.target==body
                || !strike.attached() && (strike.source==body || strike.beneficiary==body));
        accounts.remove(body);
        for (var account:accounts.values()) account.offers.removeIf(offer->offer.source==body);
    }

    /** @param step server tick
     * @param now UTC milliseconds
     * @return attributed effects in deterministic order */
    List<Credit> finish(long step,long now) {
        return finish(step,now,new Combat.Policy(p->false,(a,b)->false,false));
    }

    /** @param step current simulation time
     * @param now real milliseconds
     * @param policy live relation and area check
     * @return credits after rechecking current permissions */
    public List<Credit> finish(long step,long now,Combat.Policy policy) {
        for (var strike:strikes) {
            boolean applies=strike.attached()?policy.personalResidual(strike.target)
                    :strike.residual?policy.residual(strike.source,strike.target,strike.poison())
                    :policy.allows(strike.source,strike.target);
            if (applies) apply(strike,step,policy);
        }
        accounts.forEach((body,account)->settle(body,account,now));
        var result=List.copyOf(credits);
        strikes.clear();
        accounts.clear();
        credits.clear();
        return result;
    }
}
