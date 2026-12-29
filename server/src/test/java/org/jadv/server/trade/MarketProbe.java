package org.jadv.server.trade;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.LostReply;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.model.Catalog;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.inventory.EquipmentProbe;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.reward.Rewards;
import org.jadv.server.simulation.InstanceDirectory;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Transaction boundary at two counters, including lost responses. */
public final class MarketProbe {
    /** Fixtures only. */
    private MarketProbe() {}

    /** @param id product or piece
     * @param n quantity
     * @return line */
    public static Struct line(String id,int n) { return data("id",id,"count",n); }

    /** @param lines pending cart
     * @return request */
    public static Struct preview(Struct... lines) { return data("mode","preview","cart",List.of(lines)); }

    /** @param proposal authenticated proposal
     * @return exact approval */
    public static Struct pay(Struct proposal) { return data("mode","confirm","key",text(proposal,"key")); }

    /** @param market actual service
     * @param hero visitor
     * @param shop counter
     * @param signal simultaneous release
     * @param request approval
     * @return true for the sole winner
     * @throws Exception on interrupted release */
    private static boolean compete(Market market,UUID hero,String shop,CountDownLatch signal,Struct request) throws Exception {
        signal.await();
        try {
            var paid=market.respond(hero,shop,request,2000);
            assertEquals("paid",text(paid,"state"));
            assertEquals(paid,market.respond(hero,shop,request,2010));
            return true;
        } catch (IllegalArgumentException ex) {
            assertEquals("Vorrat erschöpft",ex.getMessage());
            return false;
        }
    }

    /** @param db isolated database
     * @param a buyer
     * @param b other visitor
     * @throws Exception on failed storage */
    public static void run(Database db,UUID a,UUID b) throws Exception {
        var accounts=new Accounts(db);
        var m=accounts.getMarket();
        assertThrows(IllegalArgumentException.class,()->m.respond(a,"smith",preview(line("ore",1)),50));
        for (var id:List.of(a,b)) {
            db.transaction(c->Rewards.money(c,id,2000));
            assertThrows(IllegalArgumentException.class,()->m.respond(id,"smith",preview(line("sword",1)),100));
            var p=m.respond(id,"smith",preview(line("ore",1),line("bread",1)),200);
            var check=data("mode","receipt","key",text(p,"key"));
            assertEquals("absent",text(m.respond(id,"smith",check,250),"state"));
            var paid=m.respond(id,"smith",pay(p),300);
            assertEquals("paid",text(paid,"state"));
            assertEquals(paid,m.respond(id,"smith",check,350));
            assertThrows(IllegalArgumentException.class,()->m.respond(id,"other",check,350));
        }
        var destination=new InstanceDirectory.Destination(new InstanceDirectory.LevelId("drachenwiese",1),"public");
        var address=new InstanceDirectory(60).acquire(destination,ignored->{});
        var visitor=new de.jadventure.world.simulation.model.CharacterId(a);
        var seller=new de.jadventure.world.simulation.model.CharacterId(UUID.randomUUID());
        var stay=new InstanceDirectory.Stay(address,visitor,UUID.randomUUID());
        var first=new Market.Contact(stay,new de.jadventure.world.simulation.GameCharacter.Counter(seller,0));
        var pending=pay(m.respond(a,"smith",preview(line("ore",1)),400,first));
        var interrupted=new Market.Contact(stay,new de.jadventure.world.simulation.GameCharacter.Counter(seller,1));
        var returned=new Market.Contact(new InstanceDirectory.Stay(address,visitor,UUID.randomUUID()),first.counter());
        var replacement=new Market.Contact(stay,new de.jadventure.world.simulation.GameCharacter.Counter(
                new de.jadventure.world.simulation.model.CharacterId(UUID.randomUUID()),0));
        for (var stale:List.of(interrupted,returned,replacement))
            assertThrows(IllegalArgumentException.class,()->m.respond(a,"smith",pending,401,stale));
        var buy=preview(line("sword",1));
        var ore=new Possessions(db).load().pieces().values().stream()
                .filter(p->a.toString().equals(p.owner()) && p.typeId().equals("ore")).findFirst().orElseThrow().id();
        var reserved=pay(m.respond(a,"smith",buy,999));
        m.getRepo().getEvents().reserve(java.util.List.of(ore));
        try {
            var blocked=assertThrows(IllegalArgumentException.class,()->m.respond(a,"smith",reserved,1000));
            assertEquals("Stück nicht verfügbar",blocked.getMessage());
            assertEquals(1,db.transaction(c->Market.supply(c,Market.shared("sword"),b,1000)).units());
        } finally { m.getRepo().getEvents().release(java.util.List.of(ore)); }
        var one=pay(m.respond(a,"smith",buy,1000));
        accounts.getDialogue().attitude(a,Conditions.Grade.FRIENDLY_III);
        var refresh=m.respond(a,"smith",one,1100);
        assertEquals("preview",text(refresh,"state"));
        assertTrue(text(refresh,"message").contains("950"));
        var two=pay(m.respond(b,"other",buy,1000));
        var signal=new CountDownLatch(1);
        try (var pool=new ProbeTasks()) {
            var x=pool.submit(()->compete(m,a,"smith",signal,pay(refresh)));
            var y=pool.submit(()->compete(m,b,"other",signal,two));
            signal.countDown();
            assertNotEquals(pool.read(x),pool.read(y));
        }
        var items=new Possessions(db).load().pieces().values();
        assertEquals(1,items.stream().filter(p->p.owner()!=null && p.typeId().equals("sword")).count());
        assertEquals(1,items.stream().filter(p->p.owner()!=null && p.typeId().equals("ore")).count());
        long sum=db.transaction(c->Rewards.money(c,a,0)+Rewards.money(c,b,0));
        assertTrue(sum==2940 || sum==2990);
        db.transaction(c->{
            var old=ItemLedger.load(c);
            var proposed=new Merchandise(old.stock(),b,CatalogStore.current(c));
            while (de.jadventure.world.inventory.Packing.occupied(proposed.result(),b.toString())<40)
                proposed.give("arrow",1,"standard");
            ItemLedger.update(c,old,proposed.result());
            return null;
        });
        var before=db.transaction(c->Rewards.money(c,b,0));
        assertThrows(IllegalArgumentException.class,()->m.respond(b,"smith",preview(line("potion",1)),3000));
        assertEquals(before,(Long)db.transaction(c->Rewards.money(c,b,0)));
    }

