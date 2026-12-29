package de.jadventure.world.perception;

import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.terrain.SpatialIndex;
import java.util.*;
import org.jadv.protocol.terrain.Point;

/** Conservative candidate bands. Only Sight may authorise an observation.
 * @param <T> local identity */
public final class Optics<T> {
    /** Upper bounds in metres at strength 100, followed by the open class. */
    private static final int[] LIMITS={8,16,32,64,128,Integer.MAX_VALUE};
    /** Reference strength used for classification only. */
    private static final Sight NORMAL=new Sight(100);
    /** One independent population per range. */
    private final List<SpatialIndex<T>> bands=new ArrayList<>();
    /** Reverse membership including current bounds. */
    private final Map<T,Integer> owners=new HashMap<>();
    /** Unbounded class is always scanned completely. */
    private final Set<T> distant=new LinkedHashSet<>();

    /** Build independent candidate bands.
     * @param width map width
     * @param height map height
     * @param side index cell edge */
    public Optics(int width,int height,int side) {
        for (int ignored:LIMITS) bands.add(new SpatialIndex<>(width,height,side));
    }

    /** Insert or replace after a change of position, size or illumination.
     * @param id stable identity
     * @param point centre
     * @param target highest possible visibility before personal concealment */
    public void put(T id,Point point,Sight.Target target) {
        double squared=NORMAL.limit(target);
        int band=0;
        while (squared>(double)LIMITS[band]*LIMITS[band]) band++;
        bands.get(band).put(id,point);
        var old=owners.put(id,band);
        if (old!=null && old!=band) bands.get(old).remove(id);
        if (band==LIMITS.length-1) distant.add(id);
        else distant.remove(id);
    }

    /** Retire a target from its last band.
     * @param id retired entity */
    public void remove(T id) {
        var old=owners.remove(id);
        if (old!=null) bands.get(old).remove(id);
        distant.remove(id);
    }

    /** Collect conservative optical candidates.
     * @param centre observer position
     * @param sight current strength
     * @return candidates including potential exits and hidden targets */
    public List<T> candidates(Point centre,Sight sight) {
        var result=new ArrayList<T>();
        if (sight.metres()==0) return result;
        for (int i=0;i<LIMITS.length-1;i++) {
            if (bands.get(i).occupied()==0) continue;
            double radius=1.04*Math.max(2,LIMITS[i]*sight.metres()/30);
            result.addAll(bands.get(i).within(centre,Math.nextUp(Math.nextUp(radius))));
        }
        result.addAll(distant);
        return result;
    }
}
