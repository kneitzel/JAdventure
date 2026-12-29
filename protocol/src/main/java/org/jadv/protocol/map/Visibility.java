package org.jadv.protocol.map;

import java.math.BigDecimal;
import java.util.BitSet;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.jadv.protocol.terrain.Terrain;

/** A single geometric observation, in world coordinates. It grants no access to additional data. */
public final class Visibility {
    /** Consequence of comparing one location across two observations of the same visit. */
    public enum Change {
        /** Newly observed. */
        ENTERED,
        /** Still observed, though the content may differ. */
        RETAINED,
        /** No longer observed. */
        LEFT,
        /** Neither observation contains the location. */
        HIDDEN
    }

    /** Receives only confirmed symbols. */
    @FunctionalInterface
    public interface Receiver {
        /** Observe a cell after the range and cover checks.
         * @param x absolute column
         * @param y absolute row
         * @param symbol current terrain */
        void accept(int x,int y,char symbol);
    }

    /** First column, first row and size of this bounded observation. */
    private final int left,top,width,height;
    /** Never exposed or shared with a later observation. */
    private final BitSet cells;
    /** Number of precise terrain rays actually attempted. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private int rays;

    /** Compute a bounded observation at a confirmed position.
     * @param map authoritative terrain or currently released geometry
     * @param from observer in world coordinates
     * @param strength eyesight percentage from 0 to 1000, zero for blindness
     * @param receiver destination for observed symbols, without changing the map
     * @throws IllegalArgumentException outside the supported strength range */
    public Visibility(Terrain map,Point from,int strength,Receiver receiver) {
        this(map,from,strength,receiver,null);
    }

    /** Bound client work to the released window even for an observer with exceptional range.
     * @param map current authorised geometry
     * @param from confirmed observer
     * @param strength eyesight percentage
     * @param receiver observed fields
     * @param clip optional release bounds
     * @throws IllegalArgumentException outside the supported strength range */
    Visibility(Terrain map,Point from,int strength,Receiver receiver,Patch clip) {
        double radius=radius(strength);
        if (strength==0 || !inside(map,from) || clip!=null && (from.x()<clip.left() || from.y()<clip.top()
                || from.x()>=clip.left()+Patch.SIDE || from.y()>=clip.top()+Patch.SIDE)) {
            left=top=width=height=0;
            cells=new BitSet();
            return;
        }
        left=Math.max(clip==null?0:clip.left(),(int)(from.x()-radius));
        top=Math.max(clip==null?0:clip.top(),(int)(from.y()-radius));
        int right=Math.min(map.width(),1+(int)(from.x()+radius));
        int bottom=Math.min(map.height(),1+(int)(from.y()+radius));
        if (clip!=null) {
            right=Math.min(right,clip.left()+Patch.SIDE);
            bottom=Math.min(bottom,clip.top()+Patch.SIDE);
        }
        width=right-left;
        height=bottom-top;
        cells=new BitSet(width*height);
        var cover=new Cover(map,from,radius,left,top,right,bottom);
        for (int row=top;row<bottom;row=(row|7)+1) {
            for (int col=left;col<right;col=(col|7)+1) {
                int lastX=Math.min(col|7,right-1),lastY=Math.min(row|7,bottom-1);
                boolean free=cover.open(from,col,row);
                for (int y=row;y<=lastY;y++) for (int x=col;x<=lastX;x++) {
                    var to=new Point(x+.5,y+.5);
                    if (distance(from,to)>radius*radius) continue;
                    char symbol;
                    try {
                        if (!free) {
                            rays++;
                            if (!trace(map,from,to,true)) continue;
                        }
                        symbol=map.cell(x,y);
                        if (!confirmed(map,symbol)) continue;
                    } catch (Terrain.Pending unavailable) {
                        continue;
                    }
                    receiver.accept(x,y,symbol);
                    cells.set((y-top)*width+x-left);
                }
            }
        }
    }

