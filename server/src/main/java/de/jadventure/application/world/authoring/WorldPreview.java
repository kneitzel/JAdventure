package de.jadventure.application.world.authoring;

import de.jadventure.application.account.BootstrapSecret;
import de.jadventure.data.world.JsonAttributeStore;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.security.SecureRandom;

/**
 * Start the packaged account server in a private workspace for an offline preview.
 *
 * <p>Supply the checked catalog, the intended map and entry, and the local port. The preview creates an isolated
 * account and world state so a regular client can connect. It runs with the selected candidate without changing the
 * configured live edition.</p>
 */
final class WorldPreview {
    /** Prevent instantiation. */
    private WorldPreview() {
    }

    /**
     * Validate the selected start, stage plain V2 definitions and wait for the isolated child process.
     * @param catalog checked draft selected by the author
     * @param map exact map ID
     * @param entry required named admission cell
     * @param port requested IPv4 loopback listener port
     * @param output information for opening the normal client
     * @throws IOException if the draft, staging or child process fails
     * @throws IllegalArgumentException if the start or port is invalid
     */
    static void run(WorldCatalog catalog, WorldAddress map, String entry, int port, PrintStream output) throws IOException {
        var instance = catalog.open(map);
        var cell = instance.map().entry(entry).orElseThrow(() -> new IllegalArgumentException("Unknown entry: " + entry));
        if (port < 1024 || port > 65_535 || !instance.isCellOpen(cell)
                || instance.npcs().stream().anyMatch(npc -> npc.blocksPlayers()
                && npc.placement().orElseThrow().position().equals(cell))) {
            throw new IllegalArgumentException("Expected an unoccupied open start and a port from 1024 through 65535");
        }
        String runner = System.getProperty("jadventure.v2.authoring.runner", "");
        if (runner.isBlank() || !Files.isRegularFile(Path.of(runner))) {
            throw new IOException("Start the packaged server through scripts/world-folder");
        }
        Path directory = Files.createTempDirectory("jadventure-v2-author-");
        try {
            Path snapshots = Files.createDirectory(directory.resolve("snapshots"));
            for (var definition : catalog.resolved().entrySet()) {
                JsonAttributeStore.writeAttributes(snapshots.resolve(definition.getKey().replace('/', '~') + ".json"),
                        definition.getValue());
            }
            Path bootstrap = directory.resolve("initial-password");
            byte[] secret = new byte[24];
            new SecureRandom().nextBytes(secret);
            BootstrapSecret.create(bootstrap, Base64.getUrlEncoder().withoutPadding().encodeToString(secret));
            var launch = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Dquarkus.http.host=127.0.0.1", "-Dquarkus.http.port=" + port,
                    "-Djadventure.v2.accounts.enabled=true", "-Djadventure.v2.meadow.enabled=false",
                    "-Djadventure.v2.accounts.start-map=" + map.value(), "-Djadventure.v2.accounts.start-entry=" + entry,
                    "-Djadventure.v2.accounts.bootstrap-file=" + bootstrap,
                    "-Djadventure.v2.persistence.directory=" + snapshots, "-jar", Path.of(runner).toAbsolutePath().toString())
                    .directory(directory.toFile()).inheritIO();
            launch.environment().keySet().removeIf(WorldPreview::externalSettings);
            Process process = launch.start();
            Thread shutdown = Thread.ofPlatform().unstarted(() -> closePreview(process, directory));
            Runtime.getRuntime().addShutdownHook(shutdown);
            output.printf("Isolated preview on 127.0.0.1:%d, %s at %s. Temporary admin password file: %s%n",
                    port, map.value(), entry, bootstrap);
            try {
                if (process.waitFor() != 0) {
                    throw new IOException("Preview server exited with status " + process.exitValue());
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Preview interrupted", stopped);
            } finally {
                Runtime.getRuntime().removeShutdownHook(shutdown);
                stop(process);
            }
        } finally {
            delete(directory);
        }
    }

    /**
     * Omit deployment and JVM overrides inherited from the author's terminal.
     * @param name environment variable name
     * @return whether the entry could redirect the isolated child to another configuration
     */
    private static boolean externalSettings(String name) {
        String key = name.toUpperCase(Locale.ROOT);
        return key.startsWith("QUARKUS_") || key.startsWith("JADVENTURE_") || key.startsWith("SMALLRYE_")
                || key.startsWith("MP_CONFIG_") || key.equals("JAVA_TOOL_OPTIONS") || key.equals("JDK_JAVA_OPTIONS")
                || key.equals("_JAVA_OPTIONS");
    }

    /**
     * Stop this exact child and remove its owned temporary state during a parent shutdown.
     * @param child process started directly for this preview
     * @param directory private staging and save directory
     */
    private static void closePreview(Process child, Path directory) {
        stop(child);
        try {
            delete(directory);
        } catch (IOException failure) {
            System.err.println("Cannot remove the isolated preview directory: " + failure.getMessage());
        }
    }

    /**
     * Stop the preview child and bound its ordinary shutdown wait.
     * @param child directly owned local process
     */
    private static void stop(Process child) {
        if (child.isAlive()) {
            boolean interrupted = Thread.interrupted();
            child.destroy();
            try {
                if (!child.waitFor(5, TimeUnit.SECONDS)) {
                    child.destroyForcibly().waitFor();
                }
            } catch (InterruptedException stopped) {
                child.destroyForcibly();
                interrupted = true;
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    /**
     * Remove only files within the newly created local preview directory.
     * @param directory exact owned directory path
     * @throws IOException if a temporary file cannot be removed
     */
    private static void delete(Path directory) throws IOException {
        if (Files.exists(directory)) {
            try (var files = Files.walk(directory)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }
}
