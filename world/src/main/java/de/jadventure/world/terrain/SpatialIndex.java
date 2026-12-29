package de.jadventure.world.terrain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.jadv.protocol.terrain.Point;

/**
 * One sparse population per plane. A footprint belongs to its centre bucket only.
 * The largest current footprint expands the broad search before exact intersection.
 * @param <T> stable identity independent of location
 */
public final class SpatialIndex<T> {
    /** Horizontal extent. */
    private final int width;
    /** Vertical extent. */
    private final int height;
    /** Independent index resolution. */
    private final int side;
    /** Row stride in buckets, including partial edges. */
    private final int columns;
    /** Reverse lookup for movement and removal. */
    private final Map<T,Entry> membership=new HashMap<>();
    /** Occupied cells only. */
    private final Map<Integer,Map<T,Entry>> cells=new HashMap<>();
    /** Number of extended objects at each radius. */
    private final TreeMap<Double,Integer> radii=new TreeMap<>();
    /** Stable insertion sequence across relocations. */
    private long sequence;
    /** Exact footprint and original order.
     * @param point centre
     * @param radius metres
     * @param key bucket number
     * @param order first admission */
    private record Entry(Point point,double radius,int key,long order) {}

    /** @param size side in metres */
    public SpatialIndex(int size) { this(size,size,32); }

    /** Create a sparse rectangular index.
     * @param width columns in metres
     * @param height rows in metres
     * @param side cell edge in metres
     * @throws IllegalArgumentException on unsupported size or resolution */
    public SpatialIndex(int width,int height,int side) {
        if (width<1 || height<1 || width>32768 || height>32768 || side!=8 && side!=16 && side!=32)
            throw new IllegalArgumentException("Invalid extent");
        this.width=width;
        this.height=height;
        this.side=side;
        columns=Math.ceilDiv(width,side);
    }

    /** Index a point.
     * @param id stable key
     * @param point new centre */
    public void put(T id,Point point) { put(id,point,0); }

    /** Replace the location and extent of one member.
     * @param id stable key
     * @param point new centre
     * @param radius inclusive footprint in metres
     * @throws IllegalArgumentException outside this map or with an invalid radius */
    public void put(T id,Point point,double radius) {
        Objects.requireNonNull(id);
        if (!(point.x()>=0 && point.x()<width && point.y()>=0 && point.y()<height &&
                radius>=0 && Double.isFinite(radius))) throw new IllegalArgumentException("Outside map");
        int cell=(int)point.y()/side*columns+(int)point.x()/side;
        var old=membership.get(id);
        if (old!=null && old.point.equals(point) && old.radius==radius) return;
        if (old!=null && (old.key!=cell || old.radius!=radius)) remove(id);
        var entry=new Entry(point,radius,cell,old==null?++sequence:old.order);
        if (membership.put(id,entry)==null && radius>0) radii.merge(radius,1,Integer::sum);
        cells.computeIfAbsent(cell,k->new LinkedHashMap<>()).put(id,entry);
    }

    /** @param id entity leaving the map */
    public void remove(T id) {
        var old=membership.remove(id);
        if (old==null) return;
        var bucket=cells.get(old.key);
        bucket.remove(id);
        if (bucket.isEmpty()) cells.remove(old.key);
        if (old.radius>0) radii.compute(old.radius,(r,count)->count==1?null:count-1);
    }

    /** Count populated cells.
     * @return occupied cell count */
    public int occupied() { return cells.size(); }

    /**
     * @param centre query origin
     * @param range inclusive range in metres
     * @return independent list of exact matches, ordered by initial admission
     * @throws IllegalArgumentException on invalid centre or range
     */
    public List<T> within(Point centre,double range) {
        if (!Double.isFinite(range) || range<0 || !Double.isFinite(centre.x()) || !Double.isFinite(centre.y()))
            throw new IllegalArgumentException("Invalid range");
        var result=new ArrayList<T>();
        if (cells.isEmpty()) return result;
        double radius=Math.nextUp(range+(radii.isEmpty()?0:radii.lastKey()));
        int left=(int)Math.max(0,Math.nextDown(centre.x()-radius))/side;
        int right=(int)Math.min(width-1,Math.nextUp(centre.x()+radius))/side;
        int top=(int)Math.max(0,Math.nextDown(centre.y()-radius))/side;
        int bottom=(int)Math.min(height-1,Math.nextUp(centre.y()+radius))/side;
        java.util.function.BiConsumer<T,Entry> test=(id,e)->{
            if (Math.hypot(e.point.x()-centre.x(),e.point.y()-centre.y())<=range+e.radius) result.add(id);
        };
        if (left>right || top>bottom) return result;
        if ((long)(right-left+1)*(bottom-top+1)>cells.size()*4L) membership.forEach(test);
        else for (int y=top;y<=bottom;y++) for (int x=left;x<=right;x++) {
            var bucket=cells.get(y*columns+x);
            if (bucket!=null) bucket.forEach(test);
        }
        if (result.size()>1) result.sort(java.util.Comparator.comparingLong(id->membership.get(id).order));
        return result;
    }
}
