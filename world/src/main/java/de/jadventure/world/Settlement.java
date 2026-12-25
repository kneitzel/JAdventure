package de.jadventure.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static de.jadventure.world.Damage.ONE;
import static de.jadventure.world.Damage.scale;

/** Simultaneous health changes for one authoritative step. Internal amounts use Damage.ONE. */
final class Settlement {
    /** @param protector live recipient
     * @param share percentage in basis points
     * @param started activation step */
    record Link(Body protector,int share,long started) {
        /** Reject self-amplifying transfers. */
        Link { if (share<=0 || share>ONE) throw new IllegalArgumentException("Ungültige Übernahme"); }
    }

    /** A remaining capacity belongs to one effect source. */
    static final class Ward {
        /** Original caster. */
        final Body source;
        /** Higher values first. */
        final int priority;
        /** Exclusive step. */
        final long end;
        /** Empty for all types. */
        final Set<String> types;
        /** Live capacity in fixed units. */
        long left;

        /** @param source caster
         * @param priority consumption priority
         * @param end exclusive step
         * @param types eligible types
         * @param units whole health points */
        Ward(Body source,int priority,long end,Set<String> types,int units) {
            if (units<=0) throw new IllegalArgumentException("Ungültiger Schild");
            this.source=source;
            this.priority=priority;
            this.end=end;
            this.types=Set.copyOf(types);
            left=(long)units*ONE;
        }
    }

    /** @param source originator
     * @param target original receiver
     * @param hit mitigated typed result
     * @param drain life steal basis points
     * @param beneficiary recipient of actual drain
     * @param contact optional weapon reaction on actual loss
     * @param residual a pulse from an effect released earlier */
    private record Strike(Body source,Body target,Damage.Hit hit,int drain,Body beneficiary,boolean residual,Runnable contact) {}
    /** @param source healer
     * @param points offered amount */
    private record Offer(Body source,long points) {}
    /** @param source credited participant
     * @param target actual recipient
     * @param kind effect classification
     * @param amount actual amount
     * @param excess uncredited portion
     * @param type actual damage school or empty for support */
    record Credit(Body source,Body target,String kind,long amount,long excess,String type) {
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
    Settlement() {}

    /** @param source attacker
     * @param target original recipient
     * @param hit released damage
     * @param drain life steal basis points */
    void hit(Body source,Body target,Damage.Hit hit,int drain) {
        if (drain<0 || drain>ONE) throw new IllegalArgumentException("Ungültiger Lebensraub");
        if (target.alive()) strikes.add(new Strike(source,target,hit,drain,source,false,null));
    }

    /** @param source physical attacker
     * @param target original receiver
     * @param hit independently defended weapon contact
     * @param drain optional life steal
     * @param actual callback once per weapon, never for a pulse */
    void contact(Body source,Body target,Damage.Hit hit,int drain,Runnable actual) {
        if (target.alive()) strikes.add(new Strike(source,target,hit,drain,source,false,actual));
    }

    /** @param source priest
     * @param target original enemy
     * @param hit independently resolved hit
     * @param beneficiary eligible injured ally
     * @param share percentage in basis points */
    void soul(Body source,Body target,Damage.Hit hit,Body beneficiary,int share) {
        if (target.alive()) strikes.add(new Strike(source,target,hit,share,beneficiary,false,null));
    }

