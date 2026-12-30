package de.jadventure.business.world.dungeon;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Offline definition of a private map entrance, capacity, doors and stages.
 *
 * <p>Authors configure the public source and entrance coordinate, the destination entry within the
 * private map, and the limits used by new runs. {@link Door} rules describe which opener may pass.
 * Each {@link Stage} identifies the original NPC placement whose confirmed victory advances the run.
 * The mutable record for one particular visit belongs to {@link InstanceRun}.</p>
 */
@Getter
@Accessors(fluent = true)
public final class RunDefinition extends GameObject {
    /** Public zone containing the authorized entrance. */
    @ManualAttributes("source")
    private final AreaId source;
    /** Exact public entrance cell. */
    @ManualAttributes("entrance")
    private final Cell entrance;
    /** Named entry in the private map. */
    @ManualAttributes("entry")
    private final String entry;
    /** Capacity and wall-clock durations in seconds. */
    @ManualAttributes("limits")
    private final Limits limits;
    /** Private and shared gates exposed to this run's participants. */
    @ManualAttributes("doors")
    private final List<Door> doors;
    /** Required milestones and the optional resettable encounter. */
    @ManualAttributes("stages")
    private final List<Stage> stages;

    /**
     * Configure one private entrance per authored map key.
     * @param map canonical bare map key
     * @param source public departure zone
     * @param entrance confirmed departure cell
     * @param entry configured named arrival
     * @param limits capacity and wall-clock durations
     * @param doors explicitly controllable gates
     * @param stages required one-time milestones
     * @throws IllegalArgumentException if IDs, door or stage identities are invalid
     */
    public RunDefinition(String map, AreaId source, Cell entrance, String entry, Limits limits, List<Door> doors,
                         List<Stage> stages) {
        super(requireKey(map));
        if (source.zoneMapId().isEmpty() || entrance.x() < 0 || entrance.y() < 0) {
            throw new IllegalArgumentException("Invalid private entrance");
        }
        this.source = source;
        this.entrance = entrance;
        this.entry = requireKey(entry);
        this.limits = java.util.Objects.requireNonNull(limits);
        this.doors = List.copyOf(doors);
        this.stages = List.copyOf(stages);
        if (this.doors.size() > 64 || this.stages.size() > 32
                || this.doors.stream().map(Door::gate).distinct().count() != this.doors.size()
                || this.stages.stream().map(Stage::id).distinct().count() != this.stages.size()
                || this.stages.stream().map(Stage::placement).distinct().count() != this.stages.size()
                || this.stages.stream().filter(Stage::boss).count() > 1) {
            throw new IllegalArgumentException("Ambiguous private door or stage");
        }
    }

    /**
     * Restore the offline rules for the current map ID.
     * @param attributes saved authored definition
     * @throws IllegalArgumentException if saved keys or numeric values are invalid
     */
    @RestoreConstructor
    RunDefinition(Attributes attributes) {
        this(attributes.require("name", String.class), new AreaId(attributes.require("source", String.class)),
                Cell.read(attributes.require("entrance", AttributeMap.class)), attributes.require("entry", String.class),
                Limits.read(attributes.require("limits", AttributeMap.class)),
                attributes.map().requireList("doors", AttributeMap.class).stream().map(Door::read).toList(),
                attributes.map().requireList("stages", AttributeMap.class).stream().map(Stage::read).toList());
    }

    /** @return exact offline map address associated with this entrance */
    public String mapId() {
        return "map:" + name();
    }

    /** @return optional required stage with a restartable boss placement */
    public Optional<Stage> boss() {
        return stages.stream().filter(Stage::boss).findFirst();
    }

    /**
     * Require a stable authored key.
     * @param value authored key
     * @return validated key
     * @throws IllegalArgumentException if the key is not canonical
     */
    private static String requireKey(String value) {
        if (!value.matches("[a-z0-9][a-z0-9_-]{0,62}")) {
            throw new IllegalArgumentException("Invalid private run key");
        }
        return value;
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("source", source.value());
        attributes.put("entrance", entrance.attributes());
        attributes.put("entry", entry);
        attributes.put("limits", limits.attributes());
        attributes.put("doors", doors.stream().map(Door::attributes).toList());
        attributes.put("stages", stages.stream().map(Stage::attributes).toList());
    }