    /** Recheck a lost acknowledgement without a live quote or revision cache.
     * @param hero verified buyer
     * @param request original confirmation
     * @param receipt committed response
     * @param stock confirmed inventory including unrelated holders */
    public record Recovery(UUID hero,Struct request,Struct receipt,ItemStock stock) {
        /** Verify the actual identities, balance and receipt after a restart.
         * @param db reopened account store
         * @throws SQLException on read failure */
        public void verify(Database db) throws SQLException {
            var market=new Accounts(db).getMarket();
            var repo=market.getRepo();
            assertEquals(2,repo.revision(hero));
            assertEquals(receipt,market.respond(hero,"smith",request,600));
            assertEquals(0,repo.getReads().getComplete().sum());
            assertEquals(0,repo.getReads().getPersonal().sum());
            assertEquals(stock,repo.load());
            assertEquals(960L,(long)db.transaction(c->Rewards.money(c,hero,0)));
        }
    }

    /** Exercise private reads with both unrelated and local concurrent changes.
     * @param db disposable account store
     * @return exact evidence for the restart
     * @throws Exception on storage failure or inability to inject a lost reply */
    public static Recovery views(Database db) throws Exception {
        var accounts=new Accounts(db);
        var owner=accounts.create("Sichttest","counter-test-secret",false,false,false).id();
        var hero=accounts.getHeroes().create(owner,"Hanna","human").id();
        var other=accounts.getHeroes().create(owner,"Ole","human").id();
        var market=accounts.getMarket();
        var repo=market.getRepo();
        var reads=repo.getReads();
        db.transaction(c->Rewards.money(c,hero,1000));
        long full=reads.getComplete().sum();
        long hits=reads.getHits().sum();
        long personal=reads.getPersonal().sum();
        long catchups=reads.getReconciled().sum();
        var stock=repo.load();
        assertEquals(++full,reads.getComplete().sum());
        assertEquals(0,repo.revision(hero));
        var cart=preview(line("potion",1));
        var first=pay(market.respond(hero,"smith",cart,100));
        var shield=UUID.randomUUID();
        move(db,shield,other);
        assertEquals(++full,reads.getComplete().sum());
        var second=pay(market.respond(hero,"smith",cart,101));
        assertNotEquals(first,second);
        assertEquals(personal+1,reads.getPersonal().sum());
        assertEquals(hits+1,reads.getHits().sum());
        assertFalse(repo.pending());
        var refreshed=repo.reconcile(stock);
        assertEquals(other.toString(),refreshed.pieces().get(shield.toString()).owner());
        assertThrows(IllegalArgumentException.class,()->market.respond(hero,"smith",first,102));
        var paid=market.respond(hero,"smith",second,103);
        assertEquals("paid",text(paid,"state"));
        assertFalse(repo.pending());
        var committed=repo.reconcile(refreshed);
        for (var actor:java.util.List.of(hero,other)) {
            EquipmentProbe.compare(refreshed,actor.toString());
            EquipmentProbe.compare(committed,actor.toString());
        }
        assertEquals(1,repo.revision(hero));
        assertEquals(paid,market.respond(hero,"smith",second,104));
        assertSame(committed,repo.reconcile(committed));
        assertEquals(personal+1,reads.getPersonal().sum());
        assertEquals(hits+2,reads.getHits().sum());
        assertEquals(full,reads.getComplete().sum());
        assertEquals(catchups+1,reads.getReconciled().sum());
        assertTrue(reads.report().contains("Handelsdauer "));
        var quote=pay(market.respond(hero,"smith",cart,200));
        move(db,shield,hero);
        assertEquals(++full,reads.getComplete().sum());
        var updated=market.respond(hero,"smith",quote,201);
        assertEquals("preview",text(updated,"state"));
        assertEquals(personal+3,reads.getPersonal().sum());
        var moved=repo.reconcile(committed);
        assertEquals(hero.toString(),moved.pieces().get(shield.toString()).owner());
        db.transaction(c->{
            CatalogStore.change(c,shield,1,Catalog.Writer.WIZARD,"core.item.name",
                    new Catalog.Value(Catalog.Type.STRING,"Nord"),false);
            return null;
        });
        var changed=market.respond(hero,"smith",pay(updated),300);
        assertEquals("preview",text(changed,"state"));
        assertEquals(personal+4,reads.getPersonal().sum());
        assertEquals(1,repo.revision(hero));
        assertEquals(moved,repo.reconcile(moved));
        var approval=pay(changed);
        new LostReply(db,"item_receipt",0);
        var result=market.respond(hero,"smith",approval,400);
        assertEquals("paid",text(result,"state"));
        assertFalse(repo.pending());
        assertEquals(2,repo.revision(hero));
        var recovered=repo.reconcile(moved);
        assertEquals(new Possessions(db).load(),recovered);
        assertEquals(++full,reads.getComplete().sum());
        assertEquals(result,market.respond(hero,"smith",approval,500));
        assertSame(recovered,repo.reconcile(recovered));
        assertEquals(full,reads.getComplete().sum());
        assertEquals(catchups+4,reads.getReconciled().sum());
        var failed=pay(market.respond(hero,"smith",cart,510));
        var unrelated=UUID.randomUUID();
        move(db,unrelated,other);
        LostReply.rejectRead(db,"SELECT first_contact FROM game_world.smith_contact");
        assertThrows(IllegalStateException.class,()->market.respond(hero,"smith",failed,520));
        assertFalse(repo.pending());
        var latest=repo.reconcile(recovered);
        assertEquals(other.toString(),latest.pieces().get(unrelated.toString()).owner());
        assertEquals(2,repo.revision(hero));
        assertEquals("absent",text(market.respond(hero,"smith",
                data("mode","receipt","key",text(failed,"key")),530),"state"));
        assertSame(latest,repo.reconcile(latest));
        return new Recovery(hero,approval,result,latest);
    }

