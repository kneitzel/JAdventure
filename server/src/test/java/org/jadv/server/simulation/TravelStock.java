package org.jadv.server.simulation;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Frame;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.LostReply;
import org.jadv.server.cluster.ClusterNode;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.trade.Market;
import org.jadv.server.trade.MarketProbe;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Follow a held purchase and a persistent sword through the same traveller's process changes. */
public final class TravelStock {
    /** Order and shutdown outcome for the two consecutive meadow visits. */
    public enum Shutdown {
        /** Buy one ore and save under a confirmed writer. */
        CLEAN,
        /** Buy one potion and lose the connection after commit. */
        LOST
    }

    /** Observer on the disposable ledger, independent of both process caches. */
    private final Accounts observer;
    /** One funded traveller. */
    private final UUID hero;
    /** Synthetic unbound sword, separate from the starting kit. */
    private final UUID sword=UUID.randomUUID();
    /** Starting kit before either purchase. */
    private final java.util.Set<String> starter;
    /** One additional physical lot per purchase. */
    private final java.util.Map<String,ItemInstance> bought=new HashMap<>();
    /** Private cart keys from both visits, in acceptance order. */
    private final java.util.List<String> carts=new java.util.ArrayList<>();
    /** Exact request to replay after the frontier process has restarted. */
    private Struct placement;
    /** Committed ground position and absolute deadlines. */
    private ItemInstance floor;
    /** Receipt before the process change. */
    private InventoryReceipt original;

