package de.jadventure.business.world.area;

import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Authored patrol, territorial and return settings of one stable NPC placement.
 *
 * <p>Placement rules are relative to the authored home cell. {@link #contains(Cell, Cell)} applies the
 * territory radius using grid distance. The spawn level range supplies the level of a particular
 * occupant, while {@link Respawn} records the replacement policy used when that occupant dies.</p>
 *
 * @param patrol ordered patrol destinations from the home cell
 * @param territoryRadius maximum cardinal distance from home for pursuit and patrol
 * @param minimumLevel minimum level captured at spawn
 * @param maximumLevel maximum level captured at spawn
 * @param respawn configured replacement policy
 */
public record NpcHabitat(List<Cell> patrol, int territoryRadius, int minimumLevel, int maximumLevel, Respawn respawn) {
    /** Legacy placements remain stationary without respawn, with a default territorial radius. */
    public static final NpcHabitat DEFAULT = new NpcHabitat(List.of(), 8, 1, 1, Respawn.NONE);

    /**
     * Validate and detach the authored habitat.
     * @throws IllegalArgumentException if a territory, level interval or waypoint count is invalid
     */
    public NpcHabitat {
        patrol = List.copyOf(patrol);
        Objects.requireNonNull(respawn, "respawn");
        if (territoryRadius < 1 || territoryRadius > 32 || minimumLevel < 1 || maximumLevel < minimumLevel
                || maximumLevel > 100 || patrol.size() > 32) {
            throw new IllegalArgumentException("Invalid NPC habitat bounds");
        }
    }

    /**
     * Whether a cell is inside the allowed territory of this placement.
     * @param home home cell from the map
     * @param cell observed cell
     * @return whether the cell is within the authored radius
     */
    public boolean contains(Cell home, Cell cell) {
        return distance(home, cell) <= territoryRadius;
    }

    /**
     * Read a habitat embedded in map placement attributes.
     * @param map habitat attributes
     * @return decoded habitat
     */
    static NpcHabitat read(AttributeMap map) {
        List<Cell> patrol = map.values().containsKey("patrol")
                ? map.requireList("patrol", AttributeMap.class).stream().map(Cell::read).toList() : List.of();
        Respawn respawn = map.values().containsKey("respawn")
                ? Respawn.read(map.require("respawn", AttributeMap.class)) : Respawn.NONE;
        return new NpcHabitat(patrol, integer(map, "territoryRadius", DEFAULT.territoryRadius()),
                integer(map, "minimumLevel", DEFAULT.minimumLevel()), integer(map, "maximumLevel", DEFAULT.maximumLevel()), respawn);
    }

    /** @return data-only habitat attributes */
    AttributeMap attributes() {
        return new AttributeMap(java.util.Map.of("patrol", patrol.stream().map(Cell::attributes).toList(),
                "territoryRadius", territoryRadius, "minimumLevel", minimumLevel, "maximumLevel", maximumLevel,
                "respawn", respawn.attributes()));
    }

    /**
     * Measure cardinal distance using wide arithmetic, including legacy map dimensions.
     * @param from source cell
     * @param to destination cell
     * @return distance in cells
     */
    public static long distance(Cell from, Cell to) {
        return Math.abs((long) to.x() - from.x()) + Math.abs((long) to.y() - from.y());
    }

    /**
     * Read an optional authored integer with a canonical default.
     * @param map owning attributes
     * @param key optional value name
     * @param fallback default when absent
     * @return decoded value
     */
    private static int integer(AttributeMap map, String key, int fallback) {
        return map.values().containsKey(key) ? map.require(key, BigInteger.class).intValueExact() : fallback;
    }

    /** Selector for durable fixed, transient hunting-driven or disabled replacement. */
    public enum RespawnKind {
        /** A defeated actor is never automatically replaced. */
        NONE,
        /** The slot uses a saved absolute UTC deadline. */
        FIXED,
        /** The slot uses elapsed area simulation and recent hunting units. */
        HUNT
    }

    /**
     * Settings for replenishment of a defeated actor.
     * @param kind configured model
     * @param seconds base delay in seconds
     * @param minimumSeconds lower hunting delay bound in seconds
     * @param huntArea authored region ID for shared hunting participation, empty for fixed or disabled mode
     */
    public record Respawn(RespawnKind kind, int seconds, int minimumSeconds, String huntArea) {
        /** Old maps retain actors without automatic replacement. */
        public static final Respawn NONE = new Respawn(RespawnKind.NONE, 0, 0, "");
        /** Address format local to one map definition. */
        private static final Pattern REGION = Pattern.compile("[a-z0-9][a-z0-9_-]*");

        /**
         * Enforce consistent mode, clock and hunt area settings.
         * @throws IllegalArgumentException if the timing or region does not match the selected mode
         */
        public Respawn {
            Objects.requireNonNull(huntArea, "hunt area");
            Objects.requireNonNull(kind, "respawn kind");
            boolean valid = switch (kind) {
                case NONE -> seconds == 0 && minimumSeconds == 0 && huntArea.isEmpty();
                case FIXED -> minimumSeconds == 0 && seconds > 0 && huntArea.isEmpty();
                case HUNT -> minimumSeconds > 0 && seconds >= minimumSeconds && REGION.matcher(huntArea).matches();
            };
            if (!valid || seconds > 86_400) {
                throw new IllegalArgumentException("Invalid NPC respawn policy: " + kind);
            }
        }

        /**
         * Decode policy settings from an authored map.
         * @param map embedded policy attributes
         * @return validated policy
         */
        private static Respawn read(AttributeMap map) {
            return new Respawn(RespawnKind.valueOf(map.require("kind", String.class)),
                    integer(map, "seconds", 0), integer(map, "minimumSeconds", 0),
                    map.values().containsKey("huntArea") ? map.require("huntArea", String.class) : "");
        }

        /** @return encoded authored policy */
        private AttributeMap attributes() {
            return new AttributeMap(java.util.Map.of("kind", kind.name(), "seconds", seconds,
                    "minimumSeconds", minimumSeconds, "huntArea", huntArea));
        }
    }
}
