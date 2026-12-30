package de.jadventure.application.world.authoring;

import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Convert a selected, grid-compatible V1 authoring folder into checked V2 definitions.
 *
 * <p>The caller supplies the source folder from an offline authoring workflow. The conversion interprets the supported
 * authored fields and resolves the converted package with the same checks as a V2 world folder. It returns a candidate
 * for inspection and separate publication through {@link WorldFolder}.</p>
 */
final class LegacyAuthorWorld {
    /** Largest legacy input accepted per JSON document. */
    private static final int FILE_LIMIT = 256 * 1024;
    /** Total file count and expanded cell limits of one conversion. */
    private static final int MAX_FILES = 128;
    /** Total expanded terrain size in one converted package. */
    private static final long MAX_CELLS = 1_048_576;
    /** Metadata shared by version-one source definitions. */
    private static final Set<String> METADATA = Set.of("id", "format", "revision", "name", "description");

    /** Prevent instantiation. */
    private LegacyAuthorWorld() {
    }

    /**
     * Read selected source data without publishing any output until every definition and reference is checked.
     * @param input exact selected V1 authors' directory
     * @return complete V2 candidate preserving world and map UUIDs
     * @throws IOException if a source path, feature or typed reference is not compatible
     */
    static WorldCatalog convert(Path input) throws IOException {
        if (!Files.isDirectory(input, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Choose the directory of a V1 authoring project");
        }
        Path root = input.toRealPath();
        var world = read(root, "World.json");
        allow(world, Set.of("defaultLocale", "currency"));
        var maps = new TreeMap<String, Source>();
        var levels = new TreeMap<String, Source>();
        var terrains = new TreeMap<String, Source>();
        var identities = new HashSet<>(Set.of(world.id()));
        try (var entries = Files.walk(root, 9)) {
            var files = entries.filter(path -> !path.equals(root)).limit(MAX_FILES + 1L).toList();
            if (files.size() > MAX_FILES) {
                throw new IOException("Legacy author project exceeds " + MAX_FILES + " entries");
            }
            for (Path file : files) {
                String relative = root.relativize(file).toString().replace(java.io.File.separatorChar, '/');
                if (Files.isSymbolicLink(file)) {
                    throw new IOException(relative + ": symbolic links are outside the author import");
                }
                if (Files.isDirectory(file) && root.relativize(file).getNameCount() == 9) {
                    throw new IOException(relative + ": project directory is nested too deeply");
                }
                if (Files.isDirectory(file) || relative.equals("World.json")) {
                    continue;
                }
                var group = switch (relative.split("/", 2)[0]) {
                    case "Maps" -> maps;
                    case "Levels" -> levels;
                    case "Terrain" -> terrains;
                    default -> throw new IOException(relative + ": no V2 author mapping for this source file");
                };
                if (!relative.matches("(?:Maps|Levels|Terrain)/[A-Za-z0-9][A-Za-z0-9_/-]*\\.json")) {
                    throw new IOException(relative + ": invalid V1 source path");
                }
                Source source = read(root, relative);
                if (!identities.add(source.id())) {
                    throw new IOException(relative + ": duplicate source UUID " + source.id());
                }
                group.put(relative.substring(relative.indexOf('/') + 1, relative.length() - 5), source);
            }
        }
        for (Source terrain : terrains.values()) {
            validateTerrain(terrain);
        }
        var withEntries = new HashMap<String, Source>();
        for (Source level : levels.values()) {
            allow(level, Set.of("map", "points", "reviveAt", "visibility"));
            String map = reference(level, "map", "map", maps);
            if (!"PUBLIC".equals(level.fields().values().get("visibility")) || withEntries.putIfAbsent(map, level) != null) {
                throw new IOException(level.path() + ": only one public V1 level per V2 map can be mapped directly");
            }
        }
        return new WorldCatalog(world.id(), convertMaps(maps, withEntries, terrains), List.of());
    }

    /**
     * Project one-metre uniform terrain and named level points into V2 chunks and entry cells.
     * @param maps collected legacy map files
     * @param levels at most one mapped public level per map
     * @param terrains collected legacy uniform terrain definitions
     * @return standalone V2 map definitions with stable map UUIDs
     * @throws IOException if any terrain or entry is unresolved or outside the format contract
     */
    private static List<WorldDefinition> convertMaps(java.util.Map<String, Source> maps, java.util.Map<String, Source> levels,
                                                      java.util.Map<String, Source> terrains) throws IOException {
        var output = new ArrayList<WorldDefinition>();
        long cells = 0;
        for (var entry : maps.entrySet()) {
            String key = entry.getKey();
            Source map = entry.getValue();
            allow(map, Set.of("cellMeters", "size", "terrain"));
            try {
                if (number(map.fields().values().get("cellMeters")).compareTo(BigDecimal.ONE) != 0) {
                    throw new IllegalArgumentException("Expected one-metre cells");
                }
                List<?> size = list(map.fields().values().get("size"), "size");
                int width = number(size.get(0)).intValueExact();
                int height = number(size.get(1)).intValueExact();
                cells += (long) width * height;
                if (width < 1 || height < 1 || width > 32768 || height > 32768 || cells > MAX_CELLS) {
                    throw new IllegalArgumentException("Map or total expanded terrain exceeds the import bounds");
                }
                String ground = reference(map, "terrain", "terrain", terrains);
                boolean walkable = terrains.get(ground).fields().require("walkable", Boolean.class);
                var geometry = new Terrain(width, height, chunks(width, height, walkable ? '.' : '#'));
                Source level = levels.get(key);
                var points = level == null ? java.util.Map.<String, Cell>of() : entries(level);
                String start = level == null ? "" : level.fields().require("reviveAt", String.class).toLowerCase(Locale.ROOT);
                Cell cell = level == null ? new Cell(0, 0) : points.get(start);
                if (cell == null || !geometry.isWalkable(cell)) {
                    throw new IOException((level == null ? map.path() : level.path()) + ": missing or blocked revival entry " + start);
                }
                String name = key.toLowerCase(Locale.ROOT).replace('/', '-');
                var extra = new TreeMap<>(points);
                extra.remove("start");
                var model = new Map(name, geometry, cell, java.util.Map.of(), List.of(), extra, List.of());
                String sources = "V1 " + map.path() + " (" + map.id() + "), " + terrains.get(ground).path() + " ("
                        + terrains.get(ground).id() + ")" + (level == null ? "" : ", " + level.path() + " (" + level.id() + ")");
                output.add(new WorldDefinition(new WorldAddress("map:" + name), map.id(), sources,
                        "User-selected V1 source; rights review required for distribution", List.of(), model.attributes()));
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                throw new IOException(map.path() + ": " + invalid.getMessage(), invalid);
            }
        }
        return List.copyOf(output);
    }

    /**
     * Require that a legacy uniform terrain has a compatible movement and visibility interpretation.
     * @param terrain exact referenced original terrain definition
     * @throws IOException if the terrain features cannot be mapped faithfully
     */
    private static void validateTerrain(Source terrain) throws IOException {
        allow(terrain, Set.of("walkable", "blocksVision", "surface", "speedFactor", "noise", "allowedDecoration"));
        var fields = terrain.fields();
        try {
            boolean walkable = fields.require("walkable", Boolean.class);
            if (fields.require("blocksVision", Boolean.class) == walkable
                    || number(fields.values().get("speedFactor")).compareTo(BigDecimal.ONE) != 0) {
                throw new IllegalArgumentException("nonstandard movement speed or independent vision blocking");
            }
        } catch (IllegalArgumentException invalid) {
            throw new IOException(terrain.path() + ": " + invalid.getMessage(), invalid);
        }
    }

    /**
     * Parse every original level point and reject ambiguous aliases or unrepresentable fields.
     * @param level checked V1 level with basic public entry points
     * @return named positions in V2 grid coordinates
     * @throws IOException if a source point has no unambiguous representation
     */
    private static java.util.Map<String, Cell> entries(Source level) throws IOException {
        if (!(level.fields().values().get("points") instanceof AttributeMap source)) {
            throw new IOException(level.path() + ".points: expected a map of named entries");
        }
        var result = new TreeMap<String, Cell>();
        for (var member : source.values().entrySet()) {
            try {
                String key = member.getKey().toLowerCase(Locale.ROOT);
                Object position = member.getValue();
                if (position instanceof AttributeMap details) {
                    if (!Set.of("position", "facing").containsAll(details.values().keySet()) || !details.values().containsKey("position")) {
                        throw new IllegalArgumentException("Unsupported named point attributes");
                    }
                    position = details.values().get("position");
                }
                List<?> pair = list(position, "position");
                var cell = new Cell(coordinate(pair.get(0)), coordinate(pair.get(1)));
                if (result.putIfAbsent(key, cell) != null || !key.matches("[a-z0-9][a-z0-9_-]*") || key.equals("start")) {
                    throw new IllegalArgumentException("Duplicate or reserved V2 entry " + key);
                }
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                throw new IOException(level.path() + ".points." + member.getKey() + ": " + invalid.getMessage(), invalid);
            }
        }
        return result;
    }

    /**
     * Translate a legacy integer edge or cell centre to its containing grid position.
     * @param value exact legacy coordinate
     * @return V2 cell index
     * @throws IllegalArgumentException if it is negative or not on a supported grid line or centre
     * @throws ArithmeticException if the value cannot fit a cell coordinate
     */
    private static int coordinate(Object value) {
        var decimal = number(value);
        var integral = decimal.toBigInteger();
        var remainder = decimal.subtract(new BigDecimal(integral));
        if (decimal.signum() < 0 || remainder.signum() != 0 && remainder.compareTo(new BigDecimal("0.5")) != 0) {
            throw new IllegalArgumentException("Expected a nonnegative grid edge or cell centre");
        }
        return integral.intValueExact();
    }

    /**
     * Fill the bounded map in ordinary 32-cell chunks, cutting only the edge chunks.
     * @param width map width
     * @param height map height
     * @param field identical V2 terrain character repeated across the area
     * @return immutable list of standard V2 chunks
     */
    private static List<Chunk> chunks(int width, int height, char field) {
        var chunks = new ArrayList<Chunk>();
        for (int y = 0; y < height; y += Terrain.CHUNK_SIZE) {
            for (int x = 0; x < width; x += Terrain.CHUNK_SIZE) {
                String row = String.valueOf(field).repeat(Math.min(Terrain.CHUNK_SIZE, width - x));
                chunks.add(new Chunk(new ChunkPosition(x / Terrain.CHUNK_SIZE, y / Terrain.CHUNK_SIZE),
                        java.util.Collections.nCopies(Math.min(Terrain.CHUNK_SIZE, height - y), row)));
            }
        }
        return List.copyOf(chunks);
    }

    /**
     * Load stable metadata from one bounded V1 source file.
     * @param root selected source folder
     * @param relative exact already-checked relative filename
     * @return parsed definition with its unique author identity
     * @throws IOException if the file or metadata is malformed
     */
    private static Source read(Path root, String relative) throws IOException {
        try {
            Path file = root.resolve(relative);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Expected a regular V1 source file");
            }
            var attributes = JsonAttributeStore.readAttributes(file, FILE_LIMIT);
            if (!attributes.require("format", BigInteger.class).equals(BigInteger.ONE)
                    || attributes.require("revision", BigInteger.class).signum() <= 0) {
                throw new IllegalArgumentException("Expected V1 format 1 with a positive revision");
            }
            return new Source(relative, WorldAddress.uuid(attributes.require("id", String.class)), attributes);
        } catch (IOException | IllegalArgumentException invalid) {
            throw new IOException(relative + ": " + invalid.getMessage(), invalid);
        }
    }

