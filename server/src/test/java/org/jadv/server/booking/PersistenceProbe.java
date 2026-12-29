package org.jadv.server.booking;

import com.google.protobuf.Struct;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.sync.Updates;
import org.jadv.server.ProbeTasks;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.LostReply;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.simulation.LevelLoop;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.trade.Market;
import org.jadv.server.trade.MarketProbe;
import org.jadv.server.travel.Journeys;
import org.jadv.server.travel.Positions;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercise the admission, payment and checkpoint boundaries on both supported profiles. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class PersistenceProbe {
    /**
     * Durable results for the restart check.
     * @param hero verified buyer
     * @param key confirmed order
     * @param balance expected remaining credit
     * @param location final landing
     */
    public record Result(UUID hero,String key,long balance,de.jadventure.world.simulation.facade.Party.Location location) {
        /**
         * A restart does not need the original session or preview.
         * @param db reopened database
         * @throws Exception on storage failure
         */
        public void verify(Database db) throws Exception {
            var accounts=new Accounts(db);
            assertEquals(location,accounts.getPositions().load(hero));
            var receipt=data("mode","receipt","key",key);
            assertEquals("paid",text(accounts.getMarket().respond(hero,"smith",receipt,0),"state"));
            assertEquals(balance,(long)db.transaction(c->Rewards.money(c,hero,0)));
            assertEquals(1,accounts.getPossessions().load().pieces().values().stream()
                    .filter(item->hero.toString().equals(item.owner()) && item.typeId().equals("sword")).count());
        }
    }

    /**
     * Create and enter a new account.
     * @param accounts test authority
     * @param sessions live owner
     * @param name unique name
     * @return token of the active visitor
     */
    public static String enter(Accounts accounts,Sessions sessions,String name) {
        accounts.create(name,"persistence-test-secret",false,false,true);
        var token=sessions.login(name,"persistence-test-secret",false).token();
        var hero=sessions.roster(token,"create",Roster.command(name,"human",null).choose("paladin")).heroes().getFirst();
        sessions.roster(token,"enter",Roster.command("","",hero.id()).choose("paladin"));
        return token;
    }

    /**
     * Prepare the unmodified confirmation.
     * @param sessions session owner
     * @param token buyer
     * @param lines exact cart
     * @return single-use confirmation
     */
    public static Struct confirm(Sessions sessions,String token,Struct... lines) {
        var proposal=sessions.belongings(token,data("action","market","mode","preview","cart",List.of(lines)));
        assertEquals("preview",text(proposal,"state"));
        return data("action","market","mode","confirm","key",text(proposal,"key"));
    }

    /**
     * Force rollback, lose a true commit response, and disconnect before receipt reconciliation.
     * @param db temporary database
     * @return durable restart expectations
     * @throws Exception on setup or failed progress
     */
    public static Result run(Database db) throws Exception {
        db.retain();
        var accounts=new Accounts(db);
        var clock=new VisitClock(System.currentTimeMillis());
        var sessions=new Sessions(accounts,clock);
        var buyer=enter(accounts,sessions,"Maike");
        var hero=sessions.active(buyer).selected();
        var party=sessions.getWorlds().party(hero);
        assertTrue(party.canSpeak(hero));
        db.transaction(c->Rewards.money(c,hero,5000));
        var ore=MarketProbe.line("ore",1);
        var bread=MarketProbe.line("bread",1);
        var blocked=confirm(sessions,buyer,ore,bread);
        LostReply.rejectRead(db,"SELECT * FROM accounts.account WHERE id=?");
        assertThrows(IllegalStateException.class,()->sessions.belongings(buyer,blocked));
        assertThrows(IllegalArgumentException.class,()->sessions.belongings(buyer,blocked));
        var rejected=confirm(sessions,buyer,ore,bread);
        var upper=data("action","market","mode","confirm","key",text(rejected,"key").toUpperCase(java.util.Locale.ROOT));
        LostReply.rejectRead(db,"SELECT first_contact FROM game_world.smith_contact");
        assertThrows(IllegalStateException.class,()->sessions.belongings(buyer,upper));
        assertThrows(IllegalArgumentException.class,()->sessions.belongings(buyer,rejected));
        var request=confirm(sessions,buyer,ore,bread);
        var before=db.transaction(ItemLedger::load);
        db.transaction(c->{
            try (var sql=c.createStatement()) {
                sql.execute("ALTER TABLE game_world.item_receipt ADD CONSTRAINT deny_cart CHECK (hero_id<>CAST('"
                        +hero+"' AS UUID) OR request_id NOT LIKE 'cart-%')");
            }
            return null;
        });
        try {
            assertThrows(IllegalStateException.class,()->sessions.belongings(buyer,request));
            assertEquals(5000L,(long)db.transaction(c->Rewards.money(c,hero,0)));
            assertEquals(before,db.transaction(ItemLedger::load));
            assertNull(db.transaction(c->ItemActions.find(c,hero,"cart-"+text(request,"key"))));
        } finally {
            db.transaction(c->{
                try (var sql=c.createStatement()) { sql.execute("ALTER TABLE game_world.item_receipt DROP CONSTRAINT deny_cart"); }
                return null;
            });
        }
        var pay=confirm(sessions,buyer,ore,bread);
        var observer=enter(accounts,sessions,"Martina");
        var gate=LostReply.holdRead(db,"SELECT holder FROM game_world.stock_version");
        new LostReply(db,"item_receipt",0);
        Struct result;
        try (var tasks=new ProbeTasks()) {
            var payment=tasks.submit(()->sessions.belongings(buyer,pay));
            try {
                assertTrue(gate.committing.await(4,TimeUnit.SECONDS));
                assertFalse(payment.isDone());
                var visitor=sessions.active(observer).selected();
                var position=sessions.getWorlds().location(visitor);
                var move=AccountPacket.command(1,"play","","","","")
                        .withPlay(Play.request(new Command("move","waiting","",18.5,15),0));
                var progress=tasks.submit(()->sessions.play(observer,move,new Updates()));
                assertNotNull(progress.get(2,TimeUnit.SECONDS));
                sessions.getWorlds().party(visitor).tick();
                assertNotEquals(position,sessions.getWorlds().location(visitor));
                assertFalse(payment.isDone());
            } finally { gate.resume.countDown(); }
            result=tasks.read(payment);
        }
        sessions.logout(observer);
        assertFalse(accounts.getPossessions().pending());
        assertEquals("paid",text(result,"state"));
        assertEquals(result,sessions.belongings(buyer,pay));
        var changed=data("action","market","mode","confirm","key",text(pay,"key"),"cart",List.of(bread));
        assertThrows(IllegalArgumentException.class,()->sessions.belongings(buyer,changed));
        long credit=db.transaction(c->Rewards.money(c,hero,0));
        assertTrue(credit<5000);
        movement(accounts,sessions,buyer,hero);
        var peer=enter(accounts,sessions,"Tamir");
        var peerId=sessions.active(peer).selected();
        var frame=AccountPacket.command(1,"frame","","","","").withPlay(Play.request(null,0));
        var last=sessions.play(buyer,frame,new Updates());
        var sword=confirm(sessions,buyer,MarketProbe.line("sword",1));
        var fault=new LostReply(db,"item_receipt",1);
        fault.resume=new java.util.concurrent.CountDownLatch(1);
        try (var tasks=new ProbeTasks()) {
            var payment=tasks.submit(()->assertThrows(Market.Unconfirmed.class,()->sessions.belongings(buyer,sword)));
            try {
                assertTrue(fault.committing.await(4,TimeUnit.SECONDS));
                var travel=Roster.command(UUID.randomUUID().toString(),sessions.getWorlds().location(hero).level(),hero);
                var blockedTrip=assertThrows(IllegalStateException.class,()->sessions.prepareTrip(buyer,travel));
                assertEquals("Handelsbuchung ausstehend.",blockedTrip.getMessage());
                var move=AccountPacket.command(1,"play","","","","")
                        .withPlay(Play.request(new Command("move","peer","",18.5,15),0));
                var position=sessions.getWorlds().location(peerId);
                var progress=tasks.submit(()->sessions.play(peer,move,new Updates()));
                assertNotNull(progress.get(2,TimeUnit.SECONDS));
                sessions.getWorlds().party(peerId).tick();
                assertNotEquals(position,sessions.getWorlds().location(peerId));
                assertThrows(IllegalStateException.class,()->sessions.roster(buyer,"leave",Roster.EMPTY));
            } finally { fault.resume.countDown(); }
            assertNotNull(tasks.read(payment));
        }
        assertThrows(IllegalStateException.class,()->sessions.roster(buyer,"leave",Roster.EMPTY));
        assertThrows(IllegalStateException.class,()->sessions.belongings(buyer,sword));
        assertThrows(IllegalStateException.class,()->sessions.belongings(buyer,data("action","read")));
        var rewardReceipt=data("action","claimReceipt","request",UUID.randomUUID().toString(),"item","all");
        assertThrows(IllegalStateException.class,()->sessions.belongings(buyer,rewardReceipt));
        var pending=sessions.play(buyer,frame,new Updates());
        assertEquals(last.inventoryRevision(),pending.inventoryRevision());
        assertEquals(last.frame().inventory(),pending.frame().inventory());
        assertEquals("Handelsbuchung ausstehend.",pending.frame().notice());
        assertEquals(last.inventoryRevision()+1,(long)db.transaction(c->ItemActions.revision(c,hero)));
        var outage=Sessions.class.getDeclaredField("failedSince");
        outage.setAccessible(true);
        try {
            outage.setLong(sessions,clock.millis());
            assertEquals("Speicherung unterbrochen.",sessions.play(buyer,frame,new Updates()).frame().notice());
            outage.setLong(sessions,clock.millis()-31000);
            assertEquals("Simulation pausiert.",sessions.play(buyer,frame,new Updates()).frame().notice());
        } finally { outage.setLong(sessions,-1); }
        // A separate refresh can expose the new locations before the original buyer has a receipt.
        accounts.getPossessions().load();
        assertThrows(IllegalStateException.class,()->sessions.play(buyer,frame,new Updates()));
        sessions.logout(buyer);
        var landing=sessions.getWorlds().location(hero);
        assertNotNull(sessions.getWorlds().location(peerId));
        sessions.logout(peer);
        retirement(sessions,clock,hero);
        sessions.stop();
        long remaining=db.transaction(c->Rewards.money(c,hero,0));
        assertEquals(credit-1000,remaining);
        priority(db);
        lateBuyers(db);
        return new Result(hero,text(sword,"key"),remaining,landing);
    }

    /** One buyer awaits a retry while another is still committing at loss of authority.
     * @param db verified standalone store with a separate controllable execution gate
     * @throws Exception on premature shutdown, stale publication or a new receipt attempt */
    private static void lateBuyers(Database db) throws Exception {
        var accounts=new Accounts(db);
        var owner=accounts.create("Kaufprobe","persistence-test-secret",false,false,false).id();
        var first=accounts.getHeroes().create(owner,"EinkaufNord","human").id();
        var second=accounts.getHeroes().create(owner,"EinkaufSued","human").id();
        var valid=new java.util.concurrent.atomic.AtomicBoolean(true);
        var writes=new WriteQueue(4,2);
        var bookings=new Bookings(accounts,writes,valid::get,new java.util.concurrent.locks.ReentrantLock());
        var market=accounts.getMarket();
        var line=MarketProbe.line("ore",1);
        for (var id:List.of(first,second)) db.transaction(c->Rewards.money(c,id,30));
        var one=MarketProbe.pay(market.respond(first,"smith",MarketProbe.preview(line),100));
        new LostReply(db,"item_receipt",1);
        var missing=bookings.submit(first,owner,one,101,null);
        assertThrows(Market.Unconfirmed.class,missing::await);
        bookings.collect();
        assertTrue(bookings.pending(first));
        var two=MarketProbe.pay(market.respond(second,"smith",MarketProbe.preview(line),200));
        var gate=new LostReply(db,"item_receipt",0);
        gate.resume=new java.util.concurrent.CountDownLatch(1);
        gate.acknowledge=true;
        var late=bookings.submit(second,owner,two,201,null);
        try (var tasks=new ProbeTasks()) {
            java.util.concurrent.Future<IllegalStateException> stop;
            try {
                assertTrue(gate.committing.await(3,TimeUnit.SECONDS));
                assertSame(late,bookings.submit(second,owner,two,202,null));
                assertThrows(IllegalStateException.class,()->bookings.submit(second,owner,one,202,null));
                assertThrows(IllegalStateException.class,()->bookings.submit(second,UUID.randomUUID(),two,202,null));
                valid.set(false);
                stop=tasks.submit(()->assertThrows(IllegalStateException.class,bookings::finish));
                ProbeTasks.until(writes::stopped);
                assertThrows(java.util.concurrent.TimeoutException.class,()->stop.get(300,TimeUnit.MILLISECONDS));
                bookings.collect();
            } finally { gate.resume.countDown(); }
            assertEquals("Zuständigkeit verloren. Handelsbeleg nach Wiederanlauf prüfen.",tasks.read(stop).getMessage());
        }
        assertEquals("paid",text(late.await().response(),"state"));
        bookings.collect();
        assertTrue(bookings.pending(first));
        assertTrue(bookings.pending(second));
        assertEquals(2,writes.occupied());
        for (var id:List.of(first,second)) assertEquals(0L,(long)db.transaction(c->Rewards.money(c,id,0)));
    }

    /** Keep the detached buyer until reconciliation, then retire only after a full empty interval.
     * @param sessions serial lifecycle with both sockets logged out
     * @param clock adjustable real-time deadlines
     * @param hero buyer with missing commit acknowledgement
     * @throws Exception on lost reconciliation, premature eviction or stale control */
    private static void retirement(Sessions sessions,VisitClock clock,UUID hero) throws Exception {
        var worlds=sessions.getWorlds();
        var old=worlds.area(hero);
        var pool=worlds.route(hero).local();
        assertEquals(1,pool.available("coin",1));
        pool.take(hero,UUID.randomUUID(),Map.of("coin",1));
        assertEquals(0,pool.available("coin",1));
        var stay=worlds.stay(hero);
        clock.advance(60_000);
        sessions.expire();
        worlds.maintain(true);
        assertSame(old,worlds.area(hero));
        assertEquals(1,worlds.population());
        ProbeTasks.until(()->{
            sessions.tick();
            sessions.expire();
            return worlds.population()==0;
        });
        assertFalse(worlds.controls(hero,stay));
        assertTrue(worlds.report().contains("Inventare 0"));
        clock.advance(59_999);
        worlds.maintain(true);
        assertTrue(worlds.levels().contains(old));
        clock.advance(1);
        worlds.maintain(true);
        assertTrue(worlds.levels().isEmpty(),worlds.report());
        var resumed=sessions.login("Maike","persistence-test-secret",false).token();
        sessions.roster(resumed,"enter",Roster.command("","",hero));
        assertNotEquals(old.activation(),worlds.area(hero).activation());
        assertEquals(1,worlds.route(hero).local().available("coin",1));
        assertFalse(worlds.controls(hero,stay));
        assertEquals(1,worlds.party(hero).inventoryState(hero).pieces().values().stream()
                .filter(p->hero.toString().equals(p.owner()) && p.typeId().equals("sword")).count());
        sessions.logout(resumed);
    }

    /**
     * Submit all three ranks to a real scheduled level before the same logical step.
     * @param db verified test database
     * @throws Exception on unbounded execution or wrong outcome
     */
    private static void priority(Database db) throws Exception {
        var accounts=new Accounts(db);
        var now=new java.util.concurrent.atomic.AtomicLong();
        var sessions=new Sessions(accounts,Clock.systemUTC(),accounts.getPossessions()::receipt,now::get);
        var author=enter(accounts,sessions,"Gisbert");
        var traveller=enter(accounts,sessions,"Felina");
        var id=sessions.active(traveller).selected();
        var worlds=sessions.getWorlds();
        outage(db,accounts,worlds,id);
        var origin=worlds.location(id).level();
        var loop=worlds.route(id).loop();
        var target=worlds.arrival(id);
        var teleport=data("action","teleport","key",id.toString(),"arrival",target,"x",17,"y",15);
        sessions.wizard(author,data("action","enable"));
        sessions.start();
        try (var tasks=new ProbeTasks(); var timer=java.util.concurrent.Executors.newSingleThreadScheduledExecutor()) {
            var pulse=timer.scheduleAtFixedRate(sessions::pulse,0,5,TimeUnit.MILLISECONDS);
            try {
                for (var operation:List.of("take","move","travel")) {
                    boolean valid=operation.equals("travel");
                    var packet=AccountPacket.command(1,"play","","","","").withPlay(Play.request(
                            new Command(operation.equals("take")?"take":"move","pending",UUID.randomUUID().toString(),19,15),0));
                    var walking=tasks.submit(()->{
                        org.junit.jupiter.api.function.Executable action=()->sessions.play(traveller,packet,new Updates());
                        if (valid) assertThrows(SecurityException.class,action);
                        else assertThrows(IllegalArgumentException.class,action);
                        return true;
                    });
                    var local=tasks.submit(()->{
                        if (valid) assertThrows(IllegalArgumentException.class,()->sessions.wizard(author,teleport));
                        else assertEquals(id.toString(),text(sessions.wizard(author,teleport),"key"));
                        return true;
                    });
                    ProbeTasks.until(()->sessions.pendingMovements()==1 && loop.inputs()==1);
                    var departure=tasks.submit(()->{
                        var destination=Roster.command(UUID.randomUUID().toString(),valid?origin:"wrong",id);
                        if (valid) assertNotEquals(origin,sessions.roster(traveller,"journey",destination).level());
                        else assertThrows(IllegalArgumentException.class,()->sessions.roster(traveller,"journey",destination));
                        return true;
                    });
                    ProbeTasks.until(()->sessions.pendingMovements()==2);
                    now.addAndGet(LevelLoop.PERIOD);
                    assertTrue(tasks.read(departure));
                    assertTrue(tasks.read(local));
                    assertNotNull(tasks.read(walking));
                    if (!valid) assertEquals(17,accounts.getPositions().load(id).point().x());
                }
            } finally { pulse.cancel(false); }
        } finally { sessions.stop(); }
        assertNotEquals(origin,accounts.getPositions().load(id).level());
    }

    /**
     * Force two overlapping acquisition timeouts. Neither failure may discard dirty state.
     * @param db pool with two slots
     * @param accounts persistence owners
     * @param worlds live levels
     * @param id active visitor
     * @throws Exception on unbounded timeout or incomplete recovery
     */
    private static void outage(Database db,Accounts accounts,Worlds worlds,UUID id) throws Exception {
        assertEquals(2,db.getCapacity());
        var queue=new WriteQueue(2,2);
        var saves=new Checkpoints(accounts.getPositions(),queue);
        var party=worlds.party(id);
        var early=party.memory(id).changes();
        assertFalse(early.isEmpty());
        saves.advance(worlds,0);
        var held=new java.util.concurrent.CountDownLatch(2);
        var release=new java.util.concurrent.CountDownLatch(1);
        try (var tasks=new ProbeTasks()) {
            var holders=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i=0;i<2;i++) holders.add(tasks.submit(()->db.transaction(c->{
                held.countDown();
                try { return release.await(8,TimeUnit.SECONDS); }
                catch (InterruptedException stopped) { throw new AssertionError(stopped); }
            })));
            try {
                assertTrue(held.await(3,TimeUnit.SECONDS));
                saves.advance(worlds,4000);
                assertEquals(2,queue.occupied());
                assertThrows(IllegalStateException.class,()->queue.submit(id,()->false));
                var before=party.point(id);
                party.command(id,new Command("move","waiting","",17.25,15));
                party.tick();
                assertNotEquals(before,party.point(id));
                ProbeTasks.until(()->{
                    saves.collect(worlds,6100);
                    return queue.occupied()==0;
                });
                assertTrue(saves.paused());
                assertEquals(0,saves.saved());
                assertTrue(party.memory(id).changes().keySet().containsAll(early.keySet()));
            } finally { release.countDown(); }
            for (var holder:holders) assertTrue(tasks.read(holder));
        }
        saves.advance(worlds,7100);
        ProbeTasks.until(()->{
            saves.advance(worlds,7200);
            return queue.occupied()==0;
        });
        assertFalse(saves.paused());
        assertEquals(2,saves.saved());
        assertEquals(worlds.location(id),accounts.getPositions().load(id));
        assertTrue(party.memory(id).changes().isEmpty());
        queue.drain();
    }

    /**
     * Reorder durable captures around a local landing and two crossings.
     * @param accounts authority
     * @param sessions controlling sessions
     * @param token wizard visitor
     * @param id verified hero
     * @throws Exception if a checkpoint fails to complete
     */
    private static void movement(Accounts accounts,Sessions sessions,String token,UUID id) throws Exception {
        var worlds=sessions.getWorlds();
        var party=worlds.party(id);
        var visits=worlds.stay(id);
        var origin=worlds.location(id);
        var abilities=party.abilities(id);
        var delayed=new Positions.Snapshot(id,visits.visit(),0,1,origin,party.memory(id).changes(),
                accounts.getPossessions().snapshot(id),abilities.save(1,false));
        party.command(id,new Command("move","older","",19,15));
        var arrival=text(sessions.wizard(token,data("action","enable")),"arrival");
        var teleport=data("action","teleport","key",id.toString().toUpperCase(java.util.Locale.ROOT),"arrival",arrival,"x",17,"y",15);
        new LostReply(accounts.getDatabase(),"intervention",1);
        assertThrows(Possessions.Unconfirmed.class,()->sessions.wizard(token,teleport));
        assertThrows(Journeys.Unconfirmed.class,()->worlds.route(id));
        sessions.wizard(token,data("action","disable"));
        var landing=worlds.location(id);
        assertNotEquals(origin,landing);
        var obsolete=accounts.getPositions().persist(delayed);
        assertFalse(obsolete.applied());
        assertEquals(landing,accounts.getPositions().load(id));
        party.command(id,new Command("move","after","",17.5,15));
        party.tick();
        assertNotEquals(landing,worlds.location(id));
        var source=new Positions.Snapshot(id,visits.visit(),obsolete.current(),2,worlds.location(id),
                party.memory(id).changes(),accounts.getPossessions().snapshot(id),abilities.save(2,false));
        var other=sessions.roster(token,"journey",Roster.command(UUID.randomUUID().toString(),origin.level(),id)).level();
        assertNotEquals(origin.level(),other);
        assertEquals(-1,accounts.getPositions().persist(source).current());
        assertEquals(other,accounts.getPositions().load(id).level());
        assertEquals(origin.level(),sessions.roster(token,"journey",Roster.command(UUID.randomUUID().toString(),other,id)).level());
        assertNotEquals(visits,worlds.stay(id));
        sessions.wizard(token,data("action","enable"));
        assertThrows(IllegalArgumentException.class,()->sessions.wizard(token,teleport));
        sessions.wizard(token,data("action","disable"));
        assertEquals(-1,accounts.getPositions().persist(source).current());
        assertTrue(accounts.getPositions().memory(id,origin.level()).entrySet().containsAll(source.pages().entrySet()));
        minute(accounts,worlds,id);
    }

    /**
     * Drive one minute of changing resource and position state with a controlled simulation clock.
     * @param accounts authoritative store
     * @param worlds live levels
     * @param id moving actor
     * @throws Exception on missing acknowledgements
     */
    private static void minute(Accounts accounts,Worlds worlds,UUID id) throws Exception {
        var writes=new WriteQueue(1,1);
        var checkpoints=new Checkpoints(accounts.getPositions(),writes);
        var party=worlds.party(id);
        var skills=party.abilities(id);
        checkpoints.advance(worlds,0);

        for (int step=1;step<=1200;step++) {
            int now=step*50;
            party.command(id,new Command("move","p"+step,"",step%40<20?17:18,15));
            party.tick();
            skills.adjust("Mana",-1,now);
            if (now==4000) {
                var full=writes.submit(id,()->accounts.getPositions().load(id));
                assertNotNull(full.await());
                checkpoints.advance(worlds,now);
                assertTrue(checkpoints.paused());
                writes.delivered(full);
            }
            checkpoints.advance(worlds,now);
            assertFalse(checkpoints.paused());
            if (now%4000!=0) continue;
            long start=System.nanoTime();
            while (writes.occupied()>0) {
                long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
                assertTrue(elapsed<1000,"Checkpoint exceeded margin");
                checkpoints.collect(worlds,now+elapsed);
                Thread.sleep(1);
            }
            assertEquals(worlds.location(id),accounts.getPositions().load(id));
            assertEquals(skills.amount("Mana"),accounts.getSkills().load(id,now).amount("Mana"));
        }
        assertEquals(15,checkpoints.saved());
        writes.drain();
    }
}
