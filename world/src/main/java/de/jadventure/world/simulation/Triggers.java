package de.jadventure.world.simulation;

import de.jadventure.world.movement.Navigation;
import de.jadventure.world.terrain.SpatialIndex;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.jadv.protocol.terrain.Point;

/** Sparse circular subscriptions checked against a single accepted movement segment. */
public final class Triggers {
    /** Largest supported trigger radius in metres. */
    private static final int RANGE=32;
    /** One subscription per key. */
    private final SpatialIndex<String> centres;
    /** Exact geometry for the filtered candidates. */
    private final java.util.Map<String,Zone> zones=new java.util.HashMap<>();

    /** One circular trigger.
     * @param centre circle origin
     * @param radius inclusive distance */
    private record Zone(Point centre,double radius) {
        /** Test an endpoint.
         * @param point accepted location
         * @return whether the trigger includes it */
        boolean inside(Point point) { return point!=null && Navigation.distance(centre,point)<=radius; }

        /** Use the closest point on the accepted segment.
         * @param a start
         * @param b end
         * @return true on an intersection even if the endpoints are both outside */
        boolean crosses(Point a,Point b) {
            double x=b.x()-a.x(),y=b.y()-a.y();
            double square=x*x+y*y;
            if (square==0) return false;
            double t=Math.clamp(((centre.x()-a.x())*x+(centre.y()-a.y())*y)/square,0,1);
            return inside(new Point(a.x()+x*t,a.y()+y*t));
        }
    }

    /** Index a square level.
     * @param extent square map side */
    public Triggers(int extent) { this(extent,extent); }

    /** Index a rectangular level.
     * @param width columns
     * @param height rows */
    public Triggers(int width,int height) { centres=new SpatialIndex<>(width,height,32); }

    /**
     * Replace the exact keyed subscription.
     * @param key local area
     * @param centre anchor
     * @param radius metres
     * @throws IllegalArgumentException on invalid geometry or identifier
     */
    public void put(String key,Point centre,double radius) {
        if (!(radius>0 && radius<=RANGE) || !key.matches("[a-z][a-z0-9_.-]{0,63}")
                || zones.size()>=4096 && !zones.containsKey(key)) throw new IllegalArgumentException("Auslöser");
        centres.put(key,centre,radius);
        zones.put(key,new Zone(centre,radius));
    }

    /**
     * Observe only the old and new membership on arrival, departure or teleportation.
     * @param start previous point or null on entry
     * @param end next point or null on departure
     * @param jump discontinuous movement
     * @return stable, deduplicated changes without revealing coordinates
     */
    public List<Events.Crossing> changes(Point start,Point end,boolean jump) {
        if (zones.isEmpty() || java.util.Objects.equals(start,end)) return List.of();
        var candidates=new TreeMap<String,Zone>();
        boolean segment=!jump && start!=null && end!=null;
        if (segment) {
            var middle=new Point((start.x()+end.x())/2,(start.y()+end.y())/2);
            // Bound rounding in midpoint, projection and distance at the largest supported coordinate.
            double span=Math.max(Navigation.distance(start,middle),Navigation.distance(end,middle));
            centres.within(middle,span+8*Math.ulp(32768.0)).forEach(k->candidates.put(k,zones.get(k)));
        } else {
            if (start!=null) centres.within(start,0).forEach(k->candidates.put(k,zones.get(k)));
            if (end!=null) centres.within(end,0).forEach(k->candidates.put(k,zones.get(k)));
        }
        var result=new ArrayList<Events.Crossing>();
        candidates.forEach((key,zone)->{
            boolean before=zone.inside(start),after=zone.inside(end);
            boolean swept=segment && !before && !after && zone.crosses(start,end);
            if (!before && after || swept) result.add(new Events.Crossing(key,true));
            if (before && !after || swept) result.add(new Events.Crossing(key,false));
        });
        return List.copyOf(result);
    }
}
