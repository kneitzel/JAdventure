// JADV-41 JADV-43 JADV-67 · P62
package org.jadv.server.adapter.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jadv.server.ProbeTasks;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises both real drivers with the same transaction sequence. */
public final class PoolProbe {
    /** Test helper only. */
    private PoolProbe() {}

    /**
     * @param db configured store
     * @param query single integer query
     * @return first column
     * @throws SQLException on database failure
     */
    private static int scalar(Database db,String query) throws SQLException {
        return db.transaction(c->{
            try (var statement=c.createStatement();var rows=statement.executeQuery(query)) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        });
    }

    /**
     * @param db database service
     * @return elapsed nanoseconds for 80 commits after warmup
     * @throws SQLException on database failure
     */
    private static long measure(Database db) throws SQLException {
        for (int i=0;i<8;i++) assertEquals(1,scalar(db,"SELECT 1"));
        long start=System.nanoTime();
        for (int i=0;i<80;i++) assertEquals(1,scalar(db,"SELECT 1"));
        return System.nanoTime()-start;
    }

    /**
     * @param settings freshly migrated isolated database
     * @throws Exception on test or transaction failure
     */
    public static void exercise(Map<String,String> settings) throws Exception {
        var options=new HashMap<>(settings);
        options.put("JADV_DB_POOL_SIZE","0");
        assertThrows(IllegalArgumentException.class,()->new Database(options));
        options.put("JADV_DB_POOL_SIZE","33");
        assertThrows(IllegalArgumentException.class,()->new Database(options));
        options.put("JADV_DB_POOL_SIZE","2");
        var db=new Database(options);
        String profile=options.get("JADV_DB_PROFILE");
        String identity=profile.equals("h2")?"SELECT SESSION_ID()":"SELECT pg_backend_pid()";
        db.retain();
        try {
            db.retain();
            int first=scalar(db,identity);
            assertEquals(first,scalar(db,identity));
            long direct=measure(new Database(options));
            long pooled=measure(db);
            System.out.printf(java.util.Locale.ROOT,"P62 %s 80 commits direct=%.3f ms pooled=%.3f ms%n",
                    profile,direct/1e6,pooled/1e6);
            db.transaction(c->{
                assertFalse(c.getAutoCommit());
                try (var sql=c.createStatement()) { sql.execute("CREATE TABLE game_world.pool_probe(n INT)"); }
                return null;
            });
            assertThrows(IllegalStateException.class,()->db.transaction(c->{
                c.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
                try (var sql=c.createStatement()) { sql.executeUpdate("INSERT INTO game_world.pool_probe VALUES(1)"); }
                throw new IllegalStateException("force rollback");
            }));
            assertEquals(0,scalar(db,"SELECT COUNT(*) FROM game_world.pool_probe"));
            db.transaction(c->{
                assertEquals(Connection.TRANSACTION_READ_COMMITTED,c.getTransactionIsolation());
                return null;
            });
            var ready=new CountDownLatch(2);
            var release=new CountDownLatch(1);
            try (var workers=new ProbeTasks()) {
                java.util.concurrent.Callable<Integer> occupy=()->db.transaction(c->{
                    try (var sql=c.createStatement();var rows=sql.executeQuery(identity)) {
                        assertTrue(rows.next());
                        ready.countDown();
                        try { assertTrue(release.await(10,TimeUnit.SECONDS)); }
                        catch (InterruptedException stopped) { throw new SQLException(stopped); }
                        return rows.getInt(1);
                    }
                });
                var one=workers.submit(occupy);
                var two=workers.submit(occupy);
                try {
                    assertTrue(ready.await(5,TimeUnit.SECONDS));
                    assertTrue(db.report().contains("Pool 2 frei 0 Maximum 2"));
                    long start=System.nanoTime();
                    assertThrows(SQLTransientConnectionException.class,()->scalar(db,identity));
                    long elapsed=System.nanoTime()-start;
                    assertTrue(elapsed>=1_500_000_000L && elapsed<6_000_000_000L);
                } finally { release.countDown(); }
                assertNotEquals(workers.read(one),workers.read(two));
            }
            assertEquals(1,scalar(db,"SELECT 1"));
            db.transaction(c->{
                try (var sql=c.createStatement()) { sql.execute("DROP TABLE game_world.pool_probe"); }
                return null;
            });
        } finally {
            db.release();
            db.release();
        }
        assertEquals("08003",assertThrows(SQLException.class,()->scalar(db,identity)).getSQLState());
        assertEquals(1,scalar(new Database(options),"SELECT 1"));
    }
}
