package de.jadventure.bootstrap;

import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.business.world.area.AreaId;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.util.Arrays;
import java.util.Optional;

/**
 * Acquire configured clustered world authority after warming the exact assigned areas.
 *
 * <p>The startup observer uses the cluster port supplied by the selected store. It checks which areas this node may
 * activate and preloads them through the ordinary world service before activation. Single-server startup proceeds
 * without cluster assignments.</p>
 */
@Singleton
final class ClusterStartup {
    /** Use the same immutable and managed world loading as ordinary admissions. */
    private final WorldMaps worlds;
    /** Already configured shared database authority. */
    private final Persistence persistence;
    /** Explicit runtime mode, standalone by default. */
    private final String mode;
    /** Ordered identities to be loaded and acquired as one activation. */
    private final Optional<String> routes;

    /**
     * Receive the world loaders and startup authority settings used by the Quarkus observer.
     * @param worlds normal managed loaders used to warm assigned areas
     * @param persistence configured storage service supplying cluster authority
     * @param mode explicit standalone or clustered startup mode
     * @param routes ordered configured persistent area addresses
     */
    ClusterStartup(WorldMaps worlds, Persistence persistence,
                   @ConfigProperty(name = "jadventure.v2.server.mode", defaultValue = "standalone") String mode,
                   @ConfigProperty(name = "jadventure.v2.cluster.areas") Optional<String> routes) {
        this.worlds = worlds;
        this.persistence = persistence;
        this.mode = mode;
        this.routes = routes;
    }

    /**
     * Open every fixed area and activate the node atomically after checks.
     * @param event runtime lifecycle notification
     * @throws IOException if a configured area or its persisted ownership cannot be checked
     */
    void start(@Observes StartupEvent event) throws IOException {
        if (mode.equals("standalone") && routes.isEmpty()) {
            return;
        }
        var registry = persistence.cluster().orElseThrow(() -> new IOException("Cluster areas require cluster mode"));
        var areas = Arrays.stream(routes.orElseThrow(() -> new IOException("Choose explicit assigned cluster areas"))
                .split(",", -1)).map(String::strip).map(AreaId::new).toList();
        registry.activate(areas, () -> {
            for (AreaId area : areas) {
                worlds.warmAssignment(area);
            }
            return null;
        });
    }
}
