package de.jadventure.world.adapter.file;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.level.model.DoorRule;
import de.jadventure.world.level.model.LevelDefinition;
import de.jadventure.world.level.model.Milestone;
import de.jadventure.world.level.model.PersonalSite;
import de.jadventure.world.movement.Navigation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.MapData;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;

/**
 * Local authoring format. Builds each map once and resolves all references before activation.
 * @param levels immutable resolved definitions
 */
public record WorldCatalog(Map<String,LevelDefinition> levels) {
    /** Retain the activated snapshot independently of subsequent edits. */
    public WorldCatalog {
        levels = Map.copyOf(levels);
        if (levels.isEmpty()) throw new IllegalArgumentException("Keine Level");
    }

    /** Opens the server's data file without loading any classes or external assets.
     * @param file trusted local JSON
     * @return validated catalog
     */
    public static WorldCatalog load(Path file) {
        return read(file).resolve();
    }

    /** Reads editable authoring records, retaining layout and anchor references.
     * @param file trusted local JSON
     * @return source to resolve before use
     */
    public static Source read(Path file) {
        try {
            Source source = reader().readValue(file.toFile());
            if (source == null) throw new IllegalArgumentException("Leere Weltdatei");
            return source;
        } catch (IOException e) {
            throw new UncheckedIOException("Welt nicht lesbar: " + file, e);
        }
    }

    /** Reads the same authoring format from a bounded data upload.
     * @param json world document from the offline editor
     * @return source to resolve before use
     * @throws IllegalArgumentException on malformed or empty content
     */
    public static Source parse(String json) {
        try {
            Source source = reader().readValue(json);
            if (source == null) throw new IllegalArgumentException("Leere Weltdatei");
            return source;
        } catch (IOException failure) {
            // An untrusted document can contain private text. Keep it out of diagnostics.
            throw new IllegalArgumentException("Welt-JSON ungültig.", failure);
        } catch (NullPointerException failure) {
            throw new IllegalArgumentException("Welt-JSON unvollständig.", failure);
        }
    }

    /** @return the shared strict reader for local files and released data */
    private static com.fasterxml.jackson.databind.ObjectReader reader() {
        return Game.JSON.readerFor(Source.class)
                .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    /** Chooses a level by stable ID.
     * @param id level key
     * @return resolved level
     */
    public LevelDefinition level(String id) { return require(levels, id, "Level"); }

    /** Resolves a named reference with a useful diagnostic.
     * @param entries definitions
     * @param key local reference
     * @param kind description
     * @param <T> referenced data type
     * @return resolved value
     */
    private static <T> T require(Map<String,T> entries, String key, String kind) {
        if (key == null || key.isBlank() || entries.get(key) == null) {
            throw new IllegalArgumentException(kind + " fehlt: " + key);
        }
        return entries.get(key);
    }

    /** Reusable patch in its own coordinate system.
     * @param rows terrain symbols
     * @param obstacles local solid scenery
     * @param items optional item sites with local coordinates
     */
    public record Part(List<String> rows, List<Obstacle> obstacles,
                       @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String,ItemSpawn> items) {
        /** Freeze the collections, including optional sites on older templates. */
        public Part {
            if (rows.isEmpty()) throw new IllegalArgumentException("Leeres Bauteil");
            rows = List.copyOf(rows);
            obstacles = List.copyOf(obstacles);
            items = items==null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(items));
            if (items.size()>ItemStock.MAX_GROUND) throw new IllegalArgumentException("Zu viele Fundstücke");
            new MapData(rows.getFirst().length(), rows.size(), obstacles, rows);
        }

        /** Creates a terrain-only template.
         * @param rows terrain symbols
         * @param obstacles local solid scenery
         */
        public Part(List<String> rows, List<Obstacle> obstacles) {
            this(rows,obstacles,Map.of());
        }

        /** Check sites even on unused parts. Drafts may be incomplete while painting.
         * @throws IllegalArgumentException if a site cannot be used
         */
        public void validateSites() {
            if (items.isEmpty()) return;
            var ground = new Navigation(new MapData(rows.getFirst().length(), rows.size(), obstacles, rows),0,List.of());
            items.forEach((key, site) -> {
                if (key.isBlank() || site==null) throw new IllegalArgumentException("Ungültige Fundstelle");
                Point p=site.position();
                if (!ground.canMove(p,p)) throw new IllegalArgumentException("Gesperrter Fundort: " + key);
            });
        }
    }

    /** Expanded content shared by scenarios on one map.
     * @param map terrain without item markers
     * @param items independent sites per layout slot
     */
    private record Assembly(MapData map, Map<String,ItemSpawn> items) {}

