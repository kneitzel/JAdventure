package de.jadventure.world.combat;

import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.movement.Navigation;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import org.jadv.protocol.terrain.Point;

/** Spell channel for a single body. Projectiles have no scheduled second impact. */
@lombok.RequiredArgsConstructor
public final class Spells {
    /** Explicit targeting modes. */
    public enum Shape {
        /** Single projectile. */
        BOLT,
        /** Area around a point. */
        CIRCLE,
        /** Successive jumps. */
        CHAIN,
        /** Spirit spell. */
        SPIRIT
    }

    /** @param key exact source and rank
     * @param school category for selective lockout
     * @param shape recipient selection
     * @param prepare windup ticks
     * @param pulses one or more paid applications
     * @param interval ticks between pulses
     * @param maximum maximum recipients per pulse
     * @param range cast reach
     * @param radius hop length or area radius
     * @param power whole base potency
     * @param verbal subject to silence */
    public record Definition(String key,String school,Shape shape,int prepare,int pulses,int interval,
                      int maximum,double range,double radius,int power,boolean verbal) {
        /** Validate bounded per-step work. */
        public Definition {
            if (key.isBlank() || school.isBlank() || prepare<0 || pulses<1 || pulses>1200 || interval<1
                    || maximum<1 || maximum>256 || !Double.isFinite(range+radius) || range<0 || radius<0 || power<=0)
                throw new IllegalArgumentException("Ungültige Zauberdefinition");
        }
    }

    /** @param caster originator
     * @param recipient independently approved receiver
     * @param school damage type
     * @param power fixed strength */
    public record Application(Body caster,Body recipient,String school,long power) {}

    /** Body holding this channel. */
    private final Body owner;
    /** Per-school deadlines. */
    private final Map<String,Long> locked=new HashMap<>();
    /** Active definition or null. */
    private Definition spell;
    /** Original recipient. */
    private Body target;
    /** Centre of the chosen area. */
    private Point centre;
    /** Initial position for movement interrupts. */
    private Point origin;
    /** Current pulse reservation identity. */
    private UUID request;
    /** First tick for this pulse. */
    private long due;
    /** Remaining paid applications. */
    private int remaining;
    /** Earliest next active spell. */
    private long ready;
    /** Global verbal restriction. */
    private long silence;
    /** Single active companion. */
    private Body spirit;
    /** Exclusive expiry step of the current companion. */
    @lombok.Getter
    private long companionEnd;

    /** @return whether the spell channel is occupied */
    public boolean active() { return spell!=null; }

    /** @param tick current step
     * @return existing spirit while its owner and lifetime permit */
    public Body companion(long tick) {
        if (spirit!=null && (!owner.alive() || !spirit.alive() || tick>=companionEnd)) spirit=null;
        return spirit;
    }

    /** @param school selected category, empty for global silence
     * @param until exclusive step */
    public void interrupt(String school,long until) {
        if (school.isEmpty()) silence=Math.max(silence,until);
        else locked.merge(school,until,Math::max);
        if (spell!=null && (school.isEmpty()?spell.verbal:school.equals(spell.school))) cancel();
    }

    /** @param key selected school
     * @param tick current step
     * @return remaining restriction in milliseconds */
    public long locked(String key,long tick) { return 50*Math.max(0,Math.max(silence,locked.getOrDefault(key,0L))-tick); }

    /** @return current interruptible school or empty */
    public String casting() { return spell==null?"":spell.school; }

    /** @param tick current step
     * @return whether the shared recovery gate still applies */
    public boolean recovering(long tick) { return tick<ready; }

    /** Remove hostile interrupts and outstanding casts while preserving a spent recovery timer. */
    public void cleanse() {
        cancel();
        locked.clear();
        silence=0;
    }

    /** Reset a returned NPC's cast and temporary combat deadlines. */
    public void reset() {
        cleanse();
        ready=0;
    }

    /** Cancel only this channel's reservation. */
    public void cancel() {
        if (ownsReservation()) owner.getBook().cancel();
        spell=null;
        target=null;
    }