    /** @param source original owner
     * @param target original receiver
     * @param hit pulse of a previously committed effect */
    void residual(Body source,Body target,Damage.Hit hit) {
        if (target.alive()) strikes.add(new Strike(source,target,hit,0,source,true,null));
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
    void heal(Body source,Body target,long points) {
        offer(source,target,scale(points,source.power));
    }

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
     * @return credited loss after absorption and overkill */
    private long absorb(Body source,Body target,String type,long points,long step) {
        if (points<=0 || !target.alive()) return 0;
        var wards=target.wards;
        wards.removeIf(w->w.end<=step || w.left<=0);
        wards.sort(Comparator.comparingInt((Ward w)->w.priority).reversed()
                .thenComparing(w->w.types.isEmpty()).thenComparingLong(w->w.end));
        for (var ward:wards) {
            if (points==0) break;
            if (!ward.types.isEmpty() && !ward.types.contains(type)) continue;
            long used=Math.min(points,ward.left);
            ward.left-=used;
            points-=used;
            credits.add(new Credit(ward.source,target,"absorb",used,0));
        }
        wards.removeIf(w->w.left==0);
        var account=accounts.computeIfAbsent(target,k->new Account());
        long credited=Math.min(points,Math.max(0,target.book.amount("Leben")*10L-account.loss));
        account.loss=Math.addExact(account.loss,points);
        if (points>0) credits.add(new Credit(source,target,"damage",credited,points-credited,type));
        return credited;
    }

    /** @param strike active release
     * @param step current simulation step
     * @param policy live harmful permissions */
    private void apply(Strike strike,long step,Combat.Policy policy) {
        var target=strike.target;
        var link=target.links.stream().filter(l->l.protector!=target && l.protector.alive() && policy.allows(strike.source,l.protector))
                .min(Comparator.comparingInt(Link::share).reversed().thenComparingLong(Link::started)).orElse(null);
        boolean applied=false;
        for (var part:strike.hit.parts()) {
            long effective=scale(part.remaining(),strike.source.power);
            long moved=link==null?0:scale(effective,link.share);
            long loss=absorb(strike.source,target,part.type(),effective-moved,step);
            if (target.reflect>0 && loss>0 && policy.allows(target,strike.source))
                absorb(target,strike.source,part.type(),scale(loss,target.reflect),step);
            if (moved>0) {
                credits.add(new Credit(link.protector,target,"redirect",moved,0));
                loss+=absorb(strike.source,link.protector,part.type(),moved,step);
            }
            var school=strike.source.training;
            var holy=school.paladin;
            if (loss>0 && !strike.residual && part.type().equals("holy") && holy.bridge!=null
                    && school.has("Lichtbrücke",step) && step>=holy.transfer && holy.bridge.alive()
                    && policy.allies().test(strike.source.hero,holy.bridge.hero)
                    && Navigation.distance(strike.source.position,holy.bridge.position)<=15
                    && strike.source.actions.reaches(holy.bridge,new Actions.Weapon("",15,0,1,1,0))) {
                offer(strike.source,holy.bridge,scale(loss,school.level>=50?3500:2500));
                holy.transfer=step+20;
            }
            applied|=loss>0;
            if (loss>0 && strike.drain>0) offer(strike.source,strike.beneficiary,scale(loss,strike.drain));
        }
        if (applied && strike.contact!=null) strike.contact.run();
    }

    /** @param target participant
     * @param account aggregate
     * @param now real time for regeneration delay */
    private void settle(Body target,Account account,long now) {
        long before=target.book.amount("Leben")*10L;
        long remaining=before-account.loss;
        long offered=account.offers.stream().mapToLong(Offer::points).reduce(0,Math::addExact);
        long maximum=target.book.maximum("Leben")*10L;
        long effective=Math.min(offered,Math.subtractExact(maximum,remaining));
        if (offered>0) allocate(target,account.offers,effective,offered);
        long after=Math.clamp(remaining+effective,0L,maximum);
        if ((after+5)/10==0 && target.rescue) {
            target.rescue=false;
            after=ONE;
        }
        int delta=Math.toIntExact((after+5)/10-before/10);
        target.book.adjust("Leben",delta,now);
        if (account.loss>0 && delta>=0) target.book.delay("Leben",now);
        if (!target.alive()) {
            target.actions.cancel();
            target.book.cancel();
            target.path.clear();
            target.target=null;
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
    List<Credit> finish(long step,long now,Combat.Policy policy) {
        for (var strike:strikes) if (strike.residual?policy.residual(strike.source,strike.target)
                :policy.allows(strike.source,strike.target)) apply(strike,step,policy);
        accounts.forEach((body,account)->settle(body,account,now));
        var result=List.copyOf(credits);
        strikes.clear();
        accounts.clear();
        credits.clear();
        return result;
    }
}
