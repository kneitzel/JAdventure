package de.jadventure.data.world;

import de.jadventure.application.world.authoring.WorldInstallation;
import de.jadventure.business.world.area.AreaId;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * Run offline database setup, import, backup, restore and assignment operations.
 *
 * <p>Use the command line with an explicit database profile and a password file supplied by the environment. The
 * selected operation checks its required arguments and profile before delegating to {@link JdbcAttributeStore}. Local
 * storage and cluster setup remain separate operator decisions.</p>
 */
public final class DatabaseOperations {
    /** Use the installed package through the operator command. */
    private DatabaseOperations() { }

    /**
     * Run one explicit operation and report only a bounded result.
     * @param args command and its optional world folder or backup path
     */
    public static void main(String[] args) {
        try {
            if (args.length < 1 || args.length > 4) {
                throw new IllegalArgumentException("Expected a database or cluster operation");
            }
            var environment = System.getenv();
            var settings = new DatabaseProfile(DatabaseProfile.Engine.valueOf(required(environment, "JADV_DB_ENGINE")
                    .toUpperCase(Locale.ROOT)), required(environment, "JADV_DB_LOCATION"),
                    required(environment, "JADV_DB_USER"), Path.of(required(environment, "JADV_DB_PASSWORD_FILE")),
                    "true".equals(environment.get("JADV_DB_TEMPORARY")));
            if (args[0].startsWith("cluster-")) {
                executeCluster(settings, args);
            } else {
                if (args.length > 2) {
                    throw new IllegalArgumentException("Unexpected number of database operation arguments");
                }
                execute(settings, args[0], args.length == 2 ? Path.of(args[1]) : null);
            }
        } catch (IOException | IllegalArgumentException failure) {
            System.err.println(failure.getMessage());
            System.exit(1);
        }
    }

    /**
     * Execute one operation with the same profile rules used by the running server.
     * @param settings explicit storage settings
     * @param command requested operation
     * @param input given source or destination, where required
     * @throws IOException if the operation cannot complete
     */
    private static void execute(DatabaseProfile settings, String command, Path input) throws IOException {
        boolean needsPath = switch (command) {
            case "import", "backup", "restore" -> true;
            case "migrate", "diagnose" -> false;
            default -> throw new IllegalArgumentException("Unknown database operation");
        };
        if (needsPath != (input != null)) {
            throw new IllegalArgumentException("Unexpected number of database operation arguments");
        }
        if (command.equals("migrate")) {
            JdbcAttributeStore.migrate(settings);
            System.out.println("SCHEMA_READY");
            return;
        }
        try (var store = JdbcAttributeStore.open(settings)) {
            switch (command) {
                case "import" -> {
                    var world = WorldInstallation.read(input);
                    store.importWorld(world.fingerprint(), world.definitions());
                    System.out.println("WORLD_READY " + world.fingerprint());
                }
                case "diagnose" -> System.out.println(store.installedWorld().map(value -> "WORLD_READY " + value)
                        .orElse("AWAITING_WORLD_IMPORT"));
                case "backup" -> {
                    if (store.clusterPrepared()) {
                        throw new IOException("Use cluster-backup for a prepared cluster profile");
                    }
                    if (Files.exists(input, LinkOption.NOFOLLOW_LINKS)) {
                        throw new IOException("Backup destination already exists");
                    }
                    JsonAttributeStore.writeAttributes(input, store.backup());
                    System.out.println("BACKUP_READY");
                }
                case "restore" -> {
                    store.restore(JsonAttributeStore.readAttributes(input));
                    System.out.println("RESTORE_READY");
                }
                default -> throw new IllegalStateException("Unvalidated operation");
            }
        }
    }

    /**
     * Prepare, inspect or explicitly change an area assignment using the approved operator credentials.
     * @param profile explicit PostgreSQL storage profile
     * @param args exact command and its expected arguments
     * @throws IOException if the registry operation cannot be confirmed
     */
    private static void executeCluster(DatabaseProfile profile, String[] args) throws IOException {
        if (profile.engine() != DatabaseProfile.Engine.POSTGRESQL) {
            throw new IllegalArgumentException("Cluster commands require PostgreSQL");
        }
        try (var store = JdbcAttributeStore.open(profile)) {
            switch (args[0]) {
                case "cluster-prepare" -> {
                    requireArguments(args, 1);
                    store.prepareCluster();
                    System.out.println("CLUSTER_READY");
                }
                case "cluster-assign" -> {
                    requireArguments(args, 4);
                    var result = store.assignClusterArea(new AreaId(args[1]), args[2], Long.parseLong(args[3]));
                    System.out.println("ASSIGNED " + result.area().value() + " " + result.node() + " " + result.revision());
                }
                case "cluster-backup" -> {
                    requireArguments(args, 2);
                    var destination = Path.of(args[1]);
                    if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                        throw new IOException("Backup destination already exists");
                    }
                    JsonAttributeStore.writeAttributes(destination, store.backupCluster());
                    System.out.println("CLUSTER_BACKUP_READY");
                }
                case "cluster-restore" -> {
                    requireArguments(args, 2);
                    store.restoreCluster(JsonAttributeStore.readAttributes(Path.of(args[1])));
                    System.out.println("CLUSTER_RESTORE_READY");
                }
                case "cluster-status" -> {
                    requireArguments(args, 2);
                    var found = store.clusterAssignment(new AreaId(args[1]));
                    System.out.println(found.map(value -> "ASSIGNMENT " + value.area().value() + " " + value.node() + " "
                            + value.revision() + " " + (value.ready() ? "ACTIVE" : value.activation().isPresent() ? "INITIALIZING" : "INACTIVE")).orElse("UNASSIGNED"));
                }
                default -> throw new IllegalArgumentException("Unknown cluster command");
            }
        }
    }

    /** Require only the documented arguments for one local operator operation. */
    private static void requireArguments(String[] args, int count) {
        if (args.length != count) {
            throw new IllegalArgumentException("Unexpected number of cluster operation arguments");
        }
    }

    /** Require an operator choice without printing its value. */
    private static String required(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing database setting " + name);
        }
        return value;
    }
}
