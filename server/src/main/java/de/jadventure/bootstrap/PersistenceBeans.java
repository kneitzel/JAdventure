package de.jadventure.bootstrap;

import de.jadventure.application.world.Store;
import de.jadventure.application.world.authoring.WorldPublication;
import de.jadventure.data.world.DatabaseProfile;
import de.jadventure.data.world.JdbcAttributeStore;
import de.jadventure.data.world.JsonAttributeStore;
import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

/**
 * Construct the selected persistence adapter and manage its server lifetime.
 *
 * <p>The producer validates that storage, edition and cluster settings are compatible. JSON mode can open a checked
 * offline world and retain its guard until shutdown. Database mode uses its explicit profile and requires a prepared
 * world. World and account services use the same configured store.</p>
 */
@Singleton
class PersistenceBeans {
    /** Retained lock of the explicitly selected definition registry. */
    private WorldPublication.ActiveWorld world;

    /** CDI constructor. */
    PersistenceBeans() { }

    /**
     * Select a local file profile or an explicitly prepared database.
     * @param adapter storage mode independent of the protocol
     * @param directory optional JSON snapshot directory
     * @param registry optional published definition registry
     * @param location independent database location
     * @param user database application user
     * @param passwordFile file holding the database credential
     * @param temporary whether the target is an explicitly marked disposable database
     * @param mode explicitly selected runtime authority
     * @param node stable cluster identity when cluster mode is selected
     * @return one shared store instance
     * @throws IOException if the configured profile is incomplete or cannot start
     */
    @Produces
    @Singleton
    Store store(@ConfigProperty(name = "jadventure.v2.persistence.backend", defaultValue = "json") String adapter,
                @ConfigProperty(name = "jadventure.v2.persistence.directory") Optional<String> directory,
                @ConfigProperty(name = "jadventure.v2.world.registry") Optional<String> registry,
                @ConfigProperty(name = "jadventure.v2.persistence.database.location") Optional<String> location,
                @ConfigProperty(name = "jadventure.v2.persistence.database.user") Optional<String> user,
                @ConfigProperty(name = "jadventure.v2.persistence.database.password-file") Optional<String> passwordFile,
                @ConfigProperty(name = "jadventure.v2.persistence.database.temporary", defaultValue = "false") boolean temporary,
                @ConfigProperty(name = "jadventure.v2.server.mode", defaultValue = "standalone") String mode,
                @ConfigProperty(name = "jadventure.v2.cluster.node") Optional<String> node)
            throws IOException {
        boolean cluster = mode.equals("cluster");
        if ((!cluster && !mode.equals("standalone")) || cluster != node.isPresent()
                || cluster && !adapter.equals("postgresql")) {
            throw new IOException("Cluster mode requires PostgreSQL and an explicit node identity");
        }
        if (adapter.equals("json")) {
            if (location.isPresent() || user.isPresent() || passwordFile.isPresent() || temporary) {
                throw new IOException("Database settings require an explicit database backend");
            }
            return new JsonAttributeStore(directory.map(Path::of), openWorld(registry).map(WorldPublication.ActiveWorld::definitions));
        }
        if (registry.isPresent()) {
            throw new IOException("Import the verified world into the database independently of a JSON edition registry");
        }
        if (directory.isPresent() || location.isEmpty() || user.isEmpty() || passwordFile.isEmpty()) {
            throw new IOException("Database mode requires its own configuration and no snapshot directory");
        }
        var engine = DatabaseProfile.Engine.valueOf(adapter.toUpperCase(Locale.ROOT));
        var profile = new DatabaseProfile(engine, location.orElseThrow(), user.orElseThrow(), Path.of(passwordFile.orElseThrow()), temporary);
        var store = JdbcAttributeStore.open(profile);
        try {
            if (store.installedWorld().isEmpty()) {
                throw new IOException("Database world has not been imported");
            }
            if (cluster) {
                store.acquireCluster(node.orElseThrow());
            } else {
                store.acquireSingleServer();
            }
            return store;
        } catch (IOException | RuntimeException failure) {
            store.close();
            throw failure;
        }
    }

    /**
     * Close the SQL pool after the account worker has completed its shutdown observer.
     * @param store selected runtime store
     */
    void close(@Disposes Store store) {
        if (store instanceof JdbcAttributeStore database) {
            database.close();
        }
    }

    /**
     * Reserve a configured edition before opening network entry points.
     * @param event server startup notification
     * @param adapter configured persistence backend
     * @param registry optional file definition registry
     * @throws IOException if the registry uses an incompatible backend or cannot be opened
     */
    void start(@Observes StartupEvent event,
               @ConfigProperty(name = "jadventure.v2.persistence.backend", defaultValue = "json") String adapter,
               @ConfigProperty(name = "jadventure.v2.world.registry") Optional<String> registry) throws IOException {
        if (registry.isPresent() && !adapter.equals("json")) {
            throw new IOException("World edition registries require JSON storage");
        }
        openWorld(registry);
    }

    /**
     * Reserve the active offline edition exactly once for this server process.
     * @param registry optional published definition registry
     * @return configured edition when present
     * @throws IOException if an explicitly configured edition cannot be opened
     */
    private synchronized Optional<WorldPublication.ActiveWorld> openWorld(Optional<String> registry) throws IOException {
        if (world == null && registry.isPresent()) {
            world = WorldPublication.open(Path.of(registry.orElseThrow()));
        }
        return Optional.ofNullable(world);
    }

    /** Release the selected offline edition when the process shuts down. */
    @PreDestroy
    void closeWorld() {
        if (world != null) {
            try {
                world.close();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }
}
