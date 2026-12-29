package de.jadventure.world.combat;

import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.movement.Navigation;
import java.util.List;
import java.util.function.Predicate;
import org.jadv.protocol.terrain.Point;

/** Server-owned timeline. Every participant advances after all movement for this tick. */
@lombok.RequiredArgsConstructor
public final class Actions {
    /** @param key exact equipment instance, empty for an unarmed strike
     * @param reach effective boundary distance
     * @param windup ticks to release
     * @param recovery ticks after release
     * @param interval minimum time between weapon starts
     * @param cone half angle for secondary targets, zero for single target
     * @param ammunition exact arrow stack committed at release, null without a material cost */
    public record Weapon(String key,double reach,int windup,int recovery,int interval,int cone,String ammunition) {
        /** @param key current equipment key or empty for an unarmed strike
         * @param reach boundary distance @param windup preparation steps @param recovery recovery steps
         * @param interval earliest next start @param cone secondary angle
         */
        public Weapon(String key,double reach,int windup,int recovery,int interval,int cone) {
            this(key,reach,windup,recovery,interval,cone,null);
        }

        /** Require an independently equipped weapon for a material cost. */
        public Weapon {
            if (key==null || !Double.isFinite(reach) || reach<0 || windup<0 || recovery<1
                    || interval<1 || cone<0 || cone>180 || ammunition!=null && (key.isEmpty() || ammunition.isBlank()))
                throw new IllegalArgumentException("Ungültige Waffe");
        }
    }

    /** Ordinary or technique timing for a genuinely unarmed character. */
    private static final Weapon FIST=new Weapon("",.8,8,16,24,0);

    /** Resolve the unchanged melee timing of the existing trained abilities.
     * @param main equipped main hand or null
     * @return valid melee option or legacy unarmed fallback */
    public static Weapon melee(ItemInstance main) {
        if (usable(main) && Gear.slots(main).contains("main")) {
            var recognised=blade(main);
            if (recognised!=null) return recognised;
        }
        return FIST;
    }

    /** Pinned timing and costs for an ordinary strike only.
     * @param item exact worn weapon, including unusable ones, or null when unarmed
     * @param ammunition currently selected compatible arrow stack, if any
     * @return weapon or null when an equipped weapon cannot be used */
    public static Weapon ordinary(ItemInstance item,String ammunition) {
        if (item==null) return FIST;
        if (!usable(item)) return null;
        return switch (item.typeId()) {
            case "staff" -> new Weapon(item.id(),2,10,16,38,0);
            case "wand" -> new Weapon(item.id(),20,8,16,30,0);
            case "bow" -> ammunition==null?null:new Weapon(item.id(),20,12,16,38,0,ammunition);
            default -> blade(item);
        };
    }

    /** @param item item proposal @return whether the worn instance is intact */
    private static boolean usable(ItemInstance item) {
        return item!=null && item.equipped() && (item.craft()==null || item.craft().intact());
    }

    /** @param item usable legacy melee item @return its timing, or null for a different weapon type */
    private static Weapon blade(ItemInstance item) {
        return switch (item.typeId()) {
            case "dagger" -> new Weapon(item.id(),1.5,6,12,20,0);
            case "sword","mace" -> new Weapon(item.id(),1.5,8,16,36,0);
            case "greatsword" -> new Weapon(item.id(),2,12,16,46,60);
            default -> null;
        };
    }

    /** @param body original instance
     * @param ref original viewer grant
     * @param repeat explicitly repeatable action */
    public record Order(Body body,long ref,boolean repeat) {}

    /** Current phase of the weapon channel. */
    public enum Phase {
        /** No pending action. */
        FREE,
        /** Move into range. */
        APPROACH,
        /** Prepare the attack. */
        WINDUP,
        /** Wait after release. */
        RECOVERY,
        /** Change equipment. */
        SWITCH
    }

    /** Owner of this channel. */
    private final Body owner;
    /** Original target. */
    private Order current;
    /** Single replaceable follow-up. */
    private Order queued;
    /** Current time gate. */
    private long until;
    /** Maximum duration of an approach. */
    private long limit;
    /** Earliest next weapon action. */
    private long ready;
    /** Current phase. */
    private Phase phase=Phase.FREE;
    /** Weapon at start. */
    private Weapon weapon;
    /** Commit only after the switch has finished. */
    private Runnable swap;
    /** True when the current path belongs to the approach. */
    private boolean pursuing;

    /** @return whether the channel needs a step */
    public boolean busy() { return current!=null || queued!=null || phase!=Phase.FREE; }

    /** @return intended target for engagement at windup */
    public Body target() { return current==null?null:current.body; }

