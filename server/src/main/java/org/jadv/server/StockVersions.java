package org.jadv.server;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Latest global write per affected owner or ground. All access follows the ledger guard. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
final class StockVersions {
    /** Legacy ground includes spawn deadlines. Voluntary drops have a separate key per level. */
    static final String GROUND="ground";
    /** One persistent marker per scope, including a removed owner's last transfer. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.stock_version (
                holder VARCHAR(120) PRIMARY KEY, version BIGINT NOT NULL CHECK(version>0))
            ""","CREATE INDEX IF NOT EXISTS changed_stock ON game_world.stock_version(version)",
            "ALTER TABLE game_world.item_guard ADD COLUMN IF NOT EXISTS floor_level VARCHAR(100)",
            "CREATE INDEX IF NOT EXISTS placed_stock ON game_world.item_guard(floor_level)");

    /** Check marker bounds without updating or repairing the store.
     * @param c startup or readiness transaction
     * @throws SQLException for incompatible columns or a future marker */
    static void verify(Connection c) throws SQLException {
        try (var sql=c.createStatement()) {
            sql.executeQuery("SELECT floor_level FROM game_world.item_guard WHERE 1=0").close();
            try (var rows=sql.executeQuery("""
                    SELECT holder FROM game_world.stock_version
                    WHERE version<=0 OR version>(SELECT version FROM game_world.item_state WHERE id=1)
                    FETCH FIRST ROW ONLY
                    """)) {
                if (rows.next()) throw new SQLException("Bestandsmarke widersprüchlich","JA005");
            }
        }
    }

    /** Index existing voluntary placements without changing their identity or deadlines.
     * @param c migration transaction
     * @throws SQLException on invalid placement data or a failed write */
    static void initialize(Connection c) throws SQLException {
        try (var read=c.createStatement();
             var rows=read.executeQuery("SELECT id,policy FROM game_world.item_guard");
             var update=c.prepareStatement("UPDATE game_world.item_guard SET floor_level=? WHERE id=?")) {
            while (rows.next()) {
                var policy=CatalogStore.decode(rows.getString(2),de.jadventure.world.Custody.Guard.class);
                update.setString(1,policy.floor()==null?null:policy.floor().level());
                update.setObject(2,rows.getObject(1,UUID.class));
                update.addBatch();
            }
            update.executeBatch();
        }
    }

    /** Resolve the durable scope of a piece.
     * @param item original or new piece
     * @return owner UUID, permanent ground or a level's voluntary drops */
    static String holder(de.jadventure.world.ItemInstance item) {
        if (item.owner()!=null) return item.owner();
        var floor=de.jadventure.world.Custody.floor(item);
        return ground(floor==null?null:floor.level());
    }

    /** Encode a ground key independently of owner UUIDs.
     * @param level stable location or null for historical placements
     * @return key for changes to this location */
    private static String ground(String level) { return level==null?GROUND:GROUND+"/"+level; }

    /** Read a personal marker while holding the global inventory lock.
     * @param c active transaction
     * @param hero verified owner
     * @return last write or zero before the first change since migration
     * @throws SQLException on read failure */
    static long current(Connection c,UUID hero) throws SQLException {
        try (var read=c.prepareStatement("SELECT version FROM game_world.stock_version WHERE holder=?")) {
            read.setString(1,hero.toString());
            try (var row=read.executeQuery()) { return row.next()?row.getLong(1):0; }
        }
    }

    /** Find every scope changed since the caller's last complete view.
     * @param c locked transaction
     * @param since last observed global version
     * @return stable holder identifiers, including affected former owners
     * @throws SQLException on read failure */
    static Set<String> changed(Connection c,long since) throws SQLException {
        var holders=new HashSet<String>();
        try (var read=c.prepareStatement("SELECT holder FROM game_world.stock_version WHERE version>?")) {
            read.setLong(1,since);
            try (var row=read.executeQuery()) {
                while (row.next()) holders.add(row.getString(1));
            }
        }
        return holders;
    }

    /** Mark both sides of every relocation in the same transaction as the change.
     * @param c transaction holding the global guard
     * @param version newly assigned global revision
     * @param holders distinct touched owners and ground
     * @throws SQLException on write failure */
    static void mark(Connection c,long version,Set<String> holders) throws SQLException {
        if (holders.isEmpty()) return;
        try (var remove=c.prepareStatement("DELETE FROM game_world.stock_version WHERE holder=?");
             var write=c.prepareStatement("INSERT INTO game_world.stock_version VALUES(?,?)")) {
            for (var holder:holders) {
                remove.setString(1,holder);
                remove.addBatch();
                write.setString(1,holder);
                write.setLong(2,version);
                write.addBatch();
            }
            remove.executeBatch();
            write.executeBatch();
        }
    }

    /** Include a binding-only edit when the instance already has a location.
     * @param c transaction holding the ledger lock
     * @param piece edited identifier
     * @param version prior global revision
     * @throws SQLException on conflicting state or storage failure */
    static void binding(Connection c,UUID piece,long version) throws SQLException {
        try (var location=c.prepareStatement("SELECT l.owner_id,g.floor_level FROM game_world.item_location l "
                +"LEFT JOIN game_world.item_guard g ON g.id=l.id WHERE l.id=?")) {
            location.setObject(1,piece);
            try (var row=location.executeQuery()) {
                if (!row.next()) return;
                var owner=row.getObject(1,UUID.class);
                ItemLedger.advance(c,version);
                mark(c,Math.incrementExact(version),Set.of(owner==null?ground(row.getString(2)):owner.toString()));
            }
        }
    }
}
