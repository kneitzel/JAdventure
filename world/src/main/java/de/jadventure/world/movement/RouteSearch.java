package de.jadventure.world.movement;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.PriorityQueue;
import org.jadv.protocol.terrain.Point;

import static de.jadventure.world.movement.Navigation.distance;

/** One bounded search. Only the returned section survives the planning call. */
@lombok.RequiredArgsConstructor
public final class RouteSearch {
    /** Combined open-ground and half-metre steps, measured in half metres. */
    private static final int[] STRIDES={16,1};
    /** Local comparison with no long strides. */
    private static final int[] LOCAL={1};
    /** Maximum length of a straight connection on the personal chart. */
    static final int SECTION=32;
    /** Maximum number of segment tests, including unsuccessful shortcuts. */
    static final int PROBES=32768;

    /** Collision and knowledge rules for one body. */
    private final Navigation navigation;
    /** Number of candidates allocated, including superseded ones. */
    private int nodes;
    /** Number of clearance queries made by this search. */
    private int probes;

    /** Completion of the requested goal or reason for a shorter result. */
    public enum Outcome {
        /** The entire remaining order fits. */
        GOAL,
        /** Observe from the end of the safe section before continuing. */
        SECTION,
        /** The known destination is invalid or the search exhausted the reachable set. */
        BLOCKED,
        /** No safe progress found inside the work limit. */
        BUDGET
    }

    /** Pending points belong to the caller, never to a worker or another actor.
     * @param points checked waypoints
     * @param outcome termination reason
     * @param nodes candidates created
     * @param probes clearance queries */
    public record Result(Deque<Point> points,Outcome outcome,int nodes,int probes) {}

    /** One ranked position in the sparse search.
     * @param point location
     * @param previous predecessor, absent at the start
     * @param cost metres from the start
     * @param estimate priority including remaining distance */
    private record Step(Point point,Step previous,double cost,double estimate) {}

    /** Return a route without retaining the search tree.
     * @param end last queued candidate or null
     * @param extra final continuous endpoint or null
     * @param outcome status of the whole trip
     * @return traversable prefix and work counters */
    private Result finish(Step end,Point extra,Outcome outcome) {
        var path=new ArrayDeque<Point>();
        if (extra!=null) path.add(extra);
        for (var link=end;link!=null && link.previous!=null;link=link.previous) path.addFirst(link.point);
        return new Result(path,outcome,nodes,probes);
    }

    /** Check a candidate within the remaining work budget.
     * @param a start
     * @param b end
     * @return whether the entire connection is known and clear */
    private boolean open(Point a,Point b) {
        if (probes>=PROBES) return false;
        probes++;
        return navigation.canMove(a,b);
    }

    /** Identify the knowledge boundary within the work budget.
     * @param a last known point
     * @param b rejected endpoint
     * @return whether the connection ended at unobserved ground */
    private boolean unknown(Point a,Point b) {
        if (probes>=PROBES) return false;
        probes++;
        return navigation.frontier(a,b);
    }

    /** Plan a trip on the local half-metre grid.
     * @param from current position
     * @param target requested destination
     * @param reach permitted separation
     * @return bounded personal section */
    public Result plan(Point from,Point target,double reach) {
        return search(from,target,reach,LOCAL,Navigation.SEARCH_LIMIT,true);
    }

    /** Compare long strides against the released personal planner.
     * @param from current position
     * @param target destination
     * @return bounded section with both step lengths */
    public Result combined(Point from,Point target) {
        return search(from,target,0,STRIDES,Navigation.SEARCH_LIMIT,true);
    }

    /** Preserve the large-map search for ordinary geometry after the initial direct test.
     * @param from current position
     * @param target requested destination
     * @param reach permitted separation
     * @return search result */
    Result sparse(Point from,Point target,double reach) {
        return search(from,target,reach,STRIDES,Navigation.SEARCH_LIMIT,false);
    }

    /** Half-metre comparison with an explicit allocation ceiling.
     * @param from current position
     * @param target requested destination
     * @param limit candidate budget
     * @return checked section */
    Result local(Point from,Point target,int limit) {
        return search(from,target,0,LOCAL,limit,true);
    }

    /** Limit an observation retry to a local footprint.
     * @param from current location
     * @param goal requested destination
     * @return half-metre probe for deferred observations */
    public static Point ahead(Point from,Point goal) {
        return along(from,goal,distance(from,goal),.5);
    }

