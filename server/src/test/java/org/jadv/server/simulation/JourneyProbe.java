package org.jadv.server.simulation;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.Frontier;
import org.jadv.server.inventory.EquipmentProbe;
import org.jadv.server.social.Groups;
import org.jadv.server.travel.Journeys;

import static org.junit.jupiter.api.Assertions.*;

/** Two local maps with transaction failure and lost-response checks. */
public final class JourneyProbe {
    /** Server race. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,100,100,"human",true);
    /** @param guest separate visitor staying on the secondary map
     * @param hero traveller
     * @param request return request
     * @param confirmed original persisted outcome */
    public record Arrival(Hero guest,Hero hero,UUID request,Journeys.Result confirmed) {}

    /** Test utility. */
    private JourneyProbe() {}

    /** @param db disposable store
     * @return data checked again after releasing the pool
     * @throws Exception on storage failure */
    public static Arrival exercise(Database db) throws Exception {
        var clock=new VisitClock(1_000);
        var accounts=new Accounts(db);
        var owner=accounts.create("voyager","only-for-local-tests",false,false,false);
        var hero=accounts.getHeroes().create(owner.id(),"Jonas","human");
        var guest=accounts.getHeroes().create(owner.id(),"Dora","human");
        var id=hero.id();
        var stock=accounts.getPossessions().load();
        var items=new java.util.HashMap<>(stock.pieces());
        var blade=UUID.randomUUID().toString();
        var ring=UUID.randomUUID().toString();
        items.put(blade,new de.jadventure.world.inventory.ItemInstance(blade,"sword",null,null,id.toString(),false));
        items.put(ring,new de.jadventure.world.inventory.ItemInstance(ring,"ring",null,null,guest.id().toString(),false));
        assertTrue(accounts.getPossessions().commit(new de.jadventure.world.inventory.ItemStock(stock.spawns(),items,stock.vacant()),null,null));
        var groups=new Groups(clock,6);
        var worlds=new Worlds(accounts,groups,clock,2,2);
        var pages=new java.util.HashMap<Integer,String>();
        for (int page=0;page<=accounts.getGameplay().pages();page++)
            pages.put(page,page==0?"g".repeat(1024):"t".repeat(1024));
        var probe=accounts.getHeroes().create(owner.id(),"Seiten","human").id();
        accounts.getPositions().save(Map.of(probe,new de.jadventure.world.simulation.facade.Party.Location(Frontier.ID,Frontier.ROAD)),
                Map.of(probe,pages));
        var archive=accounts.getPositions().exploration(probe,Frontier.ID);
        assertEquals(accounts.getGameplay().pages(),archive.resident());
        for (int page:pages.keySet()) assertEquals(pages.get(page).charAt(0),archive.known(page*32,0));
        assertEquals(accounts.getGameplay().pages(),archive.resident());
        assertEquals('?',accounts.getPositions().exploration(probe,accounts.level()).known(0,0));
        worlds.enter(hero,HUMAN);
        assertTrue(worlds.report().contains("Gesamtbestand "+items.size()+"\n"));
        assertFalse(worlds.party(id).inventoryState(id).pieces().containsKey(ring));
        worlds.enter(guest,HUMAN);
        groups.enter(hero);
        groups.enter(guest);
        var invite=groups.propose(id,guest.id(),false);
        groups.decide(guest.id(),invite.id(),true);
        var identity=groups.identity(id);
        var original=worlds.area(id);
        var initial=worlds.stay(id);
        var query=org.jadv.protocol.extension.Wizard.data("action","menu");
        var offer=accounts.getDialogue().interact(id,null,query,0);
        assertEquals(original.party().smithId().value(),offer.menu().instance());
        worlds.leave(id);
        worlds.enter(hero,HUMAN);
        assertEquals(initial.activation(),worlds.stay(id).activation());
        assertNotEquals(initial.visit(),worlds.stay(id).visit());
        var party=worlds.party(id);
        var smith=party.view(id).actors().stream().filter(a->a.attitude()>0).findFirst().orElseThrow();
        String key=Long.toString(smith.reference());
        party.command(id,new org.jadv.protocol.message.Command("attack","safe",key,0,0));
        assertEquals("Ziel nicht freigegeben",party.view(id).notice());
        party.command(id,new org.jadv.protocol.message.Command("move","approach","",16.25,15));
        for (int i=0;i<12;i++) worlds.tick(true);
        var near=party.view(id).actors().stream().filter(a->a.attitude()>0).findFirst().orElseThrow();
        party.command(id,new org.jadv.protocol.message.Command("once","ready",Long.toString(near.reference()),0,0));
        assertTrue(groups.fighting(id));
        assertFalse(party.canLeave(id));
        party.command(id,new org.jadv.protocol.message.Command("cancel","halt","",0,0));
        for (int i=0;i<199;i++) worlds.tick(true);
        assertTrue(groups.fighting(id));
        worlds.tick(true);
        assertFalse(groups.fighting(id));
        assertTrue(party.canLeave(id));
        var request=UUID.randomUUID();
        var start=accounts.level();
        worlds.lock(Frontier.ID,true);
        assertThrows(IllegalArgumentException.class,()->worlds.cross(hero,HUMAN,request,start,1));
        worlds.lock(Frontier.ID,false);
        assertThrows(IllegalArgumentException.class,()->worlds.cross(hero,HUMAN,request,start,1));
        assertEquals(start,accounts.getPositions().load(id).level());
        assertSame(original,worlds.area(id));
        assertFalse(worlds.load(Frontier.ID).party().present(id));
        db.transaction(c->{
            try (var sql=c.prepareStatement("INSERT INTO game_world.wallet(hero_id,balance) VALUES(?,10)")) {
                sql.setObject(1,id);
                sql.executeUpdate();
            }
            return null;
        });
        // Failure after the tentative debit must roll it back with the position check.
        assertThrows(IllegalArgumentException.class,()->accounts.getJourneys().book(id,UUID.randomUUID(),"wrong",
                new de.jadventure.world.simulation.facade.Party.Location(Frontier.ID,Frontier.ROAD),5,clock.millis()));
        assertTrue(party.inventoryState(id).pieces().keySet().containsAll(java.util.Set.of(blade,ring)));
        EquipmentProbe.compare(party.inventoryState(id),id.toString());
        EquipmentProbe.compare(party.inventoryState(id),guest.id().toString());
        var defender=party.view(id).actors().stream().filter(a->a.attitude()>0).findFirst().orElseThrow();
        party.command(id,new org.jadv.protocol.message.Command("once","flee",Long.toString(defender.reference()),0,0));
        assertTrue(groups.fighting(id));
        assertFalse(party.canLeave(id));
        var trip=worlds.cross(hero,HUMAN,request,start,4);
        var source=party.inventoryState(guest.id());
        var target=worlds.party(id).inventoryState(id);
        for (var actor:java.util.List.of(id,guest.id())) {
            EquipmentProbe.compare(source,actor.toString());
            EquipmentProbe.compare(target,actor.toString());
        }
        assertTrue(source.loadout(id.toString()).carried().isEmpty());
        assertTrue(target.loadout(guest.id().toString()).carried().isEmpty());
        assertTrue(party.inventoryState(guest.id()).pieces().containsKey(ring));
        assertTrue(worlds.party(id).inventoryState(id).pieces().containsKey(blade));
        assertEquals(trip,worlds.cross(hero,HUMAN,request,start,4));
        assertEquals(Frontier.ID,worlds.location(id).level());
        assertFalse(original.party().present(id));
        assertNotEquals(initial.activation(),worlds.stay(id).activation());
        assertTrue(original.party().inventoryState(guest.id()).pieces().values().stream()
                .noneMatch(item->id.toString().equals(item.owner())));
        assertTrue(worlds.party(id).inventoryState(id).pieces().values().stream()
                .noneMatch(item->guest.id().toString().equals(item.owner())));
        assertEquals(identity,groups.identity(id));
        var read=org.jadv.protocol.extension.Wizard.data("action","read");
        var members=org.jadv.protocol.extension.Wizard.rows(worlds.area(id).tactics().act(id,read),"members");
        assertFalse(members.getLast().containsFields("x"));
        assertTrue(worlds.party(id).view(id).ground().isEmpty());
        assertFalse(accounts.getPositions().memory(id,start).isEmpty());
        assertTrue(accounts.getPositions().memory(guest.id(),Frontier.ID).isEmpty());
        worlds.lock(start,true);
        worlds.leave(guest.id());
        clock.advance(70_000);
        worlds.tick(true);
        worlds.lock(start,false);
        worlds.tick(true);
        assertSame(original,worlds.load(start));
        original.party().intervene("relocate","dragon",new Point(21,15),"",change->{});
        clock.advance(59_999);
        worlds.tick(true);
        assertSame(original,worlds.load(start));
        clock.advance(1);
        worlds.tick(true);
        var reloaded=worlds.load(start);
        assertNotSame(original,reloaded);
        assertNotEquals(original.party().smithId(),reloaded.party().smithId());
        var nextOffer=accounts.getDialogue().interact(id,null,query,1);
        assertEquals(reloaded.party().smithId().value(),nextOffer.menu().instance());
        assertThrows(IllegalArgumentException.class,()->accounts.getDialogue().interact(id,offer.menu(),
                org.jadv.protocol.extension.Wizard.data("action","talk","ticket",offer.menu().key().toString()),2));
        assertNotEquals(initial.activation().instance(),reloaded.activation().instance());
        assertTrue(initial.activation().generation()<reloaded.activation().generation());
        assertEquals(0,reloaded.party().step());
        var back=UUID.randomUUID();
        var confirmed=worlds.cross(hero,HUMAN,back,Frontier.ID,0);
        assertSame(reloaded,worlds.area(id));
        EquipmentProbe.compare(worlds.party(id).inventoryState(id),id.toString());
        assertTrue(worlds.party(id).inventoryState(id).pieces().containsKey(blade));
        assertFalse(worlds.party(id).inventoryState(id).pieces().containsKey(ring));
        assertEquals(start,worlds.location(id).level());
        assertEquals(identity,groups.identity(id));
        assertNotEquals('?',worlds.party(id).knowledge(id).known(17,15));
        assertFalse(accounts.getPositions().memory(id,Frontier.ID).isEmpty());
        assertNotEquals(new Point(21,15),worlds.party(id).inspect().stream()
                .filter(row->row.key().equals("dragon")).findFirst().orElseThrow().position());
        worlds.enter(guest,HUMAN);
        var follow=org.jadv.protocol.extension.Wizard.data("action","follow","name",guest.name());
        var tactics=worlds.area(id).tactics();
        tactics.act(id,follow);
        assertEquals("Folgen aktiv",org.jadv.protocol.extension.Wizard.text(tactics.act(id,read),"following"));
        worlds.cross(guest,HUMAN,UUID.randomUUID(),start,0);
        worlds.cross(guest,HUMAN,UUID.randomUUID(),Frontier.ID,0);
        assertEquals("",org.jadv.protocol.extension.Wizard.text(tactics.act(id,read),"following"));
        worlds.cross(guest,HUMAN,UUID.randomUUID(),start,0);
        worlds.leave(guest.id());
        worlds.leave(id);
        for (int count=0;count<12;count++) {
            clock.advance(60_000);
            worlds.tick(false);
            assertTrue(worlds.report().contains("Aktivierungen 2"));
            worlds.tick(true);
            var report=worlds.report()+accounts.getPossessions().getEvents().report();
            assertTrue(report.contains("Timer 0 Abonnements 0"),report);
            assertTrue(report.contains("Erkundungsseiten 0 Aufbau 0 Wartende 0"),report);
            assertTrue(report.contains("Aktivierungen 0 Aufenthalte 0 Belege offen 0"),report);
            assertTrue(report.contains("Levelversionen 0 Inventare 0 Reise offen 0"),report);
            assertTrue(report.contains("Instanzen 0 Welt "+start+" Bereiche 0"),report);
            if (count%4==3) {
                var runtime=Runtime.getRuntime();
                System.out.println("Idle cycles="+(count+1)+" heap="+(runtime.totalMemory()-runtime.freeMemory())+" "+report);
            }
            if (count==11) break;
            worlds.enter(hero,HUMAN);
            worlds.cross(hero,HUMAN,UUID.randomUUID(),start,0);
            var held=worlds.party(id).inventoryState(id).pieces();
            assertTrue(held.containsKey(blade));
            assertFalse(held.containsKey(ring));
            worlds.cross(hero,HUMAN,UUID.randomUUID(),Frontier.ID,0);
            worlds.leave(id);
        }
        return new Arrival(guest,hero,back,confirmed);
    }

