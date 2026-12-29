package de.jadventure.world.movement;

import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.terrain.ChunkMap;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.PriorityQueue;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/**
 * Searches a half-unit grid between continuous endpoints. Every edge, including
 * shortcut and diagonal edges, must clear the full swept disk of the walker.
 */
public final class Navigation {
    /** Number of grid intervals per map unit. */
    private static final int SCALE = 2;
    /** Map dimensions and stationary barriers. */
    private final Terrain map;
    /** Moving bodies, sampled when planning begins. */
    private final List<Obstacle> actors;
    /** Radius around the walker's center. */
    private final double radius;
    /** Additional movement boundary of a hostile authored NPC. */
    private final SettlementProtection settlement;
    /** Optional finite range of the moving resident. */
    private final Population.Range residence;
    /** Stride of the flat cost and predecessor arrays. */
    private final int width;
    /** Number of rows of candidate waypoints. */
    private final int height;

    /**
     * A queued A* candidate.
     * @param cell grid index
     * @param distance known path cost from start
     * @param total path cost plus an admissible estimate for the remainder
     */
    private record Candidate(int cell, double distance, double total) {}

    /**
     * Captures a fixed view of passable space for one planning operation.
     * @param map zone geometry
     * @param radius moving body's radius
     * @param actors other bodies, excluding the moving one
     */
    public Navigation(Terrain map, double radius, List<Obstacle> actors) {
        this(map,radius,actors,SettlementProtection.NONE);
    }

    /** Captures the same terrain and bodies together with a movement restriction.
     * @param map zone geometry
     * @param radius moving body's radius
     * @param actors other bodies, excluding the moving one
     * @param settlement stay outside this authored protection */
    Navigation(Terrain map, double radius, List<Obstacle> actors, SettlementProtection settlement) {
        this(map,radius,actors,settlement,null);
    }

    /**
     * @param map zone geometry
     * @param radius moving body's radius
     * @param actors other bodies, excluding the moving one
     * @param settlement stay outside this authored protection
     * @param residence allowed movement area, or null
     */
    public Navigation(Terrain map,double radius,List<Obstacle> actors,SettlementProtection settlement,
               Population.Range residence) {
        this.map = map;
        this.radius = radius;
        this.actors = List.copyOf(actors);
        this.settlement = settlement;
        this.residence = residence;
        width = 1 + (int) (map.width() * SCALE);
        height = 1 + (int) (map.height() * SCALE);
    }

    /**
     * Measures straight-line distance.
     * @param a first point
     * @param b second point
     * @return separation in world units
     */
    public static double distance(Point a, Point b) {
        return Math.hypot(a.x() - b.x(), a.y() - b.y());
    }

    /**
     * Tests a segment in relative coordinates against a disk at the origin.
     * This also handles a pair of simultaneously moving bodies by subtracting
     * their coordinates at each endpoint.
     * @param x initial relative X
     * @param y initial relative Y
     * @param endX final relative X
     * @param endY final relative Y
     * @param clearance sum of radii
     * @return true if the entire segment stays at least the required distance away
     */
    public static boolean separated(double x, double y, double endX, double endY, double clearance) {
        double dx = endX - x;
        double dy = endY - y;
        double squared = dx * dx + dy * dy;
        double t = squared == 0 ? 0 : Math.clamp(-(x * dx + y * dy) / squared, 0, 1);
        double cx = x + t * dx;
        double cy = y + t * dy;
        return cx * cx + cy * cy >= clearance * clearance;
    }

    /**
     * Tests static or dynamic barriers against a swept segment.
     * @param from initial center
     * @param to final center
     * @param radius radius, zero for line of sight
     * @param obstacles circles to test
     * @return whether the move avoids all barriers
     */
    private static boolean clear(Point from, Point to, double radius, Collection<Obstacle> obstacles) {
        for (Obstacle obstacle : obstacles) {
            if (!obstacle.solid()) continue;
            if (!separated(from.x() - obstacle.x(), from.y() - obstacle.y(),
                    to.x() - obstacle.x(), to.y() - obstacle.y(), radius + obstacle.radius())) {
                return false;
            }
        }
        return true;
    }

    /** Tests a swept disc against water cells, including the rounded corners.
     * @param from start
     * @param to end
     * @param r body radius or zero for pickup rays
     * @return true if the whole segment stays on dry ground
     */
    private boolean dry(Point from, Point to, double r) {
        return dry(from,to,r,false);
    }

