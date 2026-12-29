package org.jadv.server.social;

import de.jadventure.world.simulation.facade.Party.Location;
import java.io.IOException;
import java.net.URI;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.ZoneFixture;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.cluster.ClusterNode;
import org.jadv.server.cluster.adapter.PeerKeys;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.content.Frontier;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.simulation.TravelStock;
import org.jadv.server.travel.Positions;

import static org.junit.jupiter.api.Assertions.*;

/** Synthetic paid round trip in the same disposable installation as the ownership checks. */
public final class PassageProbe {
    /** Field 26 / 25 is behind the meadow rock and the frontier house when viewed from the portal. */
    private static final int MEMORY=25*org.jadv.protocol.map.Patch.SIDE+26;

    /** Check personal memory independently of the unknown padding at 95 / 95.
     * @param packet initial view from the current visit
     * @param meadow whether this visit may use the saved exploration */
    private static void memory(AccountPacket packet,boolean meadow) {
        var patch=packet.play().patch();
        assertEquals(0,patch.left());
        assertEquals(0,patch.top());
        assertEquals(meadow?36:Frontier.SIZE,patch.width());
        assertEquals(meadow?26:Frontier.SIZE,patch.height());
        assertEquals(meadow?'g':'?',patch.cells().charAt(MEMORY));
        assertEquals(meadow,patch.remembered(MEMORY));
        assertTrue(patch.cells().endsWith("?"));
        assertFalse(patch.remembered(patch.cells().length()-1));
    }

    /** Isolated deployment. */
    private final ZoneFixture fixture;
    /** Test-only observer, never an active controller. */
    private final Accounts observer;
    /** Character whose item and account we track throughout. */
    private final UUID hero;
    /** Meadow listener. */
    private final URI a;
    /** Frontier listener. */
    private final URI b;
    /** Additional persistent placement and receipt checked independently of the starting kit. */
    private final TravelStock stock;
    /** A specific starter item recorded before funding, purchases or the extra sword. */
    private final UUID item;

    /** Prepare a funded visitor at the public portal before starting either server.
     * @param fixture empty deployment
     * @param observer offline provisioner
     * @throws SQLException on failed seeding */
    public PassageProbe(ZoneFixture fixture,Accounts observer) throws SQLException {
        this.fixture=fixture;
        this.observer=observer;
        a=NodeSettings.read(fixture.meadow).self().game();
        b=NodeSettings.read(fixture.frontier).self().game();
        var user=observer.create("Traveller","test-passages-only",false,false,false);
        hero=observer.getHeroes().create(user.id(),"Hedda","human","paladin").id();
        // Include one valid memory and one legacy value beyond the real edge of the meadow.
        var page=new StringBuilder("?".repeat(1024));
        page.setCharAt(25*32+26,'g');
        observer.getPositions().save(Map.of(hero,new Location("drachenwiese",new Point(17.5,15))),
                Map.of(hero,Map.of(0,page.toString(),2050,"?".repeat(1023)+"g")));
        item=observer.getPossessions().load().pieces().values().stream()
                .filter(p->hero.toString().equals(p.owner())).map(p->UUID.fromString(p.id())).min(UUID::compareTo).orElseThrow();
        stock=new TravelStock(observer,hero);
    }

    /** Open an independent protocol session on a verified test listener.
     * @param address local endpoint
     * @return negotiated socket
     * @throws IOException on transport failure */
    private static AccountConnection open(URI address) throws IOException {
        var connection=new AccountConnection(address,true);
        assertEquals("ready",connection.send("hello").operation());
        return connection;
    }

    /** Assert reply type without ever rendering a token.
     * @param op required operation
     * @param packet actual response
     * @return original response */
    private static AccountPacket expect(String op,AccountPacket packet) {
        assertEquals(op,packet.operation(),packet.message());
        return packet;
    }