    /** @param db reopened database
     * @param arrival confirmed original response
     * @throws Exception on database failure */
    public static void restore(Database db,Arrival arrival) throws Exception {
        var accounts=new Accounts(db);
        var id=arrival.hero.id();
        assertEquals(arrival.confirmed,accounts.getJourneys().prior(id,arrival.request));
        assertEquals(arrival.confirmed.to(),accounts.getPositions().load(id));
        var clock=Clock.systemUTC();
        var worlds=new Worlds(accounts,new Groups(clock,6),clock,2,2);
        worlds.enter(arrival.guest,HUMAN);
        assertEquals(Frontier.ID,worlds.location(arrival.guest.id()).level());
        worlds.enter(arrival.hero,HUMAN);
        assertEquals(arrival.confirmed,worlds.cross(arrival.hero,HUMAN,arrival.request,Frontier.ID,0));
        assertEquals(arrival.confirmed.to(),worlds.location(id));
        db.transaction(c->{
            try (var sql=c.prepareStatement("SELECT balance FROM game_world.wallet WHERE hero_id=?")) {
                sql.setObject(1,id);
                try (var row=sql.executeQuery()) {
                    assertTrue(row.next());
                    assertEquals(6,row.getLong(1));
                    assertFalse(row.next());
                }
            }
            return null;
        });
    }
}
