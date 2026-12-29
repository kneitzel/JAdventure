package org.jadv.server.cluster;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jadv.server.ZoneFixture;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.Targets;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.config.StoreProfiles;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the storage boundary in one JVM without simulating a database connection. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class StorageProbe {
    /** Verify safe configuration output including file values, overrides and defaults.
     * @param fixture private deployment
     * @param root isolated test directory
     * @throws Exception on missing origin information or unmasked credentials */
    public static void describe(ZoneFixture fixture,java.nio.file.Path root) throws Exception {
        var config=new HashMap<>(fixture.meadow.getValues());
        config.remove("JADV_POOL_BUDGET");
        config.remove("JADV_TARGET_DEFAULT");
        var file=java.nio.file.Files.writeString(root.resolve("server.conf"),
                "JADV_CONFIG_VERSION=1\nJADV_TARGET_LEVELS=grenzland=db2\n");
        config.put("JADV_CONFIG",file.toString());
        config.put("JADV_TARGET_INSTANCES","grenzland/public=db1");
        var output=new java.io.ByteArrayOutputStream();
        try (var printer=new java.io.PrintStream(output,true,java.nio.charset.StandardCharsets.UTF_8)) {
            new ServerSettings(config).describe(printer);
        }
        String report=output.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(report.contains("JADV_POOL_BUDGET=36 (default)"));
        assertTrue(report.contains("JADV_TARGET_DEFAULT=db1 (default)"));
        assertTrue(report.contains("JADV_TARGET_LEVELS=grenzland=db2 (file)"));
        assertTrue(report.contains("JADV_TARGET_INSTANCES=grenzland/public=db1 (environment)"));
        for (String field:java.util.List.of("JADV_DB2_PASSWORD","JADV_DB2_USER","JADV_DB2_URL","JADV_DB_PASSWORD"))
            assertFalse(report.contains(config.get(field)));
        config.put("JADV_DB2_URL","invalid");
        assertTrue(assertThrows(IllegalArgumentException.class,()->new ServerSettings(config)).getMessage().contains("JADV_DB2_URL"));
    }

    /** Check simultaneous opening, conflicting targets and a pool shutdown with an active commit.
     * @param fixture already migrated stores
     * @throws Exception on profile or lifecycle failure */
    public static void pools(ZoneFixture fixture) throws Exception {
        var config=new HashMap<>(fixture.meadow.getValues());
        config.put("JADV_POOL_BUDGET","7");
        assertThrows(IllegalArgumentException.class,()->new ServerSettings(config));
        config.put("JADV_POOL_BUDGET","8");
        config.put("JADV_TARGET_DEFAULT","db2");
        config.put("JADV_TARGET_LEVELS","grenzland=db1");
        config.put("JADV_TARGET_INSTANCES","grenzland/public=db2");
        var db=new Database(config,false);
        db.retain();
        var targets=new Targets(db);
        try (targets;var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            assertEquals(StoreProfiles.DatabaseId.DB2,db.getSettings().getPlacements().initial("drachenwiese","public"));
            assertEquals(StoreProfiles.DatabaseId.DB1,db.getSettings().getPlacements().initial("grenzland","other"));
            assertEquals(StoreProfiles.DatabaseId.DB2,db.getSettings().getPlacements().initial("grenzland","public"));
            assertSame(db,targets.game(StoreProfiles.DatabaseId.DB1));
            assertSame(db,targets.registry());
            assertThrows(SQLException.class,()->Targets.stored("db3"));
            var gate=new java.util.concurrent.CyclicBarrier(12);
            var results=new ArrayList<java.util.concurrent.Future<Database>>();
            for (int i=0;i<12;i++) results.add(pool.submit(()->{
                gate.await(3,TimeUnit.SECONDS);
                return targets.game(StoreProfiles.DatabaseId.DB2);
            }));
            var other=results.getFirst().get(6,TimeUnit.SECONDS);
            assertNotSame(db,other);
            for (var result:results) assertSame(other,result.get(6,TimeUnit.SECONDS));
            var held=new CountDownLatch(1);
            var finish=new CountDownLatch(1);
            var user=pool.submit(()->other.control(c->{
                try (var sql=c.createStatement()) {
                    try (var r=sql.executeQuery("SELECT current_database()")) {
                        assertTrue(r.next());
                        assertEquals("zone_catalogue",r.getString(1));
                    }
                    held.countDown();
                    try { assertTrue(finish.await(5,TimeUnit.SECONDS)); }
                    catch (InterruptedException stopped) { throw new SQLException(stopped); }
                    try (var r=sql.executeQuery("SELECT current_database()")) {
                        assertTrue(r.next());
                        return r.getString(1);
                    }
                }
            }));
            try {
                assertTrue(held.await(3,TimeUnit.SECONDS));
                db.control(c->{
                    try (var sql=c.createStatement();var r=sql.executeQuery("SELECT current_database()")) {
                        assertTrue(r.next());
                        assertEquals("jadv_test",r.getString(1));
                    }
                    return null;
                });
                var closing=pool.submit(targets::close);
                assertThrows(java.util.concurrent.TimeoutException.class,()->closing.get(150,TimeUnit.MILLISECONDS));
                finish.countDown();
                assertEquals("zone_catalogue",user.get(3,TimeUnit.SECONDS));
                closing.get(3,TimeUnit.SECONDS);
                assertThrows(SQLException.class,()->other.control(c->null));
                assertThrows(IllegalStateException.class,()->targets.game(StoreProfiles.DatabaseId.DB2));
                assertTrue(db.pooled());
            } finally { finish.countDown(); }
        } finally { db.release(); }
    }

    /** Exercise two public stores and an independent copy of the meadow template in one process.
     * @param fixture installed and moved deployment
     * @throws Exception on profile, data or ownership failure */
    public static void three(ZoneFixture fixture) throws Exception {
        var db=new Database(fixture.meadow,false);
        db.retain();
        try (var registry=new Registry(db,NodeSettings.read(db.getSettings()))) {
            var routes=registry.assignments(db);
            var a=registry.area(registry.mapping(routes.get("drachenwiese")));
            var b=registry.area(registry.mapping(routes.get("grenzland")));
            var c=registry.area(registry.mapping(routes.get("drachenwiese/west")));
            assertSame(a.db(),c.db());
            assertNotSame(a.db(),b.db());
            assertNotEquals(a.mapping().instance(),c.mapping().instance());
            var aa=a.db().control(a::read);
            var bb=b.db().control(b::read);
            var cc=c.db().control(c::read);
            assertEquals(aa.payload(),cc.payload());
            assertNotEquals(aa.digest(),cc.digest());
            assertNotEquals(aa.payload(),bb.payload());
            var old=new AreaStore(db,AreaStore.Mapping.read(b.mapping().zone(),b.mapping().instance(),2,
                    "db1",a.mapping().identity()));
            assertThrows(SQLException.class,()->db.control(old::read));
            assertThrows(SQLException.class,()->registry.reserve(old.mapping()));
            var east=registry.area(registry.mapping(routes.get("grenzland/east")));
            var oldWest=owner(c,false);
            var oldEast=owner(east,false);
            var active=fixture.launch(fixture.meadow,true);
            try {
                stale(c,oldWest);
                stale(east,oldEast);
            } finally { ZoneFixture.stop(active); }
        } finally { db.release(); }
    }

    /** Read actual activation state on either side of the process boundary.
     * @param area selected instance
     * @param running whether the remote writer must be live
     * @return the term and full activation as stored at that destination
     * @throws SQLException on access failure */
    private static Registry.Owner owner(AreaStore area,boolean running) throws SQLException {
        return area.db().control(c->{
            try (var q=c.prepareStatement("""
                    SELECT server,boot,activation,term,revision,deadline>clock_timestamp() FROM zone_data.area WHERE instance=?
                    """)) {
                q.setObject(1,area.mapping().instance());
                try (var r=q.executeQuery()) {
                    assertTrue(r.next());
                    assertEquals(running,r.getBoolean(6));
                    assertTrue(r.getLong(4)>0);
                    return new Registry.Owner(area.mapping().instance(),r.getObject(1,UUID.class),r.getObject(2,UUID.class),
                            r.getObject(3,UUID.class),r.getLong(4),r.getLong(5));
                }
            }
        });
    }

    /** Verify the previous activation cannot update the actual content row.
     * @param area registered simulation
     * @param previous actual owner from the preceding process
     * @throws SQLException on stale or lost writes */
    private static void stale(AreaStore area,Registry.Owner previous) throws SQLException {
        var current=owner(area,true);
        assertTrue(previous.term()<current.term());
        assertNotEquals(previous.boot(),current.boot());
        var oldRevision=new Registry.Owner(current.instance(),current.server(),current.boot(),current.activation(),
                current.term(),current.revision()-1);
        var before=area.db().control(area::read);
        var oldTerm=new Registry.Owner(current.instance(),current.server(),current.boot(),current.activation(),
                previous.term(),current.revision());
        for (var rejected:java.util.List.of(previous,oldTerm,oldRevision)) {
            var clock=new LeaseClock(System::nanoTime,System::currentTimeMillis);
            clock.loading(clock.sample());
            var guard=new ZoneFence(area.db(),rejected,clock,area.mapping().zone()).content(area.db());
            assertEquals("JA207",assertThrows(SQLException.class,()->area.atRevision(rejected.revision()).load(guard)).getSQLState());
            assertFalse(clock.valid());
            assertEquals(before,area.db().control(area::read));
            assertEquals(current,owner(area,true));
        }
    }
}
