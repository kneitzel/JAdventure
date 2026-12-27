package org.jadv.server;

import de.jadventure.world.ItemInstance;
import de.jadventure.world.ItemSpawn;
import de.jadventure.world.ItemStock;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.Point;

/** Durable account-world pieces. The old stock row is a read-only import source. */
final class ItemLedger {
    /** The header is the commit guard for one authoritative simulation. */
    static final List<String> SCHEMA = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.item_state (
              id INTEGER PRIMARY KEY CHECK(id=1), version BIGINT NOT NULL CHECK(version>=0), sites TEXT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.item_location (
              id UUID PRIMARY KEY REFERENCES game_world.binding(id),
              owner_id UUID REFERENCES game_world.hero(id), equipped BOOLEAN NOT NULL,
              x DOUBLE PRECISION, y DOUBLE PRECISION, spawn_id VARCHAR(240) UNIQUE,
              CHECK ((owner_id IS NULL AND x IS NOT NULL AND y IS NOT NULL AND NOT equipped)
                 OR (owner_id IS NOT NULL AND x IS NULL AND y IS NULL AND spawn_id IS NULL)))
            ""","CREATE INDEX IF NOT EXISTS item_owner ON game_world.item_location(owner_id)");

    /** @param c version upgrade transaction
     * @throws SQLException on conflicting material names */
    static void materials(Connection c) throws SQLException {
        long version=CatalogStore.current(c);
        var existing=CatalogStore.load(c,version);
        var content=existing.content;
        var templates=new HashMap<>(content.templates());
        for (var entry:Catalog.seed().content.templates().entrySet()) {
            if (org.jadv.protocol.Game.ITEM_TYPES.containsKey(entry.getKey())) continue;
            var old=templates.putIfAbsent(entry.getKey(),entry.getValue());
            if (old!=null && old.kind()!=Catalog.Kind.ITEM) throw new SQLException("Materialkonflikt","JA005");
        }
        if (templates.size()!=content.templates().size())
            CatalogStore.publish(c,version,new Catalog(new Catalog.Content(content.groups(),content.packs(),templates),
                    existing.properties));
    }

    /** No state outside the transaction. */
    private ItemLedger() {}

    /** @param spawns placement definitions
     * @param vacant UTC deadlines or zero for exhausted sites */
    record Sites(Map<String,ItemSpawn> spawns, Map<String,Long> vacant) {}

    /** Full simulation state or one explicitly scoped personal view.
     * @param version locked global guard
     * @param stock consistent simulation input
     * @param owner private scope, null for the full ledger
     * @param stamp latest change to this owner, zero for full state */
    record State(long version,ItemStock stock,UUID owner,long stamp) {
        /** Construct a complete snapshot.
         * @param version locked guard
         * @param stock full inventory and placements */
        State(long version,ItemStock stock) { this(version,stock,null,0); }

        /** Advance a confirmed write.
         * @param next committed snapshot
         * @return advanced guard */
        State advance(ItemStock next) {
            long written=Math.incrementExact(version);
            return new State(written,next,owner,owner==null?0:written);
        }

        /** Revalidate a personal snapshot while another holder may have changed.
         * @param c transaction holding the ledger
         * @param locked current global guard
         * @return confirmed personal contents at the new guard or null if stale
         * @throws SQLException on read failure */
        State checked(Connection c,long locked) throws SQLException {
            if (owner==null || locked<version) return null;
            if (locked==version) return this;
            return StockVersions.current(c,owner)==stamp?new State(locked,stock,owner,stamp):null;
        }
    }

    /** @param c startup transaction
     * @param upgrade whether the schema is being introduced
     * @throws SQLException on partial data or import error */
    static void initialize(Connection c, boolean upgrade) throws SQLException {
        try (var sql = c.createStatement();
             var row = sql.executeQuery("SELECT version FROM game_world.item_state WHERE id=1")) {
            if (row.next()) return;
        }
        if (!upgrade) throw new SQLException("Bestandskopf fehlt", "JA005");
        try (var sql = c.createStatement();
             var row = sql.executeQuery("SELECT id FROM game_world.item_location")) {
            if (row.next()) throw new SQLException("Unvollständiger Bestand", "JA005");
        }
        long version = 0;
        ItemStock initial;
        try (var sql = c.createStatement();
             var row = sql.executeQuery("SELECT id,version,content FROM game_world.stock")) {
            if (row.next()) {
                version = row.getLong(2);
                initial = CatalogStore.decode(row.getString(3), ItemStock.class);
                if (row.getInt(1) != 1 || row.next()) throw new SQLException("Altbestand nicht eindeutig", "JA005");
            } else {
                var sites = new HashMap<String,ItemSpawn>();
                ItemSpawn.defaults().forEach((key, site) ->
                        sites.put(key, new ItemSpawn(site.typeId(), site.position(), 60L)));
                initial = ItemStock.fresh(sites);
            }
        }
        writePieces(c,Map.of(),initial.pieces());
        try (var sql = c.prepareStatement("INSERT INTO game_world.item_state VALUES(1,?,?)")) {
            sql.setLong(1, version);
            sql.setString(2, sites(initial));
            sql.executeUpdate();
        }
    }

    /** @param stock complete stock
     * @return placement metadata only
     * @throws SQLException on encoding error */
    private static String sites(ItemStock stock) throws SQLException {
        return CatalogStore.encode(new Sites(stock.spawns(), stock.vacant()));
    }

    /** Count every full materialisation at the common read boundary.
     * @param c transaction
     * @return consistent state, locked while loading
     * @throws SQLException on invalid placement, missing version or lost identity */
    static State load(Connection c) throws SQLException {
        return measured(c,true);
    }

    /** Track refresh costs for locked loads and optimistic arrivals alike.
     * @param c active transaction
     * @param lock true only for the existing locked load
     * @return complete snapshot or null for a racing change
     * @throws SQLException on invalid placement, missing version or lost identity */
    private static State measured(Connection c,boolean lock) throws SQLException {
        if (!StockReads.STORE.isBound()) return snapshot(c,lock);
        var metrics=StockReads.STORE.get();
        long startedFull=System.nanoTime();
        metrics.complete.increment();
        try { return snapshot(c,lock); }
        finally { metrics.loading.record(System.nanoTime()-startedFull); }
    }

    /** Read a committed view without waiting for a concurrently held ledger row.
     * @param c read transaction
     * @return consistent state, rechecking the guard after reading all pieces
     * @throws SQLException if concurrent changes prevent a coherent view */
    static State arrival(Connection c) throws SQLException {
        for (int attempt=0;attempt<3;attempt++) {
            var result=measured(c,false);
            if (result!=null) return result;
        }
        throw new SQLException("Bestand geändert","JA005");
    }

    /** Read stock under a write lock or verify two matching versions for a read-only entrant.
     * @param c active transaction
     * @param lock true only for the existing locked load
     * @return confirmed snapshot or null for a racing change
     * @throws SQLException on missing data or failed read */
    private static State snapshot(Connection c,boolean lock) throws SQLException {
        long version;
        Sites sites;
        try (var sql = c.createStatement();
             var row = sql.executeQuery("SELECT version,sites FROM game_world.item_state WHERE id=1"+(lock?" FOR UPDATE":""))) {
            if (!row.next()) throw new SQLException("Bestandskopf fehlt", "JA005");
            version = row.getLong(1);
            sites = CatalogStore.decode(row.getString(2), Sites.class);
        }
        var pieces=readPieces(c,null);
        if (!lock) {
            try (var sql=c.createStatement();
                 var row=sql.executeQuery("SELECT version FROM game_world.item_state WHERE id=1")) {
                if (!row.next()) throw new SQLException("Bestandskopf fehlt","JA005");
                if (row.getLong(1)!=version) return null;
            }
        }
        return new State(version,materialize(sites,pieces));
    }

    /** Read one owner including equipped, stored and nested pieces, without ground or spawn metadata.
     * @param c transaction holding the ledger
     * @param hero verified owner
     * @param version locked global guard
     * @return personal snapshot
     * @throws SQLException on invalid placement or storage failure */
    static State personal(Connection c,UUID hero,long version) throws SQLException {
        var stock=materialize(new Sites(Map.of(),Map.of()),readPieces(c,hero.toString()));
        return new State(version,stock,hero,StockVersions.current(c,hero));
    }

    /** Bring a complete projection up to date from changed holders, including deletions.
     * @param c reconciliation transaction
     * @param previous last full snapshot
     * @return current confirmed state
     * @throws SQLException on read failure or lost identity */
    static State refresh(Connection c,State previous) throws SQLException {
        long version=ItemActions.lockLedger(c);
        if (version<previous.version || previous.owner!=null)
            throw new SQLException("Bestandsversion rückläufig oder unvollständig","JA005");
        if (version==previous.version) return previous;
        var holders=StockVersions.changed(c,previous.version);
        var pieces=new HashMap<>(previous.stock.pieces());
        pieces.values().removeIf(item->holders.contains(StockVersions.holder(item)));
        for (var scope:holders) {
            for (var item:readPieces(c,scope).values())
                if (pieces.putIfAbsent(item.id(),item)!=null) throw new SQLException("Ort mehrdeutig","JA005");
        }
        var sites=new Sites(previous.stock.spawns(),previous.stock.vacant());
        if (holders.contains(StockVersions.GROUND)) {
            try (var sql=c.createStatement(); var row=sql.executeQuery("SELECT sites FROM game_world.item_state WHERE id=1")) {
                if (!row.next()) throw new SQLException("Bestandskopf fehlt","JA005");
                sites=CatalogStore.decode(row.getString(1),Sites.class);
            }
        }
        return new State(version,materialize(sites,pieces));
    }

    /** Validate relationships between rows, including slots and container links.
     * @param sites active spawns and deadlines
     * @param pieces individually decoded items
     * @return validated repository contents
     * @throws SQLException on an inconsistent persisted combination */
    private static ItemStock materialize(Sites sites,Map<String,ItemInstance> pieces) throws SQLException {
        try { return new ItemStock(sites.spawns,pieces,sites.vacant); }
        catch (IllegalArgumentException failure) { throw new SQLException("Bestand ungültig","JA005",failure); }
    }

    /** Decode only the rows covered by this read.
     * @param c transaction holding the ledger
     * @param scope ground or owner UUID, null for startup and explicit full reads
     * @return validated individual pieces
     * @throws SQLException on read failure or corrupted data */
    private static Map<String,ItemInstance> readPieces(Connection c,String scope) throws SQLException {
        var pieces=new HashMap<String,ItemInstance>();
        var catalogs=new HashMap<Long,Catalog>();
        boolean placed=scope!=null && scope.startsWith(StockVersions.GROUND+"/");
        boolean personal=scope!=null && !placed && !StockVersions.GROUND.equals(scope);
        String filter=scope==null?"":personal?"WHERE l.owner_id=?":placed?
                "WHERE l.owner_id IS NULL AND g.floor_level=?":"WHERE l.owner_id IS NULL AND g.floor_level IS NULL";
        try (var sql=c.prepareStatement("""
                     SELECT l.id,l.owner_id,l.equipped,l.x,l.y,l.spawn_id,b.edition,b.template,b.patch,m.units,m.traits,p.place_key,q.attributes,g.policy,g.floor_level
                     FROM game_world.item_location l JOIN game_world.binding b ON l.id=b.id
                     LEFT JOIN game_world.item_lot m ON l.id=m.id
                     LEFT JOIN game_world.item_place p ON l.id=p.id
                     LEFT JOIN game_world.item_craft q ON l.id=q.id
                     LEFT JOIN game_world.item_guard g ON l.id=g.id
                     """+filter)) {
            if (placed) sql.setString(1,scope.substring(StockVersions.GROUND.length()+1));
            if (personal) sql.setObject(1,UUID.fromString(scope));
            try (var rows=sql.executeQuery()) {
                while (rows.next()) {
                    String id = rows.getObject(1, UUID.class).toString();
                    UUID owner = rows.getObject(2, UUID.class);
                    long edition = rows.getLong(7);
                    String type = rows.getString(8);
                    if (!catalogs.containsKey(edition)) catalogs.put(edition, CatalogStore.load(c, edition));
                    var catalog = catalogs.get(edition);
                    var patch=CatalogStore.decode(rows.getString(9), Catalog.Patch.class);
                    catalog.verify(type,patch);
                    var quantity=rows.getObject(10,Integer.class);
                    var lot=quantity==null ? null : new de.jadventure.world.Packing.Lot(edition,quantity,rows.getString(11));
                    if (lot!=null && !patch.equals(Catalog.Patch.EMPTY))
                        throw new SQLException("Individualisierter Stapel","JA005");
                    if (catalog.content.templates().get(type).kind() != Catalog.Kind.ITEM)
                        throw new SQLException("Ungültige Vorlage", "JA005");
                    Point point = owner == null ? new Point(rows.getDouble(4), rows.getDouble(5)) : null;
                    var item=de.jadventure.world.ItemFactory.restore(UUID.fromString(id),type,point,rows.getString(6),
                            owner, rows.getBoolean(3),lot,rows.getString(12),
                            rows.getString(13)==null ? null : CatalogStore.decode(rows.getString(13),
                                    de.jadventure.world.Craft.State.class),
                            rows.getString(14)==null ? null : CatalogStore.decode(rows.getString(14),
                                    de.jadventure.world.Custody.Guard.class));
                    var floor=de.jadventure.world.Custody.floor(item);
                    if (!java.util.Objects.equals(rows.getString(15),floor==null?null:floor.level()))
                        throw new SQLException("Bodenort widersprüchlich","JA005");
                    pieces.put(id,item);
                }
            }
            return pieces;
        } catch (IllegalArgumentException failure) {
            throw new SQLException("Bestand ungültig", "JA005", failure);
        }
    }

    /** @param c transaction
     * @param old previous committed state
     * @param next proposed stock
     * @throws SQLException on concurrent change */
    static void update(Connection c, State old, ItemStock next) throws SQLException {
        boolean sitesChanged=!old.stock.spawns().equals(next.spawns()) || !old.stock.vacant().equals(next.vacant());
        if (old.owner!=null && (sitesChanged || !old.stock.spawns().isEmpty()
                || old.stock.pieces().values().stream().anyMatch(item->!old.owner.toString().equals(item.owner()))
                || next.pieces().values().stream().anyMatch(item->!old.owner.toString().equals(item.owner()))))
            throw new SQLException("Fremder Bestand","JA005");
        advance(c,old.version);
        var touched=writePieces(c,old.stock.pieces(),next.pieces());
        if (sitesChanged) {
            touched.add(StockVersions.GROUND);
            try (var sql=c.prepareStatement("UPDATE game_world.item_state SET sites=? WHERE id=1")) {
                sql.setString(1,sites(next));
                if (sql.executeUpdate()!=1) throw new SQLException("Bestandskopf fehlt","JA005");
            }
        }
        StockVersions.mark(c,Math.incrementExact(old.version),touched);
    }

    /** Fence a single global change before writing any rows.
     * @param c transaction owning the change
     * @param version expected inventory guard
     * @throws SQLException if a writer has intervened */
    static void advance(Connection c,long version) throws SQLException {
        try (var sql=c.prepareStatement("UPDATE game_world.item_state SET version=version+1 WHERE id=1 AND version=?")) {
            sql.setLong(1,version);
            if (sql.executeUpdate()!=1) throw new SQLException("Bestandskonflikt","JA004");
        }
    }

    /** @param c transaction
     * @param previous committed pieces
     * @param next target pieces
     * @return affected durable scopes
     * @throws SQLException if a reference cannot be preserved */
    private static java.util.Set<String> writePieces(Connection c, Map<String,ItemInstance> previous,
                                    Map<String,ItemInstance> next) throws SQLException {
        var touched=new java.util.HashSet<String>();
        try (var remove = c.prepareStatement("DELETE FROM game_world.item_location WHERE id=?");
             var retire = c.prepareStatement("DELETE FROM game_world.binding WHERE id=?");
             var advance = c.prepareStatement("UPDATE game_world.binding SET revision=revision+1 WHERE id=?");
             var change = c.prepareStatement("""
                     UPDATE game_world.binding SET edition=?,template=?,revision=revision+1 WHERE id=?
                     """);
             var bind = c.prepareStatement("INSERT INTO game_world.binding VALUES(?,?,?,?,0)");
             var place = c.prepareStatement("INSERT INTO game_world.item_location VALUES(?,?,?,?,?,?)")) {
            long edition = CatalogStore.current(c);
            var catalog = CatalogStore.load(c, edition);
            String empty = CatalogStore.encode(Catalog.Patch.EMPTY);
            for (var old : previous.values()) {
                var item = next.get(old.id());
                if (old.equals(item)) continue;
                touched.add(StockVersions.holder(old));
                var id = UUID.fromString(old.id());
                remove.setObject(1, id);
                if (remove.executeUpdate() != 1) throw new SQLException("Ort fehlt", "JA005");
                if (item == null) {
                    retire.setObject(1, id);
                    retire.executeUpdate();
                } else if (item.typeId().equals(old.typeId())) {
                    advance.setObject(1, id);
                    advance.executeUpdate();
                } else {
                    var binding = CatalogStore.binding(c, id);
                    catalog.verify(item.typeId(), binding.patch());
                    change.setLong(1, edition);
                    change.setString(2, item.typeId());
                    change.setObject(3, id);
                    change.executeUpdate();
                }
            }
            var guarded=new java.util.ArrayList<ItemInstance>();
            var variants=new java.util.ArrayList<ItemInstance>();
            var positions=new java.util.ArrayList<ItemInstance>();
            var lots=new java.util.ArrayList<ItemInstance>();
            for (var item : next.values()) {
                var old = previous.get(item.id());
                if (item.equals(old)) continue;
                touched.add(StockVersions.holder(item));
                var id = UUID.fromString(item.id());
                if (item.lot()!=null) {
                    if (old!=null && (old.lot()==null || item.lot().edition()!=old.lot().edition()
                            || !item.typeId().equals(old.typeId())))
                        throw new SQLException("Stapelversion","JA005");
                    lots.add(item);
                }
                if (old == null) {
                    long target=item.lot()==null ? edition : item.lot().edition();
                    (target==edition ? catalog : CatalogStore.load(c,target)).verify(item.typeId(), Catalog.Patch.EMPTY);
                    bind.setObject(1, id);
                    bind.setLong(2, target);
                    bind.setString(3, item.typeId());
                    bind.setString(4, empty);
                    bind.addBatch();
                }
                if (item.guard()!=null) guarded.add(item);
                if (item.craft()!=null) variants.add(item);
                if (item.place()!=null) positions.add(item);
                place.setObject(1, id);
                place.setObject(2, item.owner() == null ? null : UUID.fromString(item.owner()));
                place.setBoolean(3, item.equipped());
                place.setObject(4, item.position() == null ? null : item.position().x());
                place.setObject(5, item.position() == null ? null : item.position().y());
                place.setString(6, item.spawnId());
                place.addBatch();
            }
            bind.executeBatch();
            place.executeBatch();
            if (!guarded.isEmpty()) try (var insert=c.prepareStatement("INSERT INTO game_world.item_guard(id,policy,floor_level) VALUES(?,?,?)")) {
                for (var item:guarded) {
                    insert.setObject(1,UUID.fromString(item.id()));
                    insert.setString(2,CatalogStore.encode(item.guard()));
                    var floor=de.jadventure.world.Custody.floor(item);
                    insert.setString(3,floor==null?null:floor.level());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
            if (!variants.isEmpty()) try (var insert=c.prepareStatement("INSERT INTO game_world.item_craft VALUES(?,?)");
                    var account=c.prepareStatement("SELECT owner_id FROM game_world.hero WHERE id=?")) {
                for (var item:variants) {
                    var binding=item.craft().binding();
                    if (item.owner()!=null && binding.key()!=null
                            && binding.target()==de.jadventure.world.Craft.Target.ACCOUNT) {
                        account.setObject(1,UUID.fromString(item.owner()));
                        try (var rows=account.executeQuery()) {
                            if (!rows.next() || !binding.key().equals(rows.getObject(1,UUID.class)))
                                throw new IllegalArgumentException("Kontobindung");
                        }
                    }
                    insert.setObject(1,UUID.fromString(item.id()));
                    insert.setString(2,CatalogStore.encode(item.craft()));
                    insert.addBatch();
                }
                insert.executeBatch();
            }
            if (!positions.isEmpty()) try (var insert=c.prepareStatement("INSERT INTO game_world.item_place VALUES(?,?)")) {
                for (var item:positions) {
                    insert.setObject(1,UUID.fromString(item.id()));
                    insert.setString(2,item.place());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
            // The original schema 13 import predates the material table and has no lots.
            if (!lots.isEmpty()) try (var insert=c.prepareStatement("INSERT INTO game_world.item_lot VALUES(?,?,?)")) {
                for (var item:lots) {
                    insert.setObject(1,UUID.fromString(item.id()));
                    insert.setInt(2,item.units());
                    insert.setString(3,item.lot().properties());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
        }
        return touched;
    }
}
