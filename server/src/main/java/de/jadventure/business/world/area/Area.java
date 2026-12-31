package de.jadventure.business.world.area;

import de.jadventure.persistence.Derived;
import de.jadventure.persistence.ManualAttributes;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.ValidationResult;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.NpcHabitat.RespawnKind;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.Npc.Motion;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.reward.NpcDefeat;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;

import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Shared state and snapshot format for a zone or instance.
 *
 * <h2>Definitions and live state</h2>
 * <p>A single immutable {@link Map} supplies the terrain, gates and authored placements. Each area
 * owns its own occupants, ground pieces, refill deadlines and open gates. New loads start with closed gates.
 * Restoration resolves the current map from its saved address and checks restored placements and gate
 * state against that definition.</p>
 *
 * <h2>Coordinating changes</h2>
 * <p>The area monitor guards mutable state. Transaction callers hold it while checking the active load,
 * staging related changes and publishing confirmed state. For example, ground edits can be applied
 * to a detached area, advanced with {@link #stageGroundVersion()} and copied back with
 * {@link #publishGround(Area)} after the save. The monitor alone does not establish a player's current
 * visit or permission to act.</p>
 *
 * <p>Use {@link #isCellOpen(Map.Cell, String)} for terrain and gate checks applicable to an admitted
 * character. Queries such as {@link #clearLine(Map.Cell, Map.Cell)} and
 * {@link #clearCombatLine(Map.Cell, Map.Cell)} cover distinct needs: combat also checks the ground surface
 * crossed by the segment.</p>
 */
public abstract sealed class Area extends GameObject permits Zone, Instance {
    /** Current definition resolved by the area's map ID. */
    @ManualAttributes("map")
    private final Map map;
    /** Open gates in this area only, guarded by its monitor. */
    @ManualAttributes("openGates")
    private final Set<String> openGates = new HashSet<>();
    /** Sites owned by this area, in placement order and guarded by its monitor. */
    @ManualAttributes("findSites")
    private final LinkedHashMap<String, PlacedSite> findSites = new LinkedHashMap<>();
    /** Loose ground pieces by ID, guarded by the area monitor. */
    @ManualAttributes("drops")
    private final LinkedHashMap<UUID, GroundDrop> drops = new LinkedHashMap<>();
    /** NPCs owned by this area in creation order, guarded by its monitor. */
    @ManualAttributes("npcs")
    private final LinkedHashMap<UUID, Npc> npcs = new LinkedHashMap<>();
    /** Current occupant of each represented placement, including a defeated actor until replacement. */
    @Derived
    private final LinkedHashMap<String, Npc> occupants = new LinkedHashMap<>();
    /** Fixed-clock replacement state saved alongside the affected placement. */
    @ManualAttributes("npcWaits")
    private final LinkedHashMap<String, NpcRespawnWait> npcWaits = new LinkedHashMap<>();
    /** Witnessed defeats whose rewards have yet to be confirmed, guarded by the area monitor. */
    @ManualAttributes("pendingVictories")
    private final LinkedHashMap<UUID, NpcDefeat> pendingVictories = new LinkedHashMap<>();
    /** Last committed area version, guarded by the area monitor. */
    @ManualAttributes("snapshotVersion")
    private long snapshotVersion;

    /**
     * Start an area with all gates closed.
     * @param map definition used by the area
     */
    protected Area(Map map) {
        super(map.name());
        this.map = map;
    }

    /**
     * Resolve the map reference and validate saved gate IDs against the current definition.
     * @param attributes saved area state
     */
    protected Area(Attributes attributes) {
        super(attributes);
        map = attributes.reference("map", Map.class);
        openGates.addAll(attributes.map().requireList("openGates", String.class));
        if (attributes.map().values().containsKey("findSites")) {
            restoreFindSites(attributes.objects("findSites", FindSite.class));
        }
        if (attributes.map().values().containsKey("drops")) {
            for (GroundDrop drop : attributes.objects("drops", GroundDrop.class)) {
                if ((drop.expiresAt() == null && !map.terrain().isWalkable(drop.cell())) || containsGroundId(drop.piece().pieceId())) {
                    throw new IllegalArgumentException("Invalid saved ground drop: " + drop.name());
                }
                drops.put(drop.piece().pieceId(), drop);
            }
        }
        restoreNpcs(attributes);
        if (attributes.map().values().containsKey("pendingVictories")) {
            for (NpcDefeat defeat : attributes.objects("pendingVictories", NpcDefeat.class)) {
                if (pendingVictories.putIfAbsent(defeat.npc(), defeat) != null) {
                    throw new IllegalArgumentException("Duplicated pending victory: " + defeat.npc());
                }
            }
        }
        snapshotVersion = attributes.map().snapshotVersion();
    }

    /**
     * Restore owned NPCs and fixed-clock waits using the current map's placement identities.
     * @param attributes saved area state
     * @throws IllegalArgumentException if saved placements or replacement reservations are inconsistent
     */
    private void restoreNpcs(Attributes attributes) {
        if (attributes.map().values().containsKey("npcs")) {
            for (Npc npc : attributes.objects("npcs", Npc.class)) {
                npc.placement().ifPresent(saved -> {
                    if (npc.summon().isPresent()) {
                        if (!(this instanceof Instance) || map.npcPlacements().stream().anyMatch(placement -> placement.id().equals(saved.id()))) {
                            throw new IllegalArgumentException("Invalid owned summon placement: " + saved.id());
                        }
                        map.requireCell(npc.summon().orElseThrow().home());
                    } else {
                        npcPlacement(saved.id());
                    }
                    map.requireCell(saved.position());
                });
                addNpc(npc);
            }
        }
        if (attributes.map().values().containsKey("npcWaits")) {
            var reserved = new HashSet<>(npcs.keySet());
            for (NpcRespawnWait wait : attributes.objects("npcWaits", NpcRespawnWait.class)) {
                Npc defeated = occupants.get(wait.name());
                if (defeated == null || defeated.health() != 0 || !reserved.add(wait.successor())
                        || npcPlacement(wait.name()).habitat().respawn().kind() != RespawnKind.FIXED
                        || npcWaits.putIfAbsent(wait.name(), wait) != null) {
                    throw new IllegalArgumentException("Invalid saved NPC respawn: " + wait.name());
                }
            }
        }
    }

    /**
     * Find the current map definition or an exact attempt-owned dynamic placement.
     * @param id original placement or its authenticated summon slot ID
     * @return matching authored or confirmed dynamic placement
     * @throws IllegalArgumentException if it is absent
     */
    public final synchronized NpcPlacement npcPlacement(String id) {
        return map.npcPlacements().stream().filter(placement -> placement.id().equals(id)).findFirst()
                .or(() -> Optional.ofNullable(occupants.get(id)).flatMap(Npc::summonedPlacement))
                .orElseThrow(() -> new IllegalArgumentException("Unknown saved NPC placement: " + id));
    }

    /** @return an immutable copy of the area's current NPCs in creation order */
    public final synchronized List<Npc> npcs() {
        return List.copyOf(npcs.values());
    }

    /**
     * Create a separate unplaced NPC from its template.
     * @param template reusable initial state
     * @return created NPC in this area
     */
    public final synchronized Npc spawnNpc(NpcTemplate template) {
        Npc npc = new Npc(template);
        addNpc(npc);
        return npc;
    }

    /**
     * Create the first occupant of an authored placement in this particular area.
     * @param template reusable initial state
     * @param placement placement from the area's current map
     * @return created NPC
     * @throws IllegalArgumentException if the placement does not match the map or is already represented
     */
    public final synchronized Npc spawnNpc(NpcTemplate template, NpcPlacement placement) {
        return spawnNpc(template, placement, UUID.randomUUID());
    }

    /**
     * Create the first occupant using a server-chosen or isolated simulation identity.
     * @param template reusable initial state
     * @param placement placement in this area's current map
     * @param id exact first spawn identity
     * @return created NPC in this area
     * @throws IllegalArgumentException if the placement or identity is incompatible
     */
    public final synchronized Npc spawnNpc(NpcTemplate template, NpcPlacement placement, UUID id) {
        if (!map.npcPlacements().contains(placement)) {
            throw new IllegalArgumentException("NPC placement does not belong to " + map.id());
        }
        Npc npc = Npc.atPlacement(template, placement, id);
        if (!isCellOpen(placement.position()) || blocksNpc(placement.position(), npc)) {
            npc.confirmMotion(placement.position(), Motion.WAITING, 0);
        }
        addNpc(npc);
        return npc;
    }

    /**
     * Publish one new owned NPC and its unique placement, if present.
     * @param npc already validated actor
     */
    private void addNpc(Npc npc) {
        if (npcs.containsKey(npc.npcId()) || npc.placement().filter(item -> occupants.containsKey(item.id())).isPresent()) {
            throw new IllegalArgumentException("Duplicate NPC ID or placement in " + map.id() + ": " + npc.npcId());
        }
        npcs.put(npc.npcId(), npc);
        npc.placement().ifPresent(item -> occupants.put(item.id(), npc));
    }

    /**
     * Record a definitive death in a fixed-clock placement if no deadline has been reserved yet.
     * @param npc exact defeated occupant of the placement
     * @param now bounded source of wall-clock time for the phase
     */
    public final synchronized void markFixedNpcWait(Npc npc, Instant now) {
        npc.placement().ifPresent(saved -> {
            var policy = npcPlacement(saved.id()).habitat().respawn();
            if (npc.health() == 0 && occupants.get(saved.id()) == npc && policy.kind() == RespawnKind.FIXED) {
                npcWaits.computeIfAbsent(saved.id(), id -> new NpcRespawnWait(id, now.plusSeconds(policy.seconds())));
            }
        });
    }

    /**
     * Read the durable replacement deadline, when one has begun.
     * @param placement exact placement ID
     * @return reserved fixed-clock replacement or empty
     */
    public final synchronized Optional<NpcRespawnWait> npcWait(String placement) {
        return Optional.ofNullable(npcWaits.get(placement));
    }

    /**
     * Replace exactly the defeated occupant after the caller validates deadline and physical occupancy.
     * @param defeated actor still owned by this area
     * @param template prepared definition from the current placement
     * @param successor reserved replacement identity
     * @return newly placed actor or empty if the previous occupant is no longer waiting
     */
    public final synchronized Optional<Npc> replaceNpc(Npc defeated, NpcTemplate template, UUID successor) {
        if (defeated.health() != 0 || defeated.placement().isEmpty()) {
            return Optional.empty();
        }
        String id = defeated.placement().orElseThrow().id();
        if (occupants.get(id) != defeated || npcs.containsKey(successor)) {
            return Optional.empty();
        }
        Npc replacement = Npc.atPlacement(template, npcPlacement(id), successor);
        occupants.remove(id);
        npcs.remove(defeated.npcId());
        addNpc(replacement);
        npcWaits.remove(id);
        return Optional.of(replacement);
    }

    /**
     * Whether a living ground NPC occupies the given cell for another NPC.
     * @param cell observed cell
     * @param except NPC that may remain on its own cell, or null
     * @return whether the cell is physically occupied by an NPC
     */
    public final synchronized boolean blocksNpc(Cell cell, Npc except) {
        return npcs.values().stream().anyMatch(npc -> npc != except && npc.blocksNpcs()
                && npc.placement().filter(item -> item.position().equals(cell)).isPresent());
    }

    /**
     * Access the map definition used by this area.
     * @return shared definition
     */
    public final Map map() {
        return map;
    }

    /**
     * Inspect a gate in this area.
     * @param gate stable gate ID from the map
     * @return whether the gate is open
     */
    public final synchronized boolean isGateOpen(String gate) {
        return isGateOpen(gate, null);
    }

    /**
     * Query the gate for an exact admitted character when personal states are supported.
     * @param gate authored gate ID
     * @param character canonical player address, or null for common state
     * @return whether that character can pass the gate
     */
    public final synchronized boolean isGateOpen(String gate, String character) {
        requireGate(gate);
        return openGates.contains(gate) || character != null && isPersonalGateOpen(gate, character);
    }

    /**
     * Resolve an optional character-specific opening in specialized areas.
     * @param gate authored gate ID already validated by the caller
     * @param character canonical player address
     * @return whether a personal opening grants passage
     */
    protected boolean isPersonalGateOpen(String gate, String character) {
        return false;
    }

    /**
     * Check the terrain and current gates on a cell.
     * @param cell requested position
     * @return whether the terrain is walkable and every gate on the cell is open
     */
    public final synchronized boolean isCellOpen(Map.Cell cell) {
        return isCellOpen(cell, null);
    }

    /**
     * Check both terrain and doors open for the exact player.
     * @param cell requested position
     * @param character canonical player address, or null for common state
     * @return whether the player can occupy this cell
     */
    public final synchronized boolean isCellOpen(Map.Cell cell, String character) {
        return map.terrain().isWalkable(cell) && map.gates().entrySet().stream()
                .noneMatch(gate -> gate.getValue().equals(cell) && !isGateOpen(gate.getKey(), character));
    }

    /** Advance the checked attribute revision of a detached private area mutation. */
    protected final synchronized void stagePrivateChange() {
        snapshotVersion = Math.incrementExact(snapshotVersion);
    }

    /**
     * Transfer the durable gate state and the optional exact reset occupant to the current load.
     * @param committed detached snapshot committed in the same private-run batch
     * @param reset authored boss placement replaced by that successful batch, or null for a gate change
     */
    protected final synchronized void publishPrivateChange(Area committed, String reset) {
        publishEncounterChange(committed, reset == null ? Set.of() : Set.of(reset));
    }

    /**
     * Publish already confirmed gate and exact occupant changes without replacing independent bodies.
     * @param committed detached snapshot proven by the same private-run transaction
     * @param changed original placement identities to add, update or withdraw
     */
    protected final synchronized void publishEncounterChange(Area committed, Set<String> changed) {
        openGates.clear();
        openGates.addAll(committed.openGates);
        for (String placement : changed) {
            Npc previous = occupants.get(placement);
            Npc replacement = committed.occupants.get(placement);
            if (previous != null && replacement != null && previous.npcId().equals(replacement.npcId())) {
                previous.publishEncounterReset(replacement);
            } else {
                if (previous != null) {
                    removeEncounterOccupant(placement);
                }
                if (replacement != null) {
                    addNpc(replacement);
                }
            }
            npcWaits.remove(placement);
        }
        snapshotVersion = committed.snapshotVersion;
    }

    /**
     * Stage a new encounter-owned body in a detached area after the caller validates the exact position.
     * @param body captured original summon and its checked placement
     */
    protected final synchronized void addEncounterSummon(Npc body) {
        var placement = body.summonedPlacement().orElseThrow();
        map.requireCell(placement.position());
        if (map.npcPlacements().stream().anyMatch(authored -> authored.id().equals(placement.id()))) {
            throw new IllegalArgumentException("Summon collides with an authored placement");
        }
        addNpc(body);
    }

    /**
     * Stage withdrawal of an owned body and its own pending temporary state.
     * @param placement exact observed placement belonging to the caller's confirmed attempt
     */
    protected final synchronized void removeEncounterOccupant(String placement) {
        var npc = occupants.remove(placement);
        if (npc != null) {
            npcs.remove(npc.npcId());
            pendingVictories.remove(npc.npcId());
            npcWaits.remove(placement);
        }
    }

    /**
     * Reset just the placed boss so late actions cannot address the replacement.
     * @param placement stable authored boss placement
     * @param template current reusable NPC definition
     * @return the new exact exemplar
     * @throws IllegalStateException if the previous victory remains pending
     * @throws IllegalArgumentException if the authored occupant cannot be reset
     */
    protected final synchronized Npc resetPrivateOccupant(String placement, NpcTemplate template) {
        return resetPrivateOccupant(placement, template, false);
    }

    /**
     * Replace the original boss using either legacy template resolution or already captured encounter stats.
     * @param placement original boss placement in this instance
     * @param template current reusable definition for the replacement's defense
     * @param captured whether to retain the previous body's captured stats and configuration
     * @return revised exact new occupant
     */
    protected final synchronized Npc resetPrivateOccupant(String placement, NpcTemplate template, boolean captured) {
        Npc original = occupants.get(placement);
        if (original == null) {
            throw new IllegalArgumentException("Unknown private boss occupant");
        }
        if (pendingVictories.containsKey(original.npcId()) || original.health() == 0) {
            throw new IllegalStateException("Defeated bosses must settle before resetting");
        }
        var replacement = captured ? Npc.recreateCaptured(original, template, npcPlacement(placement))
                : Npc.recreate(template, npcPlacement(placement), original);
        occupants.remove(placement);
        npcs.remove(original.npcId());
        npcWaits.remove(placement);
        addNpc(replacement);
        return replacement;
    }

    /**
     * Verify the center-to-center cell line including both cells at an exact corner crossing.
     * @param from source cell
     * @param to target cell
     * @return whether all touched cells and gates are open
     */
    public final synchronized boolean clearLine(Cell from, Cell to) {
        return clearLine(from, to, this::isCellOpen);
    }

    /**
     * Check both the ordinary line barriers and the ground surface crossed by a combat effect.
     * @param from exact source ground cell
     * @param to exact target ground cell
     * @return whether the line between their effect heights stays above ground
     */
    public final synchronized boolean clearCombatLine(Cell from, Cell to) {
        double dx = (long) to.x() - from.x();
        double dy = (long) to.y() - from.y();
        double length = dx * dx + dy * dy;
        double origin = (long) map.terrain().elevation(from) + 1;
        double height = (long) map.terrain().elevation(to) - map.terrain().elevation(from);
        return clearLine(from, to, cell -> {
            double at = length == 0 ? 0 : (dx * (cell.x() - (double) from.x()) + dy * (cell.y() - (double) from.y())) / length;
            return isCellOpen(cell) && map.terrain().elevation(cell) < origin + height * at;
        });
    }

    /**
     * Walk each touched cell of the ordinary supercover segment under the current area monitor.
     * @param from source cell
     * @param to target cell
     * @param traversable exact per-cell line predicate
     * @return whether the whole segment passes its predicate
     */
    private boolean clearLine(Cell from, Cell to, java.util.function.Predicate<Cell> traversable) {
        int x = from.x();
        int y = from.y();
        int dx = Math.abs(to.x() - x);
        int dy = Math.abs(to.y() - y);
        int sx = Integer.compare(to.x(), x);
        int sy = Integer.compare(to.y(), y);
        int ix = 0;
        int iy = 0;
        while (ix < dx || iy < dy) {
            if (!traversable.test(new Cell(x, y))) {
                return false;
            }
            long horizontal = (2L * ix + 1) * dy;
            long vertical = (2L * iy + 1) * dx;
            if (horizontal == vertical && (!traversable.test(new Cell(x + sx, y))
                    || !traversable.test(new Cell(x, y + sy)))) {
                return false;
            }
            if (horizontal <= vertical) {
                x += sx;
                ix++;
            }
            if (horizontal >= vertical) {
                y += sy;
                iy++;
            }
        }
        return traversable.test(to);
    }

    /**
     * Open or close a gate in this area.
     * @param gate stable gate ID from the map
     * @param open desired state
     */
    public final synchronized void setGateOpen(String gate, boolean open) {
        setGateOpen(gate, open, Instant.now());
    }

    /**
     * Change a gate while checking that it leaves currently active loose pieces reachable.
     * @param gate stable gate ID from the map
     * @param open desired state
     * @param now authoritative timestamp for ground expiry
     */
    public final synchronized void setGateOpen(String gate, boolean open, Instant now) {
        requireGate(gate);
        if (!open && !gateCanClose(gate, now)) {
            throw new IllegalArgumentException("Door would block a ground piece");
        }
        if (open) {
            openGates.add(gate);
        } else {
            openGates.remove(gate);
        }
    }

    /**
     * Check whether this gate can close while preserving access to its ground pieces.
     * @param gate stable gate ID from this area's map
     * @param now use this time for availability, or {@link Instant#MIN} to require physical removal of expired pieces
     * @return whether the gate cell is free of a qualifying loose or authored piece
     */
    public final synchronized boolean gateCanClose(String gate, Instant now) {
        requireGate(gate);
        var cell = map.gates().get(gate);
        return drops.values().stream().noneMatch(drop -> !drop.expired(now) && drop.cell().equals(cell))
                && findSites.values().stream().noneMatch(site -> site.placement().position().equals(cell)
                        && site.state().view(site.placement()).piece().isPresent());
    }

    /**
     * Populate all authored sites before the new area is published.
     * @param templates item templates in map placement order
     * @throws IllegalArgumentException if the templates do not match the placements
     * @throws IllegalStateException if the area already owns sites
     */
    public final synchronized void placeGroundItems(List<ItemTemplate> templates) {
        if (!findSites.isEmpty()) {
            throw new IllegalStateException("Find sites already exist in " + map.id());
        }
        var placements = map.itemPlacements();
        if (templates.size() != placements.size()) {
            throw new IllegalArgumentException("Missing item template for " + map.id());
        }
        var prepared = new LinkedHashMap<String, PlacedSite>();
        for (int i = 0; i < placements.size(); i++) {
            var placement = placements.get(i);
            prepared.put(placement.id(), new PlacedSite(placement, new FindSite(placement, templates.get(i))));
        }
        findSites.putAll(prepared);
    }

    /**
     * Read an immutable view of this area's sites, including empty sites.
     * @return ordered find site states
     */
    public final synchronized List<FindSite.View> findSites() {
        return findSites.values().stream().map(site -> site.state().view(site.placement())).toList();
    }

    /**
     * Remove the exact piece inside a transaction that has verified this area's active load.
     * @param pieceId piece identity expected by the caller
     * @param now controlled server time
     * @return the same item piece, when present in this area
     * @throws java.time.DateTimeException if the resulting deadline is outside the instant range
     */
    public final synchronized Optional<ItemPiece> takeGroundPiece(UUID pieceId, Instant now) {
        return takeGroundPiece(pieceId, "", now);
    }

    /**
     * Take an exact available ground piece under the area's transaction lock.
     * @param pieceId piece identity expected by the caller
     * @param owner canonical authorized character key, or empty for public access
     * @param now controlled server time
     * @return exact piece when accessible to this caller
     */
    public final synchronized Optional<ItemPiece> takeGroundPiece(UUID pieceId, String owner, Instant now) {
        Objects.requireNonNull(pieceId, "piece ID");
        Objects.requireNonNull(now, "server time");
        GroundDrop drop = drops.get(pieceId);
        if (drop != null) {
            if (isCellOpen(drop.cell()) && drop.available(owner, now)) {
                drops.remove(pieceId);
                return Optional.of(drop.piece());
            }
            return Optional.empty();
        }
        for (PlacedSite site : findSites.values()) {
            Optional<ItemPiece> piece = site.state().take(pieceId, now, site.placement().refillSeconds());
            if (piece.isPresent()) {
                return piece;
            }
        }
        return Optional.empty();
    }

    /**
     * Find the cell of either an authored find or a dropped piece still present in the area.
     * @param id expected piece UUID
     * @return cell when the exact piece is on the ground
     */
    public final synchronized Optional<Map.Cell> groundCell(UUID id) {
        GroundDrop drop = drops.get(id);
        if (drop != null) {
            return Optional.of(drop.cell()).filter(this::isCellOpen);
        }
        return findSites.values().stream()
                .filter(site -> site.state().view(site.placement()).piece().filter(piece -> piece.pieceId().equals(id)).isPresent())
                .map(site -> site.placement().position())
                .findFirst();
    }

    /**
     * Find the cell only when its item is currently accessible to the given viewer.
     * @param id expected piece UUID
     * @param owner canonical authorized character key, or empty for public access
     * @param now authoritative server time
     * @return exact ground cell if accessible
     */
    public final synchronized Optional<Map.Cell> groundCell(UUID id, String owner, Instant now) {
        GroundDrop drop = drops.get(id);
        return drop != null && !drop.available(owner, now) ? Optional.empty() : groundCell(id);
    }

    /**
     * Release loose pieces available to a particular owner or the public.
     * @param owner canonical authorized character key, or empty for public access
     * @param now authoritative server time
     * @return only currently accessible loose pieces
     */
    public final synchronized List<GroundDrop> visibleDrops(String owner, Instant now) {
        return drops.values().stream().filter(drop -> isCellOpen(drop.cell()) && drop.available(owner, now)).toList();
    }

    /**
     * Discard completed voluntary drop lifetimes inside a staged persistence transaction.
     * @param now authoritative server time
     * @return whether a loose piece was removed
     */
    public final synchronized boolean expireDrops(Instant now) {
        return drops.values().removeIf(drop -> drop.expired(now));
    }

    /** @return loose pieces in their placement order */
    public final synchronized List<GroundDrop> drops() {
        return List.copyOf(drops.values());
    }

    /**
     * Place a piece on walkable ground in a staged area.
     * @param cell accepted position of the dropping player
     * @param piece exact piece being detached from the player
     * @throws IllegalArgumentException if the cell is blocked or the identity already present
     */
    public final synchronized void dropPiece(Map.Cell cell, ItemPiece piece) {
        addDrop(new GroundDrop(cell, piece));
    }

    /**
     * Drop an exact formerly carried piece with protection for its confirmed owner.
     * @param cell current authorized position
     * @param piece exact piece being detached
     * @param owner canonical owning player key
     * @param now authoritative decision time
     */
    public final synchronized void dropPiece(Map.Cell cell, ItemPiece piece, String owner, Instant now) {
        addDrop(new GroundDrop(cell, piece, owner, now));
    }

    /**
     * Prevent collisions or placement outside open terrain before mutating staged ground.
     * @param drop immutable loose piece with its intended position and lifetime
     */
    private void addDrop(GroundDrop drop) {
        if (!isCellOpen(drop.cell()) || containsGroundId(drop.piece().pieceId())) {
            throw new IllegalArgumentException("Cannot drop piece on " + drop.cell());
        }
        drops.put(drop.piece().pieceId(), drop);
    }

    /** @return last confirmed storage revision of this runtime area */
    public final synchronized long snapshotVersion() {
        return snapshotVersion;
    }

    /**
     * Remove an unowned persistent loose piece from a detached wizard candidate.
     * @param id exact public piece identity from the area's current state
     * @return the detached old piece and its location
     * @throws IllegalArgumentException if the piece was removed, is a find site or belongs to a player's drop
     */
    public final synchronized GroundDrop removePublicDrop(UUID id) {
        var drop = drops.get(id);
        if (drop == null || !drop.owner().isEmpty()) {
            throw new IllegalArgumentException("No unowned loose piece " + id);
        }
        drops.remove(id);
        return drop;
    }

    /**
     * Publish one already committed NPC location together with the new area revision.
     * @param committed accepted detached area snapshot
     * @param id exact NPC still present in this same area
     */
    public final synchronized void publishNpcPosition(Area committed, UUID id) {
        var replacement = committed.npcs.get(id);
        var npc = npcs.get(id);
        npc.confirmMotion(replacement.placement().orElseThrow().position(), replacement.motion(), replacement.waypoint());
        snapshotVersion = committed.snapshotVersion;
    }

    /** Advance the storage version of a detached candidate before its atomic save. */
    public final synchronized void stageGroundVersion() {
        snapshotVersion = Math.incrementExact(snapshotVersion);
    }

    /**
     * Publish the ground of a detached candidate already committed under this area's monitor.
     * @param committed detached snapshot of this same area
     */
    public final synchronized void publishGround(Area committed) {
        findSites.clear();
        findSites.putAll(committed.findSites);
        drops.clear();
        drops.putAll(committed.drops);
        snapshotVersion = committed.snapshotVersion;
    }

    /**
     * Remember the area's authoritative death transition until a reward booking confirms it.
     * @param defeat witnessed simulation result
     * @throws IllegalStateException if the same exemplar already has a pending defeat
     */
    public final synchronized void recordDefeat(NpcDefeat defeat) {
        if (pendingVictories.putIfAbsent(defeat.npc(), defeat) != null) {
            throw new IllegalStateException("Defeat already registered: " + defeat.npc());
        }
    }

    /**
     * Access an exact pending victory in this area.
     * @param npc defeated exemplar UUID
     * @return witnessed defeat awaiting booking, if present
     */
    public final synchronized Optional<NpcDefeat> pendingVictory(UUID npc) {
        return Optional.ofNullable(pendingVictories.get(npc));
    }

    /** @return pending defeat UUIDs available to the server's settlement loop */
    public final synchronized List<UUID> pendingVictories() {
        return List.copyOf(pendingVictories.keySet());
    }

    /**
     * Remove an exact pending victory and advance the version of a detached booking candidate.
     * @param npc defeated exemplar UUID
     * @throws IllegalStateException if this candidate does not contain the witnessed victory
     */
    public final synchronized void stageVictory(UUID npc) {
        if (!pendingVictories.containsKey(npc)) {
            throw new IllegalStateException("Missing pending victory: " + npc);
        }
        long nextVersion = Math.incrementExact(snapshotVersion);
        pendingVictories.remove(npc);
        snapshotVersion = nextVersion;
    }

    /**
     * Publish the pending victory list and version from a successful atomic confirmation.
     * @param committed detached snapshot of this same area
     */
    public final synchronized void publishVictory(Area committed) {
        pendingVictories.clear();
        pendingVictories.putAll(committed.pendingVictories);
        snapshotVersion = committed.snapshotVersion;
    }

    /**
     * Reconcile a single known victory after a lost commit response while preserving other live events.
     * @param npc exactly the victory already confirmed in the reward ledger
     * @param committed the current stored area from the same atomic batch
     * @throws IllegalStateException if the saved area does not contain the confirmed version
     */
    public final synchronized void recoverVictory(UUID npc, Area committed) {
        if (committed.pendingVictory(npc).isPresent() || committed.snapshotVersion < snapshotVersion) {
            throw new IllegalStateException("Stored area does not reflect reward confirmation: " + npc);
        }
        pendingVictories.remove(npc);
        snapshotVersion = committed.snapshotVersion;
    }

    /**
     * Check both loose pieces and present or reserved site identities.
     * @param id piece identity
     * @return whether the area already owns that identity
     */
    private boolean containsGroundId(UUID id) {
        return drops.containsKey(id) || findSites.values().stream().anyMatch(site -> site.state().pieceId().equals(id));
    }

    /**
     * Identify which sites are due for a refill at the supplied time.
     * @param now controlled server time
     * @return placements needing new pieces
     */
    public final synchronized List<ItemPlacement> dueItemPlacements(Instant now) {
        Objects.requireNonNull(now, "server time");
        return findSites.values().stream().filter(site -> site.state().refillDue(now)).map(PlacedSite::placement).toList();
    }

    /**
     * Refill one configured site if it is still due.
     * @param placementId stable ID of the site in this area
     * @param template reusable state of the replacement
     * @param now controlled server time
     * @return the new piece, when a refill occurred
     * @throws IllegalArgumentException if the site is unknown or the template does not match it
     */
    public final synchronized Optional<ItemPiece> refillGroundSite(String placementId, ItemTemplate template, Instant now) {
        Objects.requireNonNull(now, "server time");
        PlacedSite site = findSites.get(placementId);
        if (site == null) {
            throw new IllegalArgumentException("Unknown find site: " + placementId);
        }
        return site.state().refill(site.placement(), template, now);
    }

    /**
     * Validate the saved placements and piece uniqueness before publishing the area.
     * @param savedSites sites decoded from the area's snapshot
     * @throws IllegalArgumentException if the saved placements or piece identities conflict
     */
    private void restoreFindSites(List<FindSite> savedSites) {
        var placements = map.itemPlacements().stream().collect(Collectors.toMap(ItemPlacement::id, Function.identity()));
        var pieceIds = new HashSet<UUID>();
        for (FindSite site : savedSites) {
            ItemPlacement placement = placements.get(site.name());
            if (placement == null || findSites.putIfAbsent(site.name(), new PlacedSite(placement, site)) != null) {
                throw new IllegalArgumentException("Incompatible saved item placement: " + site.name());
            }
            if (!pieceIds.add(site.pieceId())) {
                throw new IllegalArgumentException("Duplicate saved piece ID at " + site.name());
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    protected void collectProblems(List<ValidationResult.Problem> problems) {
        super.collectProblems(problems);
        for (String gate : openGates) {
            if (!map.gates().containsKey(gate)) {
                problems.add(new ValidationResult.Problem("unknown-gate", "openGates", "Unknown gate " + gate));
            }
        }
    }

    /** {@inheritDoc} */
    @Override
    protected synchronized void writeAttributes(java.util.Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("map", map.id());
        attributes.put("openGates", openGates.stream().sorted().toList());
        if (!npcs.isEmpty()) {
            attributes.put("npcs", npcs.values().stream().map(Npc::attributes).toList());
        }
        if (!npcWaits.isEmpty()) {
            attributes.put("npcWaits", npcWaits.values().stream().map(NpcRespawnWait::attributes).toList());
        }
        if (!findSites.isEmpty()) {
            attributes.put("findSites", findSites.values().stream().map(PlacedSite::state).map(FindSite::attributes).toList());
        }
        if (!drops.isEmpty()) {
            attributes.put("drops", drops.values().stream().map(GroundDrop::attributes).toList());
        }
        if (!pendingVictories.isEmpty()) {
            attributes.put("pendingVictories", pendingVictories.values().stream().map(NpcDefeat::attributes).toList());
        }
        if (snapshotVersion > 0) {
            attributes.put(AttributeMap.SNAPSHOT_VERSION, snapshotVersion);
        }
    }

    /**
     * Reject gate IDs absent from this area's definition.
     * @param gate requested gate ID
     * @throws IllegalArgumentException if the gate is unknown
     */
    private void requireGate(String gate) {
        if (!map.gates().containsKey(gate)) {
            throw new IllegalArgumentException("Unknown gate " + gate + " in " + map.id());
        }
    }

    /**
     * Link runtime site state to the authored configuration resolved by the area.
     * @param placement current placement from the map definition
     * @param state this area's saved site state
     */
    private record PlacedSite(ItemPlacement placement, FindSite state) {
    }
}
