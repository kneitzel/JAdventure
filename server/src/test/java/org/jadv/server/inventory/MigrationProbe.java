package org.jadv.server.inventory;

import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.util.HashMap;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.model.Catalog;
import org.jadv.server.operations.Orders;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises migration on the disposable stores provisioned by DatabaseIT. */
public final class MigrationProbe {
    /** Test utility. */
    private MigrationProbe() {}

    /** @param db disposable database, never an operator profile
     * @throws Exception on data loss or unexpected startup */
    public static void exercise(Database db) throws Exception {
        var original = new Possessions(db).load();
        var pieces = new HashMap<>(original.pieces());
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        for (var id : java.util.List.of(first, second))
            pieces.put(id.toString(), new ItemInstance(id.toString(), "shield", new Point(15, 15), null, null, false));
        var copy = new ItemStock(original.spawns(), pieces, original.vacant());
        String source = Game.JSON.writeValueAsString(copy);
        db.transaction(c -> {
            try (var sql = c.createStatement()) {
                sql.executeUpdate("DELETE FROM game_world.item_location");
                sql.executeUpdate("DELETE FROM game_world.item_state");
                // Repeat a partially installed operational schema without resetting either singleton.
                assertEquals(1,sql.executeUpdate("UPDATE accounts.preferences SET revision=7,warning=42 WHERE id=1"));
                assertEquals(1,sql.executeUpdate("UPDATE accounts.fellowship SET revision=11 WHERE id=1"));
                sql.executeUpdate("DELETE FROM accounts.schema_history WHERE version>=13");
            }
            try (var remove = c.prepareStatement("DELETE FROM game_world.binding WHERE id=?")) {
                for (String id : original.pieces().keySet()) {
                    remove.setObject(1, UUID.fromString(id));
                    assertEquals(1, remove.executeUpdate());
                }
            }
            try (var insert = c.prepareStatement("INSERT INTO game_world.stock VALUES(1,42,?)")) {
                insert.setString(1, source);
                insert.executeUpdate();
            }
            try (var sql = c.createStatement()) {
                sql.execute("ALTER TABLE game_world.item_state ADD CONSTRAINT stop_import CHECK(version<>42)");
            }
            return null;
        });
        assertThrows(IllegalStateException.class, db::initialize);
        db.transaction(c -> {
            try (var sql = c.createStatement()) {
                try (var row = sql.executeQuery("SELECT version,content FROM game_world.stock")) {
                    assertTrue(row.next());
                    assertEquals(42, row.getLong(1));
                    assertEquals(source, row.getString(2));
                }
                try (var row = sql.executeQuery("SELECT COUNT(*) FROM game_world.item_location")) {
                    assertTrue(row.next());
                    assertEquals(0, row.getInt(1));
                }
                sql.execute("ALTER TABLE game_world.item_state DROP CONSTRAINT stop_import");
            }
            return null;
        });
        assertTrue(db.initialize());
        db.transaction(c->{
            assertEquals(new Orders.Settings(7,false,false,42),Orders.desired(c,false));
            try (var sql=c.createStatement();var row=sql.executeQuery("SELECT revision FROM accounts.fellowship")) {
                assertTrue(row.next());
                assertEquals(11,row.getLong(1));
                assertFalse(row.next());
            }
            return null;
        });
        var store = new Possessions(db);
        assertEquals(copy, store.load());
        var stale = new Possessions(db);
        assertEquals(copy, stale.load());
        db.transaction(c -> {
            assertEquals(42, ItemLedger.load(c).version());
            CatalogStore.change(c, first, 0, Catalog.Writer.WIZARD, "core.item.name",
                    new Catalog.Value(Catalog.Type.STRING, "Nord"), false);
            return null;
        });
        assertEquals(copy,store.load());
        assertEquals(43,(long)db.transaction(ItemActions::lockLedger));
        var moved = new HashMap<>(pieces);
        moved.put(first.toString(), new ItemInstance(first.toString(), "shield", new Point(16, 15), null, null, false));
        var newer = new ItemStock(copy.spawns(), moved, copy.vacant());
        assertTrue(store.commit(newer, null, null));
        assertThrows(IllegalStateException.class, () -> stale.commit(copy, null, null));
        assertTrue(db.initialize());
        assertEquals(newer, new Possessions(db).load());
        db.transaction(c -> {
            var changed = CatalogStore.binding(c, first);
            assertEquals(2, changed.revision());
            assertEquals("Nord", changed.patch().values().get("core.item.name").text());
            assertEquals(0, CatalogStore.binding(c, second).revision());
            assertEquals(44, ItemLedger.load(c).version());
            return null;
        });
    }
}