    /** Write through an independent ledger, including a change of ownership.
     * @param db disposable store
     * @param piece unique shield
     * @param owner new holder
     * @throws SQLException on write failure */
    private static void move(Database db,UUID piece,UUID owner) throws SQLException {
        db.transaction(c->{
            var old=ItemLedger.load(c);
            var pieces=new java.util.HashMap<>(old.stock().pieces());
            pieces.put(piece.toString(),new ItemInstance(piece.toString(),"shield",null,null,owner.toString(),false));
            ItemLedger.update(c,old,new ItemStock(old.stock().spawns(),pieces,old.stock().vacant()));
            return null;
        });
    }

    /** @param db reopened database
     * @param id original visitor
     * @throws SQLException on read failure */
    public static void reopen(Database db,UUID id) throws SQLException {
        var m=new Accounts(db).getMarket();
        assertThrows(IllegalArgumentException.class,()->m.respond(id,"smith",preview(line("bread",1)),80000));
        var sword=Market.OFFERS.stream().filter(o->o.type().equals("sword")).findFirst().orElseThrow();
        db.transaction(c->{
            ItemLedger.load(c);
            assertEquals(0,Market.supply(c,sword,id,61999).units());
            assertEquals(1,Market.supply(c,sword,id,62000).units());
            return null;
        });
    }
}
