package de.jadventure.world.content.level;

import com.fasterxml.jackson.databind.JsonNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.terrain.ChunkMap;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.MapData;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Surface;
import org.jadv.protocol.terrain.Terrain;

/** Projects the geometry of one authored map independently of its levels. */
public final class AuthoredTerrain {
    /** Existing compact terrain protocol limit. */
    private static final int COMPACT_SIDE = 64;
    /** Absolute terrain coordinate limit shared by chunk and exploration readers. */
    private static final int MAX_SIDE = 32768;
    /** Bound overlapping working sets without changing the map's address space. */
    private static final int SHARED_PAGES = 64;
    /** Retain the pages touching a footprint and its vicinity in one simulation. */
    private static final int LOCAL_PAGES = 16;
    /** Number of deliberate colour variants for each themed material. */
    private static final int VARIANTS = 3;

    /**
     * @param width columns
     * @param height rows
     * @param pages row-major immutable chunks
     * @param palette dynamic materials
     * @param scenery map and chunk fixtures
     */
    private record Layout(int width, int height, List<String> pages, List<Surface> palette, List<Obstacle> scenery) {
        /** Freeze the chunk bytes and palette for the lifetime of the layout. */
        private Layout {
            pages = List.copyOf(pages);
            palette = List.copyOf(palette);
            scenery = List.copyOf(scenery);
        }

        /**
         * @param x absolute column
         * @param y absolute row
         * @return cell in its rectangular chunk
         */
        private char cell(int x, int y) {
            int left = x / Terrain.EDGE * Terrain.EDGE;
            int page = y / Terrain.EDGE * Math.ceilDiv(width, Terrain.EDGE) + x / Terrain.EDGE;
            int stride = Math.min(Terrain.EDGE, width - left);
            return pages.get(page).charAt(y % Terrain.EDGE * stride + x - left);
        }
    }

    /**
     * @param definition referenced chunk
     * @param fields effective authored values
     */
    private record Chunk(WorldProject.Definition definition, JsonNode fields) {}

    /**
     * @param left first absolute map column
     * @param top first absolute map row
     * @param width number of columns
     * @param height number of rows
     */
    record Bounds(int left, int top, int width, int height) {
        /**
         * @param x absolute X in metres
         * @param y absolute Z in metres
         * @return whether the centre belongs to this part of the map
         */
        boolean contains(double x, double y) {
            return x >= left && y >= top && x < left + width && y < top + height;
        }
    }

    /**
     * @param theme original palette of the settlement
     * @param seed authored variation seed
     */
    private record Style(Theme theme, long seed) {
        /**
         * @param x absolute field column
         * @param y absolute field row
         * @return deterministic fallback variant for the same map seed and coordinate
         */
        private int variant(int x, int y) {
            long mixed = seed ^ (x * 0x9e3779b97f4a7c15L) ^ (y * 0xc2b2ae3d27d4eb4fL);
            mixed = (mixed ^ (mixed >>> 30)) * 0xbf58476d1ce4e5b9L;
            mixed = (mixed ^ (mixed >>> 27)) * 0x94d049bb133111ebL;
            return Math.floorMod(mixed ^ (mixed >>> 31), VARIANTS);
        }
    }

    /** Original environment colours blended with the authored material's base appearance. */
    private enum Theme {
        /** The existing terrain appearance. */ NONE(0, 0, 0),
        /** Leafy, green and earth-toned human country. */ HUMAN(0x567947, 0xa57a52, 0x829065),
        /** Warm, dry grass, clay and stone of the orc steppe. */ ORC(0xbcab66, 0xb26646, 0xad9067);

        /** Vegetation tint. */
        private final int grass;
        /** Soil and trail tint. */
        private final int earth;
        /** Tint of other walkable materials. */
        private final int rest;

        /**
         * @param grass vegetation tint
         * @param earth soil tint
         * @param rest tint of other materials
         */
        Theme(int grass, int earth, int rest) {
            this.grass = grass;
            this.earth = earth;
            this.rest = rest;
        }

        /**
         * @param name authored theme identifier
         * @return active palette or original appearance for prior map metadata
         */
        private static Theme read(String name) {
            return switch (name) {
                case "HUMAN" -> HUMAN;
                case "ORC" -> ORC;
                default -> NONE;
            };
        }