    /** Authenticate without assuming which process owns the session.
     * @param socket new connection
     * @return answer for this account
     * @throws IOException on transport failure */
    private static AccountPacket login(AccountConnection socket) throws IOException {
        return socket.send("login","Traveller","test-passages-only","","");
    }

    /** Verify a fresh initial view with the exact piece, never a delta against the previous zone.
     * @param socket active player
     * @throws IOException on transport failure */
    private void view(AccountConnection socket) throws IOException {
        var play=expect("frame",socket.send("frame")).play();
        assertEquals(0,play.base());
        stock.check(play.frame());
    }

    /** Compare location, wallet, receipt count, control and physical ownership.
     * @param level durable level
     * @param balance expected remaining funds
     * @param trips number of paid intentions
     * @param controllers permitted active owners
     * @throws SQLException if the isolated database is unavailable */
    private void check(String level,long balance,int trips,int controllers) throws SQLException {
        assertEquals(level,observer.getPositions().load(hero).level());
        try (var connection=ZoneFixture.connect(fixture.store);var q=connection.prepareStatement("""
                SELECT balance,(SELECT count(*) FROM game_world.journey WHERE hero_id=?),
                    (SELECT count(*) FROM zone_store.account_owner),
                    (SELECT count(*) FROM game_world.item_location WHERE id=? AND owner_id=?),
                    (SELECT count(*) FROM zone_store.passage WHERE hero=? AND status='PENDING')
                FROM game_world.wallet WHERE hero_id=?
                """)) {
            for (int i=1;i<=5;i++) q.setObject(i,i==2?item:hero);
            try (var r=q.executeQuery()) {
                assertTrue(r.next());
                assertEquals(balance,r.getLong(1));
                assertEquals(trips,r.getInt(2));
                assertEquals(controllers,r.getInt(3));
                assertEquals(1,r.getInt(4));
                assertEquals(1-controllers,r.getInt(5));
            }
        }
    }

    /** Sign in and enter the current zone with the original fixture hero.
     * @param source freshly negotiated connection to the current zone
     * @return source token for expiry checks
     * @throws IOException on protocol failure */
    private String enter(AccountConnection source) throws IOException {
        var old=expect("account",login(source)).token();
        expect("roster",source.send("enter",Roster.command("","",hero)));
        return old;
    }

