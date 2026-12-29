package org.jadv.server.adapter.jdbc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.VisitClock;
import org.jadv.server.content.projection.AuthoredLootH2Test;
import org.jadv.server.content.release.WorldContentImport;
import org.jadv.server.content.release.WorldContentStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Repeat the ordinary M1 scenario across a Compose recreation and a separately restored PostgreSQL database. */
@Tag("JADV-171") @Tag("JADV-182") @Tag("JADV-202")
@EnabledIfEnvironmentVariable(named="JADV_TEST_COMPOSE_HANDOFF",matches=".+")
final class AuthoredPostgresContinuityTest {
    @TempDir Path temp;

    @Test
    void retainedQuestAndPersonalEscrowSurviveRecreationAndRestore() throws Exception {
        var handoff=privatePath(required("JADV_TEST_COMPOSE_HANDOFF"),"rwx------");
        assertTrue(Files.isDirectory(handoff));
        var seedReady=handoff.resolve("seed-ready");
        var resumeReady=handoff.resolve("resume-ready");
        assertFalse(Files.exists(seedReady) || Files.exists(resumeReady),"Compose handoff must be unused.");
        String source=required("JADV_TEST_COMPOSE_SOURCE_URL");
        String restore=required("JADV_TEST_COMPOSE_RESTORE_URL");
        assertNotEquals(source,restore,"The snapshot must be restored in a separate test database.");
        String user=required("JADV_TEST_COMPOSE_USER");
        String profile=System.getenv().getOrDefault("JADV_TEST_COMPOSE_PROFILE","test");
        assertTrue(profile.equals("normal") || profile.equals("test"),"Select an isolated normal or prepared test profile.");
        boolean prepared=profile.equals("test");
        String sourcePasswordFile=required("JADV_TEST_COMPOSE_PASSWORD_FILE");
        String restorePasswordFile=System.getenv().getOrDefault("JADV_TEST_COMPOSE_RESTORE_PASSWORD_FILE",sourcePasswordFile);
        var expected=BundledWorldFixture.snapshot(temp.resolve("expected")).edition().fingerprint();
        var clock=new VisitClock(System.currentTimeMillis());

        AuthoredLootH2Test.Continuity state;
        UUID seedBoot;
        try (var game=start(database(source,user,sourcePasswordFile,prepared),clock,expected,true)) {
            state=AuthoredLootH2Test.seedContinuity(game);
            seedBoot=boot(game.database);
        }
        Files.createFile(seedReady);
        System.out.printf("COMPOSE_CONTINUITY_SEED edition=%s ordinary=2 ears=5 pickupReceipts=3 openBuyback=1%n",expected);
        awaitResume(resumeReady);

        var original=database(source,user,sourcePasswordFile,prepared);
        var recovered=database(restore,user,restorePasswordFile,prepared);
        UUID originalBoot=boot(original);
        UUID restoredBoot=boot(recovered);
        assertNotEquals(seedBoot,originalBoot,"The original Compose server must have started again.");
        assertNotEquals(seedBoot,restoredBoot,"The restored Compose server must have started.");
        assertNotEquals(originalBoot,restoredBoot,"Both targets need independent running generations.");
        clock=new VisitClock(System.currentTimeMillis());
        AuthoredLootH2Test.ContinuityBodies originalBodies;
        try (var game=start(original,clock,expected,false)) {
            originalBodies=AuthoredLootH2Test.resumeContinuity(game,state);
        }
        System.out.printf("COMPOSE_CONTINUITY_RECREATED edition=%s samePosition=true ears=5 pickupReceipts=3 saleReceipt=original escrow=identical buyback=paid-once npc=renewed%n",expected);
        try (var game=start(recovered,clock,expected,false)) {
            var bodies=AuthoredLootH2Test.resumeContinuity(game,state);
            assertNotEquals(originalBodies.cook(),bodies.cook());
            assertNotEquals(originalBodies.merchant(),bodies.merchant());
        }
        System.out.printf("COMPOSE_CONTINUITY_RESTORED edition=%s samePosition=true ears=5 pickupReceipts=3 saleReceipt=original escrow=identical buyback=paid-once npc=renewed%n",expected);
    }

    private static Database database(String url,String user,String passwordFile,boolean prepared) throws Exception {
        assertTrue(url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[1-9][0-9]{0,4}/[a-z][a-z0-9_]*"),
                "A dedicated loopback PostgreSQL address is required.");
        var file=privatePath(passwordFile,"rw-------");
        String password=Files.readString(file).strip();
        assertFalse(password.isBlank(),"The isolated PostgreSQL password file was empty.");
        var settings=new HashMap<>(Map.of("JADV_MODE","STANDALONE","JADV_ACCOUNT_LEVEL","jadventure",
                "JADV_DB_PROFILE","postgresql","JADV_DB_URL",url,"JADV_DB_USER",user,"JADV_DB_PASSWORD",password));
        if (prepared) settings.put("JADV_LOCAL_TEST","1");
        return new Database(settings,false);
    }

    private static AuthoredLootH2Test.World start(Database database,VisitClock clock,String expected,boolean seed) throws Exception {
        try {
            database.verify(true,true);
            TestStore.verifyMode(database);
            assertEquals(expected,database.transaction(WorldContentStore::activeFingerprint));
            WorldContentImport.runtime(database);
            database.retain();
            // The same server lock prevents the fixture and a Compose game writer from running together.
            database.allowStart();
            if (seed) requireUnused(database);
            return new AuthoredLootH2Test.World(database,clock);
        } catch (Exception | Error failure) {
            database.release();
            throw failure;
        }
    }

    private static void requireUnused(Database database) throws Exception {
        database.transaction(connection->{
            try (var query=connection.createStatement()) {
                try (var rows=query.executeQuery("SELECT 1 FROM game_world.hero FETCH FIRST ROW ONLY")) {
                    assertFalse(rows.next(),"The fixture requires an unused Compose world.");
                }
                if (!database.getSettings().getValues().containsKey("JADV_LOCAL_TEST")) {
                    try (var rows=query.executeQuery("SELECT login,active,admin FROM accounts.account")) {
                        assertTrue(rows.next() && "admin".equals(rows.getString(1)) && rows.getBoolean(2) && rows.getBoolean(3)
                                && !rows.next(),"The normal Compose fixture requires exactly its original bootstrap administrator.");
                    }
                }
            }
            return null;
        });
    }

    private static UUID boot(Database database) throws Exception {
        return database.transaction(connection->{
            try (var query=connection.createStatement();var row=query.executeQuery("SELECT boot FROM accounts.standalone WHERE id=1")) {
                assertTrue(row.next(),"A PostgreSQL standalone generation is required.");
                return row.getObject(1,UUID.class);
            }
        });
    }

    private static Path privatePath(String value,String permissions) throws Exception {
        var path=Path.of(value).toRealPath();
        assertEquals(PosixFilePermissions.fromString(permissions),Files.getPosixFilePermissions(path),
                "Only the owner may access the Compose test handoff and credentials.");
        return path;
    }

    private static String required(String setting) {
        String value=System.getenv(setting);
        assertTrue(value!=null && !value.isBlank(),"Missing " + setting);
        return value;
    }

    private static void awaitResume(Path marker) throws InterruptedException {
        long deadline=System.nanoTime()+Duration.ofMinutes(10).toNanos();
        while (!Files.isRegularFile(marker) && System.nanoTime()<deadline) Thread.sleep(200);
        assertTrue(Files.isRegularFile(marker),"Compose did not complete recreation and restore.");
    }
}