    /** Count uncertain eight-metre sections once per observation. Never reuse a previous proof. */
    private static final class Cover {
        /** Section origin and row stride including a leading zero. */
        private final int firstX,firstY,stride;
        /** Number of uncertain sections in each prefix, including a zero row and column. */
        private final int[] sums;

        /** Build in world order to avoid repeated eviction on wide scans.
         * @param map current optical index
         * @param eye confirmed position
         * @param radius maximum range
         * @param left first column
         * @param top first row
         * @param right exclusive right boundary
         * @param bottom exclusive bottom boundary */
        private Cover(Terrain map,Point eye,double radius,int left,int top,int right,int bottom) {
            firstX=left/8;
            firstY=top/8;
            stride=Math.ceilDiv(right,8)-firstX+1;
            sums=new int[stride*(Math.ceilDiv(bottom,8)-firstY+1)];
            int at=stride;
            for (int y=top;y<bottom;y=(y|7)+1) {
                at++;
                int row=0;
                for (int x=left;x<right;x=(x|7)+1) {
                    int lastX=Math.min(x|7,right-1),lastY=Math.min(y|7,bottom-1);
                    double dx=eye.x()-Math.clamp(eye.x(),x+.5,lastX+.5);
                    double dy=eye.y()-Math.clamp(eye.y(),y+.5,lastY+.5);
                    if (dx*dx+dy*dy>radius*radius || !map.open(x,y,lastX,lastY) || map.edgeCover(x,y,lastX,lastY)) row++;
                    sums[at]=row+sums[at-stride];
                    at++;
                }
            }
        }

        /** Include both ends and every intermediate section of the rectangle.
         * @param eye confirmed observer position
         * @param x absolute target column
         * @param y absolute target row
         * @return whether the full rectangle is proven clear */
        private boolean open(Point eye,int x,int y) {
            int a=(int)eye.x()/8-firstX,b=(int)eye.y()/8-firstY;
            int c=x/8-firstX,d=y/8-firstY;
            int low=Math.min(b,d)*stride,high=(Math.max(b,d)+1)*stride;
            int start=Math.min(a,c),end=Math.max(a,c)+1;
            return sums[high+end]-sums[low+end]==sums[high+start]-sums[low+start];
        }
    }

    /** Test one absolute cell, including locations outside the observation.
     * @param x column
     * @param y row
     * @return whether the cell was confirmed */
    public boolean current(int x,int y) {
        return x>=left && x<left+width && y>=top && y<top+height && cells.get((y-top)*width+x-left);
    }

    /** Compare absolute positions even when the observation bounds moved.
     * @param previous earlier visibility in the same visit
     * @param x column
     * @param y row
     * @return transition without revealing the cause */
    public Change change(Visibility previous,int x,int y) {
        boolean before=previous.current(x,y);
        if (current(x,y)) return before?Change.RETAINED:Change.ENTERED;
        return before?Change.LEFT:Change.HIDDEN;
    }

    /** Convert the sight parameter to a terrain radius.
     * @param strength eyesight percentage
     * @return metres, zero when blind
     * @throws IllegalArgumentException outside the supported range */
    public static double radius(int strength) {
        if (strength<0 || strength>1000) throw new IllegalArgumentException("Invalid vision");
        return strength*.3;
    }

    /** Measure squared distance without rounding to the grid.
     * @param from observer
     * @param to endpoint
     * @return squared metres */
    public static double distance(Point from,Point to) {
        double x=from.x()-to.x(),y=from.y()-to.y();
        return x*x+y*y;
    }

    /** Reject missing cells and definitions even when inspecting the target surface.
     * @param map source of immutable definitions
     * @param symbol observed symbol
     * @return whether the symbol can be interpreted */
    private static boolean confirmed(Terrain map,char symbol) {
        return symbol!='?' && (!Surface.dynamic(symbol) || map.type(symbol)!=null);
    }

