package de.jadventure.world.perception;

import de.jadventure.world.combat.Body;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.terrain.ChunkMap;
import de.jadventure.world.terrain.ChunkMapTest;
import de.jadventure.world.terrain.Editions;
import java.util.Random;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static de.jadventure.world.perception.model.Sight.Detail.*;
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
            var map=new org.jadv.protocol.terrain.MapData(8,8,java.util.List.of(
                    new org.jadv.protocol.terrain.Obstacle("rock",3.5,.5,radius)),java.util.List.of());
            assertEquals(radius<.5,EYES.sees(map,START,3,0));
        }
    }

    /** Observation at one point still respects circular cover. */
    @Test void pointRay() {
        var map=new org.jadv.protocol.terrain.MapData(8,8,java.util.List.of(
                new org.jadv.protocol.terrain.Obstacle("rock",.5,.5,.4)),java.util.List.of());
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

    /** Both neighbours of a crossed corner matter, including a tile boundary. */
    @Test @Tag("JADV-146") void corners() {
        for (int wall:new int[]{7,8}) {
            var map=new Editions(new ChunkMap(65,33,8,(x,y)->x==wall && y==15-wall?'#':'g'));
            var from=new Point(6.5,6.5);
            var to=new Point(9.5,9.5);
            assertEquals(HIDDEN,EYES.detail(map,from,to,HUMAN,false));
            assertEquals(HIDDEN,EYES.detail(map,to,from,HUMAN,false));
            assertFalse(EYES.observe(map,from,(x,y,v)->{}).current(9,9));
            assertTrue(EYES.observe(map,from,(x,y,v)->{}).current(wall,15-wall));
        }
        var edge=new Editions(new ChunkMap(65,33,8,(x,y)->x==64 && y==32?'#':'g'));
        var eye=new Point(63.5,32.5);
        assertTrue(EYES.observe(edge,eye,(x,y,v)->{}).current(64,32));
        assertFalse(EYES.sees(edge,eye,65,32));
        assertEquals(HIDDEN,EYES.detail(edge,eye,new Point(64.5,32.5),HUMAN,false));
        assertFalse(Sight.BLIND.sees(edge,eye,63,32));
        assertEquals(HIDDEN,Sight.BLIND.detail(edge,eye,eye,HUMAN,true));
    }

    /** The near face is at x=32. A radius above half a metre reaches the previous page. */
    @Test @Tag("JADV-146") void face() {
        var eye=new Point(27.5,5.5);
        for (double radius:new double[]{.25,.5,.75}) {
            var map=new Editions(new org.jadv.protocol.terrain.MapData(64,12,java.util.List.of(
                    new org.jadv.protocol.terrain.Obstacle("rock",32.5,5.5,radius)),java.util.List.of()));
            assertEquals(radius<=.5,EYES.sees(map,eye,32,5));
            var result=EYES.observe(map,eye,(x,y,v)->{});
            assertEquals(radius<=.5,result.current(32,5));
            assertFalse(result.current(33,5));
        }
        var pine=new Editions(new org.jadv.protocol.terrain.MapData(64,12,java.util.List.of(
                new org.jadv.protocol.terrain.Obstacle("pine",32.5,8.25,1.5)),java.util.List.of()));
        var start=new Point(28.5,7.5);
        assertFalse(pine.open(28,7,36,7));
        assertFalse(EYES.observe(pine,start,(x,y,v)->{}).current(36,7));
    }

    /** Entering a target immediately in the negative direction has zero approach length. */
    @Test @Tag("JADV-146") void immediate() {
        var eye=new Point(4,4);
        var map=new Editions(new org.jadv.protocol.terrain.MapData(8,8,java.util.List.of(
                new org.jadv.protocol.terrain.Obstacle("rock",3.5,3.5,.25)),java.util.List.of()));
        assertTrue(EYES.sees(map,eye,3,3));
        assertTrue(EYES.observe(map,eye,(x,y,v)->{}).current(3,3));
    }

    /** At the exact cell boundary even one representable step changes the expected result. */
    @Test @Tag("JADV-146") void grazing() {
        for (double radius:new double[]{.5,Math.nextUp(.5)}) {
            var map=new Editions(new org.jadv.protocol.terrain.MapData(64,64,java.util.List.of(
                    new org.jadv.protocol.terrain.Obstacle("rock",32.5,32.5,radius)),java.util.List.of()));
            for (var eye:java.util.List.of(new Point(30.3,32.5),new Point(32.5,30.3),
                    new Point(34.7,32.5),new Point(32.5,34.7))) {
                assertEquals(radius==.5,EYES.sees(map,eye,32,32));
                assertEquals(radius==.5,EYES.observe(map,eye,(x,y,v)->{}).current(32,32));
            }
        }
    }

    /** A 3-4-5 approach has an exact 5/8 metre gap at the vertical or horizontal face. */
    @Test @Tag("JADV-146") void diagonalFace() {
        for (double radius:new double[]{.625,Math.nextUp(.625)}) {
            var map=new Editions(new org.jadv.protocol.terrain.MapData(64,64,java.util.List.of(
                    new org.jadv.protocol.terrain.Obstacle("rock",32.5,32.5,radius)),java.util.List.of()));
            for (var eye:java.util.List.of(new Point(29.5,30.25),new Point(30.25,29.5),
                    new Point(35.5,34.75),new Point(34.75,35.5))) {
                assertEquals(radius==.625,EYES.sees(map,eye,32,32));
                assertEquals(radius==.625,EYES.observe(map,eye,(x,y,v)->{}).current(32,32));
            }
        }
    }

    /** The rounded difference 20.5 - nextDown(4.5) would lose the tiny overhang. */
    @Test @Tag("JADV-146") void longApproach() {
        var map=new Editions(new org.jadv.protocol.terrain.MapData(64,64,java.util.List.of(
                new org.jadv.protocol.terrain.Obstacle("rock",20.5,20.5,.625)),java.util.List.of()));
        for (double x:new double[]{4.5,Math.nextDown(4.5),Math.nextUp(4.5)}) {
            var eye=new Point(x,8.5);
            assertEquals(x>=4.5,EYES.sees(map,eye,20,20));
            assertEquals(x>=4.5,EYES.observe(map,eye,(i,j,v)->{}).current(20,20));
        }
    }

    /** A cached identity is local to the observer's current map and eyesight. */
    @Test @Tag("JADV-146") void visits() {
        var open=new ChunkMap(64,4,(x,y)->'g');
        var closed=new ChunkMap(64,4,(x,y)->x==3?'#':'g');
        var other=new Body(open,"Probe",new Point(5.5,.5),.3);
        var observer=new Perception(100);
        assertEquals(open.generation(),closed.generation());
        assertTrue(observer.identifies(open,START,other,HUMAN,0));
        assertFalse(observer.identifies(closed,START,other,HUMAN,0));
        assertTrue(observer.identifies(open,START,other,HUMAN,0));
        observer.revise(0);
        assertFalse(observer.identifies(open,START,other,HUMAN,0));
        var geometry=new Editions(open);
        var first=EYES.observe(geometry,START,(x,y,v)->{});
        var wall=new org.jadv.protocol.terrain.Surface((char)org.jadv.protocol.terrain.Surface.FIRST,
                "wall",1,"Wall","Wall","#ffffff","",false,100,0,200);
        geometry.register(wall);
        ChunkMapTest.paint(geometry,3,0,wall.symbol());
        var next=EYES.observe(geometry,START,(x,y,v)->{});
        assertEquals(org.jadv.protocol.map.Visibility.Change.RETAINED,next.change(first,3,0));
        assertEquals(org.jadv.protocol.map.Visibility.Change.LEFT,next.change(first,4,0));
        ChunkMapTest.paint(geometry,3,0,'g');
        var restored=EYES.observe(geometry,START,(x,y,v)->{});
        assertEquals(org.jadv.protocol.map.Visibility.Change.ENTERED,restored.change(next,4,0));
    }

    /** Compare 4,096,000 cells to exact traversal of identical unindexed geometry. */
    @Test @Tag("JADV-146") void comparisonGrid() {
        var random=new Random(168);
        for (int i=0;i<1000;i++) {
            var walls=new java.util.BitSet();
            for (int j=0;j<i%45;j++) walls.set(random.nextInt(4096));
            var source=new ChunkMap(64,4,(x,y)->walls.get(64*y+x)?'#':'g');
            var map=new Editions(source,true);
            var eye=new Point(random.nextInt(128)*.5,random.nextInt(128)*.5);
            var result=EYES.observe(map,eye,(x,y,v)->assertEquals(source.cell(x,y),v));
            if (walls.isEmpty()) assertEquals(0,result.rays());
            for (int y=0;y<64;y++) for (int x=0;x<64;x++)
                if (EYES.sees(source,eye,x,y)!=result.current(x,y)) fail(i+" at "+x+"/"+y);
        }
    }
}
