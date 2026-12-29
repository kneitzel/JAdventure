// JADV-65 · P59
package org.jadv.server;

import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.reward.Rewards;

/** Creates only fresh disposable load or market stores under the test runner's temporary directory. */
public final class LoadSeed {
    /** Test launcher only. */
    private LoadSeed() {}

    /**
     * @param args unused
     * @throws Exception on test setup failure
     */
    public static void main(String[] args) throws Exception {
        var temp=Path.of(System.getenv("JADV_TEST_SYNC")).toRealPath();
        if (!temp.getFileName().toString().startsWith("jadv-ui-")
                || !temp.getParent().equals(Path.of("/tmp").toRealPath()) || Files.exists(temp.resolve("seed.mv.db"),java.nio.file.LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Fresh test directory required");
        var env=System.getenv();
        String port=env.get("JADV_TEST_PG_PORT");
        boolean pg="postgresql".equals(env.get("JADV_DB_PROFILE"));
        if (pg && (port==null || !port.matches("[0-9]+") ||
                !("jdbc:postgresql://127.0.0.1:"+port+"/jadv_test").equals(env.get("JADV_DB_URL"))))
            throw new IllegalArgumentException("Dedicated cluster required");
        if (pg) disposable(env,true);
        boolean market="yes".equals(env.get("JADV_TEST_COUNTERS"));
        var db=new Database(pg?env:java.util.Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("seed").toString(),
                "JADV_ACCOUNT_LEVEL",market?"drachenwiese":"grenzland"));
        db.initialize();
        db.retain();
        try {
            var accounts=new Accounts(db);
            String secret=System.getenv("JADV_TEST_SECRET");
            accounts.create("LoadAdmin",secret,false,true,false);
            if (market) {
                for (String name:java.util.List.of("Nord","Sued")) {
                    var account=accounts.create(name,secret,false,false,false);
                    var hero=accounts.getHeroes().create(account.id(),name,"human","paladin").id();
                    db.transaction(c->Rewards.money(c,hero,2000));
                }
                return;
            }
            boolean remote=java.util.Set.of("shared","split").contains(env.getOrDefault("JADV_TEST_LAYOUT","single"));
            if (remote) accounts.create("LoadWest",secret,false,true,false);
            int population="yes".equals(env.get("JADV_TEST_PRESSURE"))?104:100;
            for (int i=0;i<population;i++) {
                String name="Guest"+i;
                var account=accounts.create(name,secret,false,false,i==1 || i==2);
                var hero=accounts.getHeroes().create(account.id(),name,"human","paladin").id();
                if (remote || "yes".equals(env.get("JADV_TEST_EXERCISE")))
                    db.transaction(c->Rewards.money(c,hero,10000));
            }
            var store=accounts.getPossessions();
            var initial=store.load();
            var items=new LinkedHashMap<>(initial.pieces());
            for (int i=0;items.size()<10_000;i++) {
                String id=new UUID(1,i).toString();
                var point=i<8?new Point(10+i*2,16):new Point(100.5+39*(i%100),100.5+39*(i/100));
                items.put(id,new ItemInstance(id,"legs",point,null,null,false));
            }
            if (!store.commit(new ItemStock(initial.spawns(),items,initial.vacant()),null,null))
                throw new AssertionError("Could not initialise items");
        } finally {
            db.release();
        }
    }

    /** Check the runner's cluster identity over the actual connection before any schema change.
     * @param env isolated test configuration
     * @param fresh require an empty application database
     * @throws java.sql.SQLException if the cluster cannot be verified */
    public static void disposable(java.util.Map<String,String> env,boolean fresh) throws java.sql.SQLException {
        String marker=env.get("JADV_TEST_PG_CLUSTER");
        if (marker==null || !marker.matches("[0-9]+")) throw new IllegalArgumentException("Test cluster marker required");
        try (var c=java.sql.DriverManager.getConnection(env.get("JADV_DB_URL"),env.get("JADV_DB_USER"),env.get("JADV_DB_PASSWORD"));
             var sql=c.createStatement()) {
            c.setReadOnly(true);
            try (var row=sql.executeQuery("SELECT system_identifier::text FROM pg_control_system()")) {
                if (!row.next() || !marker.equals(row.getString(1))) throw new IllegalArgumentException("Wrong test cluster");
            }
            if (fresh) try (var row=sql.executeQuery("""
                    SELECT 1 FROM pg_namespace WHERE nspname NOT IN ('public','information_schema') AND LEFT(nspname,3)<>'pg_'
                    UNION ALL SELECT 1 FROM pg_largeobject_metadata
                    UNION ALL SELECT 1 FROM pg_event_trigger
                    UNION ALL SELECT 1 FROM pg_publication
                    UNION ALL SELECT 1 FROM pg_class WHERE relnamespace='public'::regnamespace
                    UNION ALL SELECT 1 FROM pg_depend WHERE refclassid='pg_namespace'::regclass
                        AND refobjid='public'::regnamespace
                    """)) {
                if (row.next()) throw new IllegalArgumentException("Empty database required");
            }
        }
    }
}
