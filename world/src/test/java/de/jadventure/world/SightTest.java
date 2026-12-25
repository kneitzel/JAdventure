package de.jadventure.world;

import java.util.Random;
import org.jadv.protocol.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static de.jadventure.world.Sight.Detail.*;
import static org.junit.jupiter.api.Assertions.*;

/** Reference ranges, adversarial geometry and paired performance sample. */
@Tag("JADV-55")
@Tag("JADV-56")
final class SightTest {
    /** Created by JUnit. */
    SightTest() {}

    /** Observer on open terrain. */
    private static final Point START=new Point(.5,.5);
    /** Normal strength. */
    private static final Sight EYES=new Sight(100);
    /** Reference target. */
    private static final Sight.Target HUMAN=new Sight.Target(1800,100);
    /** Unobstructed test area. */
    private final ChunkMap plain=new ChunkMap(256,8,(x,y)->'g');

    /** Seven independent optical examples, near range and two different observers. */
    @Test void ranges() {
        for (int[] row:new int[][]{{30,100,323},{300,60,612},{1000,55,1025},{1800,100,2500},
                {1800,30,750},{12000,125,8069},{2000,570,15021}}) {
            var target=new Sight.Target(row[0],row[1]);
            assertEquals(row[2],Math.round(Math.sqrt(EYES.limit(target))*100));
        }
        assertEquals(IDENTITY,EYES.detail(plain,START,new Point(2.5,.5),new Sight.Target(1,1),false));
        assertTrue(EYES.sees(plain,START,30,0));
        assertFalse(EYES.sees(plain,START,30,1));
        assertFalse(new Sight(50).sees(plain,START,16,0));
        assertEquals(HIDDEN,new Sight(50).detail(plain,START,new Point(20,.5),HUMAN,false));
        assertEquals(OUTLINE,EYES.detail(plain,START,new Point(20,.5),HUMAN,false));
        assertEquals(OUTLINE,EYES.detail(plain,START,new Point(80,.5),new Sight.Target(12000,125),false));
    }

    /** Millimetre offsets at entry and each downgrade. */
    @Test void thresholds() {
        for (int mm:new int[]{9999,10000,10001,18749,18750,18751,24999,25000,25001,25999,26000,26001}) {
            var p=new Point(.5+mm/1000.,.5);
            for (boolean known:new boolean[]{true,false}) {
                var expected=mm<=10000?IDENTITY:mm<=18750?APPEARANCE:mm<=(known?26000:25000)?OUTLINE:HIDDEN;
                assertEquals(expected,EYES.detail(plain,START,p,HUMAN,known));
            }
        }
    }

    /** Blocking terrain, transparent water, adjacent cover and long sight lines. */
    @Test void cover() {
        var water=new ChunkMap(64,4,(x,y)->x==1?'~':'g');
        assertTrue(water.solid(1,0));
        assertTrue(EYES.sees(water,START,3,0));
        for (char code:new char[]{'#','f'}) {
            var map=new ChunkMap(256,4,(x,y)->x==1 && y==0?code:'g');
            assertTrue(EYES.sees(map,START,1,0));
            var inside=new Point(1.5,.5);
            assertTrue(EYES.sees(map,inside,1,0));
            assertFalse(EYES.sees(map,inside,2,0));
            assertEquals(HIDDEN,EYES.detail(map,inside,new Point(1.6,.5),HUMAN,false));
            assertFalse(EYES.sees(map,START,2,0));
            for (Point point:new Point[]{new Point(1.5,.5),new Point(1.5,1.5),new Point(2.5,.5)})
                assertEquals(HIDDEN,EYES.detail(map,START,point,HUMAN,true));
            var far=new ChunkMap(256,4,(x,y)->x==60?code:'g');
            assertEquals(HIDDEN,EYES.detail(far,START,new Point(80,.5),new Sight.Target(12000,125),true));
        }
    }

