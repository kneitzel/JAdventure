package de.jadventure.bootstrap;

import de.jadventure.application.cluster.ClusterRuns;
import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.facade.cluster.NodeControlServer;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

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
    /** Optional configuration used only for the separate private coordination listener. */
    private final Optional<String> controlConfig;
    /** Private listener owned by this activation when explicitly configured. */
    private NodeControlServer control;
    /** Maximum simultaneous open private runs on this node. A zero value disables routing. */
    private final int runCapacity;
    /** Separate maximum pending private loads. */
    private final int runStarts;
    /** Separate maximum reservation groups with unused places. */
    private final int runGroups;
    /** Local worker that warms assigned instances outside gameplay scheduling. */
    private ScheduledExecutorService runWorker;

    /**
     * Receive the world loaders and startup authority settings used by the Quarkus observer.
     * @param worlds normal managed loaders used to warm assigned areas
     * @param persistence configured storage service supplying cluster authority
     * @param mode explicit standalone or clustered startup mode
     * @param routes ordered configured persistent area addresses
     * @param controlConfig optional private coordination configuration file
     * @param runCapacity maximum open private instances, or zero to disable the allocator
     * @param runStarts separate maximum pending private starts
     * @param runGroups separate maximum groups with outstanding held places
     */
    ClusterStartup(WorldMaps worlds, Persistence persistence,
                   @ConfigProperty(name = "jadventure.v2.server.mode", defaultValue = "standalone") String mode,
                   @ConfigProperty(name = "jadventure.v2.cluster.areas") Optional<String> routes,
                   @ConfigProperty(name = "jadventure.v2.cluster.control.config") Optional<String> controlConfig,
                   @ConfigProperty(name = "jadventure.v2.cluster.run-capacity", defaultValue = "0") int runCapacity,
                   @ConfigProperty(name = "jadventure.v2.cluster.run-starts", defaultValue = "1") int runStarts,
                   @ConfigProperty(name = "jadventure.v2.cluster.run-groups", defaultValue = "4") int runGroups) {
        this.worlds = worlds;
        this.persistence = persistence;
        this.mode = mode;
        this.routes = routes;
        this.controlConfig = controlConfig;
        this.runCapacity = runCapacity;
        this.runStarts = runStarts;
        this.runGroups = runGroups;
    }

    /**
     * Open every fixed area and activate the node atomically after checks.
     * @param event runtime lifecycle notification
     * @throws IOException if a configured area or its persisted ownership cannot be checked
     */
    void start(@Observes StartupEvent event) throws IOException {
        if (runCapacity < 0 || runCapacity > 0 && controlConfig.isEmpty()) {
            throw new IOException("Cluster private runs require the authenticated control listener");
        }
        if (mode.equals("standalone") && routes.isEmpty() && controlConfig.isEmpty()) {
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
        if (controlConfig.isPresent()) {
            try {
                control = NodeControlServer.open(registry, Path.of(controlConfig.orElseThrow()));
                if (runCapacity > 0) {
                    var runs = registry.privateRuns();
                    runs.configure(runCapacity, runStarts, runGroups);
                    runWorker = Executors.newSingleThreadScheduledExecutor(runnable -> {
                        var worker = new Thread(runnable, "jadventure-private-runs");
                        worker.setDaemon(true);
                        return worker;
                    });
                    runWorker.scheduleWithFixedDelay(() -> initializeRuns(runs), 0, 500, TimeUnit.MILLISECONDS);
                }
            } catch (IOException | RuntimeException unavailable) {
                stopControl();
                try {
                    registry.stop();
                } catch (IOException cleanup) {
                    unavailable.addSuppressed(cleanup);
                }
                throw unavailable;
            }
        }
    }

    /**
     * Load assigned private instances through the world directory and retry a failed warmup within the start fence.
     * @param runs active database placement authority
     */
    private void initializeRuns(ClusterRuns runs) {
        try {
            runs.initialize(worlds::warmPrivateAssignment);
        } catch (IOException | IllegalArgumentException unavailable) {
            // The assignment remains non-ready until a subsequent authorized load confirms it.
        }
    }

    /**
     * Withdraw private workloads before runtime bean disposal closes the database session.
     * @param event Quarkus shutdown notification
     */
    void stop(@Observes ShutdownEvent event) {
        stopControl();
    }

    /** Withdraw the local warm-up worker and authenticated listener. */
    private void stopControl() {
        if (runWorker != null) {
            runWorker.shutdownNow();
        }
        if (control != null) {
            control.close();
        }
    }
}
