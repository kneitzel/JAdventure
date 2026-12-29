package org.jadv.server.cluster;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.jadv.server.ZoneFixture;
import org.jadv.server.config.ServerSettings;

import static org.junit.jupiter.api.Assertions.*;

/** Independent cross-checks of the registry, content, item locations and booking receipts. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class MoveChecks {
    /** A checksum-valid older copy still has an obsolete writer. Neither activation nor staging may launder it.
     * @param f stopped fixture with a previously active frontier on db2
     * @param admin authenticated operator
     * @throws Exception on unguarded staging */
    public static void rollback(ZoneFixture f,ServerSettings admin) throws Exception {
        try (var c=ZoneFixture.connect(f.catalogue);var sql=c.createStatement()) {
            assertEquals(1,sql.executeUpdate("UPDATE zone_data.area SET term=term-1 WHERE zone='grenzland' AND term>0"));
            try { f.launch(admin,false,"--stage-zone=grenzland:3:db1"); }
            finally { assertEquals(1,sql.executeUpdate("UPDATE zone_data.area SET term=term+1 WHERE zone='grenzland'")); }
        }
        try (var c=ZoneFixture.connect(f.store);var sql=c.createStatement()) {
            assertEquals(1,sql.executeUpdate("UPDATE zone_store.writer SET term=term-1 WHERE zone='grenzland' AND term>0"));
            try { f.launch(admin,false,"--stage-zone=grenzland:3:db1"); }
            finally { assertEquals(1,sql.executeUpdate("UPDATE zone_store.writer SET term=term+1 WHERE zone='grenzland'")); }
        }
    }

    /** Reject a future writer revision and a complete intervening change of ownership before staging.
     * @param f stopped deployment
     * @param admin authenticated operator
     * @throws Exception on an unsafe barrier or missing interleaving */
    public static void preflight(ZoneFixture f,ServerSettings admin) throws Exception {
        String stage="--stage-zone=grenzland:1:db2";
        try (var c=ZoneFixture.connect(f.store);var sql=c.createStatement()) {
            assertEquals(1,sql.executeUpdate("UPDATE zone_store.writer SET revision=2 WHERE zone='grenzland'"));
            f.launch(admin,false,stage);
            assertEquals(1,sql.executeUpdate("UPDATE zone_store.writer SET revision=1 WHERE zone='grenzland'"));
            f.launch(f.frontier,true,"--check-ready");
        }
        try (var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             var c=ZoneFixture.connect(f.store);var sql=c.createStatement()) {
            c.setAutoCommit(false);
            sql.execute("LOCK TABLE zone_data.area IN ACCESS EXCLUSIVE MODE");
            var candidate=workers.submit(()->f.launch(admin,false,stage));
            try (var observer=f.administrator();var q=observer.createStatement()) {
                boolean waiting=false;
                for (int n=0;n<150 && !waiting;n++) {
                    try (var r=q.executeQuery("""
                            SELECT 1 FROM pg_stat_activity WHERE wait_event_type='Lock' AND query LIKE '%zone_data.area%'
                            """)) { waiting=r.next(); }
                    if (!waiting) Thread.sleep(50);
                }
                assertTrue(waiting);
                // Simulate the term increase left behind even after an intervening clean shutdown.
                assertEquals(1,q.executeUpdate("UPDATE zone_registry.zone SET term=term+1 WHERE zone='grenzland'"));
            } finally { c.rollback(); }
            candidate.get(12,TimeUnit.SECONDS);
            f.launch(f.frontier,true,"--check-ready");
        }
    }

    /** Require the operator to resolve an unsettled trip before starting any transfer.
     * @param f stopped fixture containing a completed crossing
     * @param admin operator settings
     * @throws Exception on wrong admission or failure to restore the test receipt */
    public static void outstanding(ZoneFixture f,ServerSettings admin) throws Exception {
        try (var c=ZoneFixture.connect(f.store);var sql=c.createStatement()) {
            assertEquals(1,sql.executeUpdate("""
                    UPDATE zone_store.passage SET status='PENDING' WHERE (hero,request)=(
                        SELECT hero,request FROM zone_store.passage WHERE status='ARRIVED' LIMIT 1)
                    """));
            try {
                f.launch(admin,false,"--stage-zone=grenzland:3:db1");
                f.launch(f.frontier,true,"--check-ready");
            } finally {
                assertEquals(1,sql.executeUpdate("UPDATE zone_store.passage SET status='ARRIVED' WHERE status='PENDING'"));
            }
        }
    }

    /** Collect database rows without exporting credentials.
     * @param f stopped deployment
     * @return canonical item locations, wallet balances and immutable journey receipts
     * @throws SQLException on missing tables or data */
    public static List<String> ledger(ZoneFixture f) throws SQLException {
        var result=new ArrayList<String>();
        try (var c=ZoneFixture.connect(f.store);var sql=c.createStatement()) {
            for (var table:List.of("item_location","wallet","journey")) {
                try (var rows=sql.executeQuery("SELECT row_to_json(t)::text FROM game_world."+table+" t ORDER BY 1")) {
                    assertTrue(rows.next());
                    do { result.add(rows.getString(1)); } while (rows.next());
                }
            }
        }
        return result;
    }

    /** Read the transferred columns independently of the production mapping.
     * @param profile expected store
     * @return complete frontier data
     * @throws SQLException on access failure */
    public static AreaStore.Snapshot snapshot(Map<String,String> profile) throws SQLException {
        try (var c=ZoneFixture.connect(profile);var sql=c.createStatement();
             var rows=sql.executeQuery("SELECT payload,loads,digest FROM zone_data.area WHERE zone='grenzland'")) {
            assertTrue(rows.next());
            var state=new AreaStore.Snapshot(rows.getString(1),rows.getLong(2),rows.getString(3));
            assertFalse(rows.next());
            return state;
        }
    }
}
