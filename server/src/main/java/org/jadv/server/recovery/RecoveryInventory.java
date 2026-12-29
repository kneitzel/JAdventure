package org.jadv.server.recovery;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.schema.ZoneSchema;
import org.jadv.server.cluster.AreaStore;
import org.jadv.server.cluster.Registry;
import org.jadv.server.cluster.ZoneFence;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.operations.Maintenance;
import org.jadv.server.operations.Orders;

/** Compare the logical deployment as well as the bytes of each offline copy.
 * @param booking shared game store
 * @param registry directory, absent in standalone deployments */
public record RecoveryInventory(Database booking,Registry registry) {
    /** Reject open delivery, duplicate custody and unconfirmed administrative effects.
     * @param c booking connection
     * @throws SQLException on conflicting or missing evidence */
    public static void settled(Connection c) throws SQLException {
        empty(c,"SELECT 1 FROM accounts.operation WHERE outcome='AUSSTEHEND'");
        empty(c,"""
                SELECT 1 FROM game_world.cart_delivery d
                LEFT JOIN game_world.cart_terms t USING(hero_id,request_id)
                LEFT JOIN game_world.cart_received r USING(hero_id,request_id)
                WHERE d.state<>'DONE' OR t.payload IS NULL OR r.payload IS NULL OR r.payload<>d.payload OR t.payload<>d.payload
                """);
        empty(c,"""
                SELECT piece FROM (
                    SELECT id AS piece FROM game_world.item_location
                    UNION ALL SELECT piece FROM game_world.claim
                    UNION ALL SELECT piece FROM game_world.buyback
                ) custody GROUP BY piece HAVING COUNT(*)>1
                """);
        empty(c,"SELECT 1 FROM game_world.wallet WHERE balance<0");
        ItemLedger.arrival(c);
    }

    /** Decode and cross-check each actual receipt, including its personally scoped request key.
     * Legacy actions without a receipt do not grant any new result.
     * @param c offline connection
     * @throws SQLException on missing or inconsistent effects */
    private void receipts(Connection c) throws SQLException {
        try (var sql=c.createStatement()) {
            sql.setFetchSize(256);
            try (var rows=sql.executeQuery("SELECT hero_id,request_id FROM game_world.item_receipt")) {
                while (rows.next()) {
                    if (ItemActions.find(c,rows.getObject(1,UUID.class),rows.getString(2))==null) throw Registry.stale();
                }
            }
        }
        if (registry!=null) empty(c,"""
                SELECT 1 FROM zone_store.passage p
                LEFT JOIN game_world.journey j ON j.hero_id=p.hero AND j.request_id=p.request
                LEFT JOIN game_world.hero h ON h.id=p.hero
                WHERE j.hero_id IS NULL OR h.owner_id IS DISTINCT FROM p.account OR p.origin<>j.source_level
                  OR p.destination<>j.target_level OR j.fare<0
                """);
    }

    /** Require positive evidence for every activation, including those without online visitors.
     * @param c booking connection
     * @param barrier announcement
     * @throws SQLException on a failed or missing confirmation */
    static void checkpoints(Connection c,Maintenance barrier) throws SQLException {
        try (var q=c.prepareStatement("""
                SELECT COUNT(*),COUNT(CASE WHEN state='GESICHERT' THEN 1 END)
                FROM accounts.shutdown_record WHERE plan=?
                """)) {
            q.setObject(1,barrier.plan());
            try (var r=q.executeQuery()) {
                if (!r.next() || r.getLong(1)==0 || r.getLong(1)!=r.getLong(2)) throw Registry.stale();
            }
        }
    }