    /** Unexpanded terrain.
     * @param layout rows of template names
     * @param anchors named points in assembled world coordinates
     * @param edges stable edge placements in assembled world coordinates
     * @param doors explicit rules for named door placements
     */
    public record Plan(List<List<String>> layout, Map<String,Point> anchors,
                       @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FieldEdge> edges,
                       @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String,DoorRule> doors) {
        /** Older maps omit edges. */
        public Plan {
            edges = edges == null ? List.of() : List.copyOf(edges);
            doors = doors == null ? Map.of() : Map.copyOf(doors);
        }

        /**
         * @param layout rows of template names
         * @param anchors named world positions
         */
        public Plan(List<List<String>> layout, Map<String,Point> anchors) {
            this(layout, anchors, List.of(),Map.of());
        }

        /** @param layout rows of template names
         * @param anchors named world positions
         * @param edges optional map placements */
        public Plan(List<List<String>> layout,Map<String,Point> anchors,List<FieldEdge> edges) {
            this(layout,anchors,edges,Map.of());
        }

        /** Stamps equally sized patches, preserving local offsets and fractional coordinates.
         * @param parts template library
         * @return dense raster and translated circles
         */
        Assembly assemble(Map<String,Part> parts) {
            if (anchors == null || layout == null) throw new IllegalArgumentException("Unvollständige Karte");
            if (layout.isEmpty() || layout.getFirst().isEmpty()) throw new IllegalArgumentException("Leere Karte");
            int columns = layout.getFirst().size();
            var first = require(parts,layout.getFirst().getFirst(),"Bauteil");
            int w = first.rows().getFirst().length(), h = first.rows().size();
            if (columns > 64/w || layout.size() > 64/h) throw new IllegalArgumentException("Karte zu groß");
            var rows = new ArrayList<String>();
            var circles = new ArrayList<Obstacle>();
            var items = new HashMap<String,ItemSpawn>();
            for (var strip : layout) {
                if (strip.size() != columns) throw new IllegalArgumentException("Lücke im Layout");
                int y = rows.size();
                for (int j=0; j<h; j++) rows.add("");
                for (int i=0; i<columns; i++) {
                    var part = require(parts, strip.get(i), "Bauteil");
                    if (part.rows().size()!=h || part.rows().getFirst().length()!=w) {
                        throw new IllegalArgumentException("Unterschiedliche Bauteilgrößen");
                    }
                    for (int j=0; j<h; j++) rows.set(y+j, rows.get(y+j) + part.rows().get(j));
                    for (var entry : part.items().entrySet()) {
                        var site = entry.getValue();
                        var p = site.position();
                        String id = "part/" + i + "/" + y/h + "/" + entry.getKey();
                        items.put(id,new ItemSpawn(site.typeId(),new Point(i*w+p.x(),y+p.y()),site.respawnSeconds()));
                        if (items.size()>ItemStock.MAX_GROUND) throw new IllegalArgumentException("Zu viele Fundstellen");
                    }
                    for (Obstacle o : part.obstacles()) {
                        circles.add(new Obstacle(o.kind(), i*w + o.x(), y + o.y(), o.radius(), o.collides(), o.blocksVision()));
                    }
                }
            }
            int width = w*columns;
            anchors.forEach((key, p) -> {
                if (key.isBlank() || !(p.x()>=0 && p.x()<width && p.y()>=0 && p.y()<rows.size())) {
                    throw new IllegalArgumentException("Ungültiger Kartenpunkt: " + key);
                }
            });
            return new Assembly(new MapData(width,rows.size(),circles,rows,edges),Map.copyOf(items));
        }

        /** Resolves a point on this map.
         * @param key anchor key
         * @return world position
         */
        Point at(String key) { return require(anchors,key,"Kartenpunkt"); }
    }

    /** Loot placement.
     * @param typeId catalog type
     * @param at anchor
     * @param respawnSeconds optional ordinary replenishment delay
     * @param personal optional quest requirements instead of a transferable item
     */
    public record Offer(String typeId, String at, Long respawnSeconds,
                        @JsonInclude(JsonInclude.Include.NON_NULL) PersonalSite.Requirement personal) {
        /** @param typeId ordinary item type
         * @param at authored anchor
         * @param respawnSeconds optional ordinary replenishment */
        public Offer(String typeId, String at, Long respawnSeconds) { this(typeId, at, respawnSeconds, null); }
    }

    /** Fixed object placement.
     * @param at anchor
     * @param kind local model key or null for invisible objects
     * @param radius ground radius
     * @param visible render the object
     * @param blocksMovement include in swept collision and pickup checks
     */
    public record Placement(String at, String kind, double radius,
                             @JsonProperty(required=true) boolean visible,
                             @JsonProperty(required=true) boolean blocksMovement) {}