    /** @param tick current simulation step
     * @return remaining phase duration */
    public long remaining(long tick) { return phase==Phase.FREE || phase==Phase.APPROACH?0:Math.max(0,until-tick); }

    /** @param tick current simulation step
     * @return remaining weapon interval */
    public long interval(long tick) { return Math.max(0,ready-tick); }

    /** @return current stage */
    public Phase phase() { return phase; }

    /** @param tick current step
     * @param next already authorised intention
     * @return whether accepted */
    public boolean request(long tick,Order next) {
        if (phase==Phase.SWITCH) return false;
        if (phase==Phase.WINDUP || phase==Phase.RECOVERY || tick<ready) {
            long deadline=switch (phase) {
                case WINDUP -> Math.max(ready,until+weapon.recovery);
                case RECOVERY -> Math.max(ready,until);
                default -> ready;
            };
            if (deadline-tick>6) return false;
            queued=next;
            return true;
        }
        stopApproach();
        queued=null;
        current=next;
        limit=tick+100;
        phase=Phase.APPROACH;
        return true;
    }

    /** @param tick current step
     * @param equip revalidated equipment operation
     * @return whether the switch started */
    public boolean change(long tick,Runnable equip) {
        if (phase==Phase.SWITCH || phase==Phase.WINDUP || phase==Phase.RECOVERY) return false;
        cancel();
        phase=Phase.SWITCH;
        until=tick+owner.switchSteps();
        swap=equip;
        return true;
    }

    /** Stop only a route owned by the attack. */
    private void stopApproach() {
        if (pursuing) {
            owner.clearRoute();
            pursuing=false;
        }
    }

    /** Manual movement wins over pursuit. */
    public void move() {
        if (phase==Phase.APPROACH) cancel();
    }

    /** Clear intent without shortening incurred recovery or weapon intervals. */
    public void cancel() {
        stopApproach();
        current=queued=null;
        if (phase!=Phase.RECOVERY) phase=Phase.FREE;
        swap=null;
    }

    /** Discard elapsed weapon and switch deadlines after an NPC completes its return. */
    public void reset() {
        cancel();
        ready=until=0;
        phase=Phase.FREE;
        weapon=null;
    }

    /** @param blocked targets that can no longer be attacked from the current placement */
    public void revoke(Predicate<Body> blocked) {
        if (queued!=null && blocked.test(queued.body)) queued=null;
        if (current!=null && blocked.test(current.body)) {
            stopApproach();
            current=null;
            if (phase!=Phase.RECOVERY) phase=Phase.FREE;
        }
    }

    /** @param target live body
     * @param weapon attack definition
     * @return line of effect and distance between vertical body volumes */
    public boolean reaches(Body target,Weapon weapon) { return reaches(owner.getPosition(),target,weapon); }

    /** Current line of effect from an evaluated alternative approach position.
     * @param from proposed firing or striking point
     * @param target live body
     * @param weapon attack definition
     * @return whether the weapon has line of effect and sufficient reach */
    public boolean reaches(Point from,Body target,Weapon weapon) {
        double vertical=Math.max(0,Math.max(owner.getAltitude()-target.getAltitude()-target.getHeight(),
                target.getAltitude()-owner.getAltitude()-owner.getHeight()));
        if (vertical>weapon.reach) return false;
        double radius=owner.getRadius()+target.getRadius();
        double dx=from.x()-target.getPosition().x(),dy=from.y()-target.getPosition().y();
        double horizontal=vertical==0?weapon.reach:Math.sqrt(weapon.reach*weapon.reach-vertical*vertical);
        return dx*dx+dy*dy<=(radius+horizontal)*(radius+horizontal)
                && new Navigation(owner.getGeometry(),0,List.of()).reached(from,target.getPosition(),Double.MAX_VALUE);
    }

    /** @param candidate possible secondary target
     * @param attack released weapon
     * @return inclusion in the oriented strike, including the boundary */
    public boolean secondary(Body candidate,Weapon attack) {
        if (candidate==owner || attack.cone==0 || !reaches(candidate,attack)) return false;
        if (attack.cone==180) return true;
        double dx=candidate.getPosition().x()-owner.getPosition().x(),dy=candidate.getPosition().y()-owner.getPosition().y();
        if (dx==0 && dy==0) return false;
        double angle=Math.toDegrees(Math.atan2(dx,-dy));
        return Math.abs(Math.IEEEremainder(angle-owner.getHeading(),360))<=attack.cone;
    }