    /** Collect totals, rule versions, custody and exact timer data without exposing individual records.
     * @param c booking connection
     * @return canonical table observations
     * @throws SQLException on unresolved receipts or missing data */
    private Map<String,String> game(Connection c) throws SQLException {
        var barrier=Maintenance.read(c,false);
        if (barrier.scope()!=Maintenance.Scope.DEPLOYMENT) throw Registry.stale();
        checkpoints(c,barrier);
        String installation;
        try (var q=c.prepareStatement("SELECT DISTINCT installation FROM accounts.shutdown_record WHERE plan=?")) {
            q.setObject(1,barrier.plan());
            try (var row=q.executeQuery()) {
                if (!row.next()) throw Registry.stale();
                installation=row.getString(1);
                if (installation==null) throw Registry.stale();
                if (row.next()) installation="mixed";
            }
        }
        receipts(c);
        settled(c);
        var values=new TreeMap<String,String>();
        values.put("plan",barrier.plan().toString());
        values.put("installation",installation);
        values.put("origin",barrier.origin());
        values.put("route",barrier.route());
        values.put("server",barrier.server()==null?"":barrier.server().toString());
        values.put("due",Long.toString(barrier.due()));
        values.put("maintenance.revision",Long.toString(barrier.revision()));
        values.put("configuration.revision",Long.toString(Orders.desired(c,false).revision()));
        values.put("catalog.revision",Long.toString(CatalogStore.current(c)));
        values.put("schema.accounts",scalar(c,"SELECT MAX(version) FROM accounts.schema_history"));
        values.put("balance",scalar(c,"SELECT COALESCE(SUM(balance),0) FROM game_world.wallet"));
        values.put("open","0");
        var metadata=c.getMetaData();
        String schema=metadata.storesUpperCaseIdentifiers()?"GAME_WORLD":"game_world";
        try (var tables=metadata.getTables(null,schema,"%",new String[]{"TABLE","BASE TABLE"})) {
            while (tables.next()) {
                String table=tables.getString("TABLE_NAME");
                if (!schema.equals(tables.getString("TABLE_SCHEM")) || !table.matches("[a-zA-Z_0-9]+")) throw Registry.stale();
                var keys=new TreeMap<Integer,String>();
                try (var columns=metadata.getPrimaryKeys(null,schema,table)) {
                    while (columns.next()) {
                        String column=columns.getString("COLUMN_NAME");
                        if (!column.matches("[a-zA-Z_0-9]+")) throw Registry.stale();
                        keys.put(columns.getInt("KEY_SEQ"),column);
                    }
                }
                if (keys.isEmpty()) throw Registry.stale();
                String key=table.toLowerCase(java.util.Locale.ROOT);
                values.put("ledger."+key,rows(c,"game_world."+key,String.join(",",keys.values())));
            }
        }
        for (String required:List.of("wallet","claim","buyback","item_location","item_receipt","journey","checkpoint_head","skill_state","victory"))
            if (!values.containsKey("ledger."+required)) throw Registry.stale();
        for (String table:List.of("account","preferences","policy")) values.put("accounts."+table,rows(c,"accounts."+table,"id"));
        if (registry!=null) {
            empty(c,"SELECT 1 FROM zone_store.passage WHERE status='PENDING' OR proof IS NOT NULL OR resume IS NOT NULL");
            empty(c,"SELECT 1 FROM zone_store.writer WHERE deadline>clock_timestamp()");
            values.put("passages",rows(c,"zone_store.passage","hero,request"));
            values.put("schema.store",scalar(c,"SELECT MAX(version) FROM zone_store.schema_history"));
        }
        return values;
    }

