package de.jadventure.business.world.dungeon;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One indexed store of active private runs and terminal markers.
 *
 * <p>Use {@link #run(de.jadventure.business.world.area.AreaId)} to find the stored run for an exact
 * instance and {@link #binding(String, String, Instant)} to check a character's admission on a map.
 * A changed run produces a replacement directory with its own snapshot revision. Expiration retains
 * terminal records so a missing runtime load is never the evidence of a finished run.</p>
 */
public final class RunBook extends GameObject {
    /** Stable storage address of the private-run directory. */
    public static final String ADDRESS = "runbook/world";
    /** All opened instances by actual load address. */
    @ManualAttributes("runs")
    private final Map<AreaId, InstanceRun> runs;
    /** Checked compare-and-set snapshot revision. */
    @ManualAttributes("snapshotVersion")
    private final long version;

    /** Start an empty directory on first use. */
    public RunBook() {
        this(List.of(), 0);
    }

    /**
     * Restore durable bindings before consulting active maps.
     * @param attributes confirmed saved directory
     * @throws IllegalArgumentException if names or instance identities are invalid
     */
    @RestoreConstructor
    RunBook(Attributes attributes) {
        this(attributes.objects("runs", InstanceRun.class), attributes.map().snapshotVersion());
        if (!name().equals(attributes.require("name", String.class))) {
            throw new IllegalArgumentException("Unknown instance run directory");
        }
    }

    /**
     * Build a detached directory.
     * @param runs active and terminal private map loads
     * @param version current commit revision
     * @throws IllegalArgumentException if an instance appears twice
     */
    private RunBook(List<InstanceRun> runs, long version) {
        super("world");
        if (version < 0) {
            throw new IllegalArgumentException("Invalid private run book revision");
        }
        var distinct = new LinkedHashMap<AreaId, InstanceRun>();
        for (var run : runs) {
            if (distinct.putIfAbsent(run.area(), run) != null) {
                throw new IllegalArgumentException("Duplicate private instance identity");
            }
        }
        this.runs = Map.copyOf(distinct);
        this.version = version;
    }

    /**
     * Resolve an existing instance without treating an absent runtime file as terminal.
     * @param id exact instance address
     * @return saved record if any
     */
    public Optional<InstanceRun> run(AreaId id) {
        return Optional.ofNullable(runs.get(id));
    }

    /** @return detached list of current and terminal records */
    public List<InstanceRun> runs() {
        return List.copyOf(runs.values());
    }

    /**
     * Find the character's own existing binding before consulting current groups.
     * @param mapId authored map address
     * @param character canonical character ID
     * @param now authoritative time
     * @return still-open private map belonging to that character
     */
    public Optional<InstanceRun> binding(String mapId, String character, Instant now) {
        return runs.values().stream().filter(run -> run.mapId().equals(mapId) && run.openAt(now)
                && run.bindings().containsKey(character)).findFirst();
    }

    /**
     * Find the ongoing original run for a live group, excluding completed runs from new admissions.
     * @param mapId authored private map
     * @param group exact active group identity
     * @param now authoritative decision time
     * @return reusable run for a first-time entrant
     */
    public Optional<InstanceRun> groupRun(String mapId, String group, Instant now) {
        return runs.values().stream().filter(run -> run.mapId().equals(mapId) && run.groupId().equals(group)
                && run.openAt(now) && run.exitDeadline().isEmpty()).findFirst();
    }

    /**
     * Prepare the book after replacing one stored instance record.
     * @param run staged record for an open or terminal instance
     * @return the current book when it already holds this record instance, or a new revision preserving unrelated runs
     */
    public RunBook update(InstanceRun run) {
        if (runs.get(run.area()) == run) {
            return this;
        }
        var result = new LinkedHashMap<>(runs);
        result.put(run.area(), run);
        return new RunBook(List.copyOf(result.values()), Math.incrementExact(version));
    }

    /**
     * Record every due terminal marker with one checked index revision.
     * @param now authoritative wall clock
     * @return detached terminal markers, or this index when no run ended
     */
    public RunBook expire(Instant now) {
        var ended = runs.values().stream().map(run -> run.openAt(now) ? run : run.end(now)).toList();
        if (ended.stream().allMatch(run -> runs.get(run.area()) == run)) {
            return this;
        }
        return new RunBook(ended, Math.incrementExact(version));
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put(AttributeMap.SNAPSHOT_VERSION, version);
        attributes.put("runs", runs.values().stream().sorted(java.util.Comparator.comparing(InstanceRun::name))
                .map(InstanceRun::attributes).toList());
    }
}