    /** Compare the same swept segment with and without the unknown boundary.
     * @param from starting centre
     * @param to endpoint
     * @param r radius
     * @param probe ignore unknown cells only to identify an exploration edge
     * @return whether the requested clearance holds */
    private boolean dry(Point from,Point to,double r,boolean probe) {
        if (map instanceof org.jadv.protocol.terrain.MapData small && small.rows().isEmpty()) return true;
        if ((map.width()>64 || map.height()>64) && distance(from,to)>4) {
            var middle=new Point((from.x()+to.x())*.5,(from.y()+to.y())*.5);
            return dry(from,middle,r,probe) && dry(middle,to,r,probe);
        }
        int left = Math.max(0, (int)Math.floor(Math.min(from.x(),to.x()) - r));
        int top = Math.max(0, (int)Math.floor(Math.min(from.y(),to.y()) - r));
        double right = Math.min(map.width()-1, Math.max(from.x(),to.x()) + r);
        double bottom = Math.min(map.height()-1, Math.max(from.y(),to.y()) + r);
        for (int y=top; y<=bottom; y++) {
            for (int x=left; x<=right; x++) {
                if (map instanceof Chart) {
                    char cell=map.cell(x,y);
                    if (cell=='?'?probe:!map.solid(cell)) continue;
                } else if (!map.solid(x,y)) continue;
                if (touches(from,to,r,x,y)) return false;
            }
        }
        return true;
    }

    /** Identify a changed square touched by the footprint, including rounded corners.
     * @param from initial centre
     * @param to endpoint
     * @param r radius
     * @param x column
     * @param y row
     * @return whether the edge depends on this square */
    public static boolean touches(Point from,Point to,double r,int x,int y) {
        if (intersects(from,to,x-r,y,x+1+r,y+1) || intersects(from,to,x,y-r,x+1,y+1+r)) return true;
        for (int cx=x;cx<=x+1;cx++) for (int cy=y;cy<=y+1;cy++) {
            if (!separated(from.x()-cx,from.y()-cy,to.x()-cx,to.y()-cy,r)) return true;
        }
        return false;
    }

    /** Separating-axis test between a segment and an axis-aligned rectangle.
     * @param a start
     * @param b end
     * @param left minimum x
     * @param top minimum y
     * @param right maximum x
     * @param bottom maximum y
     * @return whether the segment touches the rectangle
     */
    private static boolean intersects(Point a, Point b, double left, double top, double right, double bottom) {
        if (Math.max(a.x(), b.x()) < left || Math.min(a.x(), b.x()) > right
                || Math.max(a.y(), b.y()) < top || Math.min(a.y(), b.y()) > bottom) return false;
        double dx = b.x()-a.x(), dy = b.y()-a.y();
        double twiceOffset = dx*(top+bottom-2*a.y()) - dy*(left+right-2*a.x());
        return Math.abs(twiceOffset) <= Math.abs(dx)*(bottom-top) + Math.abs(dy)*(right-left);
    }

    /**
     * Checks that an entire body fits in the map.
     * @param p proposed center
     * @return whether inside the closed walkable bounds
     */
    boolean inside(Point p) {
        return p.x() >= radius && p.x() < map.width() && p.x() <= map.width() - radius
                && p.y() >= radius && p.y() < map.height() && p.y() <= map.height() - radius;
    }

    /**
     * Checks travel or a stationary placement against terrain and actors.
     * @param from starting center
     * @param to intended center
     * @return whether the indicated move is legal
     */
    public boolean canMove(Point from, Point to) {
        try { return clearMove(from,to); }
        catch (ChunkMap.Unavailable pending) { return false; }
    }

    /** A placement must distinguish unavailable data from an actual obstruction.
     * @param from current position
     * @param to requested endpoint
     * @return true after a full geometry check
     * @throws ChunkMap.Unavailable if the move needs to be retried after loading */
    public boolean clearMove(Point from,Point to) {
        return inside(from) && inside(to) && !settlement.crosses(from,to,radius)
                && (residence==null || residence.permits(from,to,radius))
                && !map.edgeBarrier(from,to,radius,false) && dry(from,to,radius) && clear(from, to, radius, map.obstacles())
                && clear(from, to, radius, actors);
    }

    /** Used only after a failed clearance test on a personal map.
     * @param from last safe point
     * @param to proposed next point
     * @return whether only unknown terrain prevented the segment */
    public boolean frontier(Point from,Point to) {
        return map instanceof Chart && inside(from) && inside(to) && !settlement.crosses(from,to,radius)
                && (residence==null || residence.permits(from,to,radius))
                && !map.edgeBarrier(from,to,radius,false) && dry(from,to,radius,true)
                && clear(from,to,radius,map.obstacles()) && clear(from,to,radius,actors);
    }

