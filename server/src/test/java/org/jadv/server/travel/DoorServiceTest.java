package org.jadv.server.travel;

import de.jadventure.world.adapter.file.WorldCatalog;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.TestProfiles;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.release.MapReleases;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Confirm a scoped door and its item settlement across the two supported stores. */
@Tag("JADV-165")
final class DoorServiceTest {
    /** Created by JUnit. */
    DoorServiceTest() {}

    /** Ordinary original test level with two doors and no reusable external assets. */
    static final String WORLD="""
            {"schema":1,"parts":{"grass":{"rows":["ggggggg","ggggggg","ggggggg","ggggggg","ggggggg","ggggggg","ggggggg"],"obstacles":[]}},
             "maps":{"hof":{"layout":[["grass"]],"anchors":{"start":{"x":3.5,"y":3.55},"mira":{"x":4.6,"y":3.6},"dragon":{"x":1.5,"y":5.5}},
               "edges":[{"id":"west","x":3,"y":3,"turns":0,"piece":"door","blocksMovement":true,"blocksSight":true},
                        {"id":"east","x":4,"y":3,"turns":0,"piece":"door","blocksMovement":true,"blocksSight":true}],
               "doors":{"west":{"scope":"DEFAULT","key":"ornate-key","consumes":true},
                        "east":{"scope":"SHARED","key":"plain-key","consumes":false}}}},
             "levels":{"innen":{"title":"Türprobe","map":"hof","starts":{"Robin":"start","Mira":"mira","Drache":"dragon"},"spawns":{},"objects":{}}}}
            """;

    /** @param temp disposable database location
     * @throws Exception on test setup or storage failure */
    @Test void confirmedScopes(@TempDir Path temp) throws Exception {
        TestProfiles.run(temp,"JADV_TEST_DOOR_PORT",this::run);
    }

    /** @param settings one verified database profile
     * @throws Exception on test setup or storage failure */
    private void run(Map<String,String> settings) throws Exception {
        var database=new Database(settings);
        database.initialize();
        try {
            var accounts=new Accounts(database);
            accounts.getPossessions().load();
            assertTrue(accounts.getPossessions().commit(ItemStock.fresh(Map.of()),null,null));
            var user=accounts.create("keys","separate-key-fixture",false,false,true);
            var robin=accounts.getHeroes().create(user.id(),"Robin","human");
            var mira=accounts.getHeroes().create(user.id(),"Mira","human");
            var race=accounts.getHeroes().races().stream().filter(row->row.id().equals("human")).findFirst().orElseThrow();
            var level=WorldCatalog.parse(WORLD).resolve().level("innen");
            var maps=new MapReleases(database);
            var release=maps.apply(user,maps.check("hof","innen","drachenwiese",new Point(17.5,20),WORLD),0);
            var service=new DoorService(accounts);
            var first=party(accounts,level);
            first.enter(robin,race,new Party.Location("hof",level.starts().get("Robin")));
            first.enter(mira,race,new Party.Location("hof",level.starts().get("Mira")));
            Point opposite=new Point(3.5,2.7);
            assertFalse(first.portalReachable(robin.id(),opposite,2));
            var publicRoom=DoorService.room(release,null);
            assertThrows(IllegalArgumentException.class,()->service.open(publicRoom,first,robin.id(),UUID.randomUUID(),"west",1));

            store(accounts,robin.id(),"ornate-key");
            store(accounts,mira.id(),"plain-key");
            assertThrows(IllegalArgumentException.class,()->service.open(publicRoom,first,robin.id(),UUID.randomUUID(),"west",1));
            assertThrows(IllegalArgumentException.class,()->service.open(publicRoom,first,mira.id(),UUID.randomUUID(),"east",1));
            var ornate=give(accounts,robin.id(),"ornate-key");
            var plain=give(accounts,mira.id(),"plain-key");
            var intent=UUID.randomUUID();
            service.open(publicRoom,first,robin.id(),intent,"west",1);
            service.open(publicRoom,first,robin.id(),intent,"west",2);
            assertFalse(accounts.getPossessions().load().pieces().containsKey(ornate));
            assertTrue(first.portalReachable(robin.id(),opposite,2));
            assertFalse(field(first,robin.id(),"west").blocksSight());
            assertTrue(field(first,mira.id(),"west").blocksSight());
            service.open(publicRoom,first,mira.id(),UUID.randomUUID(),"east",3);
            assertTrue(accounts.getPossessions().load().pieces().containsKey(plain));
            assertFalse(field(first,robin.id(),"east").blocksMovement());
            assertFalse(field(first,mira.id(),"east").blocksSight());

            var restored=party(accounts,level);
            service.restore(publicRoom,restored,null);
            service.restore(publicRoom,restored,robin.id());
            restored.enter(robin,race,new Party.Location("hof",level.starts().get("Robin")));
            restored.enter(mira,race,new Party.Location("hof",level.starts().get("Mira")));
            assertFalse(field(restored,robin.id(),"west").blocksMovement());
            assertTrue(field(restored,mira.id(),"west").blocksMovement());
            assertFalse(field(restored,mira.id(),"east").blocksMovement());

            var privateEdition=maps.apply(user,maps.check("hof-intern","innen","drachenwiese",new Point(24.5,15),WORLD,-1),0);
            var privateA=privateRoom(database,privateEdition,robin.id());
            var privateB=privateRoom(database,privateEdition,mira.id());
            var a=party(accounts,level);
            var b=party(accounts,level);
            a.enter(robin,race,new Party.Location("hof",level.starts().get("Robin")));
            a.enter(mira,race,new Party.Location("hof",level.starts().get("Mira")));
            b.enter(mira,race,new Party.Location("hof",level.starts().get("Mira")));
            give(accounts,robin.id(),"ornate-key");
            service.open(privateA,a,robin.id(),UUID.randomUUID(),"west",4);
            service.restore(privateB,b,null);
            assertFalse(field(a,mira.id(),"west").blocksMovement());
            assertTrue(field(b,mira.id(),"west").blocksMovement());
            b.doorOpened(null,"west",true);
            String unspent=give(accounts,mira.id(),"ornate-key");
            b.intervene("teleport",mira.id().toString(),level.starts().get("Robin"),"",ignored->{});
            service.open(privateB,b,mira.id(),UUID.randomUUID(),"west",5);
            assertTrue(accounts.getPossessions().load().pieces().containsKey(unspent));
        } finally {
            database.release();
        }
    }

