package de.jadventure.world;

import org.jadv.protocol.Terrain;
import org.jadv.protocol.Obstacle;
import org.jadv.protocol.Point;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Searches a half-unit grid between continuous endpoints. Every edge, including
 * shortcut and diagonal edges, must clear the full swept disk of the walker.
 */
final class Navigation {
    /** Number of grid intervals per map unit. */
    private static final int SCALE = 2;
    /** Map dimensions and stationary barriers. */
    private final Terrain map;
    /** Moving bodies, sampled when planning begins. */
    private final List<Obstacle> actors;
    /** Radius around the walker's center. */
    private final double radius;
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
    Navigation(Terrain map, double radius, List<Obstacle> actors) {
        this.map = map;
        this.radius = radius;
        this.actors = List.copyOf(actors);
        width = 1 + (int) (map.width() * SCALE);
        height = 1 + (int) (map.height() * SCALE);
    }

    /**
     * Measures straight-line distance.
     * @param a first point
     * @param b second point
     * @return separation in world units
     */
    static double distance(Point a, Point b) {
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
    static boolean separated(double x, double y, double endX, double endY, double clearance) {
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
        if (map instanceof org.jadv.protocol.MapData small && small.rows().isEmpty()) return true;
        if ((map.width()>64 || map.height()>64) && distance(from,to)>4) {
            var middle=new Point((from.x()+to.x())*.5,(from.y()+to.y())*.5);
            return dry(from,middle,r) && dry(middle,to,r);
        }
        int left = Math.max(0, (int)Math.floor(Math.min(from.x(),to.x()) - r));
        int top = Math.max(0, (int)Math.floor(Math.min(from.y(),to.y()) - r));
        double right = Math.min(map.width()-1, Math.max(from.x(),to.x()) + r);
        double bottom = Math.min(map.height()-1, Math.max(from.y(),to.y()) + r);
        for (int y=top; y<=bottom; y++) {
            for (int x=left; x<=right; x++) {
                if (!map.solid(x,y)) continue;
                if (intersects(from,to,x-r,y,x+1+r,y+1) || intersects(from,to,x,y-r,x+1,y+1+r)) return false;
                for (int cx=x; cx<=x+1; cx++) {
                    for (int cy=y; cy<=y+1; cy++) {
                        if (!separated(from.x()-cx,from.y()-cy,to.x()-cx,to.y()-cy,r)) return false;
                    }
                }
            }
        }
        return true;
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
    private boolean inside(Point p) {
        return p.x() >= radius && p.x() < map.width() && p.x() <= map.width() - radius
                && p.y() >= radius && p.y() < map.height() && p.y() <= map.height() - radius;
    }

    /**
     * Checks travel or a stationary placement against terrain and actors.
     * @param from starting center
     * @param to intended center
     * @return whether the indicated move is legal
     */
    boolean canMove(Point from, Point to) {
        return inside(from) && inside(to) && dry(from,to,radius) && clear(from, to, radius, map.obstacles())
                && clear(from, to, radius, actors);
    }

    /**
     * Checks whether a pickup or destination has been reached. Bodies on the
     * ground do not hide an item, but a rock or pond can block access.
     * @param here current position
     * @param target goal or item position
     * @param reach positive for items, zero for ordinary travel
     * @return true if near enough with a free line of access
     */
    boolean reached(Point here, Point target, double reach) {
        return distance(here, target) <= reach && dry(here,target,0) && clear(here, target, 0, map.obstacles());
    }

    /**
     * Searches for a valid path to an exact point or to any reachable pickup
     * location. The last point need not be a grid point.
     * @param from current center
     * @param target destination
     * @param reach acceptable item distance, zero for travel
     * @return future waypoints in order, or an empty queue on failure or arrival
     */
    Deque<Point> route(Point from, Point target, double reach) {
        long started=System.nanoTime();
        try { return compute(from,target,reach); }
        finally { paths.record(System.nanoTime()-started); }
    }

    /** Per-process path costs. */
    static final Timings paths=new Timings();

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
        if ((map.width()>64 || map.height()>64)) return sparseRoute(from,target,reach);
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

    /**
     * @param point grid or start point
     * @param previous predecessor, null at start
     * @param distance path length in metres
     * @param estimate weighted remaining cost plus distance
     */
    private record Step(Point point,Step previous,double distance,double estimate) {}

    /** Upper limit on stored candidates per request, including superseded entries. */
    static final int SEARCH_LIMIT=8192;
    /** Steps in half-metre cells, longest first. */
    private static final int[] STRIDES={16,1};

    /**
     * Mixes half-metre edges for narrow passages with long open-ground strides.
     * Each candidate has a checked connection to its predecessor. No array spans the map.
     * @param from current centre
     * @param target goal
     * @param reach collection radius
     * @return validated segments, or no route within the search budget
     */
    private Deque<Point> sparseRoute(Point from,Point target,double reach) {
        var path=new ArrayDeque<Point>();
        if (reach==0 && !canMove(target,target)) return path;
        var open=new PriorityQueue<Step>(Comparator.comparingDouble(Step::estimate)
                .thenComparingDouble(step -> step.point().x()).thenComparingDouble(step -> step.point().y()));
        var best=new HashMap<Point,Step>();
        var first=new Step(from,null,0,distance(from,target));
        open.add(first);
        best.put(from,first);
        int allocated=1;
        while (!open.isEmpty()) {
            var step=open.remove();
            var point=step.point();
            if (best.get(point)!=step) continue;
            double remaining=distance(point,target);
            boolean arrived=remaining<=reach && reached(point,target,reach);
            if (arrived || remaining<=32 && canMove(point,target)) {
                if (!arrived) path.add(target);
                for (var link=step;link.previous()!=null;link=link.previous()) path.addFirst(link.point());
                return path;
            }
            if (allocated>=SEARCH_LIMIT) continue;
            int cx=(int)Math.round(point.x()*SCALE),cy=(int)Math.round(point.y()*SCALE);
            expand: for (int stride : STRIDES) {
                for (int dy=-1;dy<=1;dy++) for (int dx=-1;dx<=1;dx++) {
                    if (dx==0 && dy==0) continue;
                    var next=new Point((cx+dx*stride)/(double)SCALE,(cy+dy*stride)/(double)SCALE);
                    if (!inside(next)) continue;
                    double cost=step.distance()+distance(point,next);
                    var other=best.get(next);
                    if (other!=null && other.distance()<=cost) continue;
                    if (!canMove(point,next)) continue;
                    if (allocated>=SEARCH_LIMIT) break expand;
                    allocated++;
                    var link=new Step(next,step,cost,cost+1.25*distance(next,target));
                    best.put(next,link);
                    open.add(link);
                }
            }
        }
        return path;
    }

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

    /**
     * Finds a free point near a saved location occupied during a player's absence.
     * @param saved preferred position
     * @return nearest free grid point or the original position
     * @throws IllegalStateException if the zone is full
     */
    Point freeSpawn(Point saved) {
        if (canMove(saved, saved)) return saved;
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
            Point candidate = center(y*width+x);
            double distance = distance(candidate, saved);
            if (distance < min && canMove(candidate, candidate)) {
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
}
