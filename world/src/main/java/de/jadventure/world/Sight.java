package de.jadventure.world;

import org.jadv.protocol.Point;
import org.jadv.protocol.Terrain;

/** Integer optical attributes and continuous squared distances in metres. */
public final class Sight {
    /** Ordered public detail levels. */
    public enum Detail {
        /** No information. */
        HIDDEN,
        /** Shape only. */
        OUTLINE,
        /** Visible appearance. */
        APPEARANCE,
        /** Identified actor. */
        IDENTITY
    }

    /** Optical dimensions, independent of collision footprints. */
    public static final class Target {
        /** Size times squared visibility percentage. */
        final long weight;

        /**
         * @param size optical size in millimetres
         * @param factor visibility percentage
         */
        public Target(int size,int factor) {
            if (size<1 || size>100_000 || factor<1 || factor>1000) throw new IllegalArgumentException("Invalid target");
            weight=(long)size*factor*factor;
        }
    }

    /** Visibility for the current observer. */
    private final long strengthSquared;
    /** Fixed terrain range at this strength, in metres. */
    private final double metres;

    /** Full blindness has no near-field exception. */
    static final Sight BLIND=new Sight();

    /** Construct only the exceptional zero range sentinel. */
    private Sight() { strengthSquared=0; metres=0; }

    /** @param strength observer vision in percent */
    public Sight(int strength) {
        if (strength<1 || strength>1000) throw new IllegalArgumentException("Invalid vision");
        strengthSquared=(long)strength*strength;
        metres=strength*.3;
    }

    /** @return terrain radius in metres */
    public double metres() { return metres; }

    /**
     * @param target optical dimensions
     * @return squared entry distance in square metres, including near range
     */
    public double limit(Target target) {
        return Math.max(4,target.weight*strengthSquared/288_000_000.0);
    }

    /**
     * @param from observer position
     * @param to target position
     * @return squared distance in square metres
     */
    static double distance(Point from,Point to) {
        double x=from.x()-to.x(),y=from.y()-to.y();
        return x*x+y*y;
    }

    /**
     * @param terrain authoritative geometry
     * @param from observer
     * @param to object
     * @param target optical dimensions
     * @param known visible in preceding observation
     * @return maximum public detail, including immediate loss behind cover
     */
    public Detail detail(Terrain terrain,Point from,Point to,Target target,boolean known) {
        if (strengthSquared==0) return Detail.HIDDEN;
        double squared=distance(from,to),range=limit(target);
        if (!(squared<=(known ? range*676/625 : range)) || !clear(terrain,from,to,false)) return Detail.HIDDEN;
        if (squared<=Math.max(4,range*4/25)) return Detail.IDENTITY;
        return squared<=range*9/16 ? Detail.APPEARANCE : Detail.OUTLINE;
    }

    /**
     * @param terrain authoritative geometry
     * @param from observer
     * @param x column in bounds
     * @param y row in bounds
     * @return whether the centre is in range, including the first opaque cell itself
     */
    public boolean sees(Terrain terrain,Point from,int x,int y) {
        var to=new Point(x+.5,y+.5);
        return strengthSquared>0 && distance(from,to)<=metres*metres && clear(terrain,from,to,true);
    }

    /**
     * @param obstacle fixed scenery
     * @param x column
     * @param y row
     * @return whether the fixture is drawn in this cell, including small shapes
     */
    static boolean covers(org.jadv.protocol.Obstacle obstacle,int x,int y) {
        double dx=x+.5-obstacle.x(),dy=y+.5-obstacle.y();
        return dx*dx+dy*dy<=obstacle.radius()*obstacle.radius()
                || x==(int)obstacle.x() && y==(int)obstacle.y();
    }

    /**
     * @param map authoritative terrain
     * @param from observer
     * @param to target
     * @param surface whether the last cell itself is being inspected
     * @return true when the entire ray is unobstructed
     */
    private static boolean clear(Terrain map,Point from,Point to,boolean surface) {
        rays.increment();
        double dx=to.x()-from.x(),dy=to.y()-from.y();
        int x=(int)from.x(),y=(int)from.y(),endX=(int)to.x(),endY=(int)to.y();
        if (from.x()<0 || from.y()<0 || to.x()<0 || to.y()<0) return false;
        if (endX>=map.width() || endY>=map.height() || x>=map.width() || y>=map.height()) return false;
        boolean vertical=dx==0 && dy!=0 && x>0 && from.x()==x;
        boolean horizontal=dy==0 && dx!=0 && y>0 && from.y()==y;
        if ((!surface || x!=endX || y!=endY) && (map.opaque(x,y)
                || vertical && map.opaque(x-1,y) || horizontal && map.opaque(x,y-1))) return false;
        for (var o:map.obstacles()) {
            if (!o.kind().equals("rock") && !o.kind().equals("pine")) continue;
            double limit=1;
            if (surface && covers(o,endX,endY)) {
                if (x==endX && y==endY) continue;
                // The inspected cell is visible up to its near boundary.
                double enterX=x==endX?0:((dx>0?endX:endX+1)-from.x())/dx;
                double enterY=y==endY?0:((dy>0?endY:endY+1)-from.y())/dy;
                limit=Math.max(enterX,enterY);
            }
            double rx=o.x()-from.x(),ry=o.y()-from.y();
            double length=dx*dx+dy*dy;
            double t=length==0?0:Math.clamp((rx*dx+ry*dy)/length,0,limit);
            double a=rx-t*dx,b=ry-t*dy;
            double squared=a*a+b*b;
            if (squared<o.radius()*o.radius() || squared==o.radius()*o.radius() && (limit==1 || t<limit)) return false;
        }
        int sx=dx<0?-1:1,sy=dy<0?-1:1;
        double nx=Math.abs(x+(sx>0?1:0)-from.x()),ny=Math.abs(y+(sy>0?1:0)-from.y());
        while (x!=endX || y!=endY) {
            // Compare crossing times without dividing, visiting both neighbours at a corner.
            int order=x==endX?1:y==endY?-1:Double.compare(nx*Math.abs(dy),ny*Math.abs(dx));
            if (order==0 && (map.opaque(x+sx,y) || map.opaque(x,y+sy))) return false;
            if (order<=0) { x+=sx; nx++; }
            if (order>=0) { y+=sy; ny++; }
            if ((!surface || x!=endX || y!=endY) && (map.opaque(x,y)
                    || vertical && map.opaque(x-1,y) || horizontal && map.opaque(x,y-1))) return false;
        }
        return true;
    }

    /** Actual occlusion checks, including terrain cells. */
    static final java.util.concurrent.atomic.LongAdder rays=new java.util.concurrent.atomic.LongAdder();
}
