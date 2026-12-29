package org.jadv.server.inventory;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.TestProfiles;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.ActionProbe;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Classes;
import org.jadv.server.character.Progress;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Recovery of private belongings receipts on the account connection. */
@Tag("JADV-72") @Tag("JADV-73") @Tag("JADV-77") @Tag("JADV-78") @Tag("JADV-82")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class BelongingsTest {

    /** Request one whole piece with a fresh identity.
     * @param action belongings verb
     * @param id piece UUID
     * @param version private revision
     * @param consent explicit loss confirmation or NONE
     * @return request without a client-selected owner */
    private static Struct order(String action,String id,long version,String consent) {
        return order(action,id,version,consent,"",1);
    }

    /** Request a destination or part of a stack.
     * @param action belongings verb
     * @param id source piece
     * @param version displayed revision
     * @param consent loss acknowledgement
     * @param target destination
     * @param units unit count or one complete entry
     * @return request without a client-selected owner */
    private static Struct order(String action,String id,long version,String consent,String target,int units) {
        return data("action",action,"id",id,"target",target,"units",units,"request",UUID.randomUUID().toString(),
                "version",Long.toString(version),"consent",consent);
    }

    /** Request a fresh personal frame and a historical answer without replaying the action.
     * @param sessions active authority
     * @param token current visitor
     * @param order original belongings request
     * @return current personal view and optional private receipt */
    private static Play query(Sessions sessions,String token,Struct order) {
        var lookup=Play.request(null,0).inventory(null,text(order,order.containsFields("request")?"request":"key"),null);
        return sessions.play(token,AccountPacket.command(1,"frame","","","","").withPlay(lookup),new Updates());
    }

    /** Recover discarded replies while the same piece has already changed place.
     * @param directory isolated H2 test store
     * @throws Exception on test database failure */
    @Test void privateRecovery(@TempDir Path directory) throws Exception {
        TestProfiles.run(directory,"JADV_TEST_BELONGINGS_PORT",this::recover);
    }

    /** Exercise concurrent pickup first, then the private management path on that disposable store.
     * @param settings isolated profile supplied by the test launcher
     * @throws Exception on transaction or restart failure */
    private void recover(Map<String,String> settings) throws Exception {
        var db=new Database(settings);
        try {
            db.initialize();
            ActionProbe.exercise(db);
            var accounts=new Accounts(db);
            var owner=accounts.create("owner","local-test-password",false,false,false);
            var witness=accounts.create("witness","local-test-password",false,false,false);
            var hero=accounts.getHeroes().create(owner.id(),"Mira","human","warrior");
            var guest=accounts.getHeroes().create(witness.id(),"Robin","human","warrior");
            db.transaction(c->{
                Progress.store(c,hero.id(),Progress.read(c,hero.id()).advance(4500,Progress.DEFAULT));
                Classes.path(c,hero.id(),new Classes.Path("",Set.of("Verteidiger","Berserker")));
                return null;
            });
            var stock=accounts.getPossessions().load();
            var pieces=new HashMap<>(stock.pieces());
            String ring=UUID.randomUUID().toString(), other=UUID.randomUUID().toString();
            String spare=UUID.randomUUID().toString();
            String arrows=UUID.randomUUID().toString();
            String bag=UUID.randomUUID().toString();
            pieces.put(bag,new ItemInstance(bag,"quiver",null,null,hero.id().toString(),true,null,"bag2"));
            for (String id:List.of(ring,other,spare)) pieces.put(id,new ItemInstance(id,"ring",null,null,hero.id().toString(),false));
            pieces.put(arrows,new ItemInstance(arrows,"arrow",null,null,hero.id().toString(),false,
                    new Packing.Lot(db.transaction(CatalogStore::current),7,"standard")));
            assertTrue(accounts.getPossessions().commit(new ItemStock(stock.spawns(),pieces,stock.vacant()),null,null));

            var sessions=new Sessions(accounts,Clock.systemUTC());
            var token=sessions.login("owner","local-test-password",false).token();
            var second=sessions.login("witness","local-test-password",false).token();
            sessions.roster(token,"enter",Roster.command("","",hero.id()).choose("warrior"));
            sessions.roster(second,"enter",Roster.command("","",guest.id()).choose("warrior"));
            var store=order("store",arrows,0,"NONE");
            var fetch=order("fetch",arrows,1,"NONE");
            var drop=order("drop",ring,2,"CONFIRMED");
            var destroy=order("destroy",other,3,"VALUABLE");
            var lock=order("lock",arrows,4,"NONE");
            sessions.belongings(token,store);
            for (String action:List.of("lock","split","move","destroy","drop","toggle")) {
                var invalid=order(action,arrows,1,action.equals("destroy") || action.equals("drop")?"CONFIRMED":"NONE");
                assertThrows(IllegalArgumentException.class,()->sessions.belongings(token,invalid));
                assertNull(query(sessions,token,invalid).result());
            }
            for (var body:List.of(fetch,drop,destroy,lock)) sessions.belongings(token,body);
            sessions.belongings(token,lock);
            assertThrows(IllegalArgumentException.class,()->sessions.belongings(token,order("split",arrows,5,"NONE")));
            var denied=order("destroy",arrows,5,"CONFIRMED");
            assertThrows(IllegalArgumentException.class,()->sessions.belongings(token,denied));
            sessions.lost(token);
            var resumed=sessions.resume(token).token();
            assertTrue(row(sessions,resumed,arrows).getFieldsOrThrow("locked").getBoolValue());
            assertNull(query(sessions,resumed,denied).result());
            long revision=0;
            for (var body:List.of(store,fetch,drop,destroy,lock)) {
                var answer=query(sessions,resumed,body);
                var result=answer.result();
                assertNotNull(result);
                assertEquals(text(body,"request"),result.request());
                assertEquals(text(body,"action"),result.action());
                assertEquals(text(body,"id"),result.item());
                assertEquals(++revision,result.revision());
                if (body==store) assertFalse(result.amounts().containsKey(arrows));
                else assertEquals(7,result.amounts().get(arrows));
                assertEquals(5L,answer.inventoryRevision());
                assertEquals(7,answer.frame().amounts().get(arrows));
                assertFalse(answer.frame().inventory().contains(other));
                var observer=query(sessions,second,body);
                assertNull(observer.result());
                assertFalse(observer.frame().amounts().containsKey(arrows));
                assertFalse(observer.frame().inventory().contains(arrows));
            }
            assertEquals(5L,accounts.getPossessions().revision(hero.id()));
            var active=stacks(sessions,resumed,second,arrows,bag);
            outfits(sessions,active,second,hero.id(),bag,spare);
            sessions.stop();
            System.out.println("BelongingsTest passed on "+settings.get("JADV_DB_PROFILE"));
        } finally { db.release(); }
    }

    /** Read one row of the owner's current projection.
     * @param sessions active authority
     * @param token current visitor
     * @param id expected piece
     * @return matching private row
     * @throws java.util.NoSuchElementException if this piece is missing */
    private static Struct row(Sessions sessions,String token,String id) {
        return rows(sessions.belongings(token,data("action","read")),"items").stream()
                .filter(item->id.equals(text(item,"id"))).findFirst().orElseThrow();
    }

    /** Reconcile a removed stack and an earlier split against the latest inventory.
     * @param sessions active authority
     * @param token first character
     * @param other second character
     * @param arrows locked stack with seven units
     * @param bag empty quiver
     * @return resumed owner session */
    private static String stacks(Sessions sessions,String token,String other,String arrows,String bag) {
        var unlock=order("lock",arrows,5,"NONE");
        sessions.belongings(token,unlock);
        assertFalse(row(sessions,token,arrows).getFieldsOrThrow("locked").getBoolValue());
        var move=order("move",arrows,6,"NONE",bag,1);
        var split=order("split",arrows,7,"NONE","",3);
        assertThrows(IllegalArgumentException.class,()->sessions.belongings(other,move));
        sessions.belongings(token,move);
        assertEquals("Tasche 2",text(row(sessions,token,arrows),"place"));
        var stale=order("move",arrows,6,"NONE");
        assertThrows(IllegalArgumentException.class,()->sessions.belongings(token,stale));
        assertNull(query(sessions,token,stale).result());
        var changed=sessions.belongings(token,split);
        String part=rows(changed,"items").stream().filter(r->text(r,"type").equals("arrow")
                && !text(r,"id").equals(arrows)).map(r->text(r,"id")).findFirst().orElseThrow();
        assertEquals("Inventar",text(row(sessions,token,part),"place"));
        assertEquals(4,index(row(sessions,token,arrows),"units"));
        var conflict=split.toBuilder().putAllFields(data("units",1).getFieldsMap()).build();
        assertThrows(IllegalArgumentException.class,()->sessions.belongings(token,conflict));
        for (var invalid:List.of(order("merge",part,8,"NONE",arrows,4),order("move",part,8,"NONE",bag,2),
                order("merge",part,8,"NONE",part,1),order("split",part,8,"NONE",bag,1),
                order("lock",part,8,"CONFIRMED"),order("destroy",part,8,"VALUABLE",bag,1))) {
            assertThrows(IllegalArgumentException.class,()->sessions.belongings(token,invalid));
            assertNull(query(sessions,token,invalid).result());
        }
        var partial=order("merge",part,8,"NONE",arrows,1);
        var complete=order("merge",part,9,"NONE",arrows,2);
        var back=order("move",arrows,10,"NONE");
        for (var body:List.of(partial,complete,back,split,complete)) sessions.belongings(token,body);
        sessions.lost(token);
        var resumed=sessions.resume(token).token();
        long revision=5;
        for (var body:List.of(unlock,move,split,partial,complete,back)) {
            var answer=query(sessions,resumed,body);
            var result=answer.result();
            assertEquals(++revision,result.revision());
            assertEquals(text(body,"id"),result.item());
            assertEquals(text(body,"action"),result.action());
            assertEquals(11,answer.inventoryRevision());
            assertEquals(7,answer.frame().amounts().get(arrows));
            assertFalse(answer.frame().inventory().contains(part));
            if (body==split || body==partial) assertEquals(body==split?3:2,result.amounts().get(part));
            else assertFalse(result.owned().containsKey(part));
            assertNull(query(sessions,other,body).result());
        }
        return resumed;
    }

    /** Save and recover a learned set, including an application that leaves equipment unchanged.
     * @param sessions active authority
     * @param token learned character
     * @param other untrained witness
     * @param hero trained owner
     * @param bag initially worn quiver
     * @param spare a ring outside the preset */
    private static void outfits(Sessions sessions,String token,String other,UUID hero,String bag,String spare) {
        var party=sessions.getWorlds().party(hero);
        var read=data("action","read");
        var save=data("action","gearSave","path","Verteidiger","version","11");
        assertEquals("Normale Last",text(sessions.belongings(token,read),"burden"));
        party.land(hero,new Point(11,15));
        assertEquals("",text(sessions.belongings(token,read),"sets"));
        assertThrows(IllegalArgumentException.class,()->sessions.belongings(token,save));
        party.land(hero,new Point(17.5,16));
        assertEquals("Verteidiger\nBerserker",text(sessions.belongings(token,read),"sets"));
        assertEquals("",text(sessions.belongings(token,read),"saved"));
        sessions.belongings(token,save);
        assertEquals("Verteidiger",text(sessions.belongings(token,read),"saved"));
        assertEquals("",text(sessions.belongings(other,read),"saved"));
        sessions.belongings(token,order("toggle",bag,11,"NONE"));
        assertEquals("",text(sessions.belongings(token,read),"saved"));
        assertThrows(IllegalArgumentException.class,()->sessions.belongings(token,save));
        var key=UUID.randomUUID().toString();
        var apply=data("action","gearApply","path","Verteidiger","version","12","key",key);
        for (var change:List.of(data("version","11"),data("key","outfit-"+key),data("path","Waffenmeister"))) {
            var invalid=apply.toBuilder().putAllFields(change.getFieldsMap()).build();
            assertThrows(IllegalArgumentException.class,()->sessions.belongings(token,invalid));
        }
        assertNull(query(sessions,token,apply).result());
        sessions.belongings(token,apply);
        sessions.lost(token);
        var resumed=sessions.resume(token).token();
        assertEquals("Verteidiger",text(sessions.belongings(resumed,read),"saved"));
        sessions.belongings(resumed,apply);
        for (var change:List.of(data("version","13"),data("path","Berserker"))) {
            var conflict=apply.toBuilder().putAllFields(change.getFieldsMap()).build();
            assertThrows(IllegalArgumentException.class,()->sessions.belongings(resumed,conflict));
        }
        var repeat=data("action","gearApply","path","Verteidiger","version","13","key",UUID.randomUUID().toString());
        sessions.belongings(resumed,repeat);
        for (var body:List.of(apply,repeat)) {
            var result=query(sessions,resumed,body).result();
            assertEquals(body==apply?13:14,result.revision());
            assertEquals("gearApply",result.action());
            assertEquals(text(body,"key"),result.item());
            assertEquals(result.item(),result.request());
            assertTrue(result.owned().get(bag));
            assertNull(query(sessions,other,body).result());
        }
        sessions.belongings(resumed,data("action","gearSave","path","Berserker"));
        sessions.belongings(resumed,data("action","gearApply","path","Berserker","key",UUID.randomUUID().toString()));
        assertEquals("15",text(sessions.belongings(resumed,read),"version"));
        sessions.belongings(resumed,order("toggle",spare,15,"NONE"));
        assertEquals("Verteidiger\nBerserker",text(sessions.belongings(resumed,read),"saved"));
        sessions.belongings(resumed,order("toggle",bag,16,"NONE"));
        assertEquals("",text(sessions.belongings(resumed,read),"saved"));
        var restore=data("action","gearApply","path","Verteidiger","version","17","key",UUID.randomUUID().toString());
        sessions.belongings(resumed,restore);
        assertEquals("Verteidiger\nBerserker",text(sessions.belongings(resumed,read),"saved"));
        assertTrue(query(sessions,resumed,restore).result().owned().get(spare));
        party.land(hero,new Point(11,15));
        assertEquals("",text(sessions.belongings(resumed,read),"saved"));
        assertThrows(IllegalArgumentException.class,()->sessions.belongings(resumed,apply));
    }

    /** Match the movement categories at and immediately above each capacity boundary. */
    @Test void burden() {
        var limits=Packing.DEFAULT;
        assertEquals("Normale Last",Belongings.burden(limits.load(30000)));
        assertEquals("Verlangsamt",Belongings.burden(limits.load(30001)));
        assertEquals("Verlangsamt",Belongings.burden(limits.load(37500)));
        assertEquals("Sprint gesperrt",Belongings.burden(limits.load(37501)));
        assertEquals("Sprint gesperrt",Belongings.burden(limits.load(45000)));
        assertEquals("Bewegung blockiert",Belongings.burden(limits.load(45001)));
    }

    /** Exclude other purposes and inputs ignored by historical management actions. */
    @Test void privateIntentOnly() {
        var hero=UUID.randomUUID();
        var key=UUID.randomUUID().toString();
        var id=UUID.randomUUID().toString();
        for (String intent:List.of("wear","move/"+id+"//1/NONE","lock/"+id+"//1/NONE",
                "move/"+id+"/"+key+"/2/NONE","merge/"+id+"/"+key+"/1/NONE","split/"+id+"//01/NONE",
                "gearApply/Unbekannt","gearApply/Verteidiger///NONE","drop/"+id+"//1/NONE",
                "destroy/"+id+"//1/NONE","store/"+id+"//1/CONFIRMED","store/"+id+"//2/NONE",
                "store/"+id+"/"+key+"/1/NONE","store/"+id+"//1/NONE/","drop/0-0-0-0-0//1/CONFIRMED")) {
            var order=new InventoryOrder(hero,key,"manage",intent,0);
            assertNull(Belongings.result(new InventoryReceipt(order,1,1,"",Map.of(),Map.of())),intent);
        }
    }
}