    /**
     * Admission and lifetime limits of new runs.
     * @param capacity maximum occupied and held places of a group run
     * @param lifetime absolute duration from first entry in seconds
     * @param idle duration after the last seat frees in seconds
     * @param exit maximum duration after stage completion in seconds
     */
    public record Limits(int capacity, long lifetime, long idle, long exit) {
        /** Validate bounds for the configured limits. */
        public Limits {
            if (capacity < 1 || capacity > 6 || lifetime < 1 || lifetime > 604800 || idle < 1 || idle > lifetime
                    || exit < 1 || exit > lifetime) {
                throw new IllegalArgumentException("Invalid private run limits");
            }
        }

        /** @return saved limits */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("capacity", capacity, "lifetime", lifetime, "idle", idle, "exit", exit));
        }

        /**
         * Parse the authored numeric limits.
         * @param map saved limit fields
         * @return validated values
         */
        private static Limits read(AttributeMap map) {
            return new Limits(map.require("capacity", BigInteger.class).intValueExact(),
                    map.require("lifetime", BigInteger.class).longValueExact(), map.require("idle", BigInteger.class).longValueExact(),
                    map.require("exit", BigInteger.class).longValueExact());
        }
    }

    /**
     * A gate that either changes for everybody in this run or only for its opener.
     * @param gate authored gate ID
     * @param personal whether each entrant opens this gate independently
     * @param key exact carried item template or the empty string for no key
     * @param consumes whether the key is consumed as part of opening
     */
    public record Door(String gate, boolean personal, String key, boolean consumes) {
        /** Validate the gate and key type before the definition becomes available. */
        public Door {
            requireKey(gate);
            if ((!key.isEmpty() && !key.matches("item:[a-z0-9][a-z0-9_-]*")) || (consumes && key.isEmpty())) {
                throw new IllegalArgumentException("Invalid private door key");
            }
        }

        /** @return saved door configuration */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("gate", gate, "personal", personal, "key", key, "consumes", consumes));
        }

        /**
         * Decode a door and its exact key requirement.
         * @param map saved door fields
         * @return validated door
         */
        private static Door read(AttributeMap map) {
            return new Door(map.require("gate", String.class), map.require("personal", Boolean.class),
                    map.require("key", String.class), map.require("consumes", Boolean.class));
        }
    }

    /**
     * A victory on one exact authored encounter placement within the run.
     * @param id stable milestone key
     * @param placement original occupant placement, independent of NPC name or exemplar ID
     * @param boss whether the placement allows isolated attempt reset
     * @param opens optional shared gate opened once with the milestone
     * @param encounter optional authored access, reset and summon rules for a boss stage
     */
    public record Stage(String id, String placement, boolean boss, String opens, Optional<BossEncounter> encounter) {
        /**
         * Construct the original stage definition with the existing boss attempt behavior.
         * @param id stable milestone key
         * @param placement original authored NPC placement
         * @param boss whether the stage is a boss
         * @param opens optional gate opened on a confirmed victory
         */
        public Stage(String id, String placement, boolean boss, String opens) {
            this(id, placement, boss, opens, Optional.empty());
        }

        /** Validate the placed target and optional shared gate name. */
        public Stage {
            requireKey(id);
            requireKey(placement);
            if (!opens.isEmpty()) {
                requireKey(opens);
            }
            if (!boss && encounter.isPresent()) {
                throw new IllegalArgumentException("A boss encounter requires a boss stage");
            }
        }

        /** @return saved milestone configuration */
        private AttributeMap attributes() {
            var fields = new java.util.LinkedHashMap<String, Object>(Map.of("id", id, "placement", placement,
                    "boss", boss, "opens", opens));
            encounter.ifPresent(value -> fields.put("encounter", value.attributes()));
            return new AttributeMap(fields);
        }

        /**
         * Decode a named authored milestone.
         * @param map saved milestone fields
         * @return validated milestone
         */
        private static Stage read(AttributeMap map) {
            return new Stage(map.require("id", String.class), map.require("placement", String.class),
                    map.require("boss", Boolean.class), map.require("opens", String.class),
                    map.values().containsKey("encounter")
                            ? Optional.of(BossEncounter.read(map.require("encounter", AttributeMap.class))) : Optional.empty());
        }
    }
}