    /** Level-specific contents.
     * @param title public label
     * @param map terrain name
     * @param starts actor anchors
     * @param spawns named offers
     * @param objects independent solid and decorative objects
     * @param milestones authoritative stage definitions by stable local key
     * @param aliases old keys explicitly replaced by another local stage
     */
    public record Level(String title,String map,Map<String,String> starts,Map<String,Offer> spawns,Map<String,Placement> objects,
                        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String,Milestone> milestones,
                        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String,String> aliases) {
        /** Read stage options without requiring them in older worlds. */
        public Level {
            milestones=milestones==null?Map.of():Map.copyOf(milestones);
            aliases=aliases==null?Map.of():Map.copyOf(aliases);
        }

        /** @param title public label
         * @param map terrain name
         * @param starts actor anchors
         * @param spawns ordinary or conditional offers
         * @param objects fixed objects */
        public Level(String title,String map,Map<String,String> starts,Map<String,Offer> spawns,Map<String,Placement> objects) {
            this(title,map,starts,spawns,objects,Map.of(),Map.of());
        }

        /** Converts author references to immutable game data.
         * @param key level key
         * @param plan referenced plan
         * @param terrain assembled terrain
         * @return definition for all instances of this level
         */
        LevelDefinition resolve(String key, Plan plan, Assembly terrain) {
            var positions = new HashMap<String,Point>();
            if (title == null || starts == null || spawns == null || objects == null) {
                throw new IllegalArgumentException("Unvollständiges Level: " + key);
            }
            starts.forEach((actor, at) -> positions.put(actor, plan.at(at)));
            var offers = new HashMap<>(terrain.items());
            var personal = new HashMap<String,PersonalSite>();
            spawns.forEach((id, offer) -> {
                if (offers.containsKey(id)) throw new IllegalArgumentException("Doppelte Fundstellen-ID: " + id);
                Point location=plan.at(offer.at());
                if (offer.personal()==null) offers.put(id,new ItemSpawn(offer.typeId(),location,offer.respawnSeconds()));
                else {
                    if (!org.jadv.protocol.model.QuestFlower.TYPE.equals(offer.typeId()) || offer.respawnSeconds()!=null)
                        throw new IllegalArgumentException("Persönliche Fundstelle ohne Gegenstand oder Nachschub erwartet.");
                    personal.put(id,new PersonalSite(location,offer.personal()));
                }
            });
            var placed = new HashMap<String,LevelDefinition.PlacedObject>();
            objects.forEach((id, obj) -> {
                Point p = plan.at(obj.at());
                String kind = obj.visible() ? obj.kind() : "hidden";
                var shape = new Obstacle(kind, p.x(), p.y(), obj.radius());
                placed.put(id, new LevelDefinition.PlacedObject(shape, obj.visible(), obj.blocksMovement()));
            });
            return new LevelDefinition(key,title,map,terrain.map(),positions,offers,placed,personal,plan.doors(),milestones,aliases);
        }
    }

    /** Root of one local world file.
     * @param schema authoring version
     * @param parts reusable parts
     * @param maps plans
     * @param levels level scenarios
     */
    public record Source(int schema, Map<String,Part> parts, Map<String,Plan> maps, Map<String,Level> levels) {
        /** Materializes all maps once before resolving level references.
         * @return complete snapshot
         */
        public WorldCatalog resolve() {
            if (parts == null || maps == null || levels == null) {
                throw new IllegalArgumentException("Welt benötigt parts, maps und levels");
            }
            if (schema != 1) throw new IllegalArgumentException("Unbekanntes Weltformat");
            var terrain = new HashMap<String,Assembly>();
            if (parts.keySet().stream().anyMatch(String::isBlank)) {
                throw new IllegalArgumentException("Leere Bauteil-ID");
            }
            parts.forEach((id, part) -> {
                if (part==null) throw new IllegalArgumentException("Fehlendes Bauteil: " + id);
                try {
                    part.validateSites();
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("Bauteil " + id + " · " + ex.getMessage(),ex);
                }
            });
            maps.forEach((id, plan) -> {
                if (!id.matches("[a-z0-9-]{1,48}")) throw new IllegalArgumentException("Ungültige Karten-ID: " + id);
                terrain.put(id, plan.assemble(parts));
            });
            var resolved = new HashMap<String,LevelDefinition>();
            levels.forEach((id, level) -> {
                try {
                    resolved.put(id, level.resolve(id, require(maps,level.map(),"Karte"), terrain.get(level.map())));
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("Level " + id + " · " + ex.getMessage(), ex);
                }
            });
            return new WorldCatalog(resolved);
        }
    }
}