    /** Supply one sword and 55 copper, including 50 for ore and a potion.
     * @param observer isolated test ledger
     * @param hero visitor at the meadow gate
     * @throws SQLException on failed seeding */
    public TravelStock(Accounts observer,UUID hero) throws SQLException {
        this.observer=observer;
        this.hero=hero;
        observer.getDatabase().transaction(c->Rewards.money(c,hero,55));
        var repo=observer.getPossessions();
        var stock=repo.load();
        starter=stock.pieces().values().stream().filter(p->hero.toString().equals(p.owner()))
                .map(ItemInstance::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
        assertFalse(starter.isEmpty());
        var pieces=new HashMap<>(stock.pieces());
        var item=new ItemInstance(sword.toString(),"sword",null,null,hero.toString(),false);
        assertNull(pieces.put(item.id(),item));
        assertTrue(repo.commit(new ItemStock(stock.spawns(),pieces,stock.vacant()),null,null));
    }

    /** Hold a real purchase before commit. Neither travel nor shutdown may pass the unpaid receipt.
     * @param db disposable booking pool used by the source
     * @param sessions source activation
     * @param node owner to drain
     * @param token controlling connection
     * @param trip proposed journey
     * @param mode disposition of the database response
     * @param now monotonic simulation time, independent of the real database and lease deadlines
     * @throws Exception on unbounded shutdown, premature release or lost purchase */
    public void drain(Database db,Sessions sessions,ClusterNode node,String token,Roster trip,Shutdown mode,
               java.util.concurrent.atomic.AtomicLong now) throws Exception {
        boolean clean=mode==Shutdown.CLEAN;
        String type=clean?"ore":"potion";
        var preview=sessions.belongings(token,data("action","market","mode","preview",
                "cart",List.of(MarketProbe.line(type,1))));
        var cart=text(preview,"key");
        carts.add(cart);
        var pay=data("action","market","mode","confirm","key",cart);
        var fault=new LostReply(db,"item_receipt",clean?0:1);
        fault.acknowledge=clean;
        fault.resume=new CountDownLatch(1);
        try (var tasks=new ProbeTasks()) {
            var paying=tasks.submit(()->{
                org.junit.jupiter.api.function.Executable send=()->sessions.belongings(token,pay);
                return clean?assertThrows(SecurityException.class,send):assertThrows(Market.Unconfirmed.class,send);
            });
            java.util.concurrent.Future<Boolean> stopping;
            try {
                // Advance one decision after admission. Startup and login are outside the simulation grid.
                var writer=sessions.getWorlds().area(hero).loop();
                ProbeTasks.until(()->writer.inputs()==1 || paying.isDone());
                if (paying.isDone()) fail("Rejected before the seller decision",tasks.read(paying));
                now.addAndGet(LevelLoop.PERIOD);
                sessions.pulse();
                if (!fault.committing.await(4,TimeUnit.SECONDS)) {
                    if (paying.isDone()) fail("Rejected before the commit gate",tasks.read(paying));
                    fail("Missing purchase at the commit gate");
                }
                var blocked=assertThrows(IllegalStateException.class,()->sessions.prepareTrip(token,trip));
                assertEquals("Handelsbuchung ausstehend.",blocked.getMessage());
                sessions.logout(token);
                assertNotNull(sessions.getWorlds().location(hero));
                assertNull(observer.getPossessions().receipt(hero,"cart-"+cart));
                node.drain();
                var loop=sessions.getWorlds().area(hero).loop();
                stopping=tasks.submit(()->{
                    sessions.stop();
                    return true;
                });
                ProbeTasks.until(loop::closed);
                assertThrows(TimeoutException.class,()->stopping.get(150,TimeUnit.MILLISECONDS));
            } finally { fault.resume.countDown(); }
            assertNotNull(tasks.read(paying));
            if (clean) {
                assertTrue(tasks.read(stopping));
                node.release();
            } else {
                var refused=assertThrows(java.util.concurrent.ExecutionException.class,()->tasks.read(stopping));
                assertInstanceOf(IllegalStateException.class,refused.getCause());
                assertEquals("Zuständigkeit verloren. Handelsbeleg nach Wiederanlauf prüfen.",refused.getCause().getMessage());
                assertFalse(sessions.executing());
            }
        }
        var additions=observer.getPossessions().load().pieces().values().stream()
                .filter(p->hero.toString().equals(p.owner()) && !starter.contains(p.id()))
                .filter(p->!sword.toString().equals(p.id()) && !bought.containsKey(p.id())).toList();
        assertEquals(1,additions.size());
        var lot=additions.getFirst();
        assertEquals(type,lot.typeId());
        assertEquals(1,lot.units());
        var receipt=observer.getPossessions().receipt(hero,"cart-"+cart);
        assertNotNull(receipt);
        assertEquals(1,receipt.amounts().get(lot.id()));
        assertEquals(false,receipt.owned().get(lot.id()));
        bought.put(lot.id(),lot);
        payment();
    }

    /** Wait for the actual PostgreSQL deadlines without extending or clearing an owner's grants.
     * @throws Exception if a retired process retains write authority */
    public void awaitExpiry() throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(35);
        while (observer.getDatabase().control(c->{
            try (var q=c.createStatement();var r=q.executeQuery(
                    "SELECT 1 FROM zone_store.writer WHERE deadline>clock_timestamp()")) {
                return r.next();
            }
        })) {
            assertTrue(System.nanoTime()<end,"Former writer still eligible");
            Thread.sleep(100);
        }
    }

    /** Confirm one durable charge and receipt per visit without reading the stopped process cache.
     * @throws SQLException if the isolated ledger is unavailable */
    private void payment() throws SQLException {
        for (String cart:carts) assertNotNull(observer.getPossessions().receipt(hero,"cart-"+cart));
        assertEquals(carts.size()==1?25L:5L,(long)observer.getDatabase().transaction(c->Rewards.money(c,hero,0)));
    }

