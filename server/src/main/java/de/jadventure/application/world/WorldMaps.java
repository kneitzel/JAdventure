package de.jadventure.application.world;

import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.ItemPlacement;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.NpcHabitat.RespawnKind;
import de.jadventure.business.world.area.Zone;
import de.jadventure.business.world.dungeon.RunCatalog;
import de.jadventure.business.world.dungeon.RunDefinition;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/**
 * Open shared zones and create independently identified instances from authored maps.
 *
 * <p>{@link #openZone(String)} opens or restores the shared zone for a map. {@link #createInstance(String)} starts a
 * separate load with a new identity and independent runtime state. Both use the map available through the managed
 * directory.</p>
 *
 * <p>Use the exact area's handle for live ground operations. {@link ObjectManagement} owns the loaded object's
 * identity, while the domain area owns the ground placement rules.
 * The current offline run catalogue determines which private placement is the boss.</p>
 */
@Singleton
public final class WorldMaps {
    /** Directory shared by all area callers. */
    private final ObjectManagement objects;
    /** Source of exact identities for first occupant creation. */
    private final Supplier<UUID> npcIds;
    /** Offline boss definitions associated with one live instance; weak keys follow area unload. */
    private final WeakHashMap<Area, Optional<String>> bossPlacements = new WeakHashMap<>();

    /**
     * Use the server's object manager for maps and runtime areas.
     * @param objects managed object directory
     */
    @Inject
    public WorldMaps(ObjectManagement objects) {
        this(objects, UUID::randomUUID);
    }

    /**
     * Allow a private simulation to choose reproducible initial occupant identities.
     * @param objects independent managed object directory
     * @param npcIds source of unique identities within this directory
     */
    public WorldMaps(ObjectManagement objects, Supplier<UUID> npcIds) {
        this.objects = Objects.requireNonNull(objects, "objects");
        this.npcIds = Objects.requireNonNull(npcIds, "NPC identities");
    }

    /**
     * Open the shared zone for a map, restoring its snapshot if one exists.
     * @param mapId map definition address
     * @return active zone for this map
     * @throws IOException if an existing snapshot cannot be restored or an item template cannot be loaded
     */
    public Zone openZone(String mapId) throws IOException {
        synchronized (objects) {
            Map definition = map(mapId);
            return objects.loadOrCreate("zone:" + definition.name(), Zone.class, () -> initializeArea(new Zone(definition)));
        }
    }

    /**
     * Initialize a configured public zone or restore an existing configured private instance.
     * @param area operator-assigned area
     * @throws IOException if the definition or instance snapshot cannot be opened
     */
    public void warmAssignment(AreaId area) throws IOException {
        if (area.zoneMapId().isPresent()) {
            openZone(area.zoneMapId().orElseThrow());
        } else {
            objects.load(area.value(), Instance.class);
        }
    }

    /**
     * Restore the exact revision of a dynamically reserved private instance.
     *
     * <p>The cluster worker calls this after claiming a new revision and before publishing the
     * assignment. A previous local load may belong to a superseded revision even when the stable
     * node name is identical. Invalidate its managed reference before loading the saved state so
     * prior visits cannot inherit the new authority.</p>
     * @param area newly reserved private assignment
     * @throws IOException if the current saved instance cannot be opened
     */
    public void warmPrivateAssignment(AreaId area) throws IOException {
        if (area.zoneMapId().isPresent()) {
            throw new IllegalArgumentException("Expected a dynamically reserved private instance");
        }
        objects.unload(area.value());
        objects.load(area.value(), Instance.class);
    }

    /**
     * Start a separate run on the current map.
     * @param mapId map definition address
     * @return a newly managed instance with an independent identity
     * @throws IOException if the map or one of its NPC or item templates cannot be loaded
     */
    public Instance createInstance(String mapId) throws IOException {
        synchronized (objects) {
            return objects.manage(stageInstance(mapId));
        }
    }

    /**
     * Prepare an independent initial instance to save before the assigned cluster node loads it.
     * @param mapId authored immutable map address
     * @return initialized instance which has no local runtime authority yet
     * @throws IOException if a map or its templates cannot be restored
     */
    Instance stageInstance(String mapId) throws IOException {
        return initializeArea(new Instance(map(mapId), UUID.randomUUID()));
    }

