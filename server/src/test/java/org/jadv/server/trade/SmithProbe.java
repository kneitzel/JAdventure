package org.jadv.server.trade;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.ProbeTasks;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.booking.Bookings;
import org.jadv.server.booking.WriteQueue;
import org.jadv.server.content.Village;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.reward.Rewards;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.social.Groups;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.trade.MarketProbe.*;
import static org.junit.jupiter.api.Assertions.*;

/** Two local visitors, a settled receipt and a delayed confirmation at the real level binding. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class SmithProbe {
    /**
     * Exercise both sides of the interruption using actual storage and movement.
     * @param db verified disposable role-play store
     * @throws Exception on test storage failure
     */
    public static void run(Database db) throws Exception { assertEquals(play(db,false),play(db,true)); }

    /** Refresh the authorized equipment view.
     * @param party current live world
     * @param observer authorized attacker
     * @return renewed view of the actual seller */
    private static org.jadv.protocol.message.Actor seller(de.jadventure.world.simulation.facade.Party party,UUID observer) {
        return party.view(observer).actors().stream().filter(n->Game.SMITH.equals(n.name())).findFirst().orElseThrow();
    }

    /** Execute one complete merchant scenario.
     * @param db verified test storage
     * @param parallel run independent visitor checks concurrently and pause the second booking on the worker
     * @return gameplay outcomes without timing or randomized object identifiers
     * @throws Exception on test storage failure */
    private static List<Object> play(Database db,boolean parallel) throws Exception {
        var clock=new VisitClock(1000);
        var accounts=new Accounts(db);
        var owner=accounts.create(parallel?"werkparallel":"werkprobe","only-for-local-tests",false,false,false);
        var buyer=accounts.getHeroes().create(owner.id(),parallel?"Lena":"Inga","human");
        var other=accounts.getHeroes().create(owner.id(),parallel?"Bodo":"Ebbe","human");
        var groups=new Groups(clock,6);
        var worlds=new Worlds(accounts,groups,clock,2,2);
        var race=new Race("human","Mensch","",180,43,100,100,"human",true);
        var a=buyer.id();
        var b=other.id();
        db.transaction(c->Rewards.money(c,a,2000));
        accounts.getPositions().save(java.util.Map.of(a,new de.jadventure.world.simulation.facade.Party.Location(accounts.level(),new Point(15.3,16))),
                java.util.Map.of());
        worlds.enter(buyer,race);
        worlds.enter(other,race);
        groups.enter(buyer);
        groups.enter(other);
        var level=worlds.area(a);
        var party=level.party();
        party.seed(23);
        worlds.tick(true);
        assertEquals(1,level.events().getTrace().snapshot().stream().filter(n->n.kind().equals("Crossing")).count());
        party.land(a,new Point(14.85,16));
        party.command(a,new Command("move","threshold","",15.55,16));
        party.land(b,new Point(16.25,15));
        for (int step=0;step<12;step++) worlds.tick(true);
        assertEquals(4,level.events().getTrace().snapshot().stream().filter(n->n.kind().equals("Crossing")).count());
        assertTrue(level.events().getTrace().snapshot().stream().anyMatch(n->n.kind().equals("Contact")));
        var seller=party.smithId().value();
        assertTrue(level.events().enabled(seller,Village.WORKSHOP),level.events()::report);
        accounts.getDialogue().attitude(a,Conditions.Grade.FRIENDLY_II);
        var menu=data("action","menu");
        Dialogue.Menu offers;
        Dialogue.Menu personal;
        try (var pool=new ProbeTasks()) {
            var firstCheck=pool.submit(()->accounts.getDialogue().interact(a,null,menu,1000).menu());
            if (!parallel) pool.read(firstCheck);
            var secondCheck=pool.submit(()->accounts.getDialogue().interact(b,null,menu,1000).menu());
            offers=pool.read(firstCheck);
            personal=pool.read(secondCheck);
        }
        assertTrue(offers.actions().contains("special"));
        assertFalse(personal.actions().contains("special"));
        assertThrows(IllegalArgumentException.class,()->accounts.getDialogue().interact(b,offers,
                data("action","special","ticket",offers.key().toString()),1001));
        var first=party.counter(a);
        var second=party.counter(b);
        party.land(a,new Point(24,16));
        assertFalse(first.valid());
        assertTrue(second.valid());
        party.land(a,new Point(15.5,16));
        var contact=new Market.Contact(worlds.stay(a),party.counter(a));
        assertNotEquals(first,contact.counter());
        var cart=preview(line("ore",1));
        var confirm=pay(accounts.getMarket().respond(a,"smith",cart,1001,contact));
        var allowed=level.request(a,accounts.getMarket().offered(a,UUID.fromString(text(confirm,"key"))));
        assertFalse(allowed.getAsBoolean());
        worlds.tick(true);
        assertTrue(allowed.getAsBoolean());
        try (var queue=new WriteQueue(2,1)) {
            var bookings=new Bookings(accounts,queue,()->true,new java.util.concurrent.locks.ReentrantLock());
            var paid=bookings.submit(a,owner.id(),confirm,1002,contact).await();
            assertEquals("paid",text(paid.response(),"state"));
            bookings.collect();
        }
        var balance=db.transaction(c->Rewards.money(c,a,0));
        var next=pay(accounts.getMarket().respond(a,"smith",cart,1003,contact));
        var waiting=accounts.getMarket().capture(a,"smith",next,1004,contact);
        var accepted=level.request(a,accounts.getMarket().offered(a,UUID.fromString(text(next,"key"))));
        worlds.tick(true);
        assertTrue(accepted.getAsBoolean());
        try (var pool=new ProbeTasks()) {
            var release=new java.util.concurrent.CompletableFuture<Void>();
            var ready=new java.util.concurrent.CountDownLatch(1);
            var delayed=parallel?pool.submit(()->assertThrows(IllegalArgumentException.class,
                    ()->accounts.getMarket().execute(waiting,()->{
                        ready.countDown();
                        release.orTimeout(5,java.util.concurrent.TimeUnit.SECONDS).join();
                    }))):null;
            try {
                if (parallel) assertTrue(ready.await(2,java.util.concurrent.TimeUnit.SECONDS));
                party.command(b,new Command("once","start",Long.toString(seller(party,b).reference()),0,0));
                for (int i=0;i<80 && contact.counter().valid();i++) worlds.tick(true);
                assertFalse(contact.counter().valid(),level.events()::report);
                assertEquals(Set.of("worn-sword","worn-shield"),seller(party,b).equipped());
            } finally { release.complete(null); }
            var denial=parallel?pool.read(delayed):assertThrows(IllegalArgumentException.class,
                    ()->accounts.getMarket().execute(waiting,()->{}));
            assertEquals("Handel unterbrochen",denial.getMessage());
        }
        worlds.tick(true);
        assertEquals(Set.of("worn-greatsword"),seller(party,b).equipped());
        var proof=accounts.getMarket().respond(a,"smith",data("mode","receipt","key",text(confirm,"key")),1005);
        assertEquals("paid",text(proof,"state"));
        assertEquals(balance,db.transaction(c->Rewards.money(c,a,0)));
        var history=level.events().getTrace().snapshot();
        assertEquals(1,history.stream().filter(n->n.kind().equals("Paid")).count());
        assertEquals(1,history.stream().filter(n->n.kind().equals("Heard")).count());
        var armed=history.stream().filter(n->n.kind().equals("Armed")).findFirst().orElseThrow();
        assertEquals(2,armed.implementation().version());
        var tree=level.events().getTrace().tree(armed.origin());
        assertTrue(tree.contains("Attacked") && tree.contains("Heard") && tree.contains("Armed"),tree);
        assertFalse(tree.contains(a.toString()) || tree.contains(b.toString()) || tree.contains(text(confirm,"key")));
        var owned=new Possessions(db).load().pieces().values().stream().filter(item->a.toString().equals(item.owner()))
                .map(item->item.typeId()+" "+item.lot()).sorted().toList();
        assertTrue(owned.stream().anyMatch(type->type.startsWith("ore ")));
        party.land(a,new Point(15.3,16));
        worlds.tick(true);
        long crossings=level.events().getTrace().snapshot().stream().filter(n->n.kind().equals("Crossing")).count();
        worlds.leave(a);
        worlds.tick(true);
        assertEquals(crossings+1,level.events().getTrace().snapshot().stream().filter(n->n.kind().equals("Crossing")).count());
        return List.of(offers.actions(),personal.actions(),balance,owned,text(proof,"message"),seller(party,b).equipped(),
                history.stream().map(n->n.kind()+n.action()+n.decision()+n.stamp().step()).toList());
    }
}
