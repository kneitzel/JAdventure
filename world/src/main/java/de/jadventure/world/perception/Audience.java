package de.jadventure.world.perception;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Combat;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.encounter.ResidentNpc;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.perception.model.Changes;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.terrain.Editions;
import java.util.ArrayList;
import java.util.Objects;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;

/** Dependencies of one personal object release. This cache belongs to the walker,
 * never to a connection. It has no client-facing object data or inventory. */
@lombok.NoArgsConstructor
public final class Audience {
    /** Only candidates whose appearance could affect this observer.
     * @param body incarnation in this instance
     * @param animation action restart counter
     * @param heading last orientation
     * @param action effective display phase, including timed NPC presentation transitions
     * @param since start step of that phase
     * @param equipment immutable NPC gear revision, absent for visitors
     * @param factor effective concealment, including time-limited smoke
     * @param life released life percent, or negative when absent
     * @param ownLevel last released owner level, or zero for another body
     * @param attitude released personal resident relationship
     * @param attackable released personal resident permission
     * @param correctionEpoch released positional discontinuity, or negative when absent
     * @param returning released return flag, or null without an NPC identity grant */
    private record Pose(Body body,long animation,double heading,String action,long since,ItemStock equipment,int factor,
                        int life,int ownLevel,int attitude,boolean attackable,long correctionEpoch,Boolean returning) {
        /** Compare current rendering inputs without producing an actor or a ray.
         * @param observer unchanged personal observer
         * @param policy effective combat authority
         * @param tick current time
         * @return whether the prior release is still valid */
        boolean current(Body observer,Combat.Policy policy,long tick) {
            return animation==body.animation() && Double.compare(heading,body.getHeading())==0
                    && action.equals(body.presentedAction(tick)) && since==body.presentedSince(tick)
                    && (body instanceof Npc npc?equipment==npc.equipment():factor==concealment(body,observer.getPosition(),tick))
                    && (life<0 || life==body.lifePercent()) && (ownLevel==0 || ownLevel==Math.max(1,body.combatLevel()))
                    && (correctionEpoch<0 || correctionEpoch==body.correctionEpoch())
                    && (returning==null || returning==(body.alive() && body.returning()))
                    && (life<0 || !(body instanceof ResidentNpc resident) || attitude==resident.attitude(observer)
                    && attackable==policy.allows(observer,resident));
        }
    }

    /** Active and hidden candidates inside their optical radius. */
    private final ArrayList<Pose> poses=new ArrayList<>();
    /** Opaque identity of the corresponding issued rows. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC) @lombok.experimental.Accessors(fluent=true)
    private Updates.Mark mark;
    /** Eye and private route endpoint at the last full evaluation. */
    private Point eye,target;
    /** Strength changes replace the sight object. */
    private Sight sight;
    /** Cursors for spatial membership, sightings and blocking geometry. */
    private long serial=-1,aliases,lines,ground;
    /** Read the optical multiplier without granting visibility.
     * @param body observed incarnation
     * @param eye observer position
     * @param tick current time
     * @return current multiplier */
    private static int concealment(Body body,Point eye,long tick) {
        return body instanceof de.jadventure.world.profession.TrainedBody trained
                ?trained.getTraining().getRogue().factor(Navigation.distance(body.getPosition(),eye),tick):1000;
    }

    /** Store dependencies for one candidate after admission to the local search.
     * @param body actual incarnation
     * @param observer viewing character
     * @param size largest possible optical size
     * @param eyes observer permissions
     * @param view current sanitised appearance, if released
     * @param tick current time */
    public void watch(Body body,Body observer,Sight.Target size,Perception eyes,Actor view,long tick) {
        if (body!=observer && Sight.distance(body.getPosition(),observer.getPosition())>eyes.sight.exit(size)) return;
        var inspection=view==null?null:view.inspection();
        var recovery=view==null?null:view.recovery();
        int life=recovery!=null?recovery.lifePercent():inspection==null?-1:inspection.lifePercent();
        poses.add(new Pose(body,body.animation(),body.getHeading(),body.presentedAction(tick),body.presentedSince(tick),
                body instanceof Npc npc?npc.equipment():null,body instanceof Npc?0:concealment(body,observer.getPosition(),tick),
                life,inspection!=null && body==observer?inspection.level():0,inspection==null?0:view.attitude(),
                inspection!=null && inspection.attackable(),view==null?-1:view.correctionEpoch(),
                view!=null && body instanceof Npc && eyes.identityGranted(body)?view.returning():null));
    }

    /** Drop all references before another attempt or at departure. */
    public void clear() {
        poses.clear();
        mark=null;
    }

    /** Retire an observed incarnation even if the remaining viewers never poll again.
     * @param retired leaving body */
    public void forget(Body retired) {
        for (var pose:poses) if (pose.body==retired) { clear(); return; }
    }

    /** Seal only a successfully filtered observation.
     * @param map owning terrain
     * @param observer current walker
     * @param eyes personal perception
     * @return identity without any link back to the world */
    public Updates.Mark finish(Editions map,Body observer,Perception eyes) {
        serial=map.getRegions().getChanges().serial();
        ground=eyes.getGroundLines().stamp(map);
        lines=eyes.getLines().stamp(map);
        aliases=eyes.aliases();
        eye=observer.getPosition();
        target=observer.getTarget();
        sight=eyes.sight;
        mark=new Updates.Mark(serial,Changes.LIMIT);
        return mark;
    }

    /** Advance only the observer's private cursor. The donor identity remains
     * independent of connection credit.
     * @return verified rows with the most recently checked endpoint */
    public Updates.Mark advance() {
        mark=mark.advance(serial);
        return mark;
    }

    /** Check whether this observer lost a prefix while its connection stalled.
     * @param changes owning history
     * @param issued last published identity if available
     * @return true when the observer needs a new personal baseline */
    public boolean expired(Changes changes,Updates.Mark issued) {
        return issued!=null?!issued.covers(changes.serial()):serial>=0 && !changes.covers(serial);
    }

    /** Prove that the issued object rows are still exact. Terrain, group rights,
     * inventory revision, messages and receipts have independent checks.
     * @param issued last published identity or null on a missing dependency
     * @param map owning terrain
     * @param observer current walker
     * @param eyes current personal perception
     * @param policy effective combat authority
     * @param tick current simulation step
     * @return true for an unchanged object release */
    public boolean current(Updates.Mark issued,Editions map,Body observer,Perception eyes,Combat.Policy policy,long tick) {
        var changes=map.getRegions().getChanges();
        if (mark==null || mark!=issued || !eye.equals(observer.getPosition()) || !Objects.equals(target,observer.getTarget())
                || sight!=eyes.sight || aliases!=eyes.aliases() || lines<0 || lines!=eyes.getLines().stamp(map)
                || ground<0 || ground!=eyes.getGroundLines().stamp(map)
                || changes.affects(serial,eye,eyes.sight,eyes.itemRange(),false)) return false;
        for (var pose:poses) {
            changes.checkedPose();
            if (!pose.current(observer,policy,tick)) return false;
        }
        serial=changes.serial();
        return true;
    }
}