    /**
     * Checks whether a pickup or destination has been reached. Bodies on the
     * ground do not hide an item, but a rock or pond can block access.
     * @param here current position
     * @param target goal or item position
     * @param reach positive for items, zero for ordinary travel
     * @return true if near enough with a free line of access
     */
    public boolean reached(Point here, Point target, double reach) {
        try { return distance(here, target)<=reach && !settlement.crosses(here,target,0)
                && !map.edgeBarrier(here,target,0,false) && dry(here,target,0) && clear(here,target,0,map.obstacles()); }
        catch (ChunkMap.Unavailable pending) { return false; }
    }

    /**
     * Searches for a valid path to an exact point or to any reachable pickup
     * location. The last point need not be a grid point.
     * @param from current center
     * @param target destination
     * @param reach acceptable item distance, zero for travel
     * @return future waypoints in order, or an empty queue on failure or arrival
     */
    public Deque<Point> route(Point from, Point target, double reach) {
        long started=System.nanoTime();
        try {
            if (map instanceof Chart) return new RouteSearch(this).plan(from,target,reach).points();
            return compute(from,target,reach);
        }
        finally { paths.record(System.nanoTime()-started); }
    }

    /** Per-process path costs. */
    public static final Timings paths=new Timings();

    /**
     * @param from initial position
     * @param target goal
     * @param reach permitted distance
     * @return remaining route
     */
    private Deque<Point> compute(Point from,Point target,double reach) {
        if (!inside(from) || reach==0 && !inside(target)) return new ArrayDeque<>();
        if (reached(from, target, reach)) return new ArrayDeque<>();
        if (canMove(from, target)) return new ArrayDeque<>(List.of(target));
        if ((map.width()>64 || map.height()>64)) return new RouteSearch(this).sparse(from,target,reach).points();
        if (reach == 0 && !canMove(target, target)) return new ArrayDeque<>();
        double[] costs = new double[width * height];
        int[] previous = new int[costs.length];
        Arrays.fill(costs, Double.POSITIVE_INFINITY);
        PriorityQueue<Candidate> queue = new PriorityQueue<>(Comparator.comparingDouble(Candidate::total)
                .thenComparingInt(Candidate::cell));
        // A non-grid starting point may have several valid connections.
        visitNeighbors(-1, from, 0, target, costs, previous, queue);
        while (!queue.isEmpty()) {
            Candidate next = queue.remove();
            if (next.distance() > costs[next.cell()]) continue;
            Point here = center(next.cell());
            if (reached(here, target, reach) || canMove(here, target)) {
                Deque<Point> path = new ArrayDeque<>();
                if (!reached(here, target, reach)) path.add(target);
                for (int i = next.cell(); i >= 0; i = previous[i]) path.addFirst(center(i));
                return shortcuts(from, path);
            }
            visitNeighbors(next.cell(), here, next.distance(), target, costs, previous, queue);
        }
        return new ArrayDeque<>();
    }

    /** Upper limit on stored candidates per request, including superseded entries. */
    static final int SEARCH_LIMIT=8192;

    /**
     * Relaxes each traversable edge of a grid cell or arbitrary start point.
     * @param current index of the cell or -1 at the true start
     * @param here position of current node
     * @param cost best cost to reach this node
     * @param target goal position
     * @param costs best known path costs by cell
     * @param previous predecessor indices by cell
     * @param queue candidates awaiting expansion
     */
    private void visitNeighbors(int current, Point here, double cost, Point target,
                                double[] costs, int[] previous, PriorityQueue<Candidate> queue) {
        int cx = (int) Math.round(here.x() * SCALE);
        int cy = (int) Math.round(here.y() * SCALE);
        for (int y = Math.max(0, cy - 1); y <= Math.min(height - 1, cy + 1); y++) {
            for (int x = Math.max(0, cx - 1); x <= Math.min(width - 1, cx + 1); x++) {
                int i = y * width + x;
                if (costs[i] <= cost) continue;
                Point p = center(i);
                double candidate = cost + distance(here, p);
                if (candidate < costs[i] && canMove(here, p)) {
                    costs[i] = candidate;
                    previous[i] = current;
                    queue.add(new Candidate(i, candidate, candidate + distance(p, target)));
                }
            }
        }
    }

    /**
     * Removes unnecessary bends without allowing obstacle clipping.
     * @param from current position
     * @param raw unshortened path, consumed during processing
     * @return new legal waypoints
     */
    private Deque<Point> shortcuts(Point from, Deque<Point> raw) {
        Deque<Point> result = new ArrayDeque<>();
        Point anchor = from;
        while (!raw.isEmpty()) {
            Point node = raw.removeFirst();
            while (!raw.isEmpty() && canMove(anchor, raw.peekFirst())) node = raw.removeFirst();
            if (!node.equals(anchor)) result.addLast(node);
            anchor = node;
        }
        return result;
    }

