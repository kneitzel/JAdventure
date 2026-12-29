package de.jadventure.world.perception.model;

import de.jadventure.world.perception.model.Sight;
import org.jadv.protocol.terrain.Point;

/** Spatial invalidations for one activation. A record can trigger a personal check,
 * never an entitlement or a network event. Both endpoints use the same writer. */
@lombok.NoArgsConstructor
public final class Changes {
    /** Enough for twenty complete movements by a hundred visitors with separate endpoints. */
    public static final int LIMIT=4096;
    /** One committed endpoint. No visitor, item or session is retained.
     * @param step instance step
     * @param point previous or new location
     * @param size conservative signature, absent for loose pieces */
    private record Entry(long step,Point point,Sight.Target size) {}
    /** Fixed storage even during a prolonged delivery gap. */
    private final Entry[] entries=new Entry[LIMIT];
    /** Actual endpoint visits while checking spatial dependencies. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private long checked;
    /** Candidate poses rechecked without constructing a new actor. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private long poses;

    /** Count one pose checked during an incremental release. */
    public void checkedPose() { poses++; }
    /** Serial after the last committed endpoint. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private long serial;

    /** Record a committed displacement, arrival, departure or appearance change.
     * @param step current simulation time
     * @param point one affected location
     * @param size optical bound or null for a ground item */
    public void record(long step,Point point,Sight.Target size) {
        entries[(int)(serial++%LIMIT)]=new Entry(step,point,size);
    }

    /** Test for a lost prefix.
     * @param after last verified serial
     * @return whether the entire interval remains available */
    public boolean covers(long after) { return after>=0 && after<=serial && serial-after<=LIMIT; }

    /** Test both sides of movements against this observer's strongest possible perception.
     * @param after last verified serial
     * @param eye unchanged observer position
     * @param eyes personal optical bounds
     * @param itemRange observed radius for objects in metres
     * @param groundOnly restrict to loose pieces
     * @return whether an exact check is necessary */
    public boolean affects(long after,Point eye,Sight eyes,double itemRange,boolean groundOnly) {
        if (!covers(after)) return true;
        for (long cursor=after;cursor<serial;cursor++) {
            checked++;
            var change=entries[(int)(cursor%LIMIT)];
            if (change.size==null) {
                if (Math.hypot(eye.x()-change.point.x(),eye.y()-change.point.y())<=itemRange) return true;
            } else if (!groundOnly && Sight.distance(eye,change.point)
                    <=Math.nextUp(eyes.exit(change.size))) return true;
        }
        return false;
    }
}
