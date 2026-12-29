package de.jadventure.world.perception;

import de.jadventure.world.LoadViews;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.terrain.ChunkMap;
import de.jadventure.world.terrain.Editions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Optional paired P142 measurements. Timings are observations, never assertions. */
@Tag("JADV-146")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class VisibilityProbe {
    /** Retain comparable observations outside the timed portion.
     * @param cells absolute row-major visibility after each move
     * @param pages final exploration pages */
    private record Result(List<BitSet> cells,Map<Integer,String> pages) {}

    /** Alternate the order and compare every absolute cell and every remembered symbol. */
    @Test void compare() {
        System.out.println("P142,profile,round,area,strength,steps,firstNs,p50Ns,p95Ns,allocatedBytes,rays,loads");
        for (int round=-1;round<3;round++) {
            for (String profile:List.of("open","dense","max")) {
                var first=sample(profile,round,round%2==0);
                assertEquals(first,sample(profile,round,round%2!=0));
            }
        }
    }

    /** Measure initial observation and repeated movement under identical inputs.
     * @param profile open, dense or maximum range
     * @param round negative for warm-up
     * @param area whether to allow free-area proofs
     * @return all visible cells and remembered pages */
    private Result sample(String profile,int round,boolean area) {
        boolean dense=profile.equals("dense"),large=profile.equals("max");
        int strength=large?1000:100,extent=large?640:128,steps=large?3:100;
        var source=new ChunkMap(extent,512,(x,y)->dense &&
                ((x%7==2 && y%9!=0) || (y%11==3 && x%6!=1))?'#':'g');
        var map=new Editions(source,area);
        var sight=new Sight(strength);
        var memory=new Knowledge(Map.of());
        var cells=new ArrayList<BitSet>();
        long rays=Sight.rays.sum();
        long bytes=LoadViews.memory(),start=System.nanoTime();
        memory.observe(map,new Point(extent/2+.5,extent/2+.5),sight);
        long setup=System.nanoTime()-start;
        long allocated=bytes<0?-1:LoadViews.memory()-bytes;
        long[] times=new long[steps];
        for (int step=0;step<steps;step++) {
            var eye=new Point(extent/2+.5+(step%6)*.125,extent/2+.75);
            bytes=LoadViews.memory();
            start=System.nanoTime();
            memory.observe(map,eye,sight);
            times[step]=System.nanoTime()-start;
            if (allocated>=0) allocated+=LoadViews.memory()-bytes;
            var visible=new BitSet();
            for (int y=0;y<extent;y++) for (int x=0;x<extent;x++) {
                if (memory.current(x,y)) visible.set(y*extent+x);
            }
            cells.add(visible);
        }
        Arrays.sort(times);
        rays=Sight.rays.sum()-rays;
        System.out.printf("P142,%s,%d,%b,%d,%d,%d,%d,%d,%d,%d,%d%n",profile,round,area,strength,
                steps,setup,times[steps/2],times[(int)Math.ceil(.95*steps)-1],allocated,rays,source.loads());
        if (area && !dense) assertEquals(0,rays);
        else assertTrue(rays>0);
        return new Result(cells,memory.changes());
    }
}