        /**
         * @param base material appearance
         * @param overridden whether the author specified the exact visual variant
         * @return whether the theme re-colours this material
         */
        private boolean applies(Appearance base, boolean overridden) {
            return this != NONE && (overridden || "~#f".indexOf(base.symbol()) < 0);
        }

        /**
         * @param base material appearance
         * @param variant selected version from dark to light
         * @return themed RGB colour
         */
        private int colour(Appearance base, int variant) {
            int tint = switch (base.symbol()) {
                case 'g' -> grass;
                case 'E', 'M' -> earth;
                case '~', '#', 'f' -> base.colour();
                default -> rest;
            };
            int rgb = 0;
            for (int shift = 0; shift <= 16; shift += 8) {
                int channel = (2 * (base.colour() >> shift & 255) + 3 * (tint >> shift & 255)) / 5;
                rgb |= Math.clamp(channel + (variant - 1) * 11, 0, 255) << shift;
            }
            return rgb;
        }

        /**
         * @param family the underlying terrain appearance family
         * @return stable procedural appearance family for the client
         */
        private String id(String family) {
            return this == NONE ? family : "land-" + name().toLowerCase(Locale.ROOT) + "-" + family;
        }
    }

    /**
     * @param symbol canonical raster cell
     * @param id surface family
     * @param label visible title
     * @param colour sRGB colour
     */
    private record Appearance(char symbol, String id, String label, int colour) {
        /**
         * @param category authored surface category
         * @return matching built-in appearance
         */
        private static Appearance read(String category) {
            return switch (category) {
                case "WATER" -> new Appearance('~', "water", "Wasser", 0x4f859e);
                case "WALL" -> new Appearance('#', "wall", "Wand", 0x5c5a54);
                case "FOREST" -> new Appearance('f', "forest", "Wald", 0x375639);
                default -> {
                    var ground = "FIRM".equals(category) ? BuildKit.Ground.EARTH : BuildKit.Ground.valueOf(category);
                    yield new Appearance(ground.symbol(), ground.id(), ground.label(), ground.colour());
                }
            };
        }
    }

    /**
     * @param appearance built-in appearance
     * @param walkable permits travel
     * @param speed percentage of normal movement speed
     * @param blocksVision optical cover
     */
    private record Rules(Appearance appearance, boolean walkable, int speed, boolean blocksVision) {
        /**
         * @param relief centimetres
         * @return whether the canonical symbol has exactly these semantics
         */
        private boolean canonical(int relief) {
            char symbol = appearance.symbol();
            return relief == 0 && speed == 100 && walkable == (symbol != '~' && symbol != '#' && symbol != 'f')
                    && blocksVision == (symbol == '#' || symbol == 'f');
        }
    }

    /**
     * @param rules effective material
     * @param relief visual height in centimetres
     * @param colour projected sRGB colour
     * @param theme procedural appearance family
     */
    private record Material(Rules rules, int relief, int colour, Theme theme) {}

    /** Stable map identity, which can outlive a file path change. */
    private final UUID id;
    /** Legacy raster, when the authors use the small uniform format. */
    private final MapData compact;
    /** Geometry and palette of the immutable authored chunk layout. */
    private final Layout layout;
    /** Shared technical pages for this layout version. */
    private final ChunkMap.Atlas atlas;

    /**
     * @param id stable map identity
     * @param compact existing small raster
     * @param layout authored chunks
     */
    private AuthoredTerrain(UUID id, MapData compact, Layout layout) {
        this.id = id;
        this.compact = compact;
        this.layout = layout;
        atlas = layout == null ? null : new ChunkMap.Atlas(layout.width(), layout.height(),
                Math.min(SHARED_PAGES, layout.pages().size()), layout::cell, null, layout.palette(), layout.scenery());
    }

    /** @return an independent terrain reader over this map version */
    public Terrain newTerrain() { return atlas == null ? compact : new ChunkMap(atlas, LOCAL_PAGES); }