    /** Interpolate up to the requested distance without rounding a final point.
     * @param from origin
     * @param to destination
     * @param length distance between endpoints
     * @param metres maximum distance
     * @return point on the segment */
    private static Point along(Point from,Point to,double length,double metres) {
        if (length<=metres) return to;
        double f=metres/length;
        return new Point(from.x()+f*(to.x()-from.x()),from.y()+f*(to.y()-from.y()));
    }

    /** Locate the last known half-metre prefix. Never issue the speculative edge.
     * @param step current candidate
     * @param end bounded endpoint
     * @return a section ending before the first unknown surface, or null on obstruction */
    private Result edge(Step step,Point end) {
        double length=distance(step.point,end);
        Point last=step.point;
        for (int i=1;i<=Math.ceil(length*2);i++) {
            var next=along(step.point,end,length,i*.5);
            if (!open(last,next)) {
                if (!unknown(last,next) || last==step.point && step.previous==null) return null;
                return finish(step,last==step.point?null:last,Outcome.SECTION);
            }
            last=next;
        }
        return null;
    }

    /** Rank connections on the caller's geometry. A failed speculative edge
     * can stop a section only after progress towards the original target.
     * @param from current centre
     * @param target requested centre
     * @param reach accepted separation
     * @param strides grid step lengths
     * @param limit maximum created nodes
     * @param personal allow a shorter section
     * @return safe points, search cost and reason */
    private Result search(Point from,Point target,double reach,int[] strides,int limit,boolean personal) {
        if (!navigation.inside(from) || reach==0 && !navigation.inside(target))
            return finish(null,null,Outcome.BLOCKED);
        boolean known=reach==0 && open(target,target);
        if (reach==0 && !known && !unknown(target,target)) return finish(null,null,Outcome.BLOCKED);
        var first=new Step(from,null,0,distance(from,target));
        if (first.estimate<=reach) {
            probes++;
            if (navigation.reached(from,target,reach)) return finish(null,null,Outcome.GOAL);
        }
        var direct=along(from,target,first.estimate,SECTION);
        if (personal && open(from,direct)) return finish(null,direct,direct==target?Outcome.GOAL:Outcome.SECTION);
        Result fallback=personal?edge(first,direct):null;
        if (fallback!=null && !known) return fallback;
        var queue=new PriorityQueue<Step>(Comparator.comparingDouble(Step::estimate)
                .thenComparingDouble(step -> step.point.x()).thenComparingDouble(step -> step.point.y()));
        var best=new HashMap<Point,Step>();
        queue.add(first);
        best.put(from,first);
        nodes=1;
        while (!queue.isEmpty() && probes<PROBES) {
            var step=queue.remove();
            var point=step.point;
            if (best.get(point)!=step) continue;
            double remaining=distance(point,target);
            if (remaining<=reach) {
                probes++;
                if (navigation.reached(point,target,reach)) return finish(step,null,Outcome.GOAL);
            }
            if (step!=first && (remaining<=SECTION || personal && remaining<first.estimate)) {
                var end=along(point,target,remaining,SECTION);
                if (open(point,end)) return finish(step,end,end==target?Outcome.GOAL:Outcome.SECTION);
                if (personal && fallback==null && remaining<first.estimate && unknown(point,end)) {
                    fallback=edge(step,end);
                    if (fallback!=null && !known) return fallback;
                }
            }
            if (nodes>=limit) continue;
            int cx=(int)Math.round(point.x()*2),cy=(int)Math.round(point.y()*2);
            expand: for (int stride:strides) {
                for (int dy=-1;dy<=1;dy++) for (int dx=-1;dx<=1;dx++) {
                    if (dx==0 && dy==0) continue;
                    var next=new Point((cx+dx*stride)*.5,(cy+dy*stride)*.5);
                    if (!navigation.inside(next)) continue;
                    double cost=step.cost+distance(point,next);
                    var other=best.get(next);
                    if (other!=null && other.cost<=cost || !open(point,next)) continue;
                    var link=new Step(next,step,cost,cost+1.25*distance(next,target));
                    best.put(next,link);
                    queue.add(link);
                    if (++nodes>=limit) break expand;
                }
            }
        }
        if (fallback!=null) return new Result(fallback.points,Outcome.SECTION,nodes,probes);
        return finish(null,null,nodes>=limit || probes>=PROBES?Outcome.BUDGET:Outcome.BLOCKED);
    }
}
