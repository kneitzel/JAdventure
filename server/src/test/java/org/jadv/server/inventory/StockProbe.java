package org.jadv.server.inventory;

import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.WorldSetup;
import org.jadv.server.adapter.jdbc.schema.Migrations;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.model.Catalog;

import static org.junit.jupiter.api.Assertions.*;

/** Reject inconsistent stock and verify scoped reads across migration and restart. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class StockProbe {
    /** Check personal, ground and migration boundaries on each disposable database.
     * @param db store reopened after the lost acknowledgement
     * @param hero visitor with a shield and two potions
     * @throws Exception on storage failure */
    public static void exercise(Database db,UUID hero) throws Exception {
        var current=db.transaction(ItemLedger::load);
        var item=current.stock().pieces().values().stream()
                .filter(p->hero.toString().equals(p.owner()) && p.lot()!=null).findFirst().orElseThrow();
        var id=UUID.fromString(item.id());
        var marker=db.transaction(c->StockVersions.current(c,hero));
        var binding=db.transaction(c->CatalogStore.binding(c,id));
        assertThrows(IllegalArgumentException.class,()->db.transaction(c->{
            CatalogStore.change(c,id,binding.revision(),Catalog.Writer.WIZARD,"core.item.name",
                    new Catalog.Value(Catalog.Type.STRING,"Nord"),false);
            return null;
        }));
        assertEquals(binding,db.transaction(c->CatalogStore.binding(c,id)));
        assertEquals(marker,db.transaction(c->StockVersions.current(c,hero)));
        assertEquals(current,db.transaction(ItemLedger::load));
        invalidSlots(db,hero,current);
        var pieces=new java.util.HashMap<>(current.stock().pieces());
        var meadow=placement(hero,"drachenwiese",13);
        var frontier=placement(hero,"grenzland",14);
        pieces.put(meadow.id(),meadow);
        pieces.put(frontier.id(),frontier);
        var added=new ItemStock(current.stock().spawns(),pieces,current.stock().vacant());
        db.transaction(c->{ ItemLedger.update(c,current,added); return null; });
        migrate(db,added);
        var store=new Possessions(db);
        var prior=store.load();
        pieces.remove(frontier.id());
        var left=new ItemStock(prior.spawns(),pieces,prior.vacant());
        db.transaction(c->{ ItemLedger.update(c,store.snapshot(),left); return null; });
        store.invalidate();
        var next=store.reconcile(prior);
        assertEquals(left,next);
        assertSame(prior.pieces().get(meadow.id()),next.pieces().get(meadow.id()));
        assertEquals(next,new Possessions(db).load());
    }

    /** Materialise invalid combinations from otherwise legal rows, then roll back the fixture.
     * @param db disposable store
     * @param hero owner with a shield
     * @param prior complete projection
     * @throws SQLException on unexpected storage failure */
    private static void invalidSlots(Database db,UUID hero,ItemLedger.State prior) throws SQLException {
        db.transaction(c->{
            long version=ItemActions.lockLedger(c);
            var point=c.setSavepoint();
            try {
                var other=UUID.randomUUID();
                CatalogStore.bind(c,other,"shield");
                try (var add=c.prepareStatement("INSERT INTO game_world.item_location VALUES(?,?,TRUE,NULL,NULL,NULL)");
                     var wear=c.prepareStatement("""
                             UPDATE game_world.item_location SET equipped=TRUE WHERE owner_id=?
                             AND id IN (SELECT id FROM game_world.binding WHERE template='shield')
                             """)) {
                    add.setObject(1,other);
                    add.setObject(2,hero);
                    add.executeUpdate();
                    wear.setObject(1,hero);
                    assertEquals(2,wear.executeUpdate());
                }
                ItemLedger.advance(c,version);
                StockVersions.mark(c,version+1,java.util.Set.of(hero.toString()));
                assertEquals("JA005",assertThrows(SQLException.class,()->ItemLedger.load(c)).getSQLState());
                assertEquals("JA005",assertThrows(SQLException.class,()->ItemLedger.personal(c,hero,version+1)).getSQLState());
                assertEquals("JA005",assertThrows(SQLException.class,()->ItemLedger.refresh(c,prior)).getSQLState());
            } finally { c.rollback(point); }
            return null;
        });
    }

    /** Produce one voluntary placement with a persistent level.
     * @param hero former owner
     * @param level stable area
     * @param x horizontal coordinate
     * @return independent shield with pickup deadlines */
    private static ItemInstance placement(UUID hero,String level,int x) {
        var guard=new Custody.Guard(false,false,false,new Custody.Floor(level,hero,10000,30000));
        return new ItemInstance(UUID.randomUUID().toString(),"shield",new Point(x,15),null,null,false).guarded(guard);
    }

    /** Require the complete schema and sane markers even with a matching history.
     * @param db isolated disposable store
     * @param original full contents including two differently scoped drops
     * @throws SQLException on failure to restore the expected schema */
    private static void migrate(Database db,ItemStock original) throws SQLException {
        db.transaction(c->{ WorldSetup.verify(c,db.getLevel(),false); return null; });
        db.transaction(c->{
            try (var sql=c.createStatement()) {
                sql.executeUpdate("UPDATE game_world.stock_version SET version=(SELECT version+1 FROM game_world.item_state)");
            }
            return null;
        });
        incompatible(db);
        db.transaction(c->{
            try (var sql=c.createStatement()) { sql.execute("DROP TABLE game_world.stock_version"); }
            return null;
        });
        incompatible(db);
        db.transaction(c->{
            try (var sql=c.createStatement()) {
                sql.execute("ALTER TABLE game_world.item_guard DROP COLUMN floor_level");
                for (String table:java.util.List.of("shutdown_record","starting","standalone","reopen_record","maintenance","restore_record","cause_tree","warning","sample","operation","fellowship","silence","preferences"))
                    sql.execute("DROP TABLE accounts."+table);
                sql.execute("ALTER TABLE accounts.account DROP COLUMN authority");
                sql.execute("ALTER TABLE accounts.account DROP COLUMN invalidated");
                assertEquals(Migrations.current()-38,sql.executeUpdate("DELETE FROM accounts.schema_history WHERE version>=39"));
            }
            return null;
        });
        db.transaction(c->WorldSetup.apply(c,db.getLevel()));
        db.transaction(c->{ WorldSetup.verify(c,db.getLevel(),false); return null; });
        assertEquals(original,new Possessions(db).load());
    }

    /** Exercise both normal startup and a separate readiness check.
     * @param db disposable store with an invalid schema or marker */
    private static void incompatible(Database db) {
        assertThrows(SQLException.class,()->db.transaction(c->WorldSetup.apply(c,db.getLevel())));
        assertThrows(SQLException.class,()->db.transaction(c->{ WorldSetup.verify(c,db.getLevel(),false); return null; }));
    }
}
