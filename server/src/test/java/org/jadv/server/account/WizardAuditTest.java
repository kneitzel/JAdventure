package org.jadv.server.account;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.LoadSeed;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;
import static org.junit.jupiter.api.Assertions.*;

/** Exercise the seven authoritative changes and their durable receipts without unrelated database checks. */
@Tag("JADV-60")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class WizardAuditTest {
    /** Use a fresh embedded store for the entire wizard scenario.
     * @param root isolated test profile
     * @throws Exception on storage failure
     */
    @Test void embedded(@TempDir Path root) throws Exception {
        audit(Map.of("JADV_DB_PROFILE", "h2", "JADV_DB_PATH", root.resolve("audit").toString()));
    }

    /** Verify the identity of the private disposable PostgreSQL cluster before writing.
     * @throws Exception on cluster, authentication or storage failure
     */
    @Test @EnabledIfEnvironmentVariable(named = "JADV_TEST_PG_PORT", matches = "[0-9]+")
    void postgresql() throws Exception {
        var settings = Map.of("JADV_DB_PROFILE", "postgresql", "JADV_DB_USER", "jadv",
                "JADV_DB_URL", "jdbc:postgresql://127.0.0.1:" + System.getenv("JADV_TEST_PG_PORT") + "/jadv_wizard_audit",
                "JADV_DB_PASSWORD", System.getenv("JADV_TEST_PG_PASSWORD"),
                "JADV_TEST_PG_CLUSTER", System.getenv("JADV_TEST_PG_CLUSTER"));
        LoadSeed.disposable(settings, true);
        audit(settings);
    }

    /** Validate every operation against both the live instance and the persisted audit.
     * @param settings independently checked test database settings
     * @throws Exception on storage or audit failure
     */
    private static void audit(Map<String, String> settings) throws Exception {
        var database = new Database(settings);
        assertTrue(database.initialize());
        database.retain();
        try {
            var accounts = new Accounts(database);
            String secret = "Wegwerf-Kennwort-17";
            var wizard = accounts.create("Guide", secret, false, false, true);
            var player = accounts.create("Visitor", secret, false, false, false);
            accounts.create("Auditor", secret, false, true, false);
            var guide = accounts.getHeroes().create(wizard.id(), "Berta", "human");
            var visitor = accounts.getHeroes().create(player.id(), "Falk", "human");
            var initial = accounts.getPossessions().load();
            var sword = initial.pieces().values().stream().filter(piece -> "meadow-sword".equals(piece.spawnId()))
                    .findFirst().orElseThrow();
            assertTrue(accounts.getPossessions().commit(initial.take(sword, visitor.id().toString(), System.currentTimeMillis()),
                    visitor.id(), "setup-pickup"));

            var sessions = new Sessions(accounts);
            var wizardToken = sessions.login(wizard.login(), secret, false).token();
            var ordinaryToken = sessions.login(player.login(), secret, false).token();
            var adminToken = sessions.login("Auditor", secret, true).token();
            sessions.roster(wizardToken, "enter", Roster.command("", "", guide.id()).choose("paladin"));
            sessions.roster(ordinaryToken, "enter", Roster.command("", "", visitor.id()).choose("mage"));
            var frame = AccountPacket.command(0, "frame", "", "", "", "");
            var personal = sessions.play(ordinaryToken, frame, new Updates());
            assertTrue(personal.frame().inventory().contains(sword.id()));
            assertThrows(IllegalArgumentException.class, () -> sessions.wizard(ordinaryToken, data("action", "enable")));
            var enable = sessions.wizard(wizardToken, data("action", "enable"));
            var arrival = text(enable, "arrival");
            var inspect = data("action", "inspect", "offset", 0);
            var special = rows(sessions.wizard(wizardToken, inspect), "rows");
            assertTrue(special.stream().anyMatch(row -> text(row, "key").equals("dragon")));
            assertTrue(special.stream().anyMatch(row -> text(row, "kind").equals("vacant")
                    && text(row, "key").equals("meadow-sword")));
            assertFalse(special.stream().anyMatch(row -> text(row, "key").equals(sword.id())));
            for (String action : List.of("moveItem", "changeItem", "removeItem")) {
                assertThrows(IllegalArgumentException.class, () -> sessions.wizard(wizardToken,
                        data("action", action, "key", sword.id(), "x", 19, "y", 15, "type", "shield")));
            }
            assertThrows(IllegalArgumentException.class, () -> sessions.wizard(wizardToken,
                    data("action", "teleport", "key", guide.id().toString(), "arrival", arrival, "x", -1, "y", 15)));
            assertThrows(IllegalArgumentException.class, () -> sessions.wizard(wizardToken,
                    data("action", "teleport", "key", guide.id().toString(), "arrival", "retired-stay", "x", 19, "y", 15)));

            assertEquals(guide.id().toString(), text(sessions.wizard(wizardToken,
                    data("action", "teleport", "key", guide.id().toString(), "arrival", arrival, "x", 19, "y", 15)), "key"));
            assertEquals("dragon", text(sessions.wizard(wizardToken,
                    data("action", "relocate", "key", "dragon", "x", 19, "y", 8)), "key"));
            var piece = text(sessions.wizard(wizardToken, data("action", "createItem", "type", "shield", "x", 18, "y", 15)), "key");
            assertEquals(piece, text(sessions.wizard(wizardToken,
                    data("action", "moveItem", "key", piece, "x", 18, "y", 16)), "key"));
            assertEquals(piece, text(sessions.wizard(wizardToken,
                    data("action", "changeItem", "key", piece, "type", "sword")), "key"));
            var changed = accounts.getPossessions().load().pieces().get(piece);
            assertEquals(new Point(18, 16), changed.position());
            assertEquals("sword", changed.typeId());
            assertEquals(piece, text(sessions.wizard(wizardToken, data("action", "removeItem", "key", piece)), "key"));
            assertThrows(IllegalArgumentException.class,
                    () -> sessions.wizard(wizardToken, data("action", "removeItem", "key", piece)));
            var refill = data("action", "refill", "key", "meadow-sword");
            assertNotEquals(sword.id(), text(sessions.wizard(wizardToken, refill), "key"));
            assertThrows(IllegalArgumentException.class, () -> sessions.wizard(wizardToken, refill));

            sessions.flags(adminToken, wizard.id(), true, false, false);
            assertThrows(IllegalArgumentException.class,
                    () -> sessions.wizard(wizardToken, data("action", "createItem", "type", "sword", "x", 18, "y", 15)));
            assertEquals(personal.frame().inventory(), sessions.play(ordinaryToken, frame, new Updates()).frame().inventory());
            assertFalse(new Possessions(database).load().pieces().containsKey(piece));
            assertEquals(visitor.id().toString(), new Possessions(database).load().pieces().get(sword.id()).owner());
            assertEquals(new Point(19, 15), accounts.getPositions().load(guide.id()).point());
            auditRows(database, wizard.id(), Map.of("teleport", guide.id().toString(), "relocate", "dragon",
                    "createItem", piece, "moveItem", piece, "changeItem", piece, "removeItem", piece, "refill", "meadow-sword"));
        } finally {
            database.release();
        }
    }

    /** Read actual receipt rows and require exactly one for every successful intervention.
     * @param database test database with committed operations
     * @param wizard acting account
     * @param subjects expected technical subject by operation
     * @throws Exception on a failed audit query
     */
    private static void auditRows(Database database, java.util.UUID wizard, Map<String, String> subjects) throws Exception {
        var remaining = new HashMap<>(subjects);
        database.transaction(connection -> {
            try (var sql = connection.createStatement();
                 var log = sql.executeQuery("SELECT account_id,at_ms,operation,subject FROM game_world.intervention")) {
                while (log.next()) {
                    assertEquals(wizard, log.getObject(1));
                    assertTrue(log.getLong(2) > 0);
                    assertEquals(log.getString(4), remaining.remove(log.getString(3)));
                }
            }
            return null;
        });
        assertTrue(remaining.isEmpty());
    }
}