    /**
     * @param other another projected map
     * @return whether the same map identity has the same effective geometry
     */
    public boolean same(AuthoredTerrain other) {
        return id.equals(other.id) && Objects.equals(compact, other.compact) && Objects.equals(layout, other.layout);
    }

    /**
     * @param fields effective map fields
     * @return whether this definition needs a complete authored chunk grid
     */
    public static boolean chunked(JsonNode fields) {
        var size = fields.path("size");
        return !fields.path("chunks").isEmpty() || size.path(0).asLong() > COMPACT_SIDE || size.path(1).asLong() > COMPACT_SIDE;
    }

    /**
     * @param project source defining the typed references
     * @param graph checked effective values
     * @param definition referenced map
     * @return geometry pinned to the map's authored content
     */
    public static AuthoredTerrain read(WorldProject project, ContentGraph graph, WorldProject.Definition definition) {
        var fields = graph.effective(definition.id()).values();
        var size = fields.path("size");
        int width = side(size.path(0));
        int height = side(size.path(1));
        if (width < 1 || height < 1 || !unit(fields.path("cellMeters"))) {
            throw invalid(definition, "size / cellMeters", "Kartengröße mit Einmeterfeldern erforderlich");
        }
        var theme = Theme.read(fields.path("theme").asText());
        if (!chunked(fields)) {
            if (theme != Theme.NONE) throw invalid(definition, "theme", "Spielbares Thema benötigt Kartenchunks");
            String reference = fields.path("terrain").asText(fields.path("path").path("terrain").asText());
            var rules = rules(project, graph, reference);
            if (!rules.walkable() || !rules.canonical(0) || !BuildKit.terrainSymbol(rules.appearance().symbol())) {
                throw invalid(definition, "terrain", "Kompakte Karte benötigt durchgehend begehbaren, freien Boden");
            }
            var bounds = new Bounds(0, 0, width, height);
            var scenery = new AuthoredScenery(project, graph, bounds);
            scenery.add(definition, fields.path("objects"), bounds);
            String row = String.valueOf(rules.appearance().symbol()).repeat(width);
            return new AuthoredTerrain(definition.id(), new MapData(width, height, scenery.objects(),
                    java.util.Collections.nCopies(height, row)), null);
        }
        var seed = fields.path("seed");
        if (!seed.isMissingNode() && !seed.canConvertToLong()) {
            throw invalid(definition, "seed", "Kartenstartwert benötigt eine 64-Bit-Ganzzahl");
        }
        return new AuthoredTerrain(definition.id(), null,
                chunks(project, graph, definition, fields, width, height, new Style(theme, seed.asLong())));
    }

    /**
     * @param project authoring references
     * @param graph effective definitions
     * @param map owning map definition for diagnostics
     * @param fields effective map fields
     * @param width map columns
     * @param height map rows
     * @param style chosen palette and fallback seed
     * @return checked technical pages in coordinate order
     */
    private static Layout chunks(WorldProject project, ContentGraph graph, WorldProject.Definition map,
                                 JsonNode fields, int width, int height, Style style) {
        if (fields.path("chunkSize").asInt() != Terrain.EDGE) {
            throw invalid(map, "chunkSize", "Chunk-Kantenlänge muss " + Terrain.EDGE + " betragen");
        }
        int columns = Math.ceilDiv(width, Terrain.EDGE);
        int rows = Math.ceilDiv(height, Terrain.EDGE);
        var chunks = new Chunk[columns * rows];
        for (var reference : fields.path("chunks")) {
            var definition = project.resolve(WorldProject.Kind.CHUNKS, reference.asText()).definition();
            var chunk = graph.effective(definition.id()).values();
            var origin = chunk.path("origin");
            int left = origin.path(0).asInt(-1);
            int top = origin.path(1).asInt(-1);
            if (!origin.path(0).canConvertToInt() || !origin.path(1).canConvertToInt()
                    || left < 0 || top < 0 || left >= width || top >= height
                    || left % Terrain.EDGE != 0 || top % Terrain.EDGE != 0) {
                throw invalid(definition, "origin", "Chunk-Ursprung liegt nicht auf einer Seitengrenze der Karte " + map.path());
            }
            int page = top / Terrain.EDGE * columns + left / Terrain.EDGE;
            if (chunks[page] != null) {
                throw invalid(map, "chunks", "Doppelter Chunk bei " + left + "," + top + " (" + definition.path() + ")");
            }
            chunks[page] = new Chunk(definition, chunk);
        }
        for (int page = 0; page < chunks.length; page++) {
            if (chunks[page] == null) {
                throw invalid(map, "chunks", "Fehlender Chunk bei " + page % columns * Terrain.EDGE
                        + "," + page / columns * Terrain.EDGE);
            }
        }
        var pages = new ArrayList<String>(chunks.length);
        var known = new HashMap<String, Rules>();
        var palette = new LinkedHashMap<Material, Surface>();
        var bounds = new Bounds(0, 0, width, height);
        var scenery = new AuthoredScenery(project, graph, bounds);
        scenery.add(map, fields.path("objects"), bounds);
        for (int page = 0; page < chunks.length; page++) {
            int left = page % columns * Terrain.EDGE;
            int top = page / columns * Terrain.EDGE;
            int across = Math.min(width - left, Terrain.EDGE);
            int down = Math.min(height - top, Terrain.EDGE);
            var area = new Bounds(left, top, across, down);
            var chunk = chunks[page];
            pages.add(cells(project, graph, chunk, area, style, known, palette));
            scenery.add(chunk.definition(), chunk.fields().path("objects"), area);
        }
        return new Layout(width, height, pages, List.copyOf(palette.values()), scenery.objects());
    }

