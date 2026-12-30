package de.jadventure.business.world.dungeon;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Persistent individual bindings and confirmed objectives for one private map load.
 *
 * <p>This record binds an instance UUID to its map, capacity places and optional group admission.
 * An individual {@link Binding} saves the exact return location and lease horizon. A run can
 * record an attempt for the current boss exemplar and confirm completed objectives. Completing the
 * required objectives opens the recorded exit window only once.</p>
 *
 * <p>Use {@link #openAt(Instant)} for the run's time boundary and {@link #end(Instant)} to retain a
 * terminal marker. {@link RunBook} indexes the resulting records independently of loaded areas.</p>
 */
@Getter
@Accessors(fluent = true)
public final class InstanceRun extends GameObject {
    /** Existing canonical character address including optional instance suffix. */
    private static final Pattern CHARACTER = Pattern.compile("player:[a-z0-9][a-z0-9_-]*(?:#[1-9][0-9]*)?");
    /** Map and objective keys remain independent of displayed captions. */
    private static final Pattern KEY = Pattern.compile("[a-z0-9][a-z0-9_-]*");
    /** Address of the single offline map definition. */
    @StoredAttribute("map")
    private final String mapId;
    /** Original group identity, or empty for a solitary run. */
    @ManualAttributes("group")
    private final String groupId;
    /** Exclusive absolute completion deadline from the initial opening. */
    @StoredAttribute("lifetime")
    private final Instant lifetime;
    /** Exclusive idle deadline if no place is currently occupied or reserved. */
    @ManualAttributes("emptyDeadline")
    private final Optional<Instant> emptyDeadline;
    /** Exclusive shared exit deadline after all required stages. */
    @ManualAttributes("exitDeadline")
    private final Optional<Instant> exitDeadline;
    /** Time of terminal closure after failure, completion or expiry. */
    @ManualAttributes("endedAt")
    private final Optional<Instant> endedAt;
    /** Initial capacity retained across authoring changes. */
    @StoredAttribute("capacity")
    private final int capacity;
    /** Initial idle duration in seconds. */
    @StoredAttribute("idleSeconds")
    private final long idleSeconds;
    /** Original active boss attempt, including the exact associated exemplar. */
    @ManualAttributes("attempt")
    private final Optional<Attempt> attempt;
    /** Durable personal bindings and the most recent committed return points. */
    @ManualAttributes("bindings")
    private final Map<String, Binding> bindings;
    /** Effects witnessed in this attempt, keyed by stable authored objective. */
    @ManualAttributes("objectives")
    private final Set<String> objectives;

    /**
     * Open a map load whose durable bindings will be recorded on each successful entry.
     * @param id stable instance UUID
     * @param mapId authored map address
     * @param group original group or empty for a solitary run
     * @param lifetime exclusive wall-clock deadline
     * @param limits validated initial limits
     */
    public InstanceRun(UUID id, String mapId, Optional<UUID> group, Instant lifetime, RunDefinition.Limits limits) {
        this(id, mapId, group.map(UUID::toString).orElse(""), lifetime, Optional.empty(), Optional.empty(),
                Optional.empty(), Map.of(), Set.of(), group.isEmpty() ? 1 : limits.capacity(), limits.idle(), Optional.empty());
    }

    /**
     * Restore a private map record without loading its runtime area.
     * @param attributes saved identity, deadlines, bindings and objectives
     * @param map saved map value
     * @param lifetime saved lifetime value
     * @param capacity saved capacity value
     * @param idleSeconds saved idleSeconds value
     * @throws IllegalArgumentException if IDs, timestamps or references are invalid
     */
    @RestoreConstructor
    InstanceRun(Attributes attributes, String map, Instant lifetime, int capacity, long idleSeconds) {
        this(canonicalUuid(attributes.require("name", String.class)), map, attributes.valueOr("group",
                String.class, ""), lifetime, readTime(attributes, "emptyDeadline"), readTime(attributes,
                "exitDeadline"), readTime(attributes, "endedAt"), readBindings(attributes), new
                LinkedHashSet<>(attributes.map().requireList("objectives", String.class)), capacity,
                idleSeconds, Optional.ofNullable(attributes.valueOr("attempt", AttributeMap.class,
                null)).map(Attempt::read));
    }

    /**
     * Keep an immutable validated run state across updates.
     * @param id durable instance identity
     * @param mapId source map address
     * @param groupId immutable original group ID or empty
     * @param lifetime absolute end time
     * @param emptyDeadline idle expiry
     * @param exitDeadline completed-run expiry
     * @param endedAt final closure
     * @param bindings original membership with most recent return points
     * @param objectives completed authored placement keys
     * @param capacity original number of occupied or held places
     * @param idleSeconds initial idle duration
     * @param attempt current exact boss attempt when present
     * @throws IllegalArgumentException if a map address or objective is invalid
     */
    private InstanceRun(UUID id, String mapId, String groupId, Instant lifetime, Optional<Instant> emptyDeadline,
                        Optional<Instant> exitDeadline, Optional<Instant> endedAt, Map<String, Binding> bindings,
                        Set<String> objectives, int capacity, long idleSeconds, Optional<Attempt> attempt) {
        super(id.toString());
        if (!mapId.startsWith("map:") || !KEY.matcher(mapId.substring(4)).matches()
                || capacity < 1 || capacity > 6 || (groupId.isEmpty() && capacity != 1) || idleSeconds < 1
                || objectives.stream().anyMatch(objective -> !KEY.matcher(objective).matches())) {
            throw new IllegalArgumentException("Invalid private map or objective address");
        }
        if (!groupId.isEmpty()) {
            canonicalUuid(groupId);
        }
        this.mapId = mapId;
        this.groupId = groupId;
        this.lifetime = lifetime;
        this.emptyDeadline = emptyDeadline;
        this.exitDeadline = exitDeadline;
        this.endedAt = endedAt;
        this.bindings = Map.copyOf(bindings);
        this.objectives = Set.copyOf(objectives);
        this.capacity = capacity;
        this.idleSeconds = idleSeconds;
        this.attempt = attempt;
    }

    /** @return exact playable address carried by this record */
    public AreaId area() {
        return new AreaId("instance:" + name());
    }

    /**
     * Test whether this specific run can still be opened.
     * @param now authoritative decision time
     * @return whether the run is within every applicable deadline
     */
    public boolean openAt(Instant now) {
        return endedAt.isEmpty() && now.isBefore(lifetime) && now.isBefore(idleUntil())
                && exitDeadline.filter(now::isBefore).equals(exitDeadline);
    }

    /**
     * Allocate or renew the exact player's binding during an already validated entry.
     * @param binding latest committed entry point and live seat lease
     * @return staged run state preserving every existing member
     */
    public InstanceRun enter(Binding binding) {
        var next = new LinkedHashMap<>(bindings);
        next.put(binding.character(), binding);
        return new InstanceRun(UUID.fromString(name()), mapId, groupId, lifetime, Optional.empty(), exitDeadline,
                endedAt, next, objectives, capacity, idleSeconds, attempt);
    }

    /**
     * Replace the preceding presence of a bound figure and optionally start the idle clock.
     * @param binding member and updated seat data
     * @param idle exclusive idle deadline for a now empty run
     * @return staged run state
     */
    public InstanceRun presence(Binding binding, Optional<Instant> idle) {
        var next = new LinkedHashMap<>(bindings);
        next.put(binding.character(), binding);
        return new InstanceRun(UUID.fromString(name()), mapId, groupId, lifetime, idle, exitDeadline,
                endedAt, next, objectives, capacity, idleSeconds, attempt);
    }

    /**
     * Confirm one milestone, opening the common exit window exactly once.
     * @param objective exact authored marker
     * @param required authored required markers from the current offline map
     * @param deadline designated exit deadline if this is the last required marker
     * @return unchanged state on replay or the staged success and deadline
     */
    public InstanceRun confirm(String objective, Set<String> required, Instant deadline) {
        var reached = new LinkedHashSet<>(objectives);
        if (!reached.add(objective)) {
            return this;
        }
        var exit = exitDeadline.or(() -> !required.isEmpty() && reached.containsAll(required)
                ? Optional.of(deadline) : Optional.empty());
        return new InstanceRun(UUID.fromString(name()), mapId, groupId, lifetime, emptyDeadline, exit, endedAt,
                bindings, reached, capacity, idleSeconds, attempt);
    }

    /**
     * Retain an immutable terminal marker instead of relying on absence of an instance file.
     * @param now authoritative time when closure is confirmed
     * @return terminal run retaining original bindings for safe return
     */
    public InstanceRun end(Instant now) {
        return endedAt.isPresent() ? this : new InstanceRun(UUID.fromString(name()), mapId, groupId, lifetime,
                emptyDeadline, exitDeadline, Optional.of(now), bindings, objectives, capacity, idleSeconds, Optional.empty());
    }

    /** @return original deadline or idle deadline after the latest durable seat expires */
    private Instant idleUntil() {
        return emptyDeadline.orElseGet(() -> bindings.values().stream().map(Binding::heldUntil)
                .max(Instant::compareTo).map(time -> time.plusSeconds(idleSeconds)).orElse(lifetime));
    }

    /**
     * Bind or replace an attempt after validating the exact current boss against the authored placement.
     * @param next replacement or cleared attempt
     * @return staged run state preserving confirmed stages
     */
    public InstanceRun attempt(Optional<Attempt> next) {
        return new InstanceRun(UUID.fromString(name()), mapId, groupId, lifetime, emptyDeadline, exitDeadline, endedAt,
                bindings, objectives, capacity, idleSeconds, next);
    }

    /**
     * Read absent optional times from older or freshly opened records.
     * @param attributes complete persisted state
     * @param key optional timestamp key
     * @return saved time when present
     */
    private static Optional<Instant> readTime(Attributes attributes, String key) {
        String value = attributes.valueOr(key, String.class, "");
        return value.isEmpty() ? Optional.empty() : Optional.of(Instant.parse(value));
    }

    /**
     * Validate canonical UUID spellings before accepting saved identities.
     * @param value textual UUID
     * @return exact decoded UUID
     * @throws IllegalArgumentException if the UUID is invalid or noncanonical
     */
    private static UUID canonicalUuid(String value) {
        var id = UUID.fromString(value);
        if (!id.toString().equals(value)) {
            throw new IllegalArgumentException("Invalid canonical UUID");
        }
        return id;
    }

    /**
     * Restore unique personal bindings with no dependency on current runtime visits.
     * @param attributes complete persisted state
     * @return saved bindings by canonical character address
     * @throws IllegalArgumentException if a binding appears twice
     */
    private static Map<String, Binding> readBindings(Attributes attributes) {
        var bindings = new LinkedHashMap<String, Binding>();
        for (var row : attributes.map().requireList("bindings", AttributeMap.class)) {
            var binding = Binding.read(row);
            if (bindings.putIfAbsent(binding.character(), binding) != null) {
                throw new IllegalArgumentException("Duplicate private run binding");
            }
        }
        return bindings;
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("group", groupId);
        attempt.ifPresent(current -> attributes.put("attempt", current.attributes()));
        emptyDeadline.ifPresent(time -> attributes.put("emptyDeadline", time.toString()));
        exitDeadline.ifPresent(time -> attributes.put("exitDeadline", time.toString()));
        endedAt.ifPresent(time -> attributes.put("endedAt", time.toString()));
        attributes.put("objectives", objectives.stream().sorted().toList());
        var ordered = new ArrayList<>(bindings.keySet());
        ordered.sort(String::compareTo);
        attributes.put("bindings", ordered.stream().map(bindings::get).map(Binding::attributes).toList());
    }

    /**
     * Current run binding plus a finite lease of an individual capacity place.
     * @param character canonical player identity
     * @param returnTo last confirmed world exit used on travel or expiry
     * @param arrival earliest recorded arrival of this admission
     * @param heldUntil exclusive time at which this reservation ceases to count
     */
    public record Binding(String character, PlayerLocation returnTo, Instant arrival, Instant heldUntil) {
        /**
         * Require a canonical member and a public return destination.
         * @throws IllegalArgumentException if the member, destination or times are invalid
         */
        public Binding {
            if (!CHARACTER.matcher(character).matches() || returnTo.areaId().zoneMapId().isEmpty()
                    || heldUntil.isBefore(arrival)) {
                throw new IllegalArgumentException("Invalid private run binding");
            }
        }

        /** @return detached binding attributes */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("player", character, "return", returnTo.attributes(),
                    "arrival", arrival.toString(), "heldUntil", heldUntil.toString()));
        }

        /**
         * Decode one personal binding.
         * @param attributes saved member, position and lease
         * @return validated personal binding
         */
        private static Binding read(AttributeMap attributes) {
            return new Binding(attributes.require("player", String.class),
                    PlayerLocation.read(attributes.require("return", AttributeMap.class)),
                    Instant.parse(attributes.require("arrival", String.class)),
                    Instant.parse(attributes.require("heldUntil", String.class)));
        }
    }

    /**
     * Exact run-local attempt and authorized current boss exemplar.
     * @param id unique attempt identity
     * @param boss actual boss exemplar
     * @param started original wall time
     */
    public record Attempt(UUID id, UUID boss, Instant started) {
        /** @return original private attempt attributes */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("id", id.toString(), "boss", boss.toString(), "started", started.toString()));
        }

        /**
         * Load the exact boss and attempt identities.
         * @param attributes saved attempt
         * @return validated attempt
         */
        private static Attempt read(AttributeMap attributes) {
            return new Attempt(canonicalUuid(attributes.require("id", String.class)),
                    canonicalUuid(attributes.require("boss", String.class)), Instant.parse(attributes.require("started", String.class)));
        }
    }
}
