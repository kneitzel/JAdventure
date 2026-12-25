package de.jadventure.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jadv.protocol.Point;

import static org.jadv.protocol.Terrain.EDGE;

/**
 * Sparse buckets containing each entity exactly once, including at a shared position.
 * @param <T> stable identity independent of display name and location
 */
public final class SpatialIndex<T> {
    /** Side of the square map. */
    private final int size;
    /** Reverse lookup for movement and removal. */
    private final Map<T,Integer> membership=new HashMap<>();
    /** Occupied chunks indexed in row-major order. */
    private final Map<Integer,Map<T,Point>> cells=new HashMap<>();

    /** @param size side in metres */
    public SpatialIndex(int size) {
        if (size<1 || size>32768) throw new IllegalArgumentException("Invalid extent");
        this.size=size;
    }

    /**
     * @param x bucket column
     * @param y bucket row
     * @return linear key including partial edge buckets
     */
    private int key(int x,int y) { return y*((size+EDGE-1)/EDGE)+x; }

    /**
     * @param id stable key
     * @param point new centre
     */
    public void put(T id,Point point) {
        Objects.requireNonNull(id);
        if (!(point.x()>=0 && point.x()<size && point.y()>=0 && point.y()<size)) {
            throw new IllegalArgumentException("Outside map");
        }
        int cell=key((int)point.x()/EDGE,(int)point.y()/EDGE);
        if (!Integer.valueOf(cell).equals(membership.get(id))) {
            remove(id);
            membership.put(id,cell);
        }
        cells.computeIfAbsent(cell,k -> new LinkedHashMap<>()).put(id,point);
    }

    /** @param id entity leaving the map */
    public void remove(T id) {
        Integer cell=membership.remove(id);
        if (cell==null) return;
        var bucket=cells.get(cell);
        bucket.remove(id);
        if (bucket.isEmpty()) cells.remove(cell);
    }

    /**
     * @param centre query origin
     * @param range inclusive range in metres
     * @return independent list of exact matches
     */
    public List<T> within(Point centre,double range) {
        if (!Double.isFinite(range) || range<0 || !Double.isFinite(centre.x()) || !Double.isFinite(centre.y())) {
            throw new IllegalArgumentException("Invalid range");
        }
        int left=(int)Math.max(0,centre.x()-range)/EDGE, right=(int)Math.min(size-1,centre.x()+range)/EDGE;
        int top=(int)Math.max(0,centre.y()-range)/EDGE, bottom=(int)Math.min(size-1,centre.y()+range)/EDGE;
        var result=new ArrayList<T>();
        for (int y=top;y<=bottom;y++) {
            for (int x=left;x<=right;x++) {
                var bucket=cells.get(key(x,y));
                if (bucket==null) continue;
                bucket.forEach((id,p) -> {
                    double dx=p.x()-centre.x(),dy=p.y()-centre.y();
                    if (Math.hypot(dx,dy)<=range) result.add(id);
                });
            }
        }
        return result;
    }
}