    /** Book a fresh departure for the current player.
     * @param source active meadow player
     * @return confirmed departure
     * @throws IOException on protocol failure */
    private AccountPacket cross(AccountConnection source) throws IOException {
        return expect("destination",source.depart(Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero),1));
    }

    /** Delay confirmation past expiry and lose the target before activation.
     * @param second target child
     * @throws Exception on early, absent or repeated refund */
    private void refund(Process second) throws Exception {
        AccountPacket permit;
        String old;
        try (var source=open(a)) {
            old=enter(source);
            permit=cross(source);
        }
        var pending=observer.getPassages().find(permit.token(),false,System.currentTimeMillis());
        assertNotNull(pending);
        long boundary=pending.arrival()+60_000;
        Thread.sleep(Math.max(0,pending.arrival()+30_050-System.currentTimeMillis()));
        try (var target=open(b);var source=open(a)) {
            expect("expired",target.arrive(permit.token(),permit.roster()));
            expect("expired",source.send("resume","","","",old));
            check("grenzland",2,3,0);
            var fresh=expect("destination",login(source));
            assertNotEquals(permit.token(),fresh.token());
            assertEquals(permit.roster(),fresh.roster());
        }
        ZoneFixture.stop(second);
        assertTrue(System.currentTimeMillis()<boundary);
        check("grenzland",2,3,0);
        while (!observer.getPositions().load(hero).level().equals("drachenwiese")) {
            assertTrue(System.currentTimeMillis()<boundary+10_000,"No automatic return");
            Thread.sleep(100);
        }
        long late=System.currentTimeMillis()-boundary;
        assertTrue(late>=0);
        System.out.println("Automatic return beyond 60 s (ms) "+late);
        try (var source=open(a)) {
            expect("account",login(source));
            expect("roster",source.send("enter",Roster.command("","",hero)));
            view(source);
            check("drachenwiese",3,3,1);
            expect("signedOut",source.send("logout"));
        }
    }

    /** Put both contenders at the decision boundary on the same PostgreSQL receipt.
     * Shift the pending timestamp in this disposable fixture instead of sleeping through a second window.
     * @param first origin child
     * @throws Exception on an unsafe landing or inconsistent outcome */
    private void race(Process first) throws Exception {
        AccountPacket permit;
        try (var source=open(a)) {
            enter(source);
            permit=cross(source);
        }
        ZoneFixture.stop(first);
        var db=new Database(fixture.meadow,false);
        db.retain();
        var local=new Accounts(db);
        // This fixture drives only passage calls. There is no hub timer to schedule ordinary simulation work.
        var sessions=new Sessions(local,java.time.Clock.systemUTC(),local.getPossessions()::receipt,()->0);
        try (var node=new ClusterNode(db,sessions,PeerKeys::new);var target=open(b)) {
            node.load();
            sessions.getWorlds().lock("drachenwiese",true);
            sessions.start();
            node.publish();
            try (var c=ZoneFixture.connect(fixture.store);var sql=c.createStatement()) {
                assertEquals(1,sql.executeUpdate("UPDATE zone_store.passage SET arrival=arrival-60000 WHERE status='PENDING'"));
            }
            var p=sessions.overdue().getFirst();
            assertThrows(IllegalArgumentException.class,()->sessions.repatriate(p));
            assertTrue(local.getPassages().report(System.currentTimeMillis()).contains("Reisen offen 1"));
            check("grenzland",2,4,0);
            var gate=new java.util.concurrent.CyclicBarrier(2);
            try (var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var response=pool.submit(()->{
                    gate.await(3,java.util.concurrent.TimeUnit.SECONDS);
                    return target.arrive(permit.token(),permit.roster());
                });
                synchronized (sessions) {
                    sessions.getWorlds().lock("drachenwiese",false);
                    gate.await(3,java.util.concurrent.TimeUnit.SECONDS);
                    try { sessions.repatriate(p); }
                    catch (SecurityException arrived) { /* Verify the winner against the real connection below. */ }
                }
                var answer=response.get(12,java.util.concurrent.TimeUnit.SECONDS);
                assertThrows(SecurityException.class,()->sessions.repatriate(p));
                if ("account".equals(answer.operation())) {
                    view(target);
                    check("grenzland",2,4,1);
                    expect("signedOut",target.send("logout"));
                } else {
                    expect("expired",answer);
                    var login=sessions.login("Traveller","test-passages-only",false);
                    check("drachenwiese",3,4,1);
                    sessions.logout(login.token());
                }
                System.out.println("Competing activation "+answer.operation());
            }
            assertTrue(sessions.overdue().isEmpty());
            node.drain();
            sessions.stop();
            node.release();
        } finally { db.release(); }
    }

    /** Hold the real internal listener open, first with a locked map then without a public game socket.
     * @param source active player
     * @param outbound exact trip
     * @throws Exception on premature booking */
    private void unreachable(AccountConnection source,Roster outbound) throws Exception {
        var db=new Database(fixture.frontier,false);
        db.retain();
        var local=new Accounts(db);
        // No timer runs in this internal-listener fixture. Keep its idle turn before the first deadline.
        var sessions=new Sessions(local,java.time.Clock.systemUTC(),local.getPossessions()::receipt,()->0);
        try (var node=new ClusterNode(db,sessions,PeerKeys::new)) {
            node.load();
            sessions.getWorlds().lock("grenzland",true);
            sessions.start();
            node.publish();
            expect("error",source.depart(outbound,1));
            assertEquals(0,sessions.load().reserved());
            check("drachenwiese",5,0,1);
            synchronized (sessions) { sessions.getWorlds().lock("grenzland",false); }
            for (int retry=0;retry<2;retry++) {
                var response=expect("error",source.depart(outbound,1));
                assertEquals("Ziel nicht erreichbar. Keine Abreise.",response.message());
                assertEquals(1,sessions.load().reserved());
            }
            check("drachenwiese",5,0,1);
            expect("frame",source.send("frame"));
            node.drain();
            sessions.stop();
            node.release();
        } finally { db.release(); }
    }

    /** A local team cannot lose membership as a side effect of pressing the gate.
     * @param sessions active meadow owner
     * @param token current visitor
     * @param trip requested departure
     * @param db live booking store
     * @throws SQLException if the transactional countercheck fails */
    private void membership(Sessions sessions,String token,Roster trip,Database db) throws SQLException {
        var peer=UUID.randomUUID();
        var group=sessions.getGroups();
        group.enter(new org.jadv.protocol.model.Hero(peer,"Oswin","human","paladin"));
        group.decide(peer,group.propose(hero,peer,false).id(),true);
        var team=group.identity(hero);
        assertNotNull(team);
        var rejected=assertThrows(IllegalArgumentException.class,()->sessions.prepareTrip(token,trip));
        assertTrue(rejected.getMessage().contains("Gruppe"));
        var social=new Fellowship(db,java.time.Clock.systemUTC(),db.getSettings().getGameplay().group());
        assertThrows(IllegalArgumentException.class,()->db.transaction(c->{
            social.depart(c,hero);
            return null;
        }));
        group.refresh("");
        assertEquals(team,group.identity(hero));
        group.leave(peer);
        var offer=group.propose(hero,peer,false);
        var visitor=group.require(hero);
        group.combat(hero,UUID.randomUUID());
        db.transaction(c->{ social.depart(c,hero); return null; });
        group.refresh("");
        assertFalse(group.connected(hero));
        assertFalse(group.fighting(hero));
        group.enter(visitor);
        assertThrows(IllegalArgumentException.class,()->group.decide(peer,offer.id(),true));
        group.exit(peer);
    }

    /** Disconnect the buyer during an accepted payment, then stop the activation.
     * @param mode outcome of the subsequent purchase during shutdown
     * @throws Exception on unrequested group departure or incorrect settlement */
    private void pendingPurchase(TravelStock.Shutdown mode) throws Exception {
        var db=new Database(fixture.meadow,false);
        db.retain();
        var now=new java.util.concurrent.atomic.AtomicLong();
        var store=new Accounts(db);
        var sessions=new Sessions(store,java.time.Clock.systemUTC(),store.getPossessions()::receipt,now::get);
        try (var node=new ClusterNode(db,sessions,PeerKeys::new)) {
            node.load();
            sessions.start();
            node.publish();
            var token=sessions.login("Traveller","test-passages-only",false).token();
            sessions.roster(token,"enter",Roster.command("","",hero));
            var trip=Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero);
            membership(sessions,token,trip,db);
            stock.drain(db,sessions,node,token,trip,mode,now);
        } finally { db.release(); }
        if (mode==TravelStock.Shutdown.LOST) {
            fixture.launch(fixture.meadow,false);
            stock.awaitExpiry();
        }
    }

    /** Disconnect before the charge, after departure and after activation. Repeat through a new boot.
     * @throws Exception on missing recovery or duplicate payment or control */
    public void exercise() throws Exception {
        pendingPurchase(TravelStock.Shutdown.CLEAN);
        pendingPurchase(TravelStock.Shutdown.LOST);
        var first=fixture.launch(fixture.meadow,true);
        var outbound=Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero);
        String previous;
        try (var source=open(a)) {
            previous=expect("account",login(source)).token();
            var remove=Roster.command("Hedda","",hero);
            expect("roster",source.send("prepareDelete",remove));
            expect("error",source.send("journey",outbound));
            expect("error",source.send("delete",remove));
            expect("roster",source.send("enter",Roster.command("","",hero)));
            view(source);
            stock.recover(source);
            assertEquals("1",expect("fare",source.send("journey",outbound)).message());
            expect("error",source.depart(outbound,0));
            expect("error",source.depart(outbound,1));
            check("drachenwiese",5,0,1);
            unreachable(source,outbound);
        }
        var second=fixture.launch(fixture.frontier,true);
        AccountPacket permit;
        AccountPacket oldView;
        UUID oldVisit;
        try (var source=open(a)) {
            previous=expect("account",source.send("resume","","","",previous)).token();
            view(source);
            oldView=source.latest();
            memory(oldView,true);
            oldVisit=observer.getDatabase().transaction(c->{
                try (var q=c.prepareStatement("SELECT visit FROM game_world.checkpoint_head WHERE hero_id=?")) {
                    q.setObject(1,hero);
                    try (var r=q.executeQuery()) { assertTrue(r.next()); return r.getObject(1,UUID.class); }
                }
            });
            permit=expect("destination",source.depart(outbound,1));
            assertEquals(b.toString(),permit.message());
            assertNull(source.latest());
            expect("error",source.send("state"));
            expect("error",source.play(new org.jadv.protocol.message.Command("move","old","",25,15)));
            check("grenzland",4,1,0);
        }
        try (var source=open(a);var target=open(b)) {
            var next=expect("destination",source.send("resume","","","",previous));
            assertNotEquals(permit.token(),next.token());
            expect("expired",target.arrive(permit.token(),permit.roster()));
            expect("expired",target.arrive(next.token(),Roster.command(UUID.randomUUID().toString(),"",hero)));
            expect("expired",source.arrive(next.token(),next.roster()));
            check("grenzland",4,1,0);
            var active=expect("account",target.arrive(next.token(),next.roster()));
            assertEquals("grenzland",active.roster().level());
            previous=active.token();
            view(target);
            memory(target.latest(),false);
            assertTrue(java.util.Collections.disjoint(oldView.play().frame().ground().keySet(),target.latest().play().frame().ground().keySet()));
            check("grenzland",4,1,1);
            expect("expired",source.arrive(next.token(),next.roster()));
            expect("error",login(source));
        }
        try (var target=open(b)) {
            expect("account",target.send("resume","","","",previous));
            view(target);
            stock.drop(target);
            expect("signedOut",target.send("logout"));
        }
        ZoneFixture.stop(second);
        second=fixture.launch(fixture.frontier,true);
        try (var target=open(b)) {
            enter(target);
            view(target);
            stock.replay(target);
            var back=Roster.command(UUID.randomUUID().toString(),"grenzland",hero);
            permit=expect("destination",target.depart(back,1));
            assertEquals(a.toString(),permit.message());
            check("drachenwiese",3,2,0);
        }
        ZoneFixture.stop(first);
        ZoneFixture.stop(second);
        check("drachenwiese",3,2,0);
        stock.verify();
        first=fixture.launch(fixture.meadow,true);
        second=fixture.launch(fixture.frontier,true);
        try (var source=open(a);var target=open(b)) {
            expect("expired",source.arrive(permit.token(),permit.roster()));
            var next=expect("destination",login(target));
            // Lose the entire activation answer before the application can install its credential.
            source.arrive(next.token(),next.roster());
        }
        try (var source=open(a)) {
            expect("offer",login(source));
            var recovered=expect("account",source.send("take"));
            assertEquals(hero,recovered.roster().selected());
            view(source);
            expect("error",source.depart(outbound,1));
            memory(source.latest(),true);
            assertThrows(IllegalArgumentException.class,()->observer.getDatabase().transaction(c->{
                Positions.cross(c,hero,oldVisit,UUID.randomUUID());
                return null;
            }));
            check("drachenwiese",3,2,1);
            expect("signedOut",source.send("logout"));
        }
        refund(second);
        second=fixture.launch(fixture.frontier,true);
        race(first);
        ZoneFixture.stop(second);
        stock.verify();
    }
}