    /** Retrieve the exact two outcomes through the new activation before attempting travel.
     * @param socket new controlling connection to the meadow
     * @throws Exception on absent receipt, replayed charge or changed confirmation */
    public void recover(AccountConnection socket) throws Exception {
        assertEquals(2,java.util.Set.copyOf(carts).size());
        for (String cart:carts) {
            var query=data("action","market","mode","receipt","key",cart);
            var first=socket.belongings(query);
            assertEquals("belongings",first.operation(),first.message());
            assertEquals("paid",text(first.special(),"state"));
            var original=observer.getPossessions().receipt(hero,"cart-"+cart);
            assertNotNull(original);
            assertEquals("Gebucht · "+original.message(),text(first.special(),"message"));
            assertEquals(first.special(),socket.belongings(query).special());
        }
        payment();
    }

    /** Assert the projected item belongs only to its current owner or ground.
     * @param frame personal full frame after entry */
    public void check(Frame frame) {
        assertEquals(2,bought.size());
        var held=new java.util.HashSet<>(frame.inventory());
        var traveller=frame.actors().stream().filter(a->a.name().equals("Hedda")).findFirst().orElseThrow();
        held.addAll(traveller.equipped());
        assertTrue(held.containsAll(starter));
        for (var lot:bought.values()) {
            assertTrue(frame.inventory().contains(lot.id()));
            assertEquals(lot.typeId(),frame.types().get(lot.id()));
        }
        holdings();
        String key=sword.toString();
        assertEquals(floor==null,frame.inventory().contains(key));
        boolean visible=floor!=null && "grenzland".equals(observer.getPositions().load(hero).level());
        assertEquals(visible,frame.ground().containsKey(key));
        if (visible) assertEquals(floor.position(),frame.ground().get(key));
        if (visible || floor==null) assertEquals("sword",frame.types().get(key));
        else assertFalse(frame.types().containsKey(key));
    }

    /** Discard the application reply and reconstruct both the placement and receipt from the ledger.
     * @param socket active frontier connection
     * @throws Exception if the drop was not confirmed */
    public void drop(AccountConnection socket) throws Exception {
        var read=socket.belongings(data("action","read"));
        assertEquals("belongings",read.operation(),read.message());
        placement=data("action","drop","id",sword.toString(),"target","","units",1,"consent","CONFIRMED",
                "request",UUID.randomUUID().toString(),"version",text(read.special(),"version"));
        socket.belongings(placement);
        original=observer.getPossessions().receipt(hero,text(placement,"request"));
        assertNotNull(original);
        floor=observer.getPossessions().load().pieces().get(sword.toString());
        assertNotNull(floor);
        assertNull(floor.owner());
        var guard=Custody.floor(floor);
        assertNotNull(guard);
        assertEquals(hero,guard.previous());
        assertEquals("grenzland",guard.level());
        assertEquals(Custody.LIFETIME-Custody.PROTECTION,guard.expires()-guard.release());
    }

    /** Resend the identical request after restart. A new receipt or deadline is a failure.
     * @param socket new controlling connection
     * @throws Exception on duplicate placement */
    public void replay(AccountConnection socket) throws Exception {
        var answer=socket.belongings(placement);
        assertEquals("belongings",answer.operation(),answer.message());
        assertEquals(original.message(),text(answer.special(),"message"));
        verify();
    }

    /** Compare exact UUIDs, quantities and ownership against a new read of the common ledger. */
    private void holdings() {
        var stock=observer.getPossessions().load().pieces();
        bought.forEach((key,lot)->assertEquals(lot,stock.get(key)));
        var actual=stock.values().stream().filter(p->hero.toString().equals(p.owner())).map(ItemInstance::id)
                .collect(java.util.stream.Collectors.toSet());
        var expected=new java.util.HashSet<>(starter);
        expected.addAll(bought.keySet());
        if (floor==null) expected.add(sword.toString());
        assertEquals(expected,actual);
    }

    /** Verify the old placement after unloading, travel, recovery or a new activation. */
    public void verify() {
        holdings();
        assertEquals(original,observer.getPossessions().receipt(hero,text(placement,"request")));
        assertEquals(floor,observer.getPossessions().load().pieces().get(sword.toString()));
    }
}
