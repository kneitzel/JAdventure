package de.jadventure.application.world.authoring;

import de.jadventure.application.world.CombatService;
import de.jadventure.application.world.ObjectManagement;
import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.PlayerVisits;
import de.jadventure.application.world.PossessionService;
import de.jadventure.application.world.RunService;
import de.jadventure.application.world.TravelService;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Zone;
import de.jadventure.business.world.dungeon.InstanceRun;
import de.jadventure.business.world.dungeon.RunBook;
import de.jadventure.business.world.dungeon.RunCatalog;
import de.jadventure.business.world.dungeon.RunDefinition;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.business.world.trade.Market;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Select a complete authored world edition for the next server startup.
 *
 * <p>Compare a candidate against the current activation token and persisted world state before updating the registry
 * pointer. A rollback selects a known archived edition and rechecks it against the current saves. Both operations
 * require exclusive access to the registry.</p>
 *
 * <p>The running server holds the registry lock for the lifetime of the {@link ActiveWorld} returned by {@link
 * #open(Path)}. This keeps its map definitions stable until shutdown.</p>
 */
public final class WorldPublication {
    /** Authoritative pointer atomically replaced only after compatibility checking. */
    private static final String ACTIVE = "active.json";
    /** Common file lock held during use or change of the active release. */
    private static final String LOCK = ".world-release.lock";

    /** Prevent instantiation. */
    private WorldPublication() {
    }

    /**
     * Install a validated candidate after comparing its effective contents and checking actual saved areas.
     * @param registry existing offline registry directory
     * @param snapshotDirectory existing separately managed V2 snapshots
     * @param candidate checked world folder selected by the operator
     * @param expected exact latest activation token, or {@code none} for bootstrap
     * @return newly activated token and archived release identity
     * @throws IOException if the server still uses the registry or if validation or publication fails
     */
    static String install(Path registry, Path snapshotDirectory, Path candidate, String expected) throws IOException {
        Path root = registry.toRealPath();
        Path source = WorldFolder.inputRoot(candidate);
        try (Lock ignored = lock(root)) {
            var current = requireCurrent(root, expected);
            var proposed = WorldFolder.read(source);
            if (current.isPresent()) {
                var active = WorldFolder.read(directory(root, current.orElseThrow().release()));
                if (!active.identity().equals(proposed.identity())) {
                    throw new IOException("Candidate belongs to another world UUID");
                }
                WorldBalance.checkPublication(active, proposed);
            }
            checkSnapshots(root, current, proposed, snapshotDirectory.toRealPath(), Instant.now());
            UUID released = UUID.randomUUID();
            WorldFolder.publish(proposed, directory(root, released), List.of(source));
            return publish(root, released);
        }
    }

    /**
     * Revalidate a known archived edition and select it using a fresh activation token.
     * @param registry existing registry directory
     * @param snapshotDirectory current V2 snapshots used for compatibility
     * @param archived original release identity shown by status
     * @param expected caller-observed latest activation token
     * @return new activation token and selected archived identity
     * @throws IOException if the current basis or archived world is no longer compatible
     */
    static String rollback(Path registry, Path snapshotDirectory, UUID archived, String expected) throws IOException {
        Path root = registry.toRealPath();
        try (Lock ignored = lock(root)) {
            var current = requireCurrent(root, expected);
            if (current.isEmpty()) {
                throw new IOException("No active release exists for rollback");
            }
            var restored = WorldFolder.read(directory(root, archived));
            var currentCatalog = WorldFolder.read(directory(root, current.orElseThrow().release()));
            if (!currentCatalog.identity().equals(restored.identity())) {
                throw new IOException("Archive belongs to another world UUID");
            }
            checkSnapshots(root, current, restored, snapshotDirectory.toRealPath(), Instant.now());
            return publish(root, archived);
        }
    }

    /**
     * Open the exact selected edition for the lifetime of a configured server.
     * @param registry existing registry containing an active publication pointer
     * @return checked definitions and lock that the server must release during shutdown
     * @throws IOException if the registry is in use, unreadable or has no active world
     */
    public static ActiveWorld open(Path registry) throws IOException {
        Path root = registry.toRealPath();
        Lock guard = lock(root);
        try {
            Publication pointer = current(root).orElseThrow(() -> new IOException("No active world in " + root));
            return new ActiveWorld(WorldFolder.read(directory(root, pointer.release())).resolved(), guard);
        } catch (IOException | RuntimeException unavailable) {
            try {
                guard.close();
            } catch (IOException cleanup) {
                unavailable.addSuppressed(cleanup);
            }
            throw unavailable;
        }
    }

    /**
     * Return a read-only snapshot of the active pointer for comparison and confirmation.
     * @param registry configured offline registry
     * @return latest token and archived release, or {@code none}
     * @throws IOException if the pointer is invalid or unreadable
     */
    static String status(Path registry) throws IOException {
        return current(registry.toRealPath()).map(Publication::description).orElse("none");
    }

    /**
     * Check that the selected basis is still in effect after acquiring the exclusive writer lock.
     * @param registry canonical registry root
     * @param expected caller-observed exact activation token
     * @return latest checked pointer
     * @throws IOException if the selected token is stale or the pointer cannot be read
     */
    private static Optional<Publication> requireCurrent(Path registry, String expected) throws IOException {
        var pointer = current(registry);
        if (!pointer.map(current -> current.token().toString()).orElse("none").equals(expected)) {
            throw new IOException("Active world changed. Read the current activation before retrying");
        }
        return pointer;
    }

    /**
     * Read the authoritative publication pointer, preserving absence before bootstrap.
     * @param registry exact registry root
     * @return checked current pointer
     * @throws IOException if the file is malformed or unreadable
     */
    private static Optional<Publication> current(Path registry) throws IOException {
        try {
            var pointer = JsonAttributeStore.readAttributes(registry.resolve(ACTIVE), 4096);
            if (!pointer.values().keySet().equals(Set.of("token", "release"))) {
                throw new IOException("Invalid world release pointer");
            }
            return Optional.of(new Publication(WorldAddress.uuid(pointer.require("token", String.class)),
                    WorldAddress.uuid(pointer.require("release", String.class))));
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid world release pointer", malformed);
        }
    }

    /**
     * Replace the pointer atomically once all release content is available.
     * @param registry canonical registry root
     * @param release immutable archived directory identity
     * @return pointer description with a new, non-reused activation token
     * @throws IOException if the pointer cannot be committed
     */
    private static String publish(Path registry, UUID release) throws IOException {
        var pointer = new Publication(UUID.randomUUID(), release);
        JsonAttributeStore.writeAttributes(registry.resolve(ACTIVE),
                new AttributeMap(Map.of("token", pointer.token().toString(), "release", pointer.release().toString())));
        return pointer.description();
    }

    /**
     * Ensure neither a second operator nor a configured server is using this registry.
     * @param registry canonical registry root
     * @return held advisory lock until the caller closes it
     * @throws IOException if exclusive access cannot be obtained
     */
    private static Lock lock(Path registry) throws IOException {
        FileChannel channel = FileChannel.open(registry.resolve(LOCK), StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS);
        try {
            FileLock held = channel.tryLock();
            if (held == null) {
                throw new IOException("World registry is in use: " + registry);
            }
            return new Lock(channel, held);
        } catch (IOException | OverlappingFileLockException unavailable) {
            try {
                channel.close();
            } catch (IOException cleanup) {
                unavailable.addSuppressed(cleanup);
            }
            throw new IOException("World registry is in use or unavailable: " + registry, unavailable);
        }
    }

    /**
     * Reopen saved areas and personal locations against the exact V2 definition set that would become active.
     * @param registry canonical registry root
     * @param current previous active edition, if any
     * @param candidate complete selected candidate
     * @param snapshots saved V2 game state, opened read-only by this exercise
     * @param now authoritative compatibility-check time for private run deadlines
     * @throws IOException if a valid saved area, location or private stage cannot be restored
     */
    private static void checkSnapshots(Path registry, Optional<Publication> current, WorldCatalog candidate,
                                       Path snapshots, Instant now) throws IOException {
        if (!Files.isDirectory(snapshots) || snapshots.startsWith(registry) || registry.startsWith(snapshots)) {
            throw new IOException("Use separate registry and snapshot directories");
        }
        Optional<Map<String, AttributeMap>> previous = current.isEmpty() ? Optional.empty()
                : Optional.of(WorldFolder.read(directory(registry, current.orElseThrow().release())).resolved());
        var old = new Persistence(new JsonAttributeStore(Optional.of(snapshots), previous));
        var store = new JsonAttributeStore(Optional.of(snapshots), Optional.of(candidate.resolved()));
        var next = new Persistence(store);
        RunBook runs;
        try {
            runs = old.load(RunBook.ADDRESS);
        } catch (NoSuchFileException absent) {
            runs = new RunBook();
        }
        var objects = new ObjectManagement(next);
        var worlds = new WorldMaps(objects);
        var visits = new PlayerVisits(objects, worlds);
        var combat = new CombatService(visits);
        var travel = new TravelService(visits, combat, next);
        var privateRuns = new RunService(visits, worlds, combat, next, travel, new PossessionService(visits, next, combat));
        var ended = new HashMap<AreaId, InstanceRun>();
        for (InstanceRun run : runs.runs()) {
            if (run.openAt(now)) {
                checkRun(old, next, worlds, run);
            } else {
                ended.put(run.area(), run);
            }
        }
        var areas = new HashMap<AreaId, Area>();
        for (String type : List.of("zone", "instance")) {
            for (String id : store.savedAddresses(type)) {
                var address = new AreaId(id.replace('/', ':'));
                if (!ended.containsKey(address)) {
                    try {
                        Area area = next.load(id);
                        areas.put(address, area);
                    } catch (IOException | RuntimeException incompatible) {
                        throw new IOException("Cannot restore saved area " + id + ": " + incompatible.getMessage(), incompatible);
                    }
                }
            }
        }
        for (String id : store.savedAddresses("player")) {
            Player player = old.load(id);
            var located = player.location();
            if (located.isEmpty()) {
                continue;
            }
            var location = located.orElseThrow();
            String character = id.replace('/', ':');
            var finished = ended.get(location.areaId());
            if (finished != null) {
                var binding = finished.bindings().get(character);
                if (binding != null) {
                    checkReturn(worlds, binding);
                }
                continue;
            }
            if (location.areaId().zoneMapId().isPresent()
                    && (travel.ownsArrival(player, location.areaId()) || privateRuns.ownsReturn(player, location.areaId()))) {
                checkPublicArrival(objects, worlds, player, location);
                continue;
            }
            var area = areas.get(location.areaId());
            boolean blocked = area == null ? unavailableWithoutSnapshot(old, next, location, character)
                    : !availableSavedPosition(runs, area, location, character);
            if (blocked) {
                throw new IOException("Saved character location is blocked in " + location.areaId().value()
                        + " at " + location.cell());
            }
        }
        for (String id : store.savedAddresses("market")) {
            try {
                next.<Market>load(id);
            } catch (IOException | RuntimeException incompatible) {
                throw new IOException("Cannot restore market " + id + ": " + incompatible.getMessage(), incompatible);
            }
        }
    }

    /**
     * Reuse the normal public arrival check in an isolated visit registry with no other occupants.
     * @param objects candidate object directory
     * @param worlds candidate world loader sharing restored zones and their saved state
     * @param player detached saved player with a confirmed arrival or return
     * @param location original arrival location, used to identify a rejected candidate
     * @throws IOException if the public arrival cannot be restored
     */
    private static void checkPublicArrival(ObjectManagement objects, WorldMaps worlds, Player player, PlayerLocation location)
            throws IOException {
        try {
            new PlayerVisits(objects, worlds).restoreArrival(player);
        } catch (IllegalArgumentException | IllegalStateException incompatible) {
            throw new IOException("Cannot restore public arrival in " + location.areaId().value()
                    + " at " + location.cell() + ": " + incompatible.getMessage(), incompatible);
        }
    }

    /**
     * Apply normal restoration, including the bounded recovery of a bound private visit.
     * @param runs saved index with known private instances
     * @param area restored area snapshot in the candidate edition
     * @param location exact saved character location
     * @param character exact character whose personal gates may be used
     * @return whether the player can resume in the restored area
     */
    private static boolean availableSavedPosition(RunBook runs, Area area, PlayerLocation location, String character) {
        var run = runs.run(location.areaId());
        return run.isPresent() && run.orElseThrow().bindings().containsKey(character)
                ? PlayerVisits.hasPrivateArrival(area, location.cell(), character) : area.isCellOpen(location.cell(), character);
    }

    /**
     * Preserve a valid public position even when only the character has ever been saved.
     * @param old previous definition and snapshot view
     * @param next exact candidate definition and snapshot view
     * @param location confirmed saved location without a separate area snapshot
     * @param character exact character identity
     * @return whether the previously usable position would become unavailable
     * @throws IOException if a previous or candidate map exists but cannot be restored
     */
    private static boolean unavailableWithoutSnapshot(Persistence old, Persistence next, PlayerLocation location,
                                                       String character) throws IOException {
        var zone = location.areaId().zoneMapId();
        if (zone.isEmpty()) {
            return false;
        }
        String map = zone.orElseThrow().replace(':', '/');
        if (!openOnNewZone(old, map, location, character)) {
            return false;
        }
        return !openOnNewZone(next, map, location, character);
    }

    /**
     * Check a fresh public zone using the named edition's terrain and default closed gates.
     * @param persistence exact edition to resolve
     * @param map canonical map snapshot address
     * @param location saved character position
     * @param character exact character identity
     * @return whether this edition could admit the character at the saved cell
     * @throws IOException if an existing map cannot be read
     */
    private static boolean openOnNewZone(Persistence persistence, String map, PlayerLocation location,
                                         String character) throws IOException {
        try {
            return new Zone(persistence.<de.jadventure.business.world.area.Map>load(map)).isCellOpen(location.cell(), character);
        } catch (NoSuchFileException absent) {
            return false;
        }
    }

    /**
     * Preserve every stable published stage and gate needed by an ongoing saved run.
     * @param old previous normal persistence view
     * @param next exact candidate persistence view
     * @param worlds isolated loader of candidate zones and their saved state
     * @param run still-valid exact private run and original bindings
     * @throws IOException if a map, stage, attempt or return cannot be restored
     */
    private static void checkRun(Persistence old, Persistence next, WorldMaps worlds, InstanceRun run) throws IOException {
        try {
            RunDefinition before = definition(old, run.mapId());
            RunDefinition after = definition(next, run.mapId());
            Instance instance = next.load(run.area().value().replace(':', '/'));
            var retained = after.stages().stream().map(stage -> stage.id() + ":" + stage.placement())
                    .collect(java.util.stream.Collectors.toSet());
            for (var stage : before.stages()) {
                if (!retained.contains(stage.id() + ":" + stage.placement())) {
                    throw new IOException("Missing stable stage " + stage.id() + " at " + stage.placement());
                }
            }
            if (!after.doors().containsAll(before.doors()) || !instance.map().id().equals(run.mapId())
                    || !after.stages().stream().map(RunDefinition.Stage::placement).collect(java.util.stream.Collectors.toSet())
                    .containsAll(run.objectives())) {
                throw new IOException("Missing original gates, map or saved stage");
            }
            if (run.attempt().isPresent() && (after.boss().isEmpty() || instance.npcs().stream()
                    .noneMatch(npc -> npc.npcId().equals(run.attempt().orElseThrow().boss())
                            && npc.placement().orElseThrow().id().equals(after.boss().orElseThrow().placement())))) {
                throw new IOException("Missing exact saved boss attempt");
            }
            for (var binding : run.bindings().values()) {
                checkReturn(worlds, binding);
            }
        } catch (IOException | RuntimeException incompatible) {
            throw new IOException("Cannot restore private run " + run.area().value() + ": " + incompatible.getMessage(), incompatible);
        }
    }

    /**
     * Check the actual public return including saved gates, NPC occupancy and normal bounded fallbacks.
     * @param worlds isolated candidate world loader using the exact saved zone attributes
     * @param binding saved character and its original entrance
     * @throws IOException if the destination cannot be loaded or has no usable arrival
     */
    private static void checkReturn(WorldMaps worlds, InstanceRun.Binding binding) throws IOException {
        PlayerLocation target = binding.returnTo();
        String map = target.areaId().zoneMapId().orElseThrow();
        if (!PlayerVisits.hasPrivateArrival(worlds.openZone(map), target.cell(), binding.character())) {
            throw new IOException("No available private return cell in " + map + " near " + target.cell());
        }
    }

    /**
     * Resolve the one normal private-run definition for this map.
     * @param persistence candidate or active loader
     * @param map canonical map address
     * @return current authored private run definition
     * @throws IOException if its catalogue or entry is missing
     */
    private static RunDefinition definition(Persistence persistence, String map) throws IOException {
        RunCatalog catalog = persistence.load(RunCatalog.ADDRESS);
        return catalog.definitions().stream().filter(entry -> entry.mapId().equals(map)).findFirst()
                .orElseThrow(() -> new IOException("Missing private run definition " + map));
    }

    /**
     * Derive a local archive path from a validated UUID only.
     * @param registry canonical registry directory
     * @param id archived release identity
     * @return exact child directory representing that immutable publication
     */
    private static Path directory(Path registry, UUID id) {
        return registry.resolve("release-" + id);
    }

    /**
     * Distinct selection token and content archive identity.
     * @param token exact current activation identity, changes on rollback
     * @param release immutable content archive identity
     */
    private record Publication(UUID token, UUID release) {
        /** @return stable operator-facing status fields */
        String description() {
            return "activation=" + token + " release=" + release;
        }
    }

    /**
     * Open server view of one immutable edition and its exclusive registry lock.
     * @param definitions exact active definitions separate from mutable snapshots
     * @param guard retained file lock
     */
    public record ActiveWorld(Map<String, AttributeMap> definitions, AutoCloseable guard) implements AutoCloseable {
        /** {@inheritDoc} */
        @Override
        public void close() throws IOException {
            try {
                guard.close();
            } catch (Exception failure) {
                throw new IOException("Cannot close the active world registry", failure);
            }
        }
    }

    /**
     * Ownership of an exact registry lock and the channel it uses.
     * @param channel retained lock channel
     * @param held file lock preventing cooperating writers or servers
     */
    private record Lock(FileChannel channel, FileLock held) implements AutoCloseable {
        /** {@inheritDoc} */
        @Override
        public void close() throws IOException {
            try (channel; held) {
                // Release the lock before the channel.
            }
        }
    }
}