    /**
     * @param project authoring references
     * @param graph effective definitions
     * @param chunk referenced definition at this page
     * @param area required page bounds
     * @param style selected theme and seed
     * @param known resolved material rules per reference
     * @param palette dynamic definitions allocated in coordinate order
     * @return finite rectangular page in row order
     */
    private static String cells(WorldProject project, ContentGraph graph, Chunk chunk, Bounds area, Style style,
                                Map<String, Rules> known, Map<Material, Surface> palette) {
        var fields = chunk.fields();
        int width = area.width();
        int height = area.height();
        var size = fields.path("size");
        if (side(size.path(0)) != width || side(size.path(1)) != height) {
            throw invalid(chunk.definition(), "size", "Chunk benötigt " + width + " × " + height + " Felder");
        }
        int count = width * height;
        var terrain = fields.path("terrain");
        var heights = fields.path("heights");
        if (terrain.size() != count) throw invalid(chunk.definition(), "terrain", "Erwartet " + count + " Bodenangaben");
        if (fields.has("heights") && heights.size() != count) {
            throw invalid(chunk.definition(), "heights", "Erwartet " + count + " Höhenangaben");
        }
        var overrides = overrides(chunk, area, style.theme());
        var result = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            var rules = known.computeIfAbsent(terrain.get(i).asText(), ref -> rules(project, graph, ref));
            int relief = fields.has("heights")
                    ? hundredths(chunk.definition(), "heights[" + i + "]", heights.get(i), 0, 10000) : 0;
            var appearance = rules.appearance();
            var specified = overrides.get(i);
            var theme = style.theme().applies(appearance, specified != null) ? style.theme() : Theme.NONE;
            int colour = appearance.colour();
            if (theme != Theme.NONE) {
                int variant = specified == null ? style.variant(area.left() + i % width, area.top() + i / width) : specified;
                colour = theme.colour(appearance, variant);
            }
            if (theme == Theme.NONE && rules.canonical(relief)) result.append(appearance.symbol());
            else result.append(palette.computeIfAbsent(new Material(rules, relief, colour, theme),
                    material -> surface(chunk.definition(), material, palette.size())).symbol());
        }
        return result.toString();
    }

    /**
     * @param chunk owning chunk definition and effective fields
     * @param area technical bounds for the local record
     * @param theme selected theme
     * @return explicit variant choices by row-major page offset
     */
    private static Map<Integer, Integer> overrides(Chunk chunk, Bounds area, Theme theme) {
        var fields = chunk.fields().path("visualOverrides");
        if (fields.isEmpty()) return Map.of();
        if (theme == Theme.NONE) throw invalid(chunk.definition(), "visualOverrides", "Farbauswahl benötigt ein spielbares Thema");
        var variants = new HashMap<Integer, Integer>();
        for (var entry : fields) {
            var cell = entry.path("cell");
            int x = cell.path(0).asInt(-1);
            int y = cell.path(1).asInt(-1);
            int variant = entry.path("variant").asInt(-1);
            if (x < 0 || y < 0 || x >= area.width() || y >= area.height()
                    || !cell.path(0).canConvertToInt() || !cell.path(1).canConvertToInt()
                    || variant < 0 || variant >= VARIANTS) {
                throw invalid(chunk.definition(), "visualOverrides", "Feld und Variante müssen im Chunk liegen");
            }
            if (variants.putIfAbsent(y * area.width() + x, variant) != null) {
                throw invalid(chunk.definition(), "visualOverrides", "Mehrere Varianten für Feld " + x + "," + y);
            }
        }
        return variants;
    }

    /**
     * @param project authoring references
     * @param graph effective definitions
     * @param reference cell material link
     * @return its rules
     */
    private static Rules rules(WorldProject project, ContentGraph graph, String reference) {
        var ground = project.resolve(WorldProject.Kind.TERRAIN, reference).definition();
        var fields = graph.effective(ground.id()).values();
        var category = fields.path("surface").asText("FIRM");
        Appearance appearance;
        try {
            appearance = Appearance.read(category);
        } catch (IllegalArgumentException unknown) {
            throw invalid(ground, "surface", "Unbekannter Boden " + category);
        }
        int speed = fields.has("speedFactor") ? hundredths(ground, "speedFactor", fields.get("speedFactor"), 10, 200) : 100;
        return new Rules(appearance, fields.path("walkable").asBoolean(), speed, fields.path("blocksVision").asBoolean());
    }

    /**
     * @param chunk definition requiring the material
     * @param material projected rules
     * @param index next palette index
     * @return dynamic surface
     */
    private static Surface surface(WorldProject.Definition chunk, Material material, int index) {
        if (!Surface.dynamic(Surface.FIRST + index)) {
            throw invalid(chunk, "terrain / heights", "Zu viele verschiedene Geländetypen im Kartenbestand");
        }
        var rules = material.rules();
        var appearance = rules.appearance();
        return new Surface((char) (Surface.FIRST + index), material.theme().id(appearance.id()), index + 1,
                appearance.label(), appearance.label(),
                String.format(Locale.ROOT, "#%06x", material.colour()), "", rules.walkable(), rules.speed(),
                rules.blocksVision() ? 0 : 100, material.relief());
    }

    /**
     * @param definition owning file
     * @param field field reported on failure
     * @param value value expressed in whole units
     * @param minimum smallest representable hundredth
     * @param maximum largest representable hundredth
     * @return the exact protocol value in hundredths
     */
    private static int hundredths(WorldProject.Definition definition, String field, JsonNode value, int minimum, int maximum) {
        int result;
        try {
            result = value.decimalValue().movePointRight(2).intValueExact();
        } catch (ArithmeticException invalid) {
            throw invalid(definition, field, "Wert benötigt höchstens zwei Nachkommastellen");
        }
        if (result < minimum || result > maximum) {
            throw invalid(definition, field, "Wert außerhalb des darstellbaren Bereichs "
                    + BigDecimal.valueOf(minimum, 2) + "–" + BigDecimal.valueOf(maximum, 2));
        }
        return result;
    }

    /**
     * @param value authored side length
     * @return supported side length or zero
     */
    private static int side(JsonNode value) {
        int side = value.canConvertToInt() ? value.intValue() : 0;
        return side >= 1 && side <= MAX_SIDE ? side : 0;
    }

    /**
     * @param value cell size
     * @return whether cells measure exactly one metre
     */
    private static boolean unit(JsonNode value) {
        return value.isNumber() && value.decimalValue().compareTo(BigDecimal.ONE) == 0;
    }

    /**
     * @param definition source
     * @param field field path
     * @param problem diagnostic
     * @return error for preflight reporting
     */
    static IllegalArgumentException invalid(WorldProject.Definition definition, String field, String problem) {
        return new IllegalArgumentException(definition.path() + " " + field + ": " + problem);
    }
}
