package de.jadventure.world.content.level;

import de.jadventure.world.movement.Navigation;
import java.util.ArrayList;
import java.util.List;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Deterministic placement shared by live population activation and offline authoring. */
public final class AuthoredHomes {
    private static final double FINE_GRID=.5;

    /** @param centre occupied point @param radius its footprint in metres */
    public record Occupied(Point centre,double radius) {}

    /** @param shape area containing the homes @param count requested population @param spacing minimum separation
     * @param confined whether footprints must remain inside the shape @param footprint NPC radius in metres
     * @param protectedBody whether the NPC may enter protection */
    public record Request(AuthoredArea shape,int count,double spacing,boolean confined,double footprint,boolean protectedBody) {
        /** @return enclosing surface per inhabitant, small first when placements overlap */
        public double room() {
            var bounds=shape.bounds();
            return (bounds.maxX()-bounds.minX())*(bounds.maxY()-bounds.minY())/count;
        }
    }

    /**
     * @param group placement being resolved
     * @param terrain level collision
     * @param safety effective settlement protection
     * @param occupied fixed exclusions and already assigned placements
     * @return one complete arrangement, or the largest arrangement found for diagnostics
     */
    public static List<Point> place(Request group,Terrain terrain,AuthoredSafety safety,List<Occupied> occupied) {
        double separation=Math.max(group.spacing(),2*group.footprint());
        var best=pack(group,terrain,safety,occupied,separation,0,0);
        if (best.size()==group.count()) return best;
        for (var offset:List.of(new Point(.5,0),new Point(0,.5),new Point(.5,.5))) {
            var homes=pack(group,terrain,safety,occupied,separation,offset.x(),offset.y());
            if (homes.size()==group.count()) return homes;
            if (homes.size()>best.size()) best=homes;
        }
        var dense=pack(group,terrain,safety,occupied,FINE_GRID,0,0);
        return dense.size()>best.size() ? dense : best;
    }

    /**
     * @param group placement being resolved
     * @param terrain level collision
     * @param safety effective settlement protection
     * @param occupied fixed exclusions and previous homes
     * @param stride horizontal grid interval
     * @param offsetX fraction of one interval for the first column
     * @param offsetY fraction of one interval for the first row
     * @return accepted homes in deterministic order for this attempt
     */
    private static List<Point> pack(Request group,Terrain terrain,AuthoredSafety safety,List<Occupied> occupied,double stride,
                                    double offsetX,double offsetY) {
        var result=new ArrayList<Point>();
        var bounds=group.shape().bounds();
        var centre=bounds.centre();
        if (canPlace(group,centre,terrain,safety,occupied,result)) result.add(centre);
        double dy=stride*Math.sqrt(3)/2;
        int row=0;
        for (double y=bounds.minY()+offsetY*dy;y<=bounds.maxY()+AuthoredArea.EPSILON && result.size()<group.count();y+=dy,row++) {
            double shift=((row&1)==0?0:.5)+offsetX;
            for (double x=bounds.minX()+shift*stride;x<=bounds.maxX()+AuthoredArea.EPSILON && result.size()<group.count();x+=stride) {
                var candidate=new Point(x,y);
                if (canPlace(group,candidate,terrain,safety,occupied,result)) result.add(candidate);
            }
        }
        return result;
    }

    /**
     * @param group placement being resolved
     * @param point candidate home
     * @param terrain level collision
     * @param safety effective settlement protection
     * @param occupied fixed exclusions and other placements
     * @param homes already chosen homes of this placement
     * @return whether the next home meets geometry and spacing
     */
    private static boolean canPlace(Request group,Point point,Terrain terrain,AuthoredSafety safety,List<Occupied> occupied,List<Point> homes) {
        if (!group.shape().contains(point) || group.confined()
                && !group.shape().permits(point,point,group.footprint())) return false;
        double gap=Math.max(group.spacing(),2*group.footprint());
        return homes.stream().noneMatch(other->near(other,point,gap)) && fits(point,group.footprint(),group.protectedBody(),terrain,safety,occupied);
    }

    /**
     * @param point candidate home
     * @param footprint effective NPC body radius in metres
     * @param protectedBody whether the NPC may occupy protected ground
     * @param terrain collision geometry
     * @param safety effective settlement protection
     * @param occupied reserved footprints
     * @return whether the body fits without overlapping reserved space
     */
    public static boolean fits(Point point,double footprint,boolean protectedBody,Terrain terrain,AuthoredSafety safety,List<Occupied> occupied) {
        return (protectedBody || !safety.protectedSegment(point,point,footprint))
                && occupied.stream().noneMatch(other->near(other.centre(),point,other.radius()+footprint))
                && Navigation.supportsPlacement(terrain,point,footprint);
    }

    /** @param a one centre @param b other centre @param minimum minimum separation @return whether they overlap the limit */
    private static boolean near(Point a,Point b,double minimum) {
        return Math.hypot(a.x()-b.x(),a.y()-b.y())+AuthoredArea.EPSILON<minimum;
    }

    private AuthoredHomes() {}
}
