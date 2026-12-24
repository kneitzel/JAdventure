package org.jadv.server;

import de.jadventure.world.Custody;
import de.jadventure.world.GroundDraft;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.ItemStock;
import de.jadventure.world.Packing;
import de.jadventure.world.Party;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.Hero;
import org.jadv.protocol.Race;

import static org.junit.jupiter.api.Assertions.*;

/** Cross-profile unload, terrain and expiry checks over the same authoritative row. */
final class CustodyProbe {
    /** Test utility. */
    private CustodyProbe() {}

    /** @param db disposable store
     * @throws Exception on storage error or timeout */
    static void exercise(Database db) throws Exception {
        var accounts=new Accounts(db);
        var account=accounts.create("banker","only-for-local-tests",false,false,false);
        var hero=accounts.heroes.create(account.id(),"Lager","human");
        var other=accounts.heroes.create(account.id(),"Gast","human");
        var repo=accounts.possessions;
        var original=repo.load();
        var key=UUID.randomUUID().toString();
        String owner=hero.id().toString();
        var pieces=new HashMap<>(original.pieces());
        pieces.put(key,new ItemInstance(key,"ring",null,null,owner,false));
        var carried=new ItemStock(original.spawns(),pieces,original.vacant());
        assertTrue(repo.commit(carried,null,null));
        var bank=Custody.bank(carried,hero.id(),key,true,true,false,Custody.PLACES,Packing.DEFAULT);
        assertTrue(repo.commit(bank,null,null));
        assertEquals(30000,repo.limits(repo.load(),owner).capacity());
        assertEquals(0,Packing.grams(repo.load(),owner));
        assertTrue(repo.commit(Custody.bank(bank,hero.id(),key,false,true,false,Custody.PLACES,Packing.DEFAULT),null,null));
        var world=enter(repo,hero,0);
        var floor=world.drop(hero.id(),key,Custody.Consent.CONFIRMED);
        assertTrue(repo.commit(floor,null,null));
        world.leave(hero.id());
        var loaded=enter(new Possessions(db),hero,29_999);
        var item=floor.pieces().get(key);
        assertTrue(loaded.view(hero.id()).ground().containsKey(key));
        assertEquals(floor,repo.load());
        var cell=new GroundDraft.Cell((int)item.position().x(),(int)item.position().y(),'~');
        var denied=assertThrows(IllegalArgumentException.class,()->loaded.edit(GroundDraft.Target.LEVEL,
                loaded.terrain().version(),List.of(cell),0,hero.id(),"Sperren",null));
        assertTrue(denied.getMessage().contains("Bodenstück"),denied.getMessage());
        loaded.leave(hero.id());
        try (var pool=Executors.newFixedThreadPool(2)) {
            var gate=new CyclicBarrier(2);
            var results=List.of(true,false).stream().map(take->pool.submit(()->{
                var independent=new Possessions(db);
                var seen=independent.load();
                var result=take ? seen.take(item,other.id().toString(),899999) : seen.expire(900000);
                gate.await(5,TimeUnit.SECONDS);
                try {
                    if (take) return independent.transfer(result,new Party.Order(other.id(),"last","take",key,0),
                            899999,"Aufgenommen");
                    return independent.commit(result,null,null);
                } catch (IllegalStateException conflict) {
                    assertInstanceOf(java.sql.SQLException.class,conflict.getCause());
                    return false;
                }
            })).toList();
            assertNotEquals(results.getFirst().get(10,TimeUnit.SECONDS),results.getLast().get(10,TimeUnit.SECONDS));
        }
        var result=repo.load();
        var winner=result.pieces().get(key);
        if (winner!=null) assertEquals(other.id().toString(),winner.owner());
        assertEquals(winner!=null,repo.receipt(other.id(),"last")!=null);
        assertFalse(enter(new Possessions(db),hero,900001).view(hero.id()).ground().containsKey(key));
    }

    /** @param repo fresh storage adapter
     * @param hero visitor
     * @param now fixed UTC milliseconds
     * @return independently loaded account level */
    private static Party enter(Possessions repo,Hero hero,long now) {
        var party=new Party(Clock.fixed(Instant.ofEpochMilli(now),ZoneOffset.UTC),repo);
        party.enter(hero,new Race("human","Mensch","",180,43,100,100,"human",true),null);
        return party;
    }
}