    /**
     * Coordinate private run termination with the object directory.
     * @return the directory owning the exact private loads
     */
    ObjectManagement directory() {
        return objects;
    }

    /**
     * Clear the runtime handle so every visit on this exact load loses its in-memory authority.
     * @param instance provisional or uncertain private area, never written by this operation
     */
    void withdrawPrivateLoad(Instance instance) {
        objects.unload("instance:" + instance.instanceId());
    }

    /**
     * Revoke the precise loaded area before any visit can publish stale data after ambiguous storage.
     * @param area affected managed area under its monitor
     */
    void withdrawWizardLoad(Area area) {
        objects.unload(PersistenceId.getId(area).replace('/', ':'));
    }

    /**
     * Remove an exact piece from the area load represented by the caller's handle.
     * @param handle managed reference obtained for the active area
     * @param pieceId piece to remove
     * @param now authoritative server time
     * @return the existing piece if it was present
     * @throws IOException if the handle is unloaded
     * @throws java.time.DateTimeException if the resulting deadline is outside the instant range
     */
    public Optional<ItemPiece> takeGroundPiece(ManagedObjectReference<? extends Area> handle, UUID pieceId, Instant now)
            throws IOException {
        Area area = handle.reference().orElseThrow(() -> new IOException("Area was unloaded"));
        return updateLiveArea(area, handle, () -> area.takeGroundPiece(pieceId, now));
    }

    /**
     * Refill due ground sites for an active or restorable area using the caller's server time.
     * @param areaId canonical area address
     * @param now authoritative time for this refill pass
     * @return new pieces in placement order
     * @throws IOException if the area or a required item template cannot be loaded
     */
    public List<ItemPiece> refillGroundItems(AreaId areaId, Instant now) throws IOException {
        Objects.requireNonNull(now, "server time");
        var link = objects.load(areaId.value(), Area.class);
        var handle = link.reference().orElseThrow();
        Area area = handle.reference().orElseThrow(() -> new IOException("Area was unloaded: " + areaId.value()));
        var due = new LinkedHashMap<ItemPlacement, ItemTemplate>();
        for (ItemPlacement placement : area.dueItemPlacements(now)) {
            due.put(placement, itemTemplate(placement));
        }
        return updateLiveArea(area, handle, () -> {
            var pieces = new ArrayList<ItemPiece>();
            due.forEach((placement, template) -> area.refillGroundSite(placement.id(), template, now)
                    .ifPresent(pieces::add));
            return List.copyOf(pieces);
        });
    }

    /**
     * Publish a mutation for this load of the area without resolving objects under its locks.
     * @param area area that was active when the work started
     * @param handle original managed reference
     * @param change short mutation of the given area
     * @param <T> mutation result type
     * @return mutation result
     * @throws IOException if the area was unloaded before publishing
     */
    private static <T> T updateLiveArea(Area area, ManagedObjectReference<? extends Area> handle, Supplier<T> change)
            throws IOException {
        synchronized (area) {
            synchronized (handle) {
                if (handle.reference().orElse(null) != area) {
                    throw new IOException("Area was unloaded: " + PersistenceId.getId(area));
                }
                return change.get();
            }
        }
    }

    /**
     * Prepare replacement definitions only for defeated actors whose placement enables respawn.
     * @param area current loaded area
     * @return required definitions keyed by stable placement ID
     * @throws IOException if a required replacement template cannot be resolved
     */
    java.util.Map<String, NpcTemplate> respawnTemplates(Area area) throws IOException {
        List<Map.NpcPlacement> replaced;
        synchronized (area) {
            replaced = area.npcs().stream().filter(npc -> npc.health() == 0).flatMap(npc -> npc.placement().stream())
                    .map(Npc.Placement::id).map(area::npcPlacement)
                    .filter(placement -> placement.habitat().respawn().kind() != RespawnKind.NONE).toList();
        }
        return npcTemplates(replaced);
    }

