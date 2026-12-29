package org.jadv.server.account;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.ProbeTasks;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.inventory.Possessions;

import static org.junit.jupiter.api.Assertions.*;

/** Isolated lost response, conflicting replay and concurrent transaction checks. */
public final class ActionProbe {
    /** Test utility. */
    private ActionProbe() {}

    /** @param db disposable account store
     * @throws Exception on inconsistent results or lock timeout */
    public static void exercise(Database db) throws Exception {
        var accounts = new Accounts(db);
        var account = accounts.create("receipt", "only-for-local-tests", false, false, false);
        var hero = accounts.getHeroes().create(account.id(), "Beleg", "human").id();
        var repo = accounts.getPossessions();
        var original = repo.load();
        var pieces = new HashMap<>(original.pieces());
        String id = UUID.randomUUID().toString();
        var piece = new ItemInstance(id, "shield", new Point(15, 15), null, null, false);
        pieces.put(id, piece);
        var offered = new ItemStock(original.spawns(), pieces, original.vacant());
        assertTrue(repo.commit(offered, null, null));
        var order = new InventoryOrder(hero, "pickup", "take", id, 0);
        var next = offered.take(piece, hero.toString(), 1000);
        var duplicate = new Possessions(db);
        assertEquals(offered, duplicate.load());
        try (var pool = new ProbeTasks()) {
            var barrier = new CyclicBarrier(2);
            var results = java.util.List.of(repo, duplicate).stream().map(store -> pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return store.transfer(next, order, 1000, "Aufgenommen");
            })).toList();
            assertNotEquals(pool.read(results.getFirst()),
                    pool.read(results.getLast()));
        }
        var fresh = new Possessions(db);
        var receipt = fresh.prior(order);
        assertEquals(1, receipt.revision());
        assertEquals(1000, receipt.at());
        assertEquals("Aufgenommen", receipt.message());
        assertEquals(java.util.Map.of(id, false), receipt.owned());
        assertNull(fresh.receipt(UUID.randomUUID(), "pickup"));
        assertEquals(next, fresh.load());
        assertThrows(IllegalArgumentException.class, () -> fresh.prior(new InventoryOrder(hero, "pickup", "equip", id, 0)));
        assertThrows(IllegalArgumentException.class, () -> fresh.prior(new InventoryOrder(hero, "pickup", "take", id, 1)));
        assertThrows(IllegalArgumentException.class, () -> fresh.prior(
                new InventoryOrder(hero, "pickup", "take", UUID.randomUUID().toString(), 0)));
        var equipped = new HashMap<>(next.pieces());
        equipped.put(id, new ItemInstance(id, "shield", null, null, hero.toString(), true));
        var wearing = new ItemStock(next.spawns(), equipped, next.vacant());
        assertThrows(IllegalArgumentException.class, () ->
                fresh.transfer(wearing, new InventoryOrder(hero, "wear", "equip", id, 0), 2000, "Angelegt"));
        assertNull(fresh.receipt(hero, "wear"));
        assertTrue(fresh.transfer(wearing, new InventoryOrder(hero, "wear", "equip", id, 1), 2000, "Angelegt"));
        assertTrue(db.initialize());
        var restarted = new Possessions(db);
        assertEquals(wearing, restarted.load());
        assertFalse(restarted.transfer(next, order, 9999, "Erneut"));
        assertEquals(receipt, restarted.prior(order));
        assertEquals(2, restarted.revision(hero));
        assertEquals(wearing, restarted.load());
        var rival=new Possessions(db);
        var latest=rival.load();
        assertTrue(rival.commit(latest,null,null));
        assertThrows(IllegalStateException.class,()->restarted.delete(account.id(),hero,original));
        assertTrue(restarted.commit(restarted.reconcile(wearing),null,null));
        var competitor=new Possessions(db);
        assertTrue(competitor.commit(competitor.load(),null,null));
        var intervention=new de.jadventure.world.simulation.Intervention("removeItem",id,null,null,"","",original);
        assertThrows(IllegalStateException.class,()->restarted.intervene(account.id(),1,intervention));
        restarted.reconcile(wearing);
        restarted.delete(account.id(), hero, original);
        assertNull(restarted.prior(order));
    }
}
