package de.jadventure.world.perception.model;

import org.jadv.protocol.map.Visibility;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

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
        @lombok.Getter
        private final long weight;

        /**
         * @param size optical size in millimetres
         * @param factor visibility percentage
         */
        public Target(int size,int factor) {
            if (size<1 || size>100_000 || factor<1 || factor>1000) throw new IllegalArgumentException("Invalid target");
            weight=(long)size*factor*factor;
        }
    }

    /** Eyesight percentage, zero for full blindness. */
    @lombok.Getter @lombok.experimental.Accessors(fluent=true)
    private final int strength;
    /** Fixed terrain range at this strength, in metres. */
    private final double metres;

    /** Full blindness has no near-field exception. */
    public static final Sight BLIND=new Sight();

    /** Construct only the exceptional zero range sentinel. */
    private Sight() { strength=0; metres=0; }

    /** @param strength observer vision in percent */
    public Sight(int strength) {
        if (strength<1 || strength>1000) throw new IllegalArgumentException("Invalid vision");
        this.strength=strength;
        metres=Visibility.radius(strength);
    }

    /** @return terrain radius in metres */
    public double metres() { return metres; }

    /**
     * @param target optical dimensions
     * @return squared entry distance in square metres, including near range
     */
    public double limit(Target target) {
        return Math.max(4,target.getWeight()*strength*strength/288_000_000.0);
    }

    /** Bound for an already observed subject, including exit hysteresis.
     * @param target optical dimensions
     * @return squared exit distance */
    public double exit(Target target) { return limit(target)*676/625; }

    /**
     * @param from observer position
     * @param to target position
     * @return squared distance in square metres
     */
    public static double distance(Point from,Point to) {
        return Visibility.distance(from,to);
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
        if (strength==0) return Detail.HIDDEN;
        double squared=distance(from,to),range=limit(target);
        if (!(squared<=(known ? exit(target) : range)) || !clear(terrain,from,to,false)) return Detail.HIDDEN;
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
        return strength>0 && distance(from,to)<=metres*metres && clear(terrain,from,to,true);
    }

    /** Observe the current range in absolute coordinates.
     * @param terrain authoritative map
     * @param from confirmed position
     * @param receiver storage for observed symbols
     * @return visible world cells at this position */
    public Visibility observe(Terrain terrain,Point from,Visibility.Receiver receiver) {
        var result=new Visibility(terrain,from,strength,receiver);
        rays.add(result.rays());
        return result;
    }

    /** Count a single precise ray for an object or an individual target.
     * @param map authoritative geometry
     * @param from observer
     * @param to endpoint
     * @param surface whether to inspect the first face only
     * @return whether the segment is unobstructed */
    private static boolean clear(Terrain map,Point from,Point to,boolean surface) {
        rays.increment();
        return Visibility.clear(map,from,to,surface);
    }

    /** Actual occlusion checks, including terrain cells. */
    public static final java.util.concurrent.atomic.LongAdder rays=new java.util.concurrent.atomic.LongAdder();
}
