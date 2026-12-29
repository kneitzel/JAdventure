package org.jadv.server;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.model.Vocation;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Progress;

/** Prepare a disposable class roster without new administration features or permanent test privileges. */
public final class CareerFixture {
    /** Experience needed to reach the low-level and training scenarios. */
    private static final long[] EXPERIENCE = {0, 10_500, 0, 600, 100};

    /** Test launcher only. */
    private CareerFixture() {}

    /** Populate a new H2 file in the launcher's temporary working folder.
     * @param args no command line arguments
     * @throws Exception on an unsafe target or a failed fixture write
     */
    public static void main(String[] args) throws Exception {
        var folder = Path.of("").toRealPath();
        var secret = System.getenv("JADV_TEST_SECRET");
        if (args.length != 0 || !folder.getFileName().toString().startsWith("jadv-career-")
                || secret == null || !secret.matches("[A-Za-z0-9_-]{32}"))
            throw new IllegalArgumentException("Nur im isolierten Prüfprofil.");
        try (var files = Files.list(folder)) {
            if (files.findAny().isPresent()) throw new IllegalArgumentException("Prüfprofil muss leer sein.");
        }
        var database = new Database(Map.of("JADV_DB_PROFILE", "h2", "JADV_DB_PATH", folder.resolve("accounts").toString()));
        try {
            database.migrate();
            var accounts = new Accounts(database);
            accounts.bootstrap(password -> { });
            var owner = accounts.create("Robin", secret, false, false, false);
            var names = List.of("Klara", "Ida", "Thora", "Angela", "Dori");
            for (int i = 0; i < Vocation.HUMAN.size(); i++) {
                var definition = Vocation.HUMAN.get(i);
                var hero = accounts.getHeroes().create(owner.id(), names.get(i), "human", definition.key());
                var state = accounts.getClasses().read(hero.id()).advance(EXPERIENCE[i], Progress.DEFAULT);
                database.transaction(connection -> {
                    Progress.store(connection, hero.id(), state);
                    return null;
                });
            }
        } finally {
            database.release();
        }
        System.out.println("CAREER_FIXTURE_OK");
    }
}