    /** Check half-open world coordinates before narrowing to grid positions.
     * @param map world bounds
     * @param point continuous position
     * @return whether both coordinates belong to this world */
    private static boolean inside(Terrain map,Point point) {
        return point.x()>=0 && point.x()<map.width() && point.y()>=0 && point.y()<map.height();
    }

    /** Check a single ray exactly, independently of any free-area index.
     * @param map current, possibly incomplete geometry
     * @param from observer
     * @param to endpoint
     * @param surface whether only the first face of the destination cell is sought
     * @return whether the segment is confirmed clear */
    public static boolean clear(Terrain map,Point from,Point to,boolean surface) {
        if (!inside(map,from) || !inside(map,to)) return false;
        try {
            return (!surface || confirmed(map,map.cell((int)to.x(),(int)to.y()))) && trace(map,from,to,surface);
        } catch (Terrain.Pending unavailable) {
            return false;
        }
    }

    /** Select the first visible fixture covering a cell, preserving map order.
     * @param visible authorised scenery only
     * @param x column in sight
     * @param y row in sight
     * @return fixed display symbol or zero when the terrain remains visible
     */
    public static char fixture(java.util.List<Obstacle> visible, int x, int y) {
        for (var obstacle : visible) {
            if (obstacle.scenery()!=null) continue;
            if (covers(obstacle, x, y)) {
                return switch (obstacle.kind()) {
                    case "pond" -> '~';
                    case "pine" -> 'f';
                    case "stump" -> 's';
                    case "marker" -> 'm';
                    default -> '#';
                };
            }
        }
        return 0;
    }

    /** Identify the displayed footprint, including sub-cell fixtures.
     * @param obstacle fixed scenery
     * @param x column
     * @param y row
     * @return whether the fixture is drawn in this cell, including small shapes
     */
    public static boolean covers(Obstacle obstacle,int x,int y) {
        double dx=x+.5-obstacle.x(),dy=y+.5-obstacle.y();
        return dx*dx+dy*dy<=obstacle.radius()*obstacle.radius()
                || x==(int)obstacle.x() && y==(int)obstacle.y();
    }

    /** A visible part of a footprint may disclose the fixture even when it hides the ground under its centre.
     * @param obstacle checked static fixture
     * @return whether the current observation contains part of its footprint
     */
    public boolean observes(Obstacle obstacle) {
        int firstX=Math.max(left,(int)Math.floor(obstacle.x()-obstacle.radius()));
        int firstY=Math.max(top,(int)Math.floor(obstacle.y()-obstacle.radius()));
        int lastX=Math.min(left+width-1,(int)Math.floor(obstacle.x()+obstacle.radius()));
        int lastY=Math.min(top+height-1,(int)Math.floor(obstacle.y()+obstacle.radius()));
        for (int y=firstY;y<=lastY;y++) for (int x=firstX;x<=lastX;x++) {
            if (current(x,y) && covers(obstacle,x,y)) return true;
        }
        return false;
    }

    /** Clip a circular obstacle test at the near boundary of an inspected surface.
     * @param obstacle opaque scenery
     * @param from observer
     * @param to endpoint
     * @param face stop at the entrance to the target cell
     * @return whether the circle intersects the approach */
    private static boolean blocks(Obstacle obstacle,Point from,Point to,boolean face) {
        double dx=to.x()-from.x(),dy=to.y()-from.y();
        double rx=obstacle.x()-from.x(),ry=obstacle.y()-from.y();
        double length=dx*dx+dy*dy;
        double t=length==0?0:Math.clamp((rx*dx+ry*dy)/length,0,1);
        double a=Math.fma(-t,dx,rx),b=Math.fma(-t,dy,ry);
        double squared=obstacle.radius()*obstacle.radius();
        if (face) {
            int x=(int)to.x(),y=(int)to.y();
            boolean sameX=(int)from.x()==x,sameY=(int)from.y()==y;
            if (sameX && sameY) return false;
            int edgeX=dx>0?x:x+1,edgeY=dy>0?y:y+1;
            double enterX=sameX?-1:(edgeX-from.x())/dx;
            double enterY=sameY?-1:(edgeY-from.y())/dy;
            double entry=Math.max(0,Math.max(enterX,enterY));
            if (t>=entry) {
                // Measure from the destination. Do not multiply a rounded entry time by the ray length.
                return overlaps(obstacle,from,to,enterX>=enterY,edgeX,edgeY);
            }
        }
        return a*a+b*b<=squared;
    }

