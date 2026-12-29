package org.jadv.server.reward;

import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.inventory.Gear.Profession;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Progress;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Transaction boundary and restart of four sealed personal outcomes. */
public final class RewardsProbe {
    /** @param before completed kill
     * @param result original receipt
     * @param full hero with forty occupied spaces
     * @param declined opted out and disconnected */
    public record Saved(Participation.Victory before,Rewards.Result result,UUID full,UUID declined) {}

    /** Test utility. */
    private RewardsProbe() {}

    /** @param db disposable profile
     * @return data verified in another pool
     * @throws Exception on transaction failure */
    public static Saved write(Database db) throws Exception {
        var accounts=new Accounts(db);
        var owner=accounts.create("victors","reward-test-only",false,false,false);
        var ids=new ArrayList<UUID>();
        var fight=new Participation(UUID.randomUUID(),false);
        var group=UUID.randomUUID();
        for (String name:new String[]{"Milo","Ada","Tina","Ole"}) {
            var id=accounts.getHeroes().create(owner.id(),name,"human").id();
            ids.add(id);
            db.transaction(c->{ Progress.store(c,id,Progress.initial(Profession.MAGE)); return null; });
            fight.credit(1,id,group,"damage",5,true);
        }
        var gone=accounts.getHeroes().create(owner.id(),"Gone","human").id();
        fight.credit(1,gone,group,"damage",5,true);
        fight.death(gone);
        accounts.getPossessions().delete(owner.id(),gone,accounts.getPossessions().load());
        fight.death(ids.get(1));
        var absent=ids.get(2);
        db.transaction(c->{ Rewards.filter(c,absent,6); return null; });
        var victory=fight.finish("dragon");
        assertThrows(SQLException.class,()->db.transaction(c->{
            Rewards.book(c,victory,101,1000,new java.util.Random(19));
            throw new SQLException("rollback before commit");
        }));
        for (var id:ids) {
            assertEquals(0L,db.transaction(c->Rewards.money(c,id,0)).longValue());
            assertEquals(0L,db.transaction(c->Progress.read(c,id)).rest());
        }
        Rewards.Result result;
        try (var pool=new ProbeTasks()) {
            var start=new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<Rewards.Booking> attempt=()->{
                start.await(5,java.util.concurrent.TimeUnit.SECONDS);
                return db.transaction(c->Rewards.book(c,victory,101,2000,new java.util.Random(7)));
            };
            var first=pool.submit(attempt);
            var second=pool.submit(attempt);
            var left=pool.read(first);
            var right=pool.read(second);
            assertNotEquals(left.fresh(),right.fresh());
            result=left.result();
            assertEquals(result,right.result());
        }
        assertEquals(4,result.shares().size());
        assertTrue(result.shares().stream().noneMatch(row->row.hero().equals(gone)));
        assertTrue(result.shares().stream().anyMatch(row->row.hero().equals(ids.get(1))));
        assertEquals(1,result.shares().stream().filter(s->s.copper()==26).count());
        assertEquals(3,result.shares().stream().filter(s->s.copper()==25).count());
        for (var row:result.shares()) {
            assertEquals(40,row.xp());
            assertEquals(row.hero().equals(absent)?1:2,row.claims().size());
            assertTrue(row.claims().stream().anyMatch(a->a.until()==0));
        }
        var hero=ids.getFirst();
        var repo=accounts.getPossessions();
        var stock=repo.load();
        var items=new HashMap<>(stock.pieces());
        for (int i=0;i<40;i++) {
            var key=UUID.randomUUID().toString();
            items.put(key,new ItemInstance(key,"ring",null,null,hero.toString(),false));
        }
        assertTrue(repo.commit(new ItemStock(stock.spawns(),items,stock.vacant()),null,null));
        return new Saved(victory,result,hero,absent);
    }

