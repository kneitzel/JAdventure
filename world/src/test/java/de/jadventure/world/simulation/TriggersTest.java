package de.jadventure.world.simulation;

import de.jadventure.world.combat.Body;
import de.jadventure.world.encounter.Threat;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import de.jadventure.world.terrain.SpatialIndex;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Crossing a chunk boundary, atomic changes and a single help call in a live simulation. */
@Tag("JADV-144")
final class TriggersTest {
    /** Created by JUnit. */
    TriggersTest() {}

    /** A through-step produces an ordered pair even when both endpoints miss the trigger. */
    @Test void movement() {
        var areas=new Triggers(128);
        var centre=new Point(32,12);
        var from=new Point(31.95,12);
        var to=new Point(32.05,12);
        areas.put("wire",centre,.01);
        var enter=new Events.Crossing("wire",true);
        var leave=new Events.Crossing("wire",false);
        assertEquals(List.of(enter,leave),areas.changes(from,to,false));
        assertEquals(List.of(),areas.changes(from,to,true));
        assertEquals(List.of(enter),areas.changes(from,centre,true));
        assertEquals(List.of(leave),areas.changes(centre,to,true));
        assertEquals(List.of(),areas.changes(from,new Point(32.05,12.1),false));
        assertEquals(List.of(enter),areas.changes(null,centre,true));
        assertEquals(List.of(leave),areas.changes(centre,null,true));
        assertEquals(List.of(),areas.changes(centre,new Point(32.001,12),true));
    }

    /** Guard in the neighbouring chunk reached exactly once despite duplicate candidate sources. */
    @Test void sound() {
        var terrain=new ChunkMap(128,20,(x,y)->'g');
        var victim=new Npc(terrain,"Schmied",new Point(31,11),.3);
        var guard=new Npc(terrain,"Wache",new Point(33,11),.3);
        var source=new Body(terrain,"Alva",new Point(31,12),.3);
        var index=new SpatialIndex<Npc>(128);
        index.put(guard,guard.getPosition());
        var nearby=index.within(victim.getPosition(),24);
        nearby.add(guard);
        assertEquals(1,Threat.signal(victim,source,nearby,(observer,target)->true,10,2));
        assertEquals(Damage.ONE,guard.getThreat().amount(source));
    }

    /** Prevent a phase advance on capacity failure, then accept the exact same phase once. */
    @Test void conditionalWeapon() {
        var narrow=new java.util.concurrent.atomic.AtomicBoolean();
        var hit=new java.util.concurrent.atomic.AtomicBoolean();
        var area=new Party(java.time.Clock.systemUTC(),new Party.Store() {
            @Override public void smithEvent(UUID actor,Events.Fact fact) {
                if (fact instanceof Events.Attacked) hit.set(true);
            }
            @Override public boolean smith() { return true; }
            @Override public boolean scriptedSmith() { return true; }
            @Override public List<String> smithGear() { return List.of("sword","shield","greatsword","ring"); }
            @Override public ItemStock load() { return ItemStock.fresh(java.util.Map.of()); }
            @Override public boolean commit(ItemStock value,UUID key,String request) { fail(); return false; }
            @Override public void delete(UUID owner,UUID key,ItemStock value) { fail(); }
            @Override public Packing.Limits limits(ItemStock stock,String owner) {
                var load=stock.loadout(owner);
                int extra=load.permanent().values().stream().mapToInt(Integer::intValue).sum();
                return new Packing.Limits(narrow.get()?2:40,10+extra);
            }
        },"drachenwiese",new ChunkMap(128,20,(x,y)->'g'),new Point(16.25,15),new Point(90,15));
        var visitor=UUID.randomUUID();
        area.enter(new Hero(visitor,"Alva","human"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
        var seller=area.smithId().value();
        var offer=area.counter(visitor);
        var view=area.view(visitor).actors().stream().filter(n->Game.SMITH.equals(n.name())).findFirst().orElseThrow();
        area.command(visitor,new org.jadv.protocol.message.Command("once","start",Long.toString(view.reference()),0,0));
        for (int i=0;i<80 && !hit.get();i++) area.tick();
        assertTrue(hit.get());
        assertFalse(offer.valid());
        var action=new Events.Switch("greatsword",1);
        narrow.set(true);
        assertNull(area.perform(seller,action));
        narrow.set(false);
        assertNull(area.perform(UUID.randomUUID(),action));
        assertEquals(new Events.Armed(13),area.perform(seller,action));
        assertNull(area.perform(seller,action));
        assertEquals(new Events.Heard(1),area.perform(seller,new Events.Help(visitor)));
        assertNull(area.perform(seller,new Events.Help(visitor)));
    }
}
