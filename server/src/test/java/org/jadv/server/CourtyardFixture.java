package org.jadv.server;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.session.facade.Sessions;

/** Prepare ordinary accounts and publish the editable courtyard for the native window check. */
public final class CourtyardFixture {
    /** Test launcher only. */
    private CourtyardFixture() {}

    /**
     * @param args absolute path to the original courtyard fixture
     * @throws Exception on an unsafe target, invalid drafting input or failed storage
     */
    public static void main(String[] args) throws Exception {
        var folder = Path.of("").toRealPath();
        String password = System.getenv("JADV_TEST_SECRET");
        if (args.length != 1 || !folder.getFileName().toString().startsWith("jadv-courtyard-")
                || password == null || !password.matches("[A-Za-z0-9_-]{32}"))
            throw new IllegalArgumentException("Nur im isolierten Prüfprofil.");
        try (var files = Files.list(folder)) {
            if (files.findAny().isPresent()) throw new IllegalArgumentException("Prüfprofil muss leer sein.");
        }
        var document = Path.of(args[0]);
        if (!document.isAbsolute() || !"hofanlage.json".equals(document.getFileName().toString()))
            throw new IllegalArgumentException("Hofplandatei erwartet.");
        String plan = Files.readString(document);
        var database = new Database(Map.of("JADV_DB_PROFILE", "h2", "JADV_DB_PATH", folder.resolve("accounts").toString()));
        try {
            database.initialize();
            var accounts = new Accounts(database);
            accounts.bootstrap(ignored -> {});
            accounts.create("Hofmeister", password, false, false, true);
            var first = accounts.create("Robin", password, false, false, false);
            var second = accounts.create("Mira", password, false, false, false);
            accounts.getHeroes().create(first.id(), "Robin", "human", "mage", BodyForm.HUMAN_FEMALE);
            accounts.getHeroes().create(second.id(), "Mira", "orc", "warrior", BodyForm.ORC_MALE);
            var sessions = new Sessions(accounts);
            String token = sessions.login("Hofmeister", password, true).token();
            release(sessions, token, plan, "hof", "hof", "drachenwiese", new Point(17.5, 20), false);
            release(sessions, token, plan, "hof-verlies", "verlies", "hof", new Point(9.5, 11.5), true);
        } finally {
            database.release();
        }
        System.out.println("COURTYARD_FIXTURE_OK");
    }

    /**
     * @param sessions authorized map editing service
     * @param token separate authenticated author
     * @param document checked authored JSON
     * @param map stable released map identifier
     * @param level selected local layout
     * @param source origin map
     * @param at public entrance location
     * @param privateMap whether travel should create a bound instance
     */
    private static void release(Sessions sessions, String token, String document, String map, String level,
                                String source, Point at, boolean privateMap) {
        var form = new HashMap<>(Map.of("action", "check", "map", map, "level", level, "source", source,
                "x", Double.toString(at.x()), "y", Double.toString(at.y()), "document", document,
                "access", privateMap ? "private" : "public"));
        if (privateMap) {
            form.put("alternate", source);
            form.put("alternate-x", "17.5");
            form.put("alternate-y", "12.5");
        }
        var draft = sessions.authorMap(token, form);
        sessions.authorMap(token, Map.of("action", "apply", "draft", draft.get("draft").toString()));
    }
}