    /** @param tick current step
     * @param held equipped weapon or null while an equipped weapon is unusable
     * @param visible personal authorisation for this instance
     * @param route knowledge-limited navigation for automatic approach, null to disable
     * @return original target exactly once on a successful release */
    Body step(long tick,Weapon held,Predicate<Order> visible,java.util.function.Supplier<Navigation> route) {
        return step(tick,held,visible,route,target->true);
    }

    /** @param tick current step
     * @param held equipped weapon or null while an equipped weapon is unusable
     * @param visible personal authorisation for pursuing the target
     * @param route knowledge-limited navigation for automatic approach, null to disable
     * @param strike whether the current line of attack may be used
     * @return original target exactly once on a successful release */
    public Body step(long tick,Weapon held,Predicate<Order> visible,java.util.function.Supplier<Navigation> route,Predicate<Body> strike) {
        return step(tick,held,visible,route,strike,()->true);
    }

    /** @param tick current step @param held equipped weapon or null when unusable
     * @param visible personal authorisation @param route knowledge-limited automatic approach
     * @param strike whether the current line of attack may be used
     * @param reserve reserve the cost only when the target is valid at contact, or defer a turn
     * @return exact target once when the release is authorised
     */
    public Body step(long tick,Weapon held,Predicate<Order> visible,java.util.function.Supplier<Navigation> route,
              Predicate<Body> strike,java.util.function.BooleanSupplier reserve) {
        return step(tick,held,visible,route,strike,reserve,false);
    }

    /** Resolve attacks whose approach is owned by the shared autonomous movement.
     * @param tick current step
     * @param held equipped weapon
     * @param visible eligibility of the exact selected body
     * @param strike permission for the current attack line
     * @return original target on an authorised release */
    public Body stepAutonomous(long tick,Weapon held,Predicate<Order> visible,Predicate<Body> strike) {
        return step(tick,held,visible,null,strike,()->true,true);
    }

    /** @param tick current step @param held equipped weapon @param visible authorization for the selected body
     * @param route knowledge-limited planning for an automatic player approach @param strike permission to attack
     * @param reserve authoritative contact cost @param autonomous whether the NPC movement owner approaches
     * @return original target on an authorised release */
    private Body step(long tick,Weapon held,Predicate<Order> visible,java.util.function.Supplier<Navigation> route,
                      Predicate<Body> strike,java.util.function.BooleanSupplier reserve,boolean autonomous) {
        if (phase==Phase.SWITCH) {
            if (tick>=until) {
                var apply=swap;
                cancel();
                apply.run();
            }
            return null;
        }
        if (phase==Phase.RECOVERY && tick>=until) {
            if (current!=null && !current.repeat) current=null;
            phase=Phase.FREE;
        }
        if (phase==Phase.FREE && tick>=ready) {
            if (queued!=null) {
                current=queued;
                queued=null;
            }
            if (current!=null) request(tick,current);
        }
        if (current==null) return null;
        if (phase==Phase.RECOVERY) {
            if (!visible.test(current)) current=null;
            return null;
        }
        if (held==null || !visible.test(current)
                || phase==Phase.WINDUP && (!held.equals(weapon) || !strike.test(current.body))) {
            cancel();
            return null;
        }
        if (phase==Phase.FREE) return null;
        var target=current.body;
        if (phase==Phase.APPROACH) {
            if (!reaches(target,held) || !strike.test(target)) {
                if (tick>=limit || route==null && !autonomous) cancel();
                else if (!autonomous && (!pursuing || owner.getPath().isEmpty() || tick%5==0)) {
                    var path=route.get().route(owner.getPosition(),target.getPosition(),owner.getRadius()+target.getRadius()+held.reach);
                    if (path.isEmpty()) cancel();
                    else {
                        owner.clearRoute();
                        pursuing=true;
                        owner.setPath(path);
                        owner.setTarget(target.getPosition());
                    }
                }
                return null;
            }
            stopApproach();
            if (autonomous) owner.clearRoute();
            phase=Phase.WINDUP;
            weapon=held;
            until=tick+held.windup;
            int speed=owner.attackSpeed(tick);
            ready=tick+Math.ceilDiv(held.interval*100,speed);
            owner.animate("attack",tick,true);
        }
        double dx=target.getPosition().x()-owner.getPosition().x(),dy=target.getPosition().y()-owner.getPosition().y();
        if (dx!=0 || dy!=0) owner.setHeading(Math.toDegrees(Math.atan2(dx,-dy)));
        if (tick<until) return null;
        boolean reached=strike.test(target) && reaches(target,weapon);
        if (reached && !reserve.getAsBoolean()) return null;
        phase=Phase.RECOVERY;
        until=tick+weapon.recovery;
        return reached?target:null;
    }
}
