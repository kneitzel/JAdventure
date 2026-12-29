package org.jadv.server.content.release;

import com.fasterxml.jackson.core.type.TypeReference;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.message.Game;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.TestStore;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.projection.AuthoredStartup;

/** Validates and commits the initial world content in a standalone account store. */
public final class WorldContentImport {
    /** Realm reserved for the new file-based content. */
    public static final String REALM = ServerSettings.AUTHORED_WORLD;
    /** Schema and account setup remain separate operational commands. */
    private static final String IMPORT = "--import-world=";
    /** Reads the committed package without using the original authoring folder. */
    private static final String EXPORT = "--export-world=";
    /** Reads the committed package without making the game ready for connections. */
    private static final String CHECK = "--check-world";
    /** Calculates a read-only boundary plan against the active content. */
    private static final String PREVIEW = "--plan-world=";

    /** Operational commands only. */
    private WorldContentImport() {}

    /**
     * @param command sole command argument
     * @return whether this is an initial content import or database export
     */
    public static boolean command(String command) {
        return command.startsWith(IMPORT) || command.startsWith(EXPORT) || command.equals(CHECK)
                || command.startsWith(PREVIEW);
    }

    /**
     * Runs the world exchange before any listener starts.
     * @param database standalone store selected by the operator
     * @param command full import or export command
     * @throws IllegalStateException if the package or store cannot be used
     */
    public static void run(Database database, String command) {
        if (!REALM.equals(database.getLevel())) {
            throw new IllegalArgumentException("JADV_ACCOUNT_LEVEL=jadventure wählen.");
        }
        try {
            database.verify(false);
            TestStore.verifyMode(database);
            if (command.startsWith(IMPORT)) {
                importFrom(database, Path.of(command.substring(IMPORT.length())));
            } else if (command.startsWith(PREVIEW)) {
                var current = database.transaction(WorldContentStore::load).edition();
                var approved = new java.util.HashMap<>(approvals(database.getSettings().getValues().get("JADV_WORLD_MEDIA_APPROVALS")));
                current.media().forEach(asset -> approved.putIfAbsent(asset.path(),asset.sha256()));
                var candidate = ContentPackage.snapshot(Path.of(command.substring(PREVIEW.length())),approved);
                var preview = database.transaction(connection -> WorldReleases.preview(connection,candidate));
                var ordered = preview.plan().groups().stream().map(group -> Map.of("point", group.point().name(),
                        "definitions", group.definitions().stream().sorted().toList())).toList();
                System.out.println(Game.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(ordered));
            } else if (command.equals(CHECK)) {
                var snapshot = database.transaction(WorldContentStore::load);
                checkPlayable(WorldProject.fromDefinitions(snapshot.edition().definitions()));
                System.out.println("JAdventure · gespeicherter Weltbestand geprüft");
            } else {
                var snapshot = database.transaction(WorldContentStore::load);
                ContentPackage.materialize(snapshot, Path.of(command.substring(EXPORT.length())));
                System.out.println("JAdventure · gespeicherter Weltbestand exportiert");
            }
        } catch (IOException failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        } catch (SQLException failure) {
            boolean previewRefusal = command.startsWith(PREVIEW)
                    && (WorldContentStore.CONFLICT.equals(failure.getSQLState())
                    || WorldContentStore.INVALID.equals(failure.getSQLState()));
            throw new IllegalStateException(previewRefusal ? failure.getMessage() : message(failure), failure);
        }
    }

    /**
     * Imports a checked full package or an authoring directory. For an authoring input a temporary
     * package is created so the same byte and rights checks apply.
     * @param database configured store; no game service is running
     * @param input existing package or authoring root
     * @throws IOException if a project, package or its approval file is invalid
     * @throws SQLException if the store cannot confirm the first edition
     */
    private static void importFrom(Database database, Path input) throws IOException, SQLException {
        var approvals = approvals(database.getSettings().getValues().get("JADV_WORLD_MEDIA_APPROVALS"));
        Path temporary = null;
        Path packageDirectory = input;
        try {
            if (!Files.exists(input.resolve("Manifest.json"))) {
                checkPlayable(WorldProject.read(input));
                temporary = Files.createTempDirectory("jadv-initial-world-");
                packageDirectory = temporary.resolve("package");
                ContentPackage.export(input, packageDirectory, null, Set.of(), approvals);
            }
            var snapshot = ContentPackage.snapshot(packageDirectory, approvals);
            if (snapshot.edition().mode() != ContentPackage.Mode.FULL) {
                throw new IOException("Die Ersteinrichtung benötigt einen Vollbestand.");
            }
            checkPlayable(WorldProject.fromDefinitions(snapshot.edition().definitions()));
            var created = new boolean[1];
            database.maintenance(() -> created[0] = database.transaction(
                    connection -> WorldContentStore.initialize(connection, snapshot)));
            System.out.println(created[0] ? "JAdventure · Weltbestand eingerichtet"
                    : "JAdventure · Weltbestand bereits eingerichtet");
        } finally {
            if (temporary != null) {
                try (var tree = Files.walk(temporary)) {
                    for (var entry : tree.sorted(Comparator.reverseOrder()).toList()) {
                        Files.deleteIfExists(entry);
                    }
                }
            }
        }
    }

    /**
     * Checks the graph and projects the supported starting terrain.
     * @param project structurally checked authoring snapshot
     * @throws IOException if start content or positions are missing or blocked
     */
    public static void checkPlayable(WorldProject project) throws IOException {
        AuthoredStartup.check(project);
    }

    /**
     * Reads a separate approval input supplied by the operator.
     * @param file optional JSON path containing media digests keyed by exact asset path
     * @return approved media digests
     * @throws IOException if an explicitly supplied approval file cannot be used
     */
    public static Map<String, String> approvals(String file) throws IOException {
        if (file == null) {
            return Map.of();
        }
        return Map.copyOf(Game.JSON.readValue(Files.readString(Path.of(file)),
                new TypeReference<Map<String, String>>() {}));
    }

    /**
     * Checks the content realm before listeners can admit characters.
     * @param database configured deployment
     * @return the active projection for the authored realm, or null for a reference world
     * @throws IllegalStateException if the package or simulation projection is unavailable
     */
    public static AuthoredStartup runtime(Database database) {
        if (!REALM.equals(database.getLevel())) {
            return null;
        }
        try {
            return AuthoredStartup.load(database.transaction(WorldContentStore::load));
        } catch (SQLException failure) {
            throw new IllegalStateException(message(failure), failure);
        } catch (IOException failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }

    /**
     * Presents a safe operational diagnostic without JDBC driver configuration.
     * @param failure failure from the world store
     * @return message identifying the action the store did not permit
     */
    private static String message(SQLException failure) {
        return switch (String.valueOf(failure.getSQLState())) {
            case WorldContentStore.MISSING -> "JAdventure · Weltbestand fehlt.";
            case WorldContentStore.INVALID -> "JAdventure · Weltbestand ist unvollständig oder ungültig.";
            case WorldContentStore.CONFLICT -> "JAdventure · Ein anderer Weltbestand ist bereits eingerichtet.";
            default -> "JAdventure · Weltbestand konnte nicht gelesen oder übernommen werden ("
                    + failure.getSQLState() + ").";
        };
    }
}