    /**
     * Drops references to a departed target before another incarnation can arrive.
     * @param retired actor removed from this simulation
     */
    public void forget(Body retired) {
        if (target==retired) cancel();
    }

    /** @return whether the pending debit still belongs to this spell */
    private boolean ownsReservation() {
        var cast=owner.getBook().pending();
        return spell!=null && cast!=null && cast.request().equals(request) && cast.grant().key().equals(spell.key);
    }

    /** @param id verified unique request
     * @param def trusted definition
     * @param original single target or anchor
     * @param tick current step
     * @param now real milliseconds */
    public void start(UUID id,Definition def,Body original,long tick,long now) {
        if (!owner.alive() || !original.alive() || active() || owner.getActions().busy() || tick<ready
                || def.verbal && tick<silence || locked.getOrDefault(def.school,0L)>tick
                || def.shape==Shape.SPIRIT && companion(tick)!=null)
            throw new IllegalArgumentException("Zauber gesperrt");
        owner.getBook().prepare(id,def.key,now,tick+def.prepare);
        spell=def;
        origin=owner.getPosition();
        target=original;
        centre=original.getPosition();
        due=tick+def.prepare;
        remaining=def.pulses;
        request=id;
    }

    /** @param from authorised origin
     * @param to endpoint
     * @param range maximum centre separation
     * @return physical access without interception by other actors */
    private boolean clear(Point from,Point to,double range) {
        return new Navigation(owner.getGeometry(),0,List.of()).reached(from,to,range);
    }

    /** @param tick current step
     * @param now current UTC time
     * @param candidates nearby bodies in stable order
     * @param permitted per-recipient safety and visibility
     * @return already decided effects for this step */
    public List<Application> step(long tick,long now,List<Body> candidates,BiPredicate<Body,Body> permitted) {
        if (spell==null) return List.of();
        boolean area=spell.shape==Shape.CIRCLE;
        if (!owner.alive() || (spell.prepare>0 || spell.pulses>1) && !origin.equals(owner.getPosition())
                || !area && (!target.alive() || !permitted.test(owner,target))) {
            cancel();
            return List.of();
        }
        if (tick<due) return List.of();
        if (!clear(owner.getPosition(),area?centre:target.getPosition(),spell.range)) {
            cancel();
            return List.of();
        }
        if (remaining!=spell.pulses) {
            try { owner.getBook().prepare(request,spell.key,now,tick); }
            catch (IllegalArgumentException unavailable) { cancel(); return List.of(); }
        }
        if (!ownsReservation() || owner.getBook().release(tick,now)==null) {
            cancel();
            return List.of();
        }
        var result=new ArrayList<Application>();
        long power=(long)spell.power*Damage.ONE;
        if (spell.shape==Shape.SPIRIT) {
            spirit=owner.summon("Geist · "+UUID.randomUUID().toString().substring(0,8));
            companionEnd=tick+spell.interval;
        } else {
            var used=new java.util.HashSet<Body>();
            Body next=area?null:target;
            Point anchor=area?centre:target.getPosition();
            for (int i=0;i<spell.maximum;i++) {
                if (next==null) {
                    var point=anchor;
                    next=candidates.stream().filter(b->b.alive() && !used.contains(b) && permitted.test(owner,b)
                            && clear(point,b.getPosition(),spell.radius))
                            .min(Comparator.comparingDouble(b->Navigation.distance(point,b.getPosition()))).orElse(null);
                    if (next==null) break;
                }
                result.add(new Application(owner,next,spell.school,power));
                used.add(next);
                if (spell.shape==Shape.BOLT) break;
                if (!area) {
                    anchor=next.getPosition();
                    power=Damage.scale(power,8000);
                }
                next=null;
            }
        }
        ready=tick+20;
        due=tick+spell.interval;
        if (--remaining==0) { spell=null; target=null; }
        return List.copyOf(result);
    }
}
