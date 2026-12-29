package de.jadventure.world.terrain;

import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.simulation.facade.Party;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Personal intent, temporary blockage and discontinuous changes of control. */
@Tag("JADV-152")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class ExplorationTest {
    /** First confirmed position. */
    private static final Point START=new Point(10.5,15.5);
    /** Test visitor. */
    private final Hero hero=new Hero(UUID.randomUUID(),"Alva","human");
    /** Default body dimensions. */
    private final Race race=new Race("human","Mensch","",180,43,100,100,"human",true);

    /** Enter a fresh world.
     * @param map synthetic level
     * @return world with a single active visitor and a distant patrol */
    private Party world(ChunkMap map) {
        var world=new Party(Clock.systemUTC(),new Party.Store() {
            @Override public ItemStock load() { return ItemStock.fresh(Map.of()); }
            @Override public boolean commit(ItemStock value,UUID id,String request) { return fail(); }
            @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        },"road",map,START,new Point(100,15.5));
        world.enter(hero,race,null);
        return world;
    }

    /** Start a horizontal journey.
     * @param world current activation
     * @param x requested horizontal position */
    private void order(Party world,double x) {
        world.command(hero.id(),new Command("move",UUID.randomUUID().toString(),"",x,START.y()));
    }

    /** Inspect authoritative position.
     * @param world current activation
     * @return confirmed centre */
    private Point at(Party world) { return world.locations().get(hero.id()).point(); }

    /** Interrupt a route by moving the patrol.
     * @param world current activation
     * @param x new patrol centre */
    private void dragon(Party world,double x) {
        world.intervene("relocate","dragon",new Point(x,START.y()),"",ignored->{});
    }

    /** The dragon enters a previously clear path. Player overlap never starts a wait. */
    @Test void resumes() {
        var world=world(new ChunkMap(128,8,(x,y)->'g'));
        var other=new Hero(UUID.randomUUID(),"Erna","human");
        world.enter(other,race,null);
        order(world,22);
        dragon(world,START.x()+race.radiusCm()*.01+Game.DRAGON_RADIUS+.01);
        for (int i=0;i<5;i++) {
            world.tick();
            assertEquals(START,at(world));
        }
        assertTrue(world.report().contains("Warteschritte 5 Umplanungen 0"));
        dragon(world,80);
        world.tick();
        assertTrue(at(world).x()>START.x());
        assertEquals(START,world.locations().get(other.id()).point());
        assertTrue(world.report().contains("Warteschritte 5 Umplanungen 0"));
    }

    /** A dragon filling a narrow passage permits exactly two unsuccessful detours. */
    @Test void waits() {
        var world=world(new ChunkMap(128,8,(x,y)->y>=14 && y<=16?'g':'~'));
        order(world,22);
        dragon(world,11.71);
        for (int i=0;i<6;i++) world.tick();
        assertEquals(START,at(world));
        assertTrue(world.report().contains("Warteschritte 5 Umplanungen 1"),world.report());
        assertTrue(world.view(hero.id()).actors().stream().anyMatch(a->a.target()!=null));
        world.tick();
        assertTrue(world.report().contains("Warteschritte 5 Umplanungen 2"));
        assertEquals("Weg blockiert",world.view(hero.id()).notice());
        dragon(world,80);
        for (int i=0;i<20;i++) world.tick();
        assertEquals(START,at(world));
    }

    /** An open detour is used after waiting. Check each swept segment independently. */
    @Test void detour() {
        var world=world(new ChunkMap(128,8,(x,y)->'g'));
        order(world,15);
        dragon(world,11.71);
        for (int i=0;i<6;i++) world.tick();
        assertTrue(world.report().contains("Warteschritte 5 Umplanungen 1"));
        for (int i=0;i<50 && at(world).x()!=15;i++) {
            var a=at(world);
            world.tick();
            var b=at(world);
            assertTrue(Navigation.separated(a.x()-11.71,a.y()-15.5,b.x()-11.71,b.y()-15.5,.43+Game.DRAGON_RADIUS));
        }
        assertEquals(new Point(15,15.5),at(world));
    }

    /** A moving leader cannot replace the first step of a valid detour. */
    @Test void moving() {
        var world=world(new ChunkMap(128,8,(x,y)->'g'));
        assertTrue(world.follow(hero.id(),new Point(21,15.5),2));
        dragon(world,11.71);
        for (int i=0;i<35;i++) {
            assertTrue(world.track(hero.id(),new Point(21+.05*i,15.5),2));
            world.tick();
        }
        assertTrue(at(world).x()>13,world.report());
        assertTrue(world.report().contains("Warteschritte 5 Umplanungen 1"),world.report());
    }

    /** An in-range strike does not take control of ordinary walking. */
    @Test void strike() {
        var world=world(new ChunkMap(128,8,(x,y)->'g'));
        world.intervene("relocate","dragon",new Point(10.5,17),"",ignored->{});
        var dragon=world.view(hero.id()).actors().stream().filter(a->a.reference()>0).findFirst().orElseThrow();
        order(world,18);
        world.command(hero.id(),new Command("once","hit",Long.toString(dragon.reference()),0,0));
        world.tick();
        assertTrue(at(world).x()>START.x());
    }

    /** A release ends a walk even during a repeated attack. A combat-only cancellation preserves the walk. */
    @Test @Tag("JADV-88") void release() {
        var world=world(new ChunkMap(128,8,(x,y)->'g'));
        world.intervene("relocate","dragon",new Point(10.5,17),"",ignored->{});
        var dragon=world.view(hero.id()).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        order(world,18);
        world.command(hero.id(),new Command("cancel","combat","",0,0));
        world.tick();
        var position=at(world);
        assertTrue(position.x()>START.x());
        world.command(hero.id(),new Command("attack","held",Long.toString(dragon.reference()),0,0));
        assertEquals("",world.view(hero.id()).notice());
        world.command(hero.id(),new Command("stop","released","",0,0));
        for (int step=0;step<40;step++) {
            world.tick();
            var view=world.view(hero.id());
            assertEquals("released",view.replyId());
            assertEquals("",view.notice());
            assertEquals(position,at(world));
            var self=view.actors().stream().filter(a->a.observation()==0).findFirst().orElseThrow();
            assertNull(self.target());
            assertNotEquals("attack",self.action());
        }
    }

    /** Reversing the leader after the first failed detour releases the previous direction. */
    @Test void reverse() {
        var world=world(new ChunkMap(128,8,(x,y)->y>=14 && y<=16?'g':'~'));
        assertTrue(world.follow(hero.id(),new Point(22,15.5),2));
        dragon(world,11.71);
        for (int i=0;i<6;i++) world.tick();
        assertTrue(world.report().contains("Warteschritte 5 Umplanungen 1"));
        assertTrue(world.track(hero.id(),new Point(6,15.5),2));
        world.tick();
        assertTrue(at(world).x()<START.x());
    }

    /** A fresh obstruction after movement gets a new wait period. */
    @Test void repeated() {
        var world=world(new ChunkMap(128,8,(x,y)->y>=14 && y<=16?'g':'~'));
        assertTrue(world.follow(hero.id(),new Point(22,15.5),2));
        dragon(world,11.71);
        for (int i=0;i<6;i++) world.tick();
        dragon(world,85);
        world.tick();
        var last=at(world);
        assertTrue(last.x()>START.x());
        dragon(world,last.x()+1.21);
        for (int i=0;i<5;i++) {
            assertTrue(world.track(hero.id(),new Point(23+i,15.5),2));
            world.tick();
            assertEquals(last,at(world));
        }
        assertTrue(world.report().contains("Warteschritte 10 Umplanungen 1"));
    }

    /** Teleport, departure, a new body and a replacement click discard prior orders. */
    @Test void changes() {
        var world=world(new ChunkMap(128,8,(x,y)->x==14 && y!=15?'~':'g'));
        order(world,90);
        world.tick();
        assertTrue(at(world).x()>START.x());
        world.intervene("teleport",hero.id().toString(),START,"",ignored->{});
        world.tick();
        assertEquals(START,at(world));
        order(world,90);
        world.leave(hero.id());
        world.enter(hero,new Race("human","Mensch","",210,65,100,100,"human",true),null);
        world.tick();
        assertEquals(START,at(world));
        order(world,18);
        for (int i=0;i<80;i++) world.tick();
        assertTrue(at(world).x()<14);
        order(world,8);
        order(world,12);
        for (int i=0;i<30;i++) world.tick();
        assertEquals(new Point(12,15.5),at(world));
    }

    /** The known wall exhausts the search. A click into water is rejected directly. */
    @Test void budget() {
        var terrain=new ChunkMap(160,65,20,(x,y)->x==64?'~':'g');
        var world=world(terrain);
        var memory=world.knowledge(hero.id());
        for (int x=10;x<160;x+=25) for (int y=10;y<65;y+=25)
            memory.observe(terrain,new Point(x,y),new Sight(100));
        memory.observe(terrain,START,new Sight(100));
        order(world,115);
        for (int i=0;i<500;i++) world.tick();
        assertTrue(at(world).x()<64);
        assertEquals("Suchgrenze erreicht",world.view(hero.id()).notice());
        assertTrue(world.report().contains("Suchgrenzen 1"));
        order(world,64.5);
        assertEquals("Ziel nicht erreichbar",world.view(hero.id()).notice());
    }

    /** A visible permanent change stops the old order immediately. */
    @Test void wall() {
        var world=world(new ChunkMap(128,8,(x,y)->'g'));
        order(world,15);
        world.edit(GroundDraft.Target.INSTANCE,0,List.of(new GroundDraft.Cell(15,15,'~')),
                0,hero.id(),"Sperre",ignored->{});
        world.tick();
        assertEquals(START,at(world));
        assertEquals("Weg blockiert",world.view(hero.id()).notice());
        assertTrue(world.report().contains("Warteschritte 0"));
    }
}