    /** Compare at the exact grid line after multiplying both sides by the axial displacement squared.
     * A tangent at the face is visible. Near equality keep all bits of the original coordinates.
     * @param obstacle opaque scenery
     * @param from observer
     * @param to endpoint
     * @param vertical whether the approach first reaches a vertical face
     * @param edgeX vertical boundary of the destination
     * @param edgeY horizontal boundary of the destination
     * @return whether the circle strictly overlaps the entrance */
    private static boolean overlaps(Obstacle obstacle,Point from,Point to,boolean vertical,int edgeX,int edgeY) {
        double dx=to.x()-from.x(),dy=to.y()-from.y();
        double scale=vertical?dx:dy;
        double a=vertical?(obstacle.x()-edgeX)*dx:(obstacle.y()-edgeY)*dy;
        double b=vertical?(obstacle.y()-to.y())*dx:(obstacle.x()-to.x())*dy;
        double c=vertical?(to.x()-edgeX)*dy:(to.y()-edgeY)*dx;
        double r=obstacle.radius()*scale;
        double delta=a*a+(b+c)*(b+c)-r*r;
        if (Math.abs(delta)>16*Math.ulp(a*a+b*b+c*c+r*r)) return delta<0;
        var x=difference(to.x(),from.x());
        var y=difference(to.y(),from.y());
        var remainingX=difference(to.x(),edgeX);
        var remainingY=difference(to.y(),edgeY);
        // Re-evaluate the crossed axis too, in case the rounded ray grazes a corner.
        boolean across=(int)to.y()==(int)from.y() || (int)to.x()!=(int)from.x()
                && remainingX.multiply(y).abs().compareTo(remainingY.multiply(x).abs())<=0;
        var factor=across?x:y;
        var rest=across?remainingX:remainingY;
        var gapX=difference(obstacle.x(),to.x()).multiply(factor).add(rest.multiply(x));
        var gapY=difference(obstacle.y(),to.y()).multiply(factor).add(rest.multiply(y));
        return gapX.pow(2).add(gapY.pow(2)).compareTo(new BigDecimal(obstacle.radius()).multiply(factor).pow(2))<0;
    }

    /** Subtract the exact binary inputs before rounding can erase a small overlap.
     * @param first minuend
     * @param second subtrahend
     * @return exact difference */
    private static BigDecimal difference(double first,double second) {
        return new BigDecimal(first).subtract(new BigDecimal(second));
    }

    /** Trace within known bounds. For surfaces the caller also verifies the destination symbol.
     * @param map geometry at one revision
     * @param from observer
     * @param to endpoint
     * @param surface whether to stop at the target cell boundary
     * @return whether no obstacle blocks the segment */
    private static boolean trace(Terrain map,Point from,Point to,boolean surface) {
        if (map.edgeBarrier(from, to, 0, true)) return false;
        double dx=to.x()-from.x(),dy=to.y()-from.y();
        int x=(int)from.x(),y=(int)from.y(),endX=(int)to.x(),endY=(int)to.y();
        boolean vertical=dx==0 && dy!=0 && x>0 && from.x()==x;
        boolean horizontal=dy==0 && dx!=0 && y>0 && from.y()==y;
        if ((!surface || x!=endX || y!=endY) && (map.opaque(x,y)
                || vertical && map.opaque(x-1,y) || horizontal && map.opaque(x,y-1))) return false;
        for (var o:map.obstacles()) {
            if (!o.opaque()) continue;
            if (blocks(o,from,to,surface && covers(o,endX,endY))) return false;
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
}
