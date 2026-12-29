package org.jadv.client.meadow;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.jadv.client.menu.StartMenu;
import org.jadv.protocol.connection.AccountConnection;

/** Request the launcher's shared demo process only after a player chooses a local profile. */
final class MeadowHost {
    /** Directory allocated by the launcher, absent with a direct endpoint. */
    private final Path folder;
    /** Give a first build time to complete while the menu stays responsive. */
    private final long started = System.nanoTime();
    /** Next poll on the monotonic clock. */
    private long poll;
    /** Terminal message when the launcher cannot start its own server. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    @lombok.experimental.Accessors(fluent = true)
    private String error;
    /** Chosen server once the launcher confirms ownership. */
    private String address;

    /** Signal both members of a pair through one temporary directory.
     * @param options validated launcher options
     */
    MeadowHost(StartMenu.Options options) {
        this(options, System.getProperty("jadventure.demo.directory"));
    }

    /** Direct launches and configured endpoints do not create or start servers.
     * @param options validated launcher options
     * @param directory launcher-owned temporary directory or null
     */
    MeadowHost(StartMenu.Options options, String directory) {
        folder = directory == null || options.explicitServer() ? null : Path.of(directory);
        if (folder == null) address = options.server().toString();
        else {
            try {
                Files.write(folder.resolve("request"), new byte[0]);
            } catch (IOException failure) {
                error = "Lokalen Serverstart im Terminal prüfen.";
            }
        }
    }

    /** Resolve at most once, without blocking on the server process.
     * @return WebSocket endpoint when ready or null while waiting or after failure
     */
    String address() {
        long now = System.nanoTime();
        if (address != null || error != null || poll != 0 && now - poll < 0) return address;
        poll = now + TimeUnit.MILLISECONDS.toNanos(100);
        try {
            var failed = folder.resolve("failed");
            var ready = folder.resolve("ready");
            if (Files.exists(failed)) {
                error = Files.readString(failed).strip();
                if (error.isBlank()) error = "Serverstart fehlgeschlagen. Terminal prüfen.";
            } else if (Files.exists(ready)) {
                var endpoint = AccountConnection.endpoint(Files.readString(ready).strip());
                if (endpoint.getScheme().equals("ws") && endpoint.getHost().equals("127.0.0.1")) {
                    address = endpoint.toString();
                } else error = "Ungültige Adresse des lokalen Servers.";
            } else if (now - started > TimeUnit.MINUTES.toNanos(3)) {
                error = "Serverstart dauert zu lange. Bitte Terminal prüfen.";
            }
        } catch (IOException | IllegalArgumentException failure) {
            error = "Lokalen Serverstart im Terminal prüfen.";
        }
        return address;
    }
}