    /** Compare every row in stable primary-key order. Length-prefix each field, including SQL null.
     * @param c dedicated offline connection
     * @param table checked schema and table name
     * @param keys checked primary key list
     * @return count and ordered digest
     * @throws SQLException on incomplete reads */
    private static String rows(Connection c,String table,String keys) throws SQLException {
        var digest=RecoverySet.checksum();
        var size=java.nio.ByteBuffer.allocate(4);
        long count=0;
        try (var sql=c.createStatement()) {
            sql.setFetchSize(256);
            try (var r=sql.executeQuery("SELECT * FROM "+table+" ORDER BY "+keys)) {
                int columns=r.getMetaData().getColumnCount();
                while (r.next()) {
                    count++;
                    for (int i=1;i<=columns;i++) {
                        String text=r.getString(i);
                        var bytes=text==null?null:text.getBytes(StandardCharsets.UTF_8);
                        digest.update(size.clear().putInt(bytes==null?-1:bytes.length).array());
                        if (bytes!=null) digest.update(bytes);
                    }
                }
            }
        }
        return count+":"+HexFormat.of().formatHex(digest.digest());
    }

    /** Reject even one ambiguous result.
     * @param c inspected connection
     * @param query static assertion query
     * @throws SQLException on any row or query error */
    private static void empty(Connection c,String query) throws SQLException {
        try (var sql=c.createStatement();var row=sql.executeQuery(query)) {
            if (row.next()) throw Registry.stale();
        }
    }

    /** Read a mandatory scalar.
     * @param c inspected connection
     * @param query static scalar query
     * @return required value
     * @throws SQLException on missing data */
    private static String scalar(Connection c,String query) throws SQLException {
        try (var sql=c.createStatement();var row=sql.executeQuery(query)) {
            if (!row.next() || row.getString(1)==null) throw Registry.stale();
            return row.getString(1);
        }
    }

    /** Validate every enrolled target, including an unused secondary and the directory.
     * @param restored whether isolation has already advanced the ownership terms
     * @return complete logical evidence, with original term numbers
     * @throws SQLException on unsafe ownership, missing versions or contents */
    public Map<String,String> inspect(boolean restored) throws SQLException {
        booking.verify(true);
        var values=booking.control(this::game);
        if (restored) booking.control(c->{ empty(c,"SELECT 1 FROM accounts.standalone"); return null; });
        if (registry==null) return values;
        var assignments=registry.assignments(booking);
        booking.control(c->{ ZoneFence.verify(c,assignments); return null; });
        var terms=registry.getDirectory().control(c->{
            if (!scalar(c,"SELECT count(*) FROM zone_registry.profile").equals(Integer.toString(registry.getTargets().games().size())))
                throw Registry.stale();
            values.put("schema.registry",scalar(c,"SELECT MAX(version) FROM zone_registry.schema_history"));
            if (restored) {
                empty(c,"SELECT 1 FROM zone_registry.offer");
                empty(c,"SELECT 1 FROM zone_registry.zone WHERE activation IS NOT NULL OR boot IS NOT NULL OR reported IS NOT NULL");
            }
            return ZoneMove.stopped(c);
        });
        for (var id:registry.getTargets().games()) {
            var identity=registry.getDirectory().control(c->{
                try (var q=c.prepareStatement("SELECT identity FROM zone_registry.profile WHERE name=?")) {
                    q.setString(1,id.key());
                    try (var row=q.executeQuery()) {
                        if (!row.next()) throw Registry.stale();
                        return row.getObject(1,UUID.class);
                    }
                }
            });
            registry.getTargets().game(id).control(c->{
                ZoneSchema.DATA.verify(c);
                empty(c,"SELECT 1 FROM zone_data.area WHERE deadline>clock_timestamp()");
                if (restored) empty(c,"SELECT 1 FROM zone_data.area WHERE boot IS NOT NULL OR activation IS NOT NULL");
                if (!identity.toString().equals(scalar(c,"SELECT identity FROM zone_data.deployment WHERE id=1"))) throw Registry.stale();
                values.put("profile."+id.key(),identity.toString());
                values.put("schema."+id.key(),scalar(c,"SELECT MAX(version) FROM zone_data.schema_history"));
                return null;
            });
        }
        if (restored) booking.control(c->{
            empty(c,"SELECT 1 FROM zone_store.account_owner");
            empty(c,"SELECT 1 FROM zone_store.writer WHERE boot IS NOT NULL OR activation IS NOT NULL");
            return null;
        });
        for (var entry:assignments.entrySet()) {
            var mapping=registry.mapping(entry.getValue());
            var area=registry.area(mapping);
            var snapshot=area.db().control(area::read);
            long term=terms.get(entry.getValue());
            var markers=registry.getDirectory().control(c->{
                try (var q=c.prepareStatement("SELECT booking_term,data_term FROM zone_registry.zone WHERE instance=?")) {
                    q.setObject(1,entry.getValue());
                    try (var row=q.executeQuery()) {
                        if (!row.next() || row.getLong(1)!=term || row.getLong(2)>term) throw Registry.stale();
                        return new Registry.Markers(term,row.getLong(2));
                    }
                }
            });
            exact(booking,"zone_store.writer",mapping,markers.booking());
            exact(area.db(),"zone_data.area",mapping,markers.content());
            values.put("assignment."+entry.getKey(),entry.getValue()+":"+mapping.target()+":"+mapping.revision()+":"
                    +original(term,restored)+":"+original(markers.content(),restored)+":"+snapshot.loads()+":"+snapshot.digest());
        }
        return values;
    }