    /** Searches only the same connected terrain for a free correction next to an intended goal.
     * @param from obstructed position in this connected region
     * @param preferred intended correction point
     * @param occupied same terrain including dynamic placement obstacles
     * @param protection authored protection boundary, including for normally friendly movement
     * @param usable additional eligibility around the intended correction
     * @return nearest validated point, or null when no such point exists
     * @throws ChunkMap.Unavailable if placement depends on pending terrain */
    public Point correction(Point from,Point preferred,Navigation occupied,SettlementProtection protection,
                     java.util.function.Predicate<Point> usable) {
        var candidates=new java.util.ArrayList<Point>();
        candidates.add(preferred);
        for (int dy=-4;dy<=4;dy++) for (int dx=-4;dx<=4;dx++)
            if (dx*dx+dy*dy<=16 && (dx!=0 || dy!=0))
                candidates.add(new Point(preferred.x()+dx*.5,preferred.y()+dy*.5));
        candidates.sort(Comparator.comparingDouble(candidate->distance(preferred,candidate)));
        for (var candidate:candidates) {
            if (candidate.equals(from) || !inside(candidate) || protection.crosses(from,candidate,radius)
                    || map.edgeBarrier(from,candidate,radius,false) || !usable.test(candidate)
                    || !occupied.clearMove(candidate,candidate)) continue;
            if (clearMove(from,candidate)) return candidate;
            var route=route(from,candidate,0);
            if (candidate.equals(route.peekLast())) return candidate;
        }
        return null;
    }

    /**
     * Finds a free point near a saved location occupied during a player's absence.
     * @param saved preferred position
     * @return nearest free grid point or the original position
     * @throws ChunkMap.Unavailable if the caller must retry after loading
     * @throws IllegalStateException if no suitable point is in range
     */
    public Point freeSpawn(Point saved) {
        if (clearMove(saved, saved)) return saved;
        Point best = null;
        double min = Double.POSITIVE_INFINITY;
        int left=0,top=0,right=width-1,bottom=height-1;
        if ((map.width()>64 || map.height()>64)) {
            if (!inside(saved)) throw new IllegalStateException("Start außerhalb der Karte");
            int cx=(int)Math.round(saved.x()*SCALE),cy=(int)Math.round(saved.y()*SCALE);
            left=Math.max(0,cx-32);
            top=Math.max(0,cy-32);
            right=Math.min(right,cx+32);
            bottom=Math.min(bottom,cy+32);
        }
        for (int y=top;y<=bottom;y++) for (int x=left;x<=right;x++) {
            Point candidate = new Point(x/(double)SCALE,y/(double)SCALE);
            double distance = distance(candidate, saved);
            if (distance < min && clearMove(candidate, candidate)) {
                min = distance;
                best = candidate;
            }
        }
        if (best == null) throw new IllegalStateException("Kein freier Startpunkt");
        return best;
    }

    /**
     * Looks up a waypoint by its flattened index.
     * @param index grid index
     * @return continuous position
     */
    private Point center(int index) {
        return new Point((index % width) / (double) SCALE, (index / width) / (double) SCALE);
    }

    /**
     * Applies the same static footprint checks used by movement to an authored point.
     * @param terrain checked level terrain
     * @param point exact world position
     * @param radius required footprint radius
     * @return whether the footprint clears static limits and collision
     */
    public static boolean supportsPlacement(Terrain terrain,Point point,double radius) {
        return new Navigation(terrain,radius,List.of()).clearMove(point,point);
    }

    /** Personal geometry. An unknown cell has no inferred surface. */
    public interface Chart extends Terrain {}

    /** @param terrain exact door view
     * @param from viewer position
     * @param edge authored door
     * @return true for an unobstructed approach to the handle */
    public static boolean doorReachable(Terrain terrain,Point from,FieldEdge edge) {
        var point=edge.centre();
        if (Navigation.distance(from,point)>Game.REACH) return false;
        // Stop short of the target leaf so it does not block its own handle.
        var toward=new Point(point.x()+(from.x()-point.x())*.01,point.y()+(from.y()-point.y())*.01);
        return toward.x()>=0 && toward.y()>=0 && toward.x()<terrain.width() && toward.y()<terrain.height()
                && new Navigation(terrain,0,List.of()).reached(from,toward,Game.REACH);
    }
}