    /** @param db fresh pool
     * @param saved earlier decision whose response was lost
     * @throws Exception on transaction failure */
    public static void read(Database db,Saved saved) throws Exception {
        var accounts=new Accounts(db);
        var rewards=accounts.getRewards();
        var retry=rewards.book(saved.before,9000);
        assertFalse(retry.fresh());
        assertEquals(saved.result,retry.result());
        var take=data("action","collect","item","all");
        assertThrows(IllegalArgumentException.class,()->rewards.respond(saved.full,take,9000));
        var read=data("action","loot");
        assertEquals(2,rows(rewards.respond(saved.full,read,9000),"items").size());
        for (var row:retry.result().shares()) {
            assertEquals("standard",row.claims().stream().map(Rewards.Claim::piece)
                    .filter(item->item.typeId().equals("ore")).findFirst().orElseThrow().lot().properties());
            var id=row.hero();
            var view=rewards.respond(id,read,9000);
            assertEquals(Long.toString(row.copper()),text(view,"balance"));
            assertEquals(40,db.transaction(c->Progress.read(c,id)).rest());
            assertEquals(1,rows(view,"history").size());
            if (id.equals(saved.full)) continue;
            if (id.equals(saved.declined)) {
                rewards.respond(id,data("action","filter","minimum",0),9000);
                assertEquals(1,rows(rewards.respond(id,read,9000),"items").size());
            } else {
                assertTrue(rows(rewards.respond(id,read,Rewards.WEEK),"items").stream()
                        .anyMatch(r->text(r,"name").contains("bald")));
            }
            var key=row.claims().getFirst().piece().id();
            var stranger=retry.result().shares().stream().map(Rewards.Share::hero)
                    .filter(h->!h.equals(saved.full) && !h.equals(id)).findFirst().orElseThrow();
            var before=accounts.getPossessions().load();
            assertTrue(de.jadventure.world.inventory.Packing.occupied(before,stranger.toString())<40);
            var claims=rows(rewards.respond(id,read,9100),"items");
            assertTrue(claims.stream().anyMatch(r->key.equals(text(r,"key"))));
            rewards.respond(stranger,data("action","collect","item",key),9100);
            assertEquals(before,accounts.getPossessions().load());
            assertEquals(claims,rows(rewards.respond(id,read,9100),"items"));
            String request=UUID.randomUUID().toString();
            var one=data("action","collect","item",key,"request",request);
            var lookup=data("action","claimReceipt","item",key,"request",request);
            assertFalse(rewards.respond(id,lookup,9199).getFieldsOrThrow("confirmed").getBoolValue());
            rewards.respond(id,one,9200);
            var current=accounts.getPossessions().revision(id);
            var reloaded=new Accounts(db).getRewards();
            assertTrue(reloaded.respond(id,lookup,9220).getFieldsOrThrow("confirmed").getBoolValue());
            assertFalse(reloaded.respond(stranger,lookup,9220).getFieldsOrThrow("confirmed").getBoolValue());
            assertFalse(reloaded.respond(id,data("action","claimReceipt","item","all","request",request),9220)
                    .getFieldsOrThrow("confirmed").getBoolValue());
            assertThrows(IllegalArgumentException.class,()->rewards.respond(id,
                    data("action","collect","item","all","request",request),9230));
            rewards.respond(id,one,9300);
            assertEquals(current,accounts.getPossessions().revision(id));
            assertEquals(0,rows(rewards.respond(id,take,9400),"items").size());
            var stock=accounts.getPossessions().load();
            for (var claim:row.claims()) assertEquals(claim.piece(),stock.pieces().get(claim.piece().id()));
        }
        assertEquals(1,rows(rewards.respond(saved.full,read,2000+Rewards.WEEK),"items").size());
        db.transaction(c->{
            for (int i=1;i<=102;i++) {
                var piece=new ItemInstance(new UUID(15,i).toString(),"sword",null,null,saved.declined.toString(),false);
                Rewards.reserve(c,saved.declined,new Rewards.Claim(piece,10000+i));
            }
            return null;
        });
        assertEquals(100,rows(rewards.respond(saved.declined,read,9500),"items").size());
        var last=new UUID(15,102).toString();
        rewards.respond(saved.declined,data("action","collect","item",last.toUpperCase(java.util.Locale.ROOT)),9600);
        assertTrue(accounts.getPossessions().load().pieces().containsKey(last));
        var batch=rewards.respond(saved.declined,take,9700);
        assertTrue(batch.getFieldsOrThrow("more").getBoolValue());
        assertEquals(91,rows(batch,"items").size());
        assertEquals(0,rows(rewards.respond(saved.declined,read,11000),"items").size());
    }
}
