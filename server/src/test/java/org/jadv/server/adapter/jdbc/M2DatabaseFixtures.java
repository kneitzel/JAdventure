package org.jadv.server.adapter.jdbc;

import de.jadventure.world.content.exchange.ContentPackage;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.release.WorldContentImport;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.preview.LocalTestSetup;
import org.jadv.server.recovery.StoreCopy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Test-only access to the disposable catalogues provisioned by the M2 Compose acceptance runner. */
public final class M2DatabaseFixtures {
    /** Unique catalog prefix assigned to one private Compose run. */
    private static final String PREFIX="JADV_TEST_M2_PG_PREFIX";
    /** Loopback port of the PostgreSQL container used by the acceptance runner. */
    private static final String PORT="JADV_TEST_M2_PG_PORT";
    /** Owner-only PostgreSQL application credential file, never a provisioning secret. */
    private static final String PASSWORD_FILE="JADV_TEST_M2_PG_PASSWORD_FILE";

    /** Utility class. */
    private M2DatabaseFixtures() {}

    /** @return whether the runner requested an actual cross-database comparison */
    public static boolean enabled() {
        var prefix=System.getenv(PREFIX);
        var port=System.getenv(PORT);
        var file=System.getenv(PASSWORD_FILE);
        if (prefix==null && port==null && file==null) return false;
        if (prefix==null || !prefix.matches("m2_[a-f0-9]{12}_") || port==null || !port.matches("[1-9][0-9]{0,4}")
                || Integer.parseInt(port)>65535 || file==null)
            throw new IllegalStateException("Select a complete disposable M2 database profile.");
        return true;
    }

    /**
     * @param scenario fixed suffix of the separately provisioned catalogue
     * @return configured PostgreSQL trial using the explicitly prepared test mode
     * @throws Exception if the owner-only file or configured catalogue cannot be used
     */
    public static Database catalog(String scenario) throws Exception {
        assertTrue(enabled());
        assertTrue(scenario.matches("[a-z_]{1,28}"));
        var file=Path.of(System.getenv(PASSWORD_FILE));
        assertTrue(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS));
        assertEquals(PosixFilePermissions.fromString("rw-------"),Files.getPosixFilePermissions(file));
        String password=Files.readString(file).strip();
        assertTrue(password.matches("[a-f0-9]{64}"),"Expected the private Compose application credential.");
        String name=System.getenv(PREFIX)+scenario;
        String address="jdbc:postgresql://127.0.0.1:"+System.getenv(PORT)+"/"+name;
        return new Database(Map.of("JADV_MODE","STANDALONE","JADV_ACCOUNT_LEVEL","jadventure","JADV_DB_PROFILE","postgresql",
                "JADV_DB_URL",address,"JADV_DB_USER","jadventure_app","JADV_DB_PASSWORD",password,ServerSettings.TEST_MODE,"1"),false);
    }

    /**
     * @param scenario independent copy of the clean accepted world
     * @param expected exact checked reference contents used by the companion H2 scenario
     * @return inspected unused, prepared PostgreSQL store
     * @throws Exception on wrong initial content or a previously used catalogue
     */
    public static Database prepared(String scenario,ContentPackage.Snapshot expected) throws Exception {
        var db=catalog(scenario);
        db.verify(true,true);
        TestStore.verifyMode(db);
        assertEquals(expected.edition().fingerprint(),db.transaction(WorldContentStore::activeFingerprint));
        db.transaction(connection->{
            try (var query=connection.createStatement()) {
                try (var row=query.executeQuery("SELECT current_database(),count(*) FROM accounts.account")) {
                    assertTrue(row.next());
                    assertEquals(System.getenv(PREFIX)+scenario,row.getString(1));
                    assertEquals(8,row.getInt(2));
                }
                try (var row=query.executeQuery("SELECT 1 FROM game_world.hero FETCH FIRST ROW ONLY")) {
                    assertFalse(row.next(),"A comparison catalogue must have no existing hero.");
                }
            }
            return null;
        });
        return db;
    }

    /**
     * @param scenario separate blank catalogue for a checked derivative fixture
     * @param initial exact first edition for this scenario
     * @param directory private local staging area for the fixture only
     * @throws Exception if the catalogue is occupied or first setup fails
     */
    public static void initialize(String scenario,ContentPackage.Snapshot initial,Path directory) throws Exception {
        var db=catalog(scenario);
        try {
            new StoreCopy("db1",db).requireEmpty();
            db.maintenance(db::migrate);
            var access=Files.createDirectory(directory.resolve("access"),
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            LocalTestSetup.prepare(db,access);
            Path packageRoot=directory.resolve("initial");
            ContentPackage.materialize(initial,packageRoot);
            WorldContentImport.run(db,"--import-world="+packageRoot);
            assertEquals(initial.edition().fingerprint(),db.transaction(WorldContentStore::activeFingerprint));
        } finally {
            db.release();
        }
    }
}