    /**
     * Resolve the authored nonordinary boss placement for a private area.
     * @param area current loaded area
     * @return configured boss placement when the map has a private run boss
     * @throws IOException if a configured catalogue cannot be read
     */
    Optional<String> bossPlacement(Area area) throws IOException {
        if (!(area instanceof Instance)) {
            return Optional.empty();
        }
        synchronized (bossPlacements) {
            Optional<String> cached = bossPlacements.get(area);
            if (cached != null) {
                return cached;
            }
        }
        Optional<String> placement = readBossPlacement(area.map());
        synchronized (bossPlacements) {
            return bossPlacements.computeIfAbsent(area, ignored -> placement);
        }
    }

    /**
     * Read the optional run catalogue without holding the area or cache monitor.
     * @param map current offline map definition
     * @return configured boss placement for a run of this map
     * @throws IOException if a configured catalogue cannot be loaded
     */
    private Optional<String> readBossPlacement(Map map) throws IOException {
        try {
            return objects.id(RunCatalog.ADDRESS, RunCatalog.class).get().definitions().stream()
                    .filter(definition -> definition.mapId().equals(map.id()))
                    .flatMap(definition -> definition.boss().stream()).map(RunDefinition.Stage::placement).findFirst();
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
    }

    /**
     * Resolve the specified immutable NPC definitions before publishing world changes.
     * @param placements exact placements that require a definition
     * @return definitions keyed by stable placement ID
     * @throws IOException if a template cannot be resolved
     */
    private java.util.Map<String, NpcTemplate> npcTemplates(List<Map.NpcPlacement> placements) throws IOException {
        var templates = new LinkedHashMap<String, NpcTemplate>();
        for (Map.NpcPlacement placement : placements) {
            try {
                NpcTemplate template = objects.id(placement.templateId(), NpcTemplate.class).get();
                for (int level = placement.habitat().minimumLevel(); level <= placement.habitat().maximumLevel(); level++) {
                    template.assess(level);
                }
                templates.put(placement.id(), template);
            } catch (IOException | ClassCastException | IllegalArgumentException failure) {
                throw new IOException("Cannot resolve template " + placement.templateId()
                        + " for placement " + placement.id() + ": " + failure.getMessage(), failure);
            }
        }
        return Collections.unmodifiableMap(templates);
    }

    /**
     * Prepare NPC and ground state before publishing a new area.
     * @param area freshly created zone or instance
     * @param <T> concrete area type
     * @return populated area
     * @throws IOException if a required definition cannot be loaded
     */
    private <T extends Area> T initializeArea(T area) throws IOException {
        var placements = area.map().npcPlacements();
        var templates = npcTemplates(placements);
        for (Map.NpcPlacement placement : placements) {
            area.spawnNpc(templates.get(placement.id()), placement, npcIds.get());
        }
        return placeGroundItems(area);
    }

    /**
     * Resolve all item definitions before publishing newly populated sites.
     * @param area area being started
     * @param <T> area type
     * @return area with its initial ground pieces
     * @throws IOException if an item template cannot be loaded
     */
    private <T extends Area> T placeGroundItems(T area) throws IOException {
        var templates = new ArrayList<ItemTemplate>();
        for (ItemPlacement placement : area.map().itemPlacements()) {
            templates.add(itemTemplate(placement));
        }
        area.placeGroundItems(templates);
        return area;
    }

    /**
     * Resolve an authored item's definition through the shared object directory.
     * @param placement configuration whose template is needed
     * @return matching item template
     * @throws IOException if the template is absent, invalid or of another type
     */
    private ItemTemplate itemTemplate(ItemPlacement placement) throws IOException {
        try {
            return objects.id(placement.templateId(), ItemTemplate.class).get();
        } catch (IOException | ClassCastException | IllegalArgumentException failure) {
            throw new IOException("Cannot resolve template " + placement.templateId()
                    + " for item placement " + placement.id(), failure);
        }
    }

    /**
     * Open the map's current definition through the normal object loader.
     * @param mapId map definition address
     * @return loaded map
     * @throws IOException if the map cannot be loaded
     */
    private Map map(String mapId) throws IOException {
        return objects.id(mapId, Map.class).get();
    }
}
