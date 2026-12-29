package de.jadventure.world.movement;

import de.jadventure.world.combat.Body;
import de.jadventure.world.perception.Knowledge;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.terrain.ChunkMap;
import de.jadventure.world.terrain.Editions;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static de.jadventure.world.terrain.GroundDraft.*;
import static org.junit.jupiter.api.Assertions.*;

/** Versioned terrain mechanics with deterministic simulation time. */
@Tag("JADV-63")
final class SurfaceTest {
    /** Created by JUnit. */
    SurfaceTest() {}

    /** Test geometry. */
    private final Editions terrain=new Editions(new ChunkMap(256,16,(x,y)->'g'));

    /**
     * @param n version number
     * @param walkable travel permission
     * @param speed percentage
     * @param light transmission
     * @return test version
     */
    private Surface swamp(int n,boolean walkable,int speed,int light) {
        return new Surface((char)(Surface.FIRST+n-1),"swamp",n,"Sumpf","Moor","#467F23","",
                walkable,speed,light,0);
    }

    /**
     * @param y lane centre
     * @return distance in metres in one second
     */
    private double distance(double y) {
        var actor=new Body(terrain,"Test",new Point(5.5,y),.43);
        actor.getPath().add(new Point(18,y));
        for (int i=0;i<20;i++) assertTrue(actor.advance(4,List.of()));
        return actor.getPosition().x()-5.5;
    }

    /** A new wrapper preserves existing symbols and appends its own definitions. */
    @Test void inheritedPalette() {
        var first=swamp(1,false,100,0);
        terrain.register(first);
        terrain.publish(terrain.prepare(Target.LEVEL,0,List.of(new Cell(2,2,first.symbol())),0,UUID.randomUUID(),1,"See"));
        var wrapped=new Editions(terrain.newInstance());
        assertTrue(wrapped.solid(2,2));
        wrapped.register(first);
        assertThrows(IllegalStateException.class,()->wrapped.register(swamp(1,true,50,100)));
        var next=swamp(2,true,60,100);
        wrapped.register(next);
        assertEquals(List.of(first,next),wrapped.newInstance().palette());
        assertEquals(List.of(first),terrain.palette());
    }

    /** Check movement and sight for dynamic surfaces. */
    @Test void travel() {
        var wet=swamp(1,true,50,0);
        var deep=swamp(2,false,100,100);
        terrain.register(wet);
        terrain.register(deep);
        var scope=terrain.scope(Target.INSTANCE);
        terrain.publish(terrain.prepare(Target.INSTANCE,0,rectangle(scope,5,9,10,1,wet.symbol()),0,
                UUID.randomUUID(),1,"Sumpf"));
        terrain.publish(terrain.prepare(Target.INSTANCE,1,rectangle(scope,5,13,10,1,deep.symbol()),0,
                UUID.randomUUID(),2,"Tief"));
        assertEquals(4,distance(6.5),1e-8);
        assertEquals(2,distance(9.5),1e-8);
        var sight=new Sight(100);
        assertFalse(sight.sees(terrain,new Point(4.5,9.5),7,9));
        assertTrue(sight.sees(terrain,new Point(4.5,13.5),7,13));
        assertFalse(new Navigation(terrain,.43,List.of()).canMove(new Point(4,13.5),new Point(7,13.5)));
    }

    /** A distant player remembers the previous edition of the same family. */
    @Test void remembered() {
        var first=swamp(1,true,50,100);
        var next=swamp(2,true,70,100);
        terrain.register(first);
        var a=new Point(4.5,9.5);
        var b=new Point(42.5,9.5);
        var sight=new Sight(100);
        var knowledge=new Knowledge(Map.of());
        terrain.publish(terrain.prepare(Target.INSTANCE,0,rectangle(terrain.scope(Target.INSTANCE),6,9,2,1,first.symbol()),
                0,UUID.randomUUID(),1,"Erste"));
        knowledge.observe(terrain,a,sight);
        knowledge.observe(terrain,b,sight);
        terrain.register(next);
        terrain.publish(terrain.prepare(Target.INSTANCE,1,List.of(new Cell(6,9,next.symbol())),0,UUID.randomUUID(),2,"Zweite"));
        assertEquals(first.symbol(),terrain.cell(7,9));
        knowledge.observe(terrain,b,sight);
        var memory=new Knowledge(knowledge.changes());
        assertEquals(first.symbol(),memory.known(6,9));
        memory.observe(terrain,a,sight);
        assertEquals(next.symbol(),memory.known(6,9));
        assertEquals(first.symbol(),memory.known(7,9));
        assertEquals(50,terrain.type(first.symbol()).speed());
    }

    /** Reject unsupported partial optics, invalid metadata and unknown symbols. */
    @Test void bounds() {
        assertThrows(IllegalArgumentException.class,()->swamp(1,true,50,40));
        assertThrows(IllegalArgumentException.class,()->swamp(1,true,0,100));
        assertThrows(IllegalArgumentException.class,()->swamp(1,true,201,100));
        assertThrows(IllegalArgumentException.class,()->terrain.prepare(Target.INSTANCE,0,
                List.of(new Cell(2,3,(char)Surface.FIRST)),0,UUID.randomUUID(),1,"Test"));
        assertThrows(IllegalArgumentException.class,()->new Surface((char)Surface.FIRST,
                "moor",1,"Moor","Boden","#FACCAA","../../image",true,100,100,0));
    }
}