    /**
     * Refuse to discard known or unknown unmapped data fields.
     * @param source original author definition
     * @param supported additional compatible fields for this definition type
     * @throws IOException if the source contains an unmapped field
     */
    private static void allow(Source source, Set<String> supported) throws IOException {
        for (String key : source.fields().values().keySet()) {
            if (!METADATA.contains(key) && !supported.contains(key)) {
                throw new IOException(source.path() + "." + key + ": V1 field has no direct V2 mapping");
            }
        }
    }

    /**
     * Resolve a typed relative author reference without reading any undeclared path.
     * @param source referencing file
     * @param field exact attribute carrying the reference
     * @param type expected V1 type prefix
     * @param known collected definitions of that type, indexed by relative key
     * @return validated existing referenced key
     * @throws IOException if the reference cannot be found in the chosen source
     */
    private static String reference(Source source, String field, String type, java.util.Map<String, Source> known) throws IOException {
        String value;
        try {
            value = source.fields().require(field, String.class);
        } catch (IllegalArgumentException invalid) {
            throw new IOException(source.path() + "." + field + ": " + invalid.getMessage(), invalid);
        }
        if (!value.startsWith(type + ":") || !known.containsKey(value.substring(type.length() + 1))) {
            throw new IOException(source.path() + "." + field + ": unresolved typed reference " + value);
        }
        return value.substring(type.length() + 1);
    }

    /**
     * Read a pair of finite JSON numbers supplied as a data-only array.
     * @param value original source attribute
     * @param label readable source field name
     * @return exactly two coordinate or dimension fields
     * @throws IllegalArgumentException if the field is not a two-element list
     */
    private static List<?> list(Object value, String label) {
        if (!(value instanceof List<?> list) || list.size() != 2) {
            throw new IllegalArgumentException("Expected two values at " + label);
        }
        return list;
    }

    /**
     * Normalize a finite exact JSON numeric attribute without losing decimal positions.
     * @param value decoded JSON attribute
     * @return exact decimal representation
     * @throws IllegalArgumentException if the field is not numeric
     */
    private static BigDecimal number(Object value) {
        if (value instanceof BigInteger integer) {
            return new BigDecimal(integer);
        }
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        throw new IllegalArgumentException("Expected a numeric V1 value");
    }

    /**
     * Exact local V1 source and parsed fields, retained only during conversion.
     * @param path source-relative diagnostic path
     * @param id original stable author identity
     * @param fields data-only snapshot
     */
    private record Source(String path, UUID id, AttributeMap fields) { }
}
