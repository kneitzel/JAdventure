package org.jadv.server.simulation;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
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
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.session.facade.Sessions;

import static org.junit.jupiter.api.Assertions.*;

/** Two real levels and a delayed inventory receipt on the running game path. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class SimulationProbe {

    /**
     * Identifies one temporary participant.
     * @param token current socket credential
     * @param id verified hero
     * @param name public actor name for frame matching
     */
    private record Player(String token,UUID id,String name) {
        /**
         * Match this actor even when a different character spawned first.
         * @param play full view of the level
         * @return the controlled character
         */
        org.jadv.protocol.message.Actor actor(Play play) {
            return play.frame().actors().stream().filter(actor->name.equals(actor.name())).findFirst().orElseThrow();
        }

        @Override public String toString() { return "Player[redacted]"; }
    }

    /**
     * Create a fresh paladin and enter the default map.
     * @param sessions running owner
     * @param name synthetic account and hero
     * @return player on the initial level
     */
    private static Player enter(Sessions sessions,String name) {
        var token=sessions.login(name,"simulation-test-secret",false).token();
        var hero=sessions.roster(token,"create",Roster.command(name,"human",null).choose("paladin")).heroes().getFirst();
        sessions.roster(token,"enter",Roster.command("","",hero.id()).choose("paladin"));
        return new Player(token,hero.id(),name);
    }

    /**
     * Use a unique journey key for this crossing.
     * @param sessions current authority
     * @param player traveller
     * @param source expected origin
     * @return confirmed level
     */
    private static String cross(Sessions sessions,Player player,String source) {
        return sessions.roster(player.token,"journey",Roster.command(UUID.randomUUID().toString(),source,player.id)).level();
    }

    /**
     * Commit a real equipment change and keep the affected identity.
     * @param party current map
     * @param player equipped hero
     * @param key personal receipt key
     * @return formerly worn piece
     */
    private static String removeGear(de.jadventure.world.simulation.facade.Party party,Player player,String key) {
        var item=party.inventoryState(player.id).pieces().values().stream()
                .filter(piece->player.id.toString().equals(piece.owner()) && piece.equipped()).findFirst().orElseThrow();
        party.command(player.id,new Command("unequip",key,item.id(),0,0));
        return item.id();
    }

    /**
     * Hold a real pickup immediately before commit and drop its first acknowledgement.
     * @param db verified disposable database after replay measurements
     * @throws Exception on stalled progress, early publication or lost proof
     */
    static void transfer(Database db) throws Exception {
        var accounts=new Accounts(db);
        for (var name:java.util.List.of("Talia","Ulina","Veron","Warda","Xaver"))
            accounts.create(name,"simulation-test-secret",false,false,false);
        var now=new java.util.concurrent.atomic.AtomicLong();
        var time=new VisitClock(System.currentTimeMillis());
        var sessions=new Sessions(accounts,time,accounts.getPossessions()::receipt,now::get);
        var buyer=enter(sessions,"Talia");
        var fallen=enter(sessions,"Warda");
        var outsider=sessions.login("Xaver","simulation-test-secret",false).token();
        var local=enter(sessions,"Ulina");
        var distant=enter(sessions,"Veron");
        assertNotEquals(accounts.level(),cross(sessions,distant,accounts.level()));
        var poll=AccountPacket.command(1,"frame","","","","");
        assertNotEquals(accounts.level(),cross(sessions,fallen,accounts.level()));
        var otherLevel=sessions.getWorlds().party(fallen.id);
        var life=otherLevel.abilities(fallen.id);
        var party=sessions.getWorlds().party(buyer.id);
        var repo=accounts.getPossessions();
        var stock=repo.snapshot().stock();
        var shield=stock.pieces().values().stream().filter(p->"meadow-shield".equals(p.spawnId())).findFirst().orElseThrow();
        var chest=stock.pieces().values().stream().filter(p->"meadow-chest".equals(p.spawnId())).findFirst().orElseThrow();
        var staged=stock.take(shield,local.id.toString(),time.millis()-59950);
        assertTrue(repo.commit(staged.take(chest,local.id.toString(),time.millis()-29900),null,null));
        long due=repo.snapshot().stock().vacant().get("meadow-shield");
        assertTrue(due>time.millis());
        for (var player:java.util.List.of(buyer,local))
            party.command(player.id,new Command("move","approach","",15,15));
        for (int step=0;step<24;step++) party.tick();
        var first=sessions.play(buyer.token,poll,new Updates());
        var sword=first.frame().ground().keySet().stream().filter(k->first.frame().types().get(k).equals("sword"))
                .findFirst().orElseThrow();
        var take=AccountPacket.command(2,"play","","","","")
                .withPlay(Play.request(new Command("take","draw",sword,0,0),0));
        var loop=sessions.getWorlds().route(buyer.id).loop();
        var armor=sessions.getWorlds().party(distant.id).inventoryState(distant.id).pieces().values().stream()
                .filter(p->distant.id.toString().equals(p.owner()) && p.equipped()).findFirst().orElseThrow().id();
        var gear=AccountPacket.command(4,"play","","","","")
                .withPlay(Play.request(new Command("unequip","change",armor,0,0),0));
        var gate=new LostReply(db,"item_receipt",0);
        gate.resume=new CountDownLatch(1);
        gate.before=()->assertTrue(Thread.currentThread().isVirtual());
        sessions.start();
        try (var timer=Executors.newSingleThreadScheduledExecutor();var tasks=new ProbeTasks()) {
            // First view after a class assignment cannot depend on the next maintenance pass.
            repo.invalidate();
            assertTrue(sessions.play(buyer.token,poll,new Updates()).frame().ground().containsKey(sword));
            assertFalse(repo.pending());
            var clock=timer.scheduleAtFixedRate(sessions::pulse,0,5,TimeUnit.MILLISECONDS);
            java.util.concurrent.Future<Play> other;
            var held=tasks.submit(()->sessions.play(buyer.token,take,new Updates()));
            try {
                ProbeTasks.until(()->loop.inputs()==1);
                now.addAndGet(LevelLoop.PERIOD);
                if (!gate.committing.await(3,TimeUnit.SECONDS)) {
                    var result=tasks.read(held).frame();
                    fail(result.notice()+" "+result.replyId()+" "+first.frame().ground().get(sword)+" "+buyer.actor(first).x());
                }
                assertNull(accounts.getPossessions().receipt(buyer.id,"draw"));
                var arrival=tasks.submit(()->db.transaction(ItemLedger::arrival));
                assertNull(tasks.read(arrival).stock().pieces().get(sword).owner());
                var create=Roster.command("Xaver","human",null).choose("paladin");
                assertThrows(IllegalStateException.class,()->sessions.roster(outsider,"create",create));
                var foreign=sessions.getWorlds().route(fallen.id).loop();
                foreign.view(()->{
                    life.adjust("Leben",-life.amount("Leben"),time.millis());
                    return null;
                });
                time.advance(due-time.millis());
                var lock=org.jadv.protocol.extension.Wizard.data("action","lock","id",armor,"target","","units",0,
                        "request",UUID.randomUUID().toString(),"consent","NONE","version","0");
                var occupied=assertThrows(IllegalStateException.class,()->sessions.belongings(distant.token,lock));
                assertEquals("Bestandsbuchung läuft.",occupied.getMessage());
                for (var player:java.util.List.of(local,distant)) {
                    var updates=new Updates();
                    var start=sessions.play(player.token,poll,updates);
                    if (player==local) {
                        assertTrue(start.frame().ground().containsKey(sword));
                        var competing=tasks.submit(()->sessions.play(local.token,take,updates));
                        ProbeTasks.until(()->loop.inputs()==1);
                        now.addAndGet(LevelLoop.PERIOD);
                        var denied=tasks.read(competing).frame();
                        assertEquals("draw",denied.replyId());
                        assertFalse(denied.inventory().contains(sword));
                        assertEquals("Gegenstand bereits reserviert.",denied.notice());
                    }
                    var move=AccountPacket.command(3,"play","","","","")
                            .withPlay(Play.request(new Command("move","free","",18.5,15),0));
                    var writer=sessions.getWorlds().route(player.id).loop();
                    var walking=tasks.submit(()->sessions.play(player.token,move,updates));
                    ProbeTasks.until(()->writer.inputs()==1);
                    now.addAndGet(LevelLoop.PERIOD);
                    var view=tasks.read(walking);
                    assertTrue(view.tick()>start.tick());
                    var from=player.actor(start);
                    var to=player.actor(view);
                    assertTrue(to.x()!=from.x() || to.y()!=from.y());
                    assertEquals("free",view.frame().replyId());
                    assertFalse(held.isDone());
                }
                assertEquals(due,repo.snapshot().stock().vacant().get("meadow-shield"));
                assertTrue(foreign.view(()->sessions.getWorlds().dying(fallen.id)));
                assertThrows(IllegalStateException.class,()->sessions.roster(fallen.token,"leave",Roster.EMPTY));
                var remote=sessions.getWorlds().route(distant.id).loop();
                other=tasks.submit(()->sessions.play(distant.token,gear,new Updates()));
                ProbeTasks.until(()->remote.inputs()==1);
                now.addAndGet(LevelLoop.PERIOD);
                ProbeTasks.until(()->remote.inputs()==0);
                assertFalse(other.isDone());
                time.advance(30001);
                sessions.housekeeping();
                assertTrue(sessions.paused());
                assertTrue(sessions.getWorlds().dying(fallen.id));
            } finally { gate.resume.countDown(); }
            assertEquals("change",tasks.read(other).frame().replyId());
            var changed=accounts.getPossessions().receipt(distant.id,"change");
            assertNotNull(changed);
            assertEquals(Boolean.FALSE,changed.owned().get(armor));
            assertFalse(accounts.getPossessions().snapshot().stock().pieces().get(armor).equipped());
            var completed=tasks.read(held).frame();
            ProbeTasks.until(()->!sessions.paused());
            assertEquals(de.jadventure.world.combat.model.Revival.Phase.DEAD,life.life().phase());
            assertEquals("draw",completed.replyId());
            assertTrue(completed.inventory().contains(sword));
            assertFalse(sessions.play(local.token,poll,new Updates()).frame().ground().containsKey(sword));
            assertNull(accounts.getPossessions().receipt(local.id,"draw"));
            var proof=accounts.getPossessions().receipt(buyer.id,"draw");
            assertEquals(sword,proof.order().item());
            var replay=tasks.submit(()->sessions.play(buyer.token,take,new Updates()));
            ProbeTasks.until(()->loop.inputs()==1 || replay.isDone());
            if (replay.isDone()) fail(tasks.read(replay).frame().notice());
            now.addAndGet(LevelLoop.PERIOD);
            assertTrue(tasks.read(replay).frame().inventory().contains(sword));
            assertFalse(repo.snapshot().stock().vacant().containsKey("meadow-shield"));
            assertEquals(1,repo.snapshot().stock().pieces().values().stream()
                    .filter(piece->"meadow-shield".equals(piece.spawnId())).count());
            assertEquals(proof,accounts.getPossessions().receipt(buyer.id,"draw"));
            accounts.getPossessions().forgetRevisions();
            var delay=LostReply.holdRead(db,"SELECT MAX(revision)");
            var firstRead=tasks.submit(()->sessions.play(buyer.token,poll,new Updates()));
            try {
                assertTrue(delay.committing.await(3,TimeUnit.SECONDS));
                for (var player:java.util.List.of(local,distant)) {
                    var updates=new Updates();
                    var start=sessions.play(player.token,poll,updates);
                    var next=AccountPacket.command(5,"play","","","","")
                            .withPlay(Play.request(new Command("move","during","",20,15),0));
                    var writer=sessions.getWorlds().route(player.id).loop();
                    var walking=tasks.submit(()->sessions.play(player.token,next,updates));
                    ProbeTasks.until(()->writer.inputs()==1);
                    now.addAndGet(LevelLoop.PERIOD);
                    var view=tasks.read(walking);
                    assertEquals("during",view.frame().replyId());
                    assertNotEquals(player.actor(start).x(),player.actor(view).x());
                    assertFalse(firstRead.isDone());
                }
            } finally { delay.resume.countDown(); }
            assertEquals(proof.revision(),tasks.read(firstRead).inventoryRevision());
            var authorise=LostReply.holdRead(db,"SELECT * FROM accounts.account WHERE id=?");
            var receipt=org.jadv.protocol.extension.Wizard.data("action","market","mode","receipt","key",UUID.randomUUID().toString());
            var pending=tasks.submit(()->sessions.belongings(distant.token,receipt));
            try {
                assertTrue(authorise.committing.await(3,TimeUnit.SECONDS));
                assertTrue(repo.snapshot().stock().vacant().containsKey("meadow-chest"));
                time.advance(50);
                long previous=loop.view(party::step);
                now.addAndGet(LevelLoop.PERIOD);
                ProbeTasks.until(()->loop.view(()->party.step()>previous));
                assertFalse(repo.snapshot().stock().vacant().containsKey("meadow-chest"));
                assertFalse(pending.isDone());
            } finally { authorise.resume.countDown(); }
            assertNotNull(tasks.read(pending));
            assertFalse(clock.isDone());
        } finally { sessions.stop(); }
    }

    /**
     * Hold a receipt while two levels progress and the original visit ends.
     * @param db disposable account database
     * @throws Exception on failed progress or unexpected delivery
     */
    public static void run(Database db) throws Exception {
        var accounts=new Accounts(db);
        for (var name:java.util.List.of("Alani","Benio","Carlo"))
            accounts.create(name,"simulation-test-secret",false,false,false);
        var reading=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        // The independent workers and receipt deadlines stay real. Advance the shared grid after admission.
        var now=new java.util.concurrent.atomic.AtomicLong();
        var sessions=new Sessions(accounts,Clock.systemUTC(),(id,key)->{
            assertTrue(Thread.currentThread().isVirtual());
            reading.countDown();
            try { assertTrue(release.await(12,TimeUnit.SECONDS)); }
            catch (InterruptedException stopped) { throw new AssertionError(stopped); }
            return accounts.getPossessions().receipt(id,key);
        },now::get);
        var visitor=enter(sessions,"Alani");
        var local=enter(sessions,"Benio");
        var distant=enter(sessions,"Carlo");
        String origin=accounts.level();
        String other=cross(sessions,distant,origin);
        assertNotEquals(origin,other);
        var party=sessions.getWorlds().party(visitor.id);
        var previous=party.inventoryState(visitor.id);
        var distantParty=sessions.getWorlds().party(distant.id);
        var remote=removeGear(distantParty,distant,"remote");
        var merged=sessions.getWorlds().complete(new de.jadventure.world.simulation.Intervention(
                "test","",null,null,"","",previous)).next();
        assertFalse(merged.pieces().get(remote).equipped());
        var item=removeGear(party,visitor,"evidence");
        var original=accounts.getPossessions().receipt(visitor.id,"evidence");
        assertNotNull(original);
        var before=sessions.getWorlds().stay(visitor.id);
        var one=sessions.getWorlds().area(local.id);
        var two=sessions.getWorlds().area(distant.id);
        assertNotSame(one.events(),two.events());
        assertSame(one.events(),accounts.getPossessions().dispatcher(visitor.id));
        var poll=AccountPacket.command(1,"frame","","","","");
        var query=poll.withPlay(Play.request(null,0).inventory(null,"evidence",null));
        var move=AccountPacket.command(2,"play","","","","")
                .withPlay(Play.request(new Command("move","arrival","",18.5,15),0));
        sessions.start();
        try (var timer=Executors.newSingleThreadScheduledExecutor();var tasks=new ProbeTasks()) {
            var clock=timer.scheduleAtFixedRate(sessions::pulse,0,5,TimeUnit.MILLISECONDS);
            try {
                var old=tasks.submit(()->assertThrows(SecurityException.class,
                        ()->sessions.play(visitor.token,query,new Updates())));
                assertTrue(reading.await(3,TimeUnit.SECONDS));
                assertThrows(IllegalStateException.class,()->sessions.play(visitor.token,poll,new Updates()));
                for (var player:java.util.List.of(local,distant)) {
                    var updates=new Updates();
                    var start=sessions.play(player.token,poll,updates);
                    var loop=sessions.getWorlds().route(player.id).loop();
                    var walking=tasks.submit(()->sessions.play(player.token,move,updates));
                    ProbeTasks.until(()->loop.inputs()==1);
                    now.addAndGet(LevelLoop.PERIOD);
                    var view=tasks.read(walking);
                    assertTrue(view.tick()>start.tick());
                    var from=player.actor(start);
                    var to=player.actor(view);
                    assertTrue(to.x()!=from.x() || to.y()!=from.y(),"No motion for "+from.name());
                    assertEquals("arrival",view.frame().replyId());
                }
                for (String source:java.util.List.of(origin,other)) {
                    var crossing=tasks.submit(()->cross(sessions,visitor,source));
                    ProbeTasks.until(()->sessions.pendingMovements()==1);
                    now.addAndGet(LevelLoop.PERIOD);
                    assertEquals(source.equals(origin)?other:origin,tasks.read(crossing));
                }
                assertNotEquals(before,sessions.getWorlds().stay(visitor.id));
                release.countDown();
                tasks.read(old);
                var result=sessions.play(visitor.token,query,new Updates()).result();
                assertNotNull(result);
                assertEquals(original.revision(),result.revision());
                assertEquals(item,result.item());
                assertEquals("evidence",result.request());
                assertEquals(original.owned(),result.owned());
                assertFalse(clock.isDone());
            } finally {
                release.countDown();
                clock.cancel(false);
            }
        } finally { sessions.stop(); }
        assertTrue(one.loop().closed());
        assertTrue(two.loop().closed());
    }
}
