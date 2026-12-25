package de.jadventure.world;

import java.util.List;
import java.util.function.Predicate;

/** Server-owned timeline. Every participant advances after all movement for this tick. */
final class Actions {
    /** @param key exact equipment instance, empty for an unarmed strike
     * @param reach effective boundary distance
     * @param windup ticks to release
     * @param recovery ticks after release
     * @param interval minimum time between weapon starts
     * @param cone half angle for secondary targets, zero for single target */
    record Weapon(String key,double reach,int windup,int recovery,int interval,int cone) {
        /** Validate internal definitions once. */
        Weapon {
            if (key==null || !Double.isFinite(reach) || reach<0 || windup<0 || recovery<1
                    || interval<1 || cone<0 || cone>180) throw new IllegalArgumentException("Ungültige Waffe");
        }
    }

    /** Resolve the weapon for an ordinary strike.
     * @param main equipped main hand or null
     * @return timing and identity of the usable ordinary melee weapon */
    static Weapon melee(ItemInstance main) {
        if (main!=null && main.equipped() && Gear.slots(main).contains("main")
                && (main.craft()==null || main.craft().durability()>0)) {
            switch (main.typeId()) {
                case "dagger": return new Weapon(main.id(),1.5,6,12,20,0);
                case "sword","mace": return new Weapon(main.id(),1.5,8,16,36,0);
                case "greatsword": return new Weapon(main.id(),2,12,16,46,60);
            }
        }
        return new Weapon("",.8,8,16,24,0);
    }

    /** @param body original instance
     * @param ref original viewer grant
     * @param repeat explicitly repeatable action */
    record Order(Body body,long ref,boolean repeat) {}

    /** Current phase of the weapon channel. */
    enum Phase {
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

    /** @param owner controlling combatant */
    Actions(Body owner) { this.owner=owner; }

    /** @return whether the channel needs a step */
    boolean busy() { return current!=null || queued!=null || phase!=Phase.FREE; }

    /** @return intended target for engagement at windup */
    Body target() { return current==null?null:current.body; }

    /** @param tick current simulation step
     * @return remaining phase duration */
    long remaining(long tick) { return phase==Phase.FREE || phase==Phase.APPROACH?0:Math.max(0,until-tick); }

    /** @param tick current simulation step
     * @return remaining weapon interval */
    long interval(long tick) { return Math.max(0,ready-tick); }

    /** @return current stage */
    Phase phase() { return phase; }

    /** @param tick current step
     * @param next already authorised intention
     * @return whether accepted */
    boolean request(long tick,Order next) {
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
    boolean change(long tick,Runnable equip) {
        if (phase==Phase.SWITCH || phase==Phase.WINDUP || phase==Phase.RECOVERY) return false;
        cancel();
        phase=Phase.SWITCH;
        until=tick+owner.training.warrior.switchSteps();
        swap=equip;
        return true;
    }

    /** Stop only a route owned by the attack. */
    private void stopApproach() {
        if (pursuing) {
            owner.path.clear();
            owner.target=null;
            pursuing=false;
        }
    }

    /** Manual movement wins over pursuit. */
    void move() {
        if (phase==Phase.APPROACH) cancel();
    }

    /** Clear intent without shortening incurred recovery or weapon intervals. */
    void cancel() {
        stopApproach();
        current=queued=null;
        if (phase!=Phase.RECOVERY) phase=Phase.FREE;
        swap=null;
    }

    /** @param target live body
     * @param weapon attack definition
     * @return line of effect and distance between vertical body volumes */
    boolean reaches(Body target,Weapon weapon) {
        double vertical=Math.max(0,Math.max(owner.altitude-target.altitude-target.height,
                target.altitude-owner.altitude-owner.height));
        if (vertical>weapon.reach) return false;
        double radius=owner.radius+target.radius;
        double dx=owner.position.x()-target.position.x(),dy=owner.position.y()-target.position.y();
        double horizontal=vertical==0?weapon.reach:Math.sqrt(weapon.reach*weapon.reach-vertical*vertical);
        return dx*dx+dy*dy<=(radius+horizontal)*(radius+horizontal)
                && new Navigation(owner.geometry,0,List.of()).reached(owner.position,target.position,Double.MAX_VALUE);
    }

    /** @param candidate possible secondary target
     * @param attack released weapon
     * @return inclusion in the oriented strike, including the boundary */
    boolean secondary(Body candidate,Weapon attack) {
        if (candidate==owner || attack.cone==0 || !reaches(candidate,attack)) return false;
        if (attack.cone==180) return true;
        double dx=candidate.position.x()-owner.position.x(),dy=candidate.position.y()-owner.position.y();
        if (dx==0 && dy==0) return false;
        double angle=Math.toDegrees(Math.atan2(dx,-dy));
        return Math.abs(Math.IEEEremainder(angle-owner.heading,360))<=attack.cone;
    }

    /** @param tick current step
     * @param held equipped weapon
     * @param visible personal authorisation for this instance
     * @param route knowledge-limited navigation for automatic approach, null to disable
     * @return original target exactly once on a successful release */
    Body step(long tick,Weapon held,Predicate<Order> visible,java.util.function.Supplier<Navigation> route) {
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
        if (!visible.test(current) || phase==Phase.WINDUP && !held.equals(weapon)) {
            cancel();
            return null;
        }
        if (phase==Phase.FREE) return null;
        var target=current.body;
        if (phase==Phase.APPROACH) {
            if (!reaches(target,held)) {
                if (route==null || tick>=limit) cancel();
                else if (owner.path.isEmpty() || tick%5==0) {
                    var path=route.get().route(owner.position,target.position,owner.radius+target.radius+held.reach);
                    if (path.isEmpty()) cancel();
                    else {
                        pursuing=true;
                        owner.path=path;
                        owner.target=target.position;
                    }
                }
                return null;
            }
            stopApproach();
            phase=Phase.WINDUP;
            weapon=held;
            until=tick+held.windup;
            int speed=100+(owner.training.warrior.trained("Berserker",10)?10:0)+(owner.training.has("Raserei",tick)?20:0);
            ready=tick+Math.ceilDiv(held.interval*100,speed);
            owner.animate("attack",tick,true);
        }
        double dx=target.position.x()-owner.position.x(),dy=target.position.y()-owner.position.y();
        if (dx!=0 || dy!=0) owner.heading=Math.toDegrees(Math.atan2(dx,-dy));
        if (tick<until) return null;
        phase=Phase.RECOVERY;
        until=tick+weapon.recovery;
        return reaches(target,weapon)?target:null;
    }
}
