package de.jadventure.business.world.area;

import de.jadventure.business.world.travel.Passage;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Immutable definition of the geometry and placements of a playable area.
 *
 * <h2>Definition and identity</h2>
 * <p>The map name is the key used by {@link #id()}. A definition supplies terrain, authored starting
 * cells and entries, gates, protected settlement rectangles, exits and the positions of initial game
 * objects. Construction validates that planned objects and routing points fit the definition. Use
 * {@link #entry(String)} for named arrival cells and {@link #allowsHarm(Cell, Cell)} for the
 * definition-level rules of a harmful action.</p>
 *
 * <h2>Loaded state</h2>
 * <p>A shared {@link Zone} and distinct {@link Instance} loads can refer to this same definition.
 * Mutable gate, occupant and ground state belongs to {@link Area}. Its snapshot stores this map's
 * stable address. The definition at that address is chosen from the currently available authored
 * world when the area is restored.</p>
 */
@Getter
@Accessors(fluent = true)
public final class Map extends GameObject {
    /** Syntax for the key used in the map and zone addresses. */
    private static final Pattern KEY = Pattern.compile("[a-z0-9][a-z0-9_-]*");
    /** Name of the existing default entry. */
    private static final String START_ENTRY = "start";
    /** Number of columns in the grid. */
    @ManualAttributes("width")
    private final int width;
    /** Number of rows in the grid. */
    @ManualAttributes("height")
    private final int height;
    /** Starting cell. */
    @ManualAttributes("start")
    private final Cell start;
    /** Gate placements by their stable IDs. */
    @ManualAttributes("gates")
    private final java.util.Map<String, Cell> gates;
    /** NPC placements in the order they are created in a new run. */
    @ManualAttributes("npcPlacements")
    private final List<NpcPlacement> npcPlacements;
    /** Ground item placements keyed by their stable IDs. */
    @ManualAttributes("itemPlacements")
    private final List<ItemPlacement> itemPlacements;
    /** Immutable terrain used by all managed areas of this definition. */
    @ManualAttributes({"terrain", "elevations", "decorations"})
    private final Terrain terrain;
    /** Additional named entry cells, excluding the existing default entry. */
    @ManualAttributes("entries")
    private final java.util.Map<String, Cell> entries;
    /** Rectangles protected against harmful action segments. */
    @ManualAttributes("protectionZones")
    private final List<ProtectionZone> protectionZones;
    /** Named public exits belonging to this map definition. */
    @ManualAttributes("transitions")
    private final java.util.Map<String, Transition> transitions;

    /** Named authored private storage and outfit contacts in the current definition. */
    @ManualAttributes("storageContacts")
    private final java.util.Map<String, Cell> storageContacts;
    /**
     * Create a definition with validated bounds and placements.
     * @param name map key
     * @param width number of columns
     * @param height number of rows
     * @param start starting cell
     * @param gates placements keyed by gate ID
     */
    public Map(String name, int width, int height, Cell start, java.util.Map<String, Cell> gates) {
        this(name, width, height, start, gates, List.of());
    }

    /**
     * Create a definition with validated terrain and NPC placements.
     * @param name map key
     * @param width number of columns
     * @param height number of rows
     * @param start starting cell
     * @param gates placements keyed by gate ID
     * @param npcPlacements ordered NPC placements
     * @throws IllegalArgumentException if the map key, dimensions or placements are invalid
     */
    public Map(String name, int width, int height, Cell start, java.util.Map<String, Cell> gates,
               List<NpcPlacement> npcPlacements) {
        this(name, Terrain.implicit(width, height), start, gates, npcPlacements, java.util.Map.of(), List.of());
    }

    /**
     * Create a definition with validated terrain, NPC placements and item placements.
     * @param name map key
     * @param width number of columns
     * @param height number of rows
     * @param start starting cell
     * @param gates placements keyed by gate ID
     * @param npcPlacements ordered NPC placements
     * @param itemPlacements ordered item placements
     * @throws IllegalArgumentException if the map key, dimensions or placements are invalid
     */
    public Map(String name, int width, int height, Cell start, java.util.Map<String, Cell> gates,
               List<NpcPlacement> npcPlacements, List<ItemPlacement> itemPlacements) {
        this(name, Terrain.implicit(width, height), start, gates, npcPlacements,
                java.util.Map.of(), List.of(), itemPlacements);
    }

    /**
     * Create a definition with authored terrain, entries, protection and placements.
     * @param name map key
     * @param terrain immutable map geometry and ground
     * @param start default entry
     * @param gates placements keyed by gate ID
     * @param npcPlacements ordered NPC placements
     * @param entries additional named entries
     * @param protectionZones protected rectangles in the map
     * @throws IllegalArgumentException if the map key, an entry, placement or zone is invalid
     */
    public Map(String name, Terrain terrain, Cell start, java.util.Map<String, Cell> gates,
               List<NpcPlacement> npcPlacements, java.util.Map<String, Cell> entries,
               List<ProtectionZone> protectionZones) {
        this(name, terrain, start, gates, npcPlacements, entries, protectionZones, List.of());
    }

    /**
     * Create a definition with authored terrain, entries, protection and object placements.
     * @param name map key
     * @param terrain immutable map geometry and ground
     * @param start default entry
     * @param gates placements keyed by gate ID
     * @param npcPlacements ordered NPC placements
     * @param entries additional named entries
     * @param protectionZones protected rectangles in the map
     * @param itemPlacements ordered ground item placements
     * @throws IllegalArgumentException if the map key, an entry, placement or zone is invalid
     */
    public Map(String name, Terrain terrain, Cell start, java.util.Map<String, Cell> gates,
               List<NpcPlacement> npcPlacements, java.util.Map<String, Cell> entries,
               List<ProtectionZone> protectionZones, List<ItemPlacement> itemPlacements) {
        this(name, terrain, start, gates, npcPlacements, entries, protectionZones, itemPlacements, List.of());
    }

    /**
     * Create a definition with authored public exits.
     * @param name map key
     * @param terrain immutable map geometry
     * @param start default entry
     * @param gates placements keyed by gate ID
     * @param npcPlacements ordered NPC placements
     * @param entries named entry cells
     * @param protectionZones protected rectangles
     * @param itemPlacements ordered ground item placements
     * @param transitions named exits to other public zones
     * @throws IllegalArgumentException if placements or exits cannot be used in this map
     */
    public Map(String name, Terrain terrain, Cell start, java.util.Map<String, Cell> gates,
               List<NpcPlacement> npcPlacements, java.util.Map<String, Cell> entries,
               List<ProtectionZone> protectionZones, List<ItemPlacement> itemPlacements, List<Transition> transitions) {
        this(name, terrain, start, gates, npcPlacements, entries, protectionZones, itemPlacements, transitions, java.util.Map.of());
    }

    /**
     * Create a definition with authored private storage and equipment contacts.
     * @param name map key
     * @param terrain immutable map geometry
     * @param start default entry
     * @param gates placements keyed by gate ID
     * @param npcPlacements ordered inhabitants
     * @param entries named entry cells
     * @param protectionZones protected rectangles
     * @param itemPlacements ordered ground item placements
     * @param transitions named exits to other public zones
     * @param storageContacts stable names and walkable contact cells
     */
    public Map(String name, Terrain terrain, Cell start, java.util.Map<String, Cell> gates,
               List<NpcPlacement> npcPlacements, java.util.Map<String, Cell> entries,
               List<ProtectionZone> protectionZones, List<ItemPlacement> itemPlacements, List<Transition> transitions,
               java.util.Map<String, Cell> storageContacts) {
        super(name);
        if (!KEY.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid map definition: " + name);
        }
        this.terrain = terrain;
        this.width = terrain.width();
        this.height = terrain.height();
        this.start = start;
        this.gates = java.util.Map.copyOf(gates);
        this.npcPlacements = List.copyOf(npcPlacements);
        this.itemPlacements = List.copyOf(itemPlacements);
        this.entries = java.util.Map.copyOf(entries);
        this.protectionZones = List.copyOf(protectionZones);
        this.storageContacts = java.util.Map.copyOf(storageContacts);
        if (storageContacts.size() > 32 || storageContacts.entrySet().stream()
                .anyMatch(contact -> !KEY.matcher(contact.getKey()).matches() || !terrain.isWalkable(contact.getValue()))) {
            throw new IllegalArgumentException("Invalid storage contact in " + name);
        }
        var exits = new LinkedHashMap<String, Transition>();
        for (Transition transition : transitions) {
            if (!terrain.isWalkable(transition.source()) || transition.destination().value().equals("zone:" + name)
                    || exits.putIfAbsent(transition.name(), transition) != null) {
                throw new IllegalArgumentException("Invalid or duplicate transition: " + transition.name());
            }
        }
        this.transitions = java.util.Map.copyOf(exits);
        requireCell(start);
        this.entries.forEach((key, cell) -> {
            if (!KEY.matcher(key).matches() || START_ENTRY.equals(key)) {
                throw new IllegalArgumentException("Invalid map entry name: " + key);
            }
            requireCell(cell);
        });
        if (this.protectionZones.stream().anyMatch(zone -> !zone.fits(terrain))) {
            throw new IllegalArgumentException("Protection zone outside " + id());
        }
        this.gates.forEach((key, cell) -> {
            if (key.isBlank()) {
                throw new IllegalArgumentException("Blank gate ID");
            }
            requireCell(cell);
        });
        for (var decoration : terrain.decorations()) {
            if (!decoration.gate().isEmpty() && !decoration.cell().equals(this.gates.get(decoration.gate()))) {
                throw new IllegalArgumentException("Decorated door must share its gate cell: " + decoration.gate());
            }
        }
        var ids = new HashSet<String>();
        for (NpcPlacement placement : this.npcPlacements) {
            if (!ids.add(placement.id())) {
                throw new IllegalArgumentException("Duplicate NPC placement ID: " + placement.id());
            }
            requireCell(placement.position());
            for (Cell waypoint : placement.habitat().patrol()) {
                if (!terrain.isWalkable(waypoint) || !placement.habitat().contains(placement.position(), waypoint)) {
                    throw new IllegalArgumentException("Patrol waypoint outside available habitat: " + placement.id());
                }
            }
        }
        ids.clear();
        for (ItemPlacement placement : this.itemPlacements) {
            if (!ids.add(placement.id())) {
                throw new IllegalArgumentException("Duplicate item placement ID: " + placement.id());
            }
            if (!terrain.isWalkable(placement.position())) {
                throw new IllegalArgumentException("Item placement on unusable terrain: " + placement.id());
            }
        }
    }

    /**
     * Restore the current map definition from its stored attributes.
     * @param attributes saved geometry and placements
     */
    @RestoreConstructor
    Map(Attributes attributes) {
        this(attributes.require("name", String.class),
                Terrain.read(attributes.map()),
                Cell.read(attributes.require("start", AttributeMap.class)),
                readCells(attributes.require("gates", AttributeMap.class)),
                readNpcPlacements(attributes.map()),
                readCells(attributes.valueOr("entries", AttributeMap.class, new AttributeMap(java.util.Map.of()))),
                attributes.map().values().containsKey("protectionZones")
                        ? attributes.map().requireList("protectionZones", AttributeMap.class).stream()
                                .map(ProtectionZone::read).toList()
                        : List.of(),
                readItemPlacements(attributes.map()),
                attributes.map().values().containsKey("transitions")
                        ? attributes.map().requireList("transitions", AttributeMap.class).stream()
                                .map(Transition::read).toList()
                        : List.of(),
                readCells(attributes.valueOr("storageContacts", AttributeMap.class, new AttributeMap(java.util.Map.of()))));
    }

    /**
     * Access the stable reference to this map.
     * @return map address with the map prefix
     */
    public String id() {
        return "map:" + name();
    }

    /**
     * Check whether a cell belongs to this map's grid.
     * @param cell supplied position
     * @return whether the coordinates are within the map
     */
    public boolean contains(Cell cell) {
        return terrain.contains(cell);
    }

    /**
     * Resolve an authored entry by name, including the default {@code start}.
     * @param entry configured entry name
     * @return configured cell, if known
     */
    public Optional<Cell> entry(String entry) {
        if (entry == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(START_ENTRY.equals(entry) ? start : entries.get(entry));
    }

    /**
     * Check whether a cell lies within a protected settlement rectangle.
     * @param cell supplied map position
     * @return whether the map protects this cell
     */
    public boolean isProtected(Cell cell) {
        return protectionZones.stream().anyMatch(zone -> zone.contains(cell));
    }

    /**
     * Check the endpoint terrain and settlement protection along a proposed harmful action.
     * @param source action origin in this map
     * @param target action destination in this map
     * @return whether both cells have walkable terrain and their center segment avoids protected rectangles
     */
    public boolean allowsHarm(Cell source, Cell target) {
        return terrain.isWalkable(source) && terrain.isWalkable(target)
                && protectionZones.stream().noneMatch(zone -> zone.intersectsSegment(source, target));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(java.util.Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        if (!transitions.isEmpty()) {
            attributes.put("transitions", transitions.values().stream()
                    .sorted(java.util.Comparator.comparing(Transition::name)).map(Transition::attributes).toList());
        }
        attributes.put("width", width);
        attributes.put("height", height);
        attributes.put("start", start.attributes());
        attributes.put("gates", writeCells(gates));
        if (!npcPlacements.isEmpty()) {
            attributes.put("npcPlacements", npcPlacements.stream().map(NpcPlacement::attributes).toList());
        }
        if (!itemPlacements.isEmpty()) {
            attributes.put("itemPlacements", itemPlacements.stream().map(ItemPlacement::attributes).toList());
        }
        terrain.writeAttributes(attributes);
        if (!entries.isEmpty()) {
            attributes.put("entries", writeCells(entries));
        }
        if (!storageContacts.isEmpty()) {
            attributes.put("storageContacts", writeCells(storageContacts));
        }
        if (!protectionZones.isEmpty()) {
            attributes.put("protectionZones", protectionZones.stream().map(ProtectionZone::attributes).toList());
        }
    }

    /**
     * Encode named cells in key order for repeatable snapshots.
     * @param cells named map cells
     * @return attributes by cell name
     */
    private static AttributeMap writeCells(java.util.Map<String, Cell> cells) {
        var attributes = new LinkedHashMap<String, Object>();
        cells.entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
                .forEach(entry -> attributes.put(entry.getKey(), entry.getValue().attributes()));
        return new AttributeMap(attributes);
    }

    /**
     * Verify that a placement is inside the map.
     * @param cell supplied placement
     * @throws IllegalArgumentException if it lies outside the map
     */
    void requireCell(Cell cell) {
        if (!contains(cell)) {
            throw new IllegalArgumentException("Cell outside the map: " + cell);
        }
    }

    /**
     * Read the saved cell for each name.
     * @param attributes saved named cells
     * @return decoded cells
     */
    private static java.util.Map<String, Cell> readCells(AttributeMap attributes) {
        var result = new LinkedHashMap<String, Cell>();
        attributes.values().keySet().forEach(key ->
                result.put(key, Cell.read(attributes.require(key, AttributeMap.class))));
        return result;
    }

    /**
     * Restore the placements supplied by the map, if present.
     * @param attributes saved map attributes
     * @return ordered NPC placements
     */
    private static List<NpcPlacement> readNpcPlacements(AttributeMap attributes) {
        if (!attributes.values().containsKey("npcPlacements")) {
            return List.of();
        }
        var placements = new ArrayList<NpcPlacement>();
        for (AttributeMap placement : attributes.requireList("npcPlacements", AttributeMap.class)) {
            placements.add(new NpcPlacement(placement.require("id", String.class),
                    Cell.read(placement.require("position", AttributeMap.class)),
                    placement.require("template", String.class), placement.values().containsKey("habitat")
                            ? NpcHabitat.read(placement.require("habitat", AttributeMap.class)) : NpcHabitat.DEFAULT));
        }
        return placements;
    }

    /**
     * Read optional item placements from a map definition.
     * @param attributes saved map attributes
     * @return ordered item placements, empty for an older definition
     */
    private static List<ItemPlacement> readItemPlacements(AttributeMap attributes) {
        if (!attributes.values().containsKey("itemPlacements")) {
            return List.of();
        }
        return attributes.requireList("itemPlacements", AttributeMap.class).stream().map(ItemPlacement::read).toList();
    }

    /**
     * Authored exit from a cell to a named entry in another public zone.
     * @param name stable exit name within the source map
     * @param source cell the departing player must occupy
     * @param destination explicit public zone address
     * @param entry configured destination entry
     * @param passage optional terms that require a checked preview before a local journey
     */
    public record Transition(String name, Cell source, AreaId destination, String entry, Optional<Passage> passage) {
        /**
         * Define an ordinary free route with one named arrival.
         * @param name stable exit name within the source map
         * @param source exact departure cell
         * @param destination explicit public zone address
         * @param entry named destination entry
         */
        public Transition(String name, Cell source, AreaId destination, String entry) {
            this(name, source, destination, entry, Optional.empty());
        }

        /**
         * Validate both names and the address kind.
         * @throws IllegalArgumentException if the exit or entry name is invalid or the destination is an instance
         * @throws NullPointerException if a required value is absent
         */
        public Transition {
            java.util.Objects.requireNonNull(source, "source cell");
            java.util.Objects.requireNonNull(passage, "passage terms");
            if (!KEY.matcher(name).matches() || !KEY.matcher(entry).matches() || destination.zoneMapId().isEmpty()) {
                throw new IllegalArgumentException("Invalid public transition: " + name);
            }
            if (passage.filter(terms -> terms.alternatives().contains(entry)).isPresent()) {
                throw new IllegalArgumentException("A public passage repeats its primary entry: " + name);
            }
        }

        /**
         * Read a transition from its stored map attributes.
         * @param attributes saved exit definition
         * @return validated exit
         * @throws IllegalArgumentException if attributes or identifiers are invalid
         * @throws ArithmeticException if a coordinate exceeds the integer range
         */
        private static Transition read(AttributeMap attributes) {
            return new Transition(attributes.require("name", String.class),
                    Cell.read(attributes.require("source", AttributeMap.class)),
                    new AreaId(attributes.require("destination", String.class)),
                    attributes.require("entry", String.class), attributes.values().containsKey("passage")
                    ? Optional.of(Passage.read(attributes.require("passage", AttributeMap.class))) : Optional.empty());
        }

        /** @return serialized exit definition */
        private AttributeMap attributes() {
            var stored = new java.util.LinkedHashMap<String, Object>(java.util.Map.of("name", name, "source", source.attributes(),
                    "destination", destination.value(), "entry", entry));
            passage.ifPresent(terms -> stored.put("passage", terms.attributes()));
            return new AttributeMap(stored);
        }
    }

    /**
     * Initial placement of an NPC for a new run.
     * @param id stable placement ID within the map
     * @param position starting cell
     * @param templateId stored NPC template address
     * @param habitat patrol, territory and replenishment settings
     */
    public record NpcPlacement(String id, Cell position, String templateId, NpcHabitat habitat) {
        /**
         * Build a placement with the historic stationary behavior and no automatic replacement.
         * @param id stable placement ID
         * @param position starting cell
         * @param templateId stored NPC template address
         */
        public NpcPlacement(String id, Cell position, String templateId) {
            this(id, position, templateId, NpcHabitat.DEFAULT);
        }

        /**
         * Validate the placement and template addresses.
         * @throws IllegalArgumentException if the placement or template ID is invalid
         */
        public NpcPlacement {
            if (!KEY.matcher(id).matches()) {
                throw new IllegalArgumentException("Invalid NPC placement ID: " + id);
            }
            NpcTemplate.requireId(templateId);
            java.util.Objects.requireNonNull(habitat, "NPC habitat");
        }

        /**
         * Store this placement as map data.
         * @return placed NPC definition
         */
        private AttributeMap attributes() {
            var fields = new LinkedHashMap<String, Object>();
            fields.put("id", id);
            fields.put("position", position.attributes());
            fields.put("template", templateId);
            if (!NpcHabitat.DEFAULT.equals(habitat)) {
                fields.put("habitat", habitat.attributes());
            }
            return new AttributeMap(fields);
        }
    }

    /**
     * A zero-based grid cell.
     * @param x column
     * @param y row
     */
    public record Cell(int x, int y) {
        /**
         * Read a pair of integer coordinates.
         * @param attributes saved coordinates
         * @return cell at the given coordinates
         */
        public static Cell read(AttributeMap attributes) {
            return new Cell(attributes.require("x", BigInteger.class).intValueExact(),
                    attributes.require("y", BigInteger.class).intValueExact());
        }

        /**
         * Store an embedded cell as a pair of integer coordinates.
         * @return cell attributes
         */
        public AttributeMap attributes() {
            return new AttributeMap(java.util.Map.of("x", x, "y", y));
        }
    }
}
