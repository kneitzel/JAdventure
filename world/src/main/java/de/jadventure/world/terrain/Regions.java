package de.jadventure.world.terrain;

import de.jadventure.world.perception.model.Changes;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.terrain.ChunkMap.Address;
import java.util.*;
import org.jadv.protocol.terrain.Point;

/** Spatial dependencies of one activation. None of these structures hold terrain pages. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class Regions {
    /** One full observation may use up to this many reverse entries before falling back to all changes. */
    private static final int LIMIT=512;
    /** Initial delay before reducing activity, in 50 ms steps. */
    private static final long GRACE=40;
    /** Increasing demand, independent of geometry residency. */
    public enum Activity {
        /** No simulation. */
        UNLOADED,
        /** Only due work. */
        DORMANT,
        /** Neighbour of an active area. */
        READY,
        /** Immediate simulation. */
        ACTIVE
    }

    /** Monotonic per-page change counters.
     * @param terrain surface symbol
     * @param movement collision
     * @param sight optical cover
     * @param shots projectile barriers
     * @param objects dynamic membership or appearance */
    record Version(long terrain,long movement,long sight,long shots,long objects) {
        /** No edits yet. */
        static final Version ZERO=new Version(0,0,0,0,0);
    }

    /** Activity independent of cache or index entries. */
    @lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class Demand {
        /** Last request for full simulation. */
        long active=-GRACE;
        /** Last request for preparation. */
        long ready=-GRACE;
    }

    /** Map width, including any partial boundary. */
    private final int width;
    /** Map height, including any partial boundary. */
    private final int height;
    /** Spatial changes are bounded independently of the page revision index. */
    @lombok.Getter
    private final Changes changes=new Changes();
    /** Revisions of changed pages. */
    private final Map<Address,Version> versions=new HashMap<>();
    /** Active or cooling areas only. */
    private final Map<Address,Demand> demand=new HashMap<>();
    /** Reverse dependencies, including occluded candidates. */
    private final Map<Address,Set<Watch>> watchers=new HashMap<>();
    /** Bounded fallback for extensive dependencies. */
    private final Set<Watch> broad=new HashSet<>();
    /** Retired activations cannot retain an area. */
    private boolean closed;
    /** Confirmed simulation step. */
    private long step;
    /** Number of invalidated observations, including repeated invalidations. */
    private long notices;

    /** Advance independently of any geometry cache.
     * @param tick current simulation step */
    public void advance(long tick) {
        step=tick;
        demand.values().removeIf(d->step-Math.max(d.active,d.ready)>=GRACE);
    }

    /** Raise the containing page and prepare neighbours, retaining the strongest simultaneous request.
     * @param point authoritative actor or interaction centre */
    public void require(Point point) {
        int col=(int)point.x()/32,row=(int)point.y()/32;
        for (int y=Math.max(0,row-1);y<=row+1 && y*32<height;y++)
            for (int x=Math.max(0,col-1);x<=col+1 && x*32<width;x++) {
                var place=demand.computeIfAbsent(new Address(0,x,y),ignored->new Demand());
                if (y==row && x==col) place.active=step;
                else place.ready=step;
            }
    }

    /** Read demand after the grace period.
     * @param point location in this activation
     * @return strongest remaining simulation demand */
    public Activity activity(Point point) {
        if (closed) return Activity.UNLOADED;
        var entry=demand.get(Address.at((int)point.x(),(int)point.y()));
        if (entry==null) return Activity.DORMANT;
        return step-entry.active<GRACE?Activity.ACTIVE:Activity.READY;
    }

    /** Read independent change counters.
     * @param page valid page
     * @return current version vector */
    Version version(Address page) { return versions.getOrDefault(page,Version.ZERO); }

    /** Publish a confirmed surface change.
     * @param x edited column
     * @param y edited row
     * @param movement collision changed
     * @param sight opacity changed
     * @param shots projectile blocking changed */
    void edit(int x,int y,boolean movement,boolean sight,boolean shots) {
        var page=Address.at(x,y);
        var v=version(page);
        versions.put(page,new Version(v.terrain+1,v.movement+(movement?1:0),v.sight+(sight?1:0),
                v.shots+(shots?1:0),v.objects));
        invalidate(page,x,y,sight);
    }

    /** Invalidate previous and new membership on displacement.
     * @param prior old position
     * @param next committed position
     * @param size largest potential optical size */
    public void relocate(Point prior,Point next,Sight.Target size) {
        if (prior.equals(next)) return;
        object(prior,size);
        object(next,size);
    }

    /** Publish an optical membership change without rebuilding the terrain.
     * @param point committed endpoint
     * @param size strongest signature, null for a loose piece */
    public void object(Point point,Sight.Target size) {
        changes.record(step,point,size);
        object(point);
    }

    /** Change object membership without invalidating terrain visibility.
     * @param point previous or new location */
    public void object(Point point) {
        var page=Address.at((int)point.x(),(int)point.y());
        var v=version(page);
        versions.put(page,new Version(v.terrain,v.movement,v.sight,v.shots,v.objects+1));
    }

    /** Notify dependent observers.
     * @param page source of change
     * @param x edited column
     * @param y edited row
     * @param cover also invalidate distant sight lines */
    private void invalidate(Address page,int x,int y,boolean cover) {
        for (var w:watchers.getOrDefault(page,Set.of()))
            if (w.surface?w.touches(x,y):cover) { w.revision++; notices++; }
        for (var w:broad) if (cover || w.surface) { w.revision++; notices++; }
    }

    /** A view owns its dependencies. The registry never stores an account or a player identity. */
    @lombok.RequiredArgsConstructor
    public static final class Watch {
        /** True for personal terrain, false for sight corridors. */
        private final boolean surface;
        /** Activation owning this binding. */
        private Regions owner;
        /** Centre of the personal terrain observation. */
        private Point centre;
        /** Terrain range in metres. */
        private double range;

        /** Check intersection with the personal observation.
         * @param x changed column
         * @param y changed row
         * @return whether the closest part of this square can touch a terrain ray */
        private boolean touches(int x,int y) {
            double dx=centre.x()-Math.clamp(centre.x(),x,x+1);
            double dy=centre.y()-Math.clamp(centre.y(),y,y+1);
            return dx*dx+dy*dy<=Math.nextUp(range*range);
        }

        /** Current reverse entries. */
        private final Set<Address> pages=new HashSet<>();
        /** Previous corridors awaiting renewal during a complete object search. */
        private Set<Address> pending;
        /** Local invalidation counter. */
        private long revision;

        /** Combine local and layout changes.
         * @param map current instance
         * @return a comparison stamp including changes to the complete base map */
        public long stamp(org.jadv.protocol.terrain.Terrain map) {
            if (!(map instanceof Editions terrain)) return map.generation();
            return owner!=terrain.getRegions()?-1:revision+terrain.baseVersion();
        }

        /** Reset after movement, arrival or a new candidate set.
         * @param map destination */
        public void begin(Regions map) {
            release();
            owner=map;
            revision++;
        }

        /** Refresh object coverage without changing a proof for identical corridors.
         * @param map current instance */
        public void scan(Regions map) {
            if (owner!=map || map.broad.contains(this) || pending!=null) begin(map);
            else if (!pages.isEmpty()) pending=new HashSet<>(pages);
        }

        /** Discard dependencies no longer reached, including those of former hidden targets. */
        public void finish() {
            if (pending==null) return;
            if (!pending.isEmpty()) {
                for (var page:pending) unlink(page);
                pages.removeAll(pending);
                revision++;
            }
            pending=null;
        }

        /** Remove one reverse entry.
         * @param page previously covered page */
        private void unlink(Address page) {
            var row=owner.watchers.get(page);
            row.remove(this);
            if (row.isEmpty()) owner.watchers.remove(page);
        }

        /** Add a conservative bounding rectangle, including rays touching a page boundary.
         * @param from observer
         * @param to endpoint, including a target behind an obstacle
         * @param radius expansion in metres */
        public void cover(Point from,Point to,double radius) {
            if (owner==null || owner.broad.contains(this)) return;
            if (surface) { centre=from; range=radius; }
            int left=(int)Math.max(0,Math.nextDown(Math.min(from.x(),to.x())-radius))/32;
            int bottom=(int)Math.max(0,Math.nextDown(Math.min(from.y(),to.y())-radius))/32;
            int right=(int)Math.min(owner.width-1,Math.max(from.x(),to.x())+radius)/32;
            int top=(int)Math.min(owner.height-1,Math.max(from.y(),to.y())+radius)/32;
            for (int y=bottom;y<=top;y++) for (int x=left;x<=right;x++) {
                var page=new Address(0,x,y);
                if (pending!=null) pending.remove(page);
                if (!pages.add(page)) continue;
                if (pages.size()>LIMIT) {
                    pages.remove(page);
                    var current=owner;
                    release();
                    owner=current;
                    owner.broad.add(this);
                    return;
                }
                owner.watchers.computeIfAbsent(page,k->new HashSet<>()).add(this);
            }
        }

        /** Drop both directions at the end of a stay. */
        public void release() {
            if (owner==null) return;
            pending=null;
            for (var page:pages) unlink(page);
            pages.clear();
            owner.broad.remove(this);
            owner=null;
        }
    }

    /** Measure retained dependencies.
     * @return current reverse entry count including fallbacks */
    public int links() { return watchers.values().stream().mapToInt(Set::size).sum()+broad.size(); }

    /** Summarize regional activity.
     * @return aggregate diagnostics without locations or occupants */
    String report() {
        return "Bereiche aktiv "+demand.values().stream().filter(d->step-d.active<GRACE).count()
                +" Bezüge "+links()+" Grob "+broad.size()+" Meldungen "+notices+" Revisionen "+versions.size();
    }

    /** Release all dependencies and simulation demands at activation retirement. */
    public void close() {
        closed=true;
        var all=new HashSet<>(broad);
        watchers.values().forEach(all::addAll);
        all.forEach(Watch::release);
        demand.clear();
        versions.clear();
    }
}