    /** Reject unsupported values and verify the largest accepted products. */
    @Test void bounds() {
        var max=new Sight(1000);
        assertEquals(347222222.2222222,max.limit(new Sight.Target(100000,1000)),.000001);
        assertEquals(2147483648.0,Sight.distance(new Point(0,0),new Point(32768,32768)));
        assertThrows(IllegalArgumentException.class,()->new Sight(1001));
        assertThrows(IllegalArgumentException.class,()->new Sight.Target(100001,1));
        assertThrows(IllegalArgumentException.class,()->new Sight.Target(1,1001));
        assertEquals(HIDDEN,EYES.detail(plain,START,new Point(Double.NaN,0),HUMAN,true));
    }

    /** Same continuous input, two strategies and a checksum to keep both loops observable. */
    @Test void comparison() {
        var random=new Random(548);
        var points=random.doubles(100_000,0,45).mapToObj(x->new Point(x,random.nextDouble(45))).toList();
        double limit=EYES.limit(HUMAN);
        long mmLimit=(long)(limit*1_000_000);
        int[] counts=new int[2];
        long[] times=new long[2];
        for (int i=0;i<30;i++) for (int j=0;j<2;j++) {
            int variant=(i+j)%2,count=0;
            long begin=System.nanoTime();
            if (variant==0) {
                for (Point point:points) {
                    long x=Math.round(point.x()*1000)-500,y=Math.round(point.y()*1000)-500;
                    if (x*x+y*y<=mmLimit) count++;
                }
            } else {
                for (Point point:points) if (Sight.distance(START,point)<=limit) count++;
            }
            if (i>=10) times[variant]+=System.nanoTime()-begin;
            counts[variant]=count;
        }
        System.out.printf("2M distances mm=%dns double=%dns, hits per 100k=%d/%d%n",times[0],times[1],counts[0],counts[1]);
        assertTrue(counts[0]>0 && counts[0]<points.size());
        for (var point:points) {
            double length=Math.hypot(point.x()-START.x(),point.y()-START.y());
            assertEquals(length<=25,Sight.distance(START,point)<=limit);
            long x=Math.round(point.x()*1000)-500,y=Math.round(point.y()*1000)-500;
            if (Math.abs(length-25)>.001) assertEquals(length<=25,x*x+y*y<=mmLimit);
        }
    }

    /** Only the portion inside the inspected cell is exempt. */
    @Test void protrudingCover() {
        for (double radius:new double[]{.25,.75}) {
            var map=new org.jadv.protocol.MapData(8,8,java.util.List.of(
                    new org.jadv.protocol.Obstacle("rock",3.5,.5,radius)),java.util.List.of());
            assertEquals(radius<.5,EYES.sees(map,START,3,0));
        }
    }

    /** Observation at one point still respects circular cover. */
    @Test void pointRay() {
        var map=new org.jadv.protocol.MapData(8,8,java.util.List.of(
                new org.jadv.protocol.Obstacle("rock",.5,.5,.4)),java.util.List.of());
        assertEquals(HIDDEN,EYES.detail(map,START,START,HUMAN,false));
        assertEquals(IDENTITY,EYES.detail(plain,START,START,HUMAN,false));
    }

    /** Grid-edge traversal touches both sides, including the first cell but never beyond the map. */
    @Test void edgeRays() {
        var terrain=new ChunkMap(64,8,(x,y)->x==3 && y==3?'#':'g');
        for (var ray:new Point[][]{{new Point(.5,4),new Point(5.5,4)},
                {new Point(4,.5),new Point(4,5.5)},{new Point(4,3.5),new Point(4,5.5)}}) {
            assertEquals(HIDDEN,EYES.detail(terrain,ray[0],ray[1],HUMAN,false));
            assertEquals(HIDDEN,EYES.detail(terrain,ray[1],ray[0],HUMAN,false));
        }
        assertEquals(IDENTITY,EYES.detail(terrain,new Point(.5,0),new Point(5.5,0),HUMAN,false));
        assertTrue(EYES.sees(terrain,new Point(.5,3.5),3,3));
    }
}
