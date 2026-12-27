package de.jadventure.world;

import java.util.ArrayList;
import java.util.Objects;
import org.jadv.protocol.Point;
import org.jadv.protocol.Updates;

/** Dependencies of one personal object release. This cache belongs to the walker,
 * never to a connection. It has no client-facing object data or inventory. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Audience {
    /** Only candidates whose appearance could affect this observer.
     * @param body incarnation in this instance
     * @param animation action restart counter
     * @param heading last orientation
     * @param alive death changes the animation without an explicit restart
     * @param equipment immutable NPC gear revision, absent for visitors
     * @param factor effective concealment, including time-limited smoke */
    private record Pose(Body body,long animation,double heading,boolean alive,ItemStock equipment,int factor) {
        /** Compare current rendering inputs without producing an actor or a ray.
         * @param eye unchanged origin
         * @param tick current time
         * @return whether the prior release is still valid */
        boolean current(Point eye,long tick) {
            return animation==body.animation() && Double.compare(heading,body.heading)==0 && alive==body.alive()
                    && (body instanceof Npc npc?equipment==npc.equipment():factor==concealment(body,eye,tick));
        }
    }

    /** Active and hidden candidates inside their optical radius. */
    private final ArrayList<Pose> poses=new ArrayList<>();
    /** Opaque identity of the corresponding issued rows. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE) @lombok.experimental.Accessors(fluent=true)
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
        return body.training.rogue.factor(Navigation.distance(body.position,eye),tick);
    }

    /** Store dependencies for one candidate after admission to the local search.
     * @param body actual incarnation
     * @param observer viewing character
     * @param size largest possible optical size
     * @param eyes observer permissions
     * @param tick current time */
    void watch(Body body,Body observer,Sight.Target size,Perception eyes,long tick) {
        if (body!=observer && Sight.distance(body.position,observer.position)>eyes.sight.exit(size)) return;
        poses.add(new Pose(body,body.animation(),body.heading,body.alive(),
                body instanceof Npc npc?npc.equipment():null,body instanceof Npc?0:concealment(body,observer.position,tick)));
    }

    /** Drop all references before another attempt or at departure. */
    void clear() {
        poses.clear();
        mark=null;
    }

    /** Retire an observed incarnation even if the remaining viewers never poll again.
     * @param retired leaving body */
    void forget(Body retired) {
        for (var pose:poses) if (pose.body==retired) { clear(); return; }
    }

    /** Seal only a successfully filtered observation.
     * @param map owning terrain
     * @param observer current walker
     * @param eyes personal perception
     * @return identity without any link back to the world */
    Updates.Mark finish(Editions map,Body observer,Perception eyes) {
        serial=map.regions.changes.serial();
        ground=eyes.groundLines.stamp(map);
        lines=eyes.lines.stamp(map);
        aliases=eyes.aliases();
        eye=observer.position;
        target=observer.target;
        sight=eyes.sight;
        mark=new Updates.Mark(serial,Changes.LIMIT);
        return mark;
    }

    /** Advance only the observer's private cursor. The donor identity remains
     * independent of connection credit.
     * @return verified rows with the most recently checked endpoint */
    Updates.Mark advance() {
        mark=mark.advance(serial);
        return mark;
    }

    /** Check whether this observer lost a prefix while its connection stalled.
     * @param changes owning history
     * @param issued last published identity if available
     * @return true when the observer needs a new personal baseline */
    boolean expired(Changes changes,Updates.Mark issued) {
        return issued!=null?!issued.covers(changes.serial()):serial>=0 && !changes.covers(serial);
    }

    /** Prove that the issued object rows are still exact. Terrain, group rights,
     * inventory revision, messages and receipts have independent checks.
     * @param issued last published identity or null on a missing dependency
     * @param map owning terrain
     * @param observer current walker
     * @param eyes current personal perception
     * @param tick current simulation step
     * @return true for an unchanged object release */
    boolean current(Updates.Mark issued,Editions map,Body observer,Perception eyes,long tick) {
        var changes=map.regions.changes;
        if (mark==null || mark!=issued || !eye.equals(observer.position) || !Objects.equals(target,observer.target)
                || sight!=eyes.sight || aliases!=eyes.aliases() || lines<0 || lines!=eyes.lines.stamp(map)
                || ground<0 || ground!=eyes.groundLines.stamp(map)
                || changes.affects(serial,eye,eyes,false)) return false;
        for (var pose:poses) {
            changes.poses++;
            if (!pose.current(eye,tick)) return false;
        }
        serial=changes.serial();
        return true;
    }
}
