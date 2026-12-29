package de.jadventure.world;

import de.jadventure.world.movement.Crossings;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.movement.RouteSearch;
import java.lang.management.ManagementFactory;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Locale;
import org.jadv.protocol.terrain.Point;

/** Repeat identical, fully known walking cases with and without a coarse graph. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class RouteCheck {
    /** Ordered comparison variants. */
    private enum Method {
        /** Single connection with no detour. */
        DIRECT,
        /** Personal planner. */
        LOCAL,
        /** Same sections with mixed step lengths. */
        COMBINED,
        /** Chunk crossings followed by local refinement. */
        COARSE
    }

    /** Platform-thread allocation counter for the timed planning call. */
    private static final com.sun.management.ThreadMXBean HEAP=
            ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);

    /** One end-to-end attempt including any refined sections.
     * @param points path taken
     * @param outcome termination
     * @param nodes grid or page candidates
     * @param probes clearance queries */
    private record Trip(ArrayDeque<Point> points,String outcome,int nodes,int probes) {}

    /** Compare alternatives from the same start.
     * @param nav movement permissions
     * @param course immutable course
     * @param method tested variant
     * @return complete route or the last safe prefix */
    private static Trip run(Navigation nav,Course course,Method method) {
        Point here=course.from();
        var result=new ArrayDeque<Point>();
        if (method==Method.DIRECT) {
            if (nav.canMove(here,course.goal())) result.add(course.goal());
            return new Trip(result,result.isEmpty()?"OBSTRUCTED":"GOAL",0,1);
        }
        var goals=new ArrayDeque<Point>();
        int nodes=0,probes=0;
        if (method==Method.COARSE) {
            var graph=new Crossings(nav);
            goals=graph.guide(here,course.goal());
            nodes=graph.nodes;
            probes=graph.probes;
        }
        boolean combined=method==Method.COMBINED;
        if (goals.isEmpty()) goals.add(course.goal());
        for (int sections=0;sections<32 && !goals.isEmpty();sections++) {
            var search=new RouteSearch(nav);
            var leg=combined?search.combined(here,goals.getFirst()):search.plan(here,goals.getFirst(),0);
            nodes+=leg.nodes();
            probes+=leg.probes();
            result.addAll(leg.points());
            if (leg.outcome()==RouteSearch.Outcome.GOAL) goals.removeFirst();
            else if (leg.outcome()!=RouteSearch.Outcome.SECTION) return new Trip(result,leg.outcome().name(),nodes,probes);
            if (!result.isEmpty()) here=result.getLast();
        }
        return new Trip(result,goals.isEmpty()?"GOAL":"BUDGET",nodes,probes);
    }

    /** Recheck the path outside the timed interval.
     * @param course ground and endpoints
     * @param nav same geometry as used for planning
     * @param trip measured result
     * @return length in metres
     * @throws AssertionError on an unsafe or falsely completed route */
    private static double verify(Course course,Navigation nav,Trip trip) {
        double length=0;
        Point p=course.from();
        for (var point:trip.points) {
            if (!nav.canMove(p,point)) throw new AssertionError(course);
            length+=Navigation.distance(p,point);
            p=point;
        }
        if (p.equals(course.goal())!=trip.outcome.equals("GOAL")) throw new AssertionError(course);
        return length;
    }

    /** Print one row per course and planner.
     * @param args unused
     * @throws IllegalStateException when the VM cannot supply the allocation counter */
    public static void main(String[] args) {
        if (HEAP==null || HEAP.getCurrentThreadAllocatedBytes()<0) throw new IllegalStateException("Allocation counter");
        System.out.println("course,method,outcome,nodes,probes,metres,medianNs,allocated");
        for (var course:Course.examples()) {
            var nav=new Navigation(course,course.radius(),java.util.List.of());
            for (var method:Method.values()) {
                var times=new long[7];
                var bytes=new long[7];
                Trip trip=null;
                for (int i=-3;i<times.length;i++) {
                    long allocated=HEAP.getCurrentThreadAllocatedBytes(),start=System.nanoTime();
                    trip=run(nav,course,method);
                    long elapsed=System.nanoTime()-start;
                    if (i>=0) {
                        times[i]=elapsed;
                        bytes[i]=HEAP.getCurrentThreadAllocatedBytes()-allocated;
                    }
                    verify(course,nav,trip);
                }
                Arrays.sort(times);
                Arrays.sort(bytes);
                System.out.printf(Locale.ROOT,"%s,%s,%s,%d,%d,%.3f,%d,%d%n",course.name(),method.name().toLowerCase(Locale.ROOT),trip.outcome,
                        trip.nodes,trip.probes,verify(course,nav,trip),times[3],bytes[3]);
            }
        }
    }
}