    /** @param db world database
     * @param release private map release
     * @param hero verified instance owner
     * @return the active room under its durable run ID
     * @throws Exception on unconfirmed admission */
    private static DoorService.Room privateRoom(Database db,MapReleases.Edition release,UUID hero) throws Exception {
        var plan=new PrivateRuns(db).plan(hero,release.map(),null,1,1);
        db.transaction(c->{
            PrivateRuns.lock(c);
            PrivateRuns.enter(c,hero,plan,new Party.Location("drachenwiese",new Point(24.5,15)),null,UUID.randomUUID(),1);
            return null;
        });
        return DoorService.room(release,plan.run().id());
    }

    /** @param accounts isolated stock authority
     * @param level checked door definition
     * @return the new test simulation */
    private static Party party(Accounts accounts,de.jadventure.world.level.model.LevelDefinition level) {
        Party.Store local=new Party.Store() {
            @Override public ItemStock load() { return accounts.getPossessions().load(); }
            @Override public ItemStock reconcile(ItemStock prior) { return accounts.getPossessions().reconcile(prior); }
            @Override public boolean commit(ItemStock stock,UUID owner,String request) {
                return accounts.getPossessions().commit(stock,owner,request);
            }
            @Override public void delete(UUID owner,UUID hero,ItemStock stock) {
                accounts.getPossessions().delete(owner,hero,stock);
            }
        };
        return new Party(Clock.systemUTC(),local,"hof",level.collisionMap(),level.starts().get("Robin"),level.starts().get("Drache"));
    }

    /** @param accounts world economy
     * @param hero verified owner
     * @param kind exact key type
     * @return durable physical UUID */
    private static String give(Accounts accounts,UUID hero,String kind) {
        String id=UUID.randomUUID().toString();
        var stock=accounts.getPossessions().load();
        var pieces=new HashMap<>(stock.pieces());
        pieces.put(id,new ItemInstance(id,kind,null,null,hero.toString(),false));
        assertTrue(accounts.getPossessions().commit(new ItemStock(stock.spawns(),pieces,stock.vacant()),null,null));
        return id;
    }

    /** @param accounts isolated stock authority
     * @param hero verified owner
     * @param kind key type held in storage */
    private static void store(Accounts accounts,UUID hero,String kind) {
        String id=new UUID(0,"plain-key".equals(kind)?1:2).toString();
        var stock=accounts.getPossessions().load();
        var pieces=new HashMap<>(stock.pieces());
        pieces.put(id,new ItemInstance(id,kind,null,null,hero.toString(),false).placed(false,"bank"));
        assertTrue(accounts.getPossessions().commit(new ItemStock(stock.spawns(),pieces,stock.vacant()),null,null));
    }

    /** @param world loaded test geometry
     * @param hero viewer
     * @param door currently visible leaf
     * @return current personally released door row */
    private static FieldEdge field(Party world,UUID hero,String door) {
        return world.knowledge(hero).window(0,0).edges().stream().filter(row->BuildKit.Piece.DOOR.id().equals(row.piece())
                && row.id().equals(door)).findFirst().orElseThrow();
    }
}
