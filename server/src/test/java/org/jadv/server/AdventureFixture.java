package org.jadv.server;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Progress;

/** Prepare an ordinary adventurer in a new disposable store without precompleting any objective. */
public final class AdventureFixture {
    /** Experience for a durable mage who can survive a reference dragon fight. */
    private static final long EXPERIENCE = 30_000;

    /** Test launcher only. */
    private AdventureFixture() {}

    /** Populate a clean account and advance only its initial class level.
     * @param args no command line arguments
     * @throws Exception on an unsafe target or failed storage
     */
    public static void main(String[] args) throws Exception {
        var folder = Path.of("").toRealPath();
        String password = System.getenv("JADV_TEST_SECRET");
        if (args.length != 0 || !folder.getFileName().toString().startsWith("jadv-adventure-")
                || password == null || !password.matches("[A-Za-z0-9_-]{32}"))
            throw new IllegalArgumentException("Nur im isolierten Prüfprofil.");
        try (var files = Files.list(folder)) {
            if (files.findAny().isPresent()) throw new IllegalArgumentException("Prüfprofil muss leer sein.");
        }
        var database = new Database(Map.of("JADV_DB_PROFILE", "h2", "JADV_DB_PATH", folder.resolve("accounts").toString()));
        try {
            database.migrate();
            var accounts = new Accounts(database);
            accounts.bootstrap(ignored -> { });
            var first = accounts.create("Robin", password, false, false, false);
            var mage = accounts.getHeroes().create(first.id(), "Falk", "human", "mage").id();
            database.transaction(connection -> {
                var ready = Progress.read(connection, mage).advance(EXPERIENCE, Progress.DEFAULT);
                Progress.store(connection, mage, ready);
                return null;
            });
        } finally {
            database.release();
        }
        System.out.println("ADVENTURE_FIXTURE_OK");
    }
}