    /** Reconstruct the expected pre-isolation number for comparison.
     * @param term current counter
     * @param retired whether isolation has advanced this counter
     * @return original number
     * @throws SQLException on an invalid original number */
    private static long original(long term,boolean retired) throws SQLException {
        if (term<(retired?1:0)) throw Registry.stale();
        return retired?term-1:term;
    }

    /** Require the exact stopped mapping and its corresponding recorded ownership term.
     * @param db inspected member
     * @param table internal writer table
     * @param mapping current directory mapping
     * @param term last confirmed grant for this store
     * @throws SQLException if an apparently newer or older member would prevent startup */
    private static void exact(Database db,String table,AreaStore.Mapping mapping,long term) throws SQLException {
        db.control(c->{
            try (var q=c.prepareStatement("SELECT 1 FROM "+table+
                    " WHERE instance=? AND zone=? AND revision=? AND term=? AND deadline<=clock_timestamp()")) {
                q.setObject(1,mapping.instance());
                q.setString(2,mapping.zone());
                q.setLong(3,mapping.revision());
                q.setLong(4,term);
                try (var row=q.executeQuery()) { if (!row.next()) throw Registry.stale(); }
            }
            return null;
        });
    }

    /** Retire all authority inside the isolated copy. Partial completion is never eligible for release.
     * @throws SQLException on any incomplete reset */
    void retire() throws SQLException {
        booking.control(c->{
            try (var sql=c.createStatement()) { sql.executeUpdate("DELETE FROM accounts.standalone"); }
            return null;
        });
        if (registry==null) return;
        for (var id:registry.getTargets().games()) {
            registry.getTargets().game(id).control(c->{
                try (var sql=c.createStatement()) {
                    sql.executeUpdate("UPDATE zone_data.area SET boot=NULL,activation=NULL,term=term+1,deadline='-infinity'");
                }
                return null;
            });
        }
        booking.control(c->{
            try (var sql=c.createStatement()) {
                sql.executeUpdate("DELETE FROM accounts.starting");
                sql.executeUpdate("DELETE FROM zone_store.account_owner");
                sql.executeUpdate("UPDATE zone_store.writer SET boot=NULL,activation=NULL,term=term+1,deadline='-infinity'");
            }
            return null;
        });
        registry.getDirectory().control(c->{
            try (var sql=c.createStatement()) {
                sql.executeUpdate("DELETE FROM zone_registry.offer");
                sql.executeUpdate("""
                        UPDATE zone_registry.zone SET boot=NULL,activation=NULL,term=term+1,booking_term=term+1,data_term=data_term+1,
                        deadline='-infinity',reported=NULL,renewed=NULL,extended=NULL
                        """);
            }
            return null;
        });
    }
}
