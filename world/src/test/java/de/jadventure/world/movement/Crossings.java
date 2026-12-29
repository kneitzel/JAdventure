package de.jadventure.world.movement;

import java.util.ArrayDeque;
import java.util.HashSet;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Experimental graph, rebuilt for every fully remembered course and body.
 * One candidate crossing per directed chunk boundary. The fine search may
 * reject a crossing if the approach inside the chunk is disconnected. */
@lombok.RequiredArgsConstructor
public final class Crossings {
    /** Checked geometry for this body. */
    private final Navigation navigation;
    /** Number of discovered pages. */
    public int nodes;
    /** Number of full-width border tests. */
    public int probes;

    /** A coarse predecessor and the crossing used to enter this page.
     * @param previous earlier page or null
     * @param entry point beyond the border */
    private record Page(Page previous,Point entry) {}

    /** Locate the page containing a centre.
     * @param p centre inside a page
     * @return first column and first row in metres */
    private static Point origin(Point p) {
        return new Point((int)p.x()/Terrain.EDGE*Terrain.EDGE,(int)p.y()/Terrain.EDGE*Terrain.EDGE);
    }

    /** Search adjacent pages in breadth-first order.
     * @param start initial position
     * @param goal final position
     * @return guide points, empty on failure */
    public ArrayDeque<Point> guide(Point start,Point goal) {
        var path=new ArrayDeque<Point>();
        var seen=new HashSet<Point>();
        var queue=new ArrayDeque<Page>();
        queue.add(new Page(null,start));
        seen.add(origin(start));
        nodes++;
        while (!queue.isEmpty() && nodes<=256) {
            var next=queue.remove();
            var base=origin(next.entry);
            if (base.equals(origin(goal))) {
                path.add(goal);
                for (var link=next;link.previous!=null;link=link.previous) path.addFirst(link.entry);
                return path;
            }
            for (int direction=0;direction<4;direction++) {
                boolean across=direction<2;
                int sign=direction%2==0?1:-1;
                double border=(across?base.x():base.y())+(sign>0?Terrain.EDGE:0);
                double near=border-.5*sign,far=border+.5*sign;
                Point best=null;
                for (int i=0;i<Terrain.EDGE;i++) {
                    double side=(across?base.y():base.x())+i+.5;
                    var a=across?new Point(near,side):new Point(side,near);
                    var b=across?new Point(far,side):new Point(side,far);
                    if (!navigation.inside(b) || seen.contains(origin(b))) continue;
                    probes++;
                    if (navigation.canMove(a,b) && (best==null || Navigation.distance(b,goal)<Navigation.distance(best,goal))) best=b;
                }
                if (best!=null && seen.add(origin(best))) {
                    queue.add(new Page(next,best));
                    nodes++;
                }
            }
        }
        return path;
    }
}
