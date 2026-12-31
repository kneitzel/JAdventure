package de.jadventure.business.world.npc;

import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.RuntimeOnly;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.combat.NpcDefense;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.NpcHabitat;
import de.jadventure.business.world.dungeon.BossEncounter;
import de.jadventure.business.world.npc.behavior.NpcBehaviorProgress;
import de.jadventure.business.world.npc.behavior.NpcBehaviorRegistry;
import de.jadventure.business.world.npc.behavior.NpcFieldRule;
import de.jadventure.business.world.npc.behavior.NpcHuntProfile;
import de.jadventure.business.world.npc.behavior.NpcHuntTiming;
import de.jadventure.business.world.reward.NpcLoot;
import de.jadventure.business.world.quest.FactionProtection;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A non-player character created from a template and owned by one area.
 *
 * <p>Use {@link #atPlacement(NpcTemplate, NpcPlacement)} for an authored position or construct an NPC
 * directly when it has no placement. Each NPC captures its UUID, health and applicable behavior state.
 * Its owning area controls placement and confirmed movement. Refilling an authored position can
 * supply the UUID reserved in that area's snapshot.</p>
 *
 * <p>Behavior is looked up through {@link NpcBehaviorRegistry}. The NPC stores the reference,
 * configuration and progress specific to this actor. Confirmed movement and combat update the
 * existing actor. The area may persist a {@link NpcHuntTiming} for that same actor when the registered
 * profile schedules return healing or rest. A boss reset through {@link #recreate(NpcTemplate, NpcPlacement, Npc)} creates an
 * actor with fresh identity, so an earlier action cannot target the replacement by UUID.</p>
 */
@Getter
@Accessors(fluent = true)
public final class Npc extends GameObject {
    /** Number of simulation steps during which a confirmed landing settles on the ground. */
    public static final int LANDING_STEPS = 4;
    /** Identity preserved when the containing instance is stored and restored. */
    @ManualAttributes("npcId")
    private final UUID npcId;
    /** Address of the template used at creation. */
    @ManualAttributes("template")
    private final String templateId;
    /** Optional species captured from the authored template. */
    @ManualAttributes("species")
    private final Optional<Species> species;
    /** Original faction protection captured with this specific incarnation. */
    @ManualAttributes("factionProtection")
    private final Optional<FactionProtection> factionProtection;
    /** Captured late-circle and proximity authority, independent of later definition edits. */
    @ManualAttributes("lootAccess")
    private final NpcLoot.Access lootAccess;
    /** Confirmed step of the most recent effective hit in this process. */
    @RuntimeOnly
    private long impactStep = -1;
    /** Maximum health captured from the template at creation. */
    @ManualAttributes("maxHealth")
    private final int maxHealth;
    /** Captured effective balance stats, absent on legacy actors. */
    @ManualAttributes("balance")
    private final Optional<NpcBalance.Stats> balance;
    /** Saved placement identity and position when the NPC originated from the map. */
    @ManualAttributes("placement")
    private volatile Optional<Placement> placement;
    /** Level chosen from the placement interval when this exact actor was created. */
    @ManualAttributes("level")
    private final int level;
    /** Visible movement phase that controls ground occupancy. */
    @ManualAttributes("motion")
    private volatile Motion motion = Motion.IDLE;
    /** Start of the current motion in this server process, or minus one before its first confirmed step. */
    @RuntimeOnly
    private long motionStartStep = -1;
    /** Facing from the last confirmed displacement; independent of any observer. */
    @RuntimeOnly
    private double heading;
    /** Changes whenever an outstanding contact can cease to describe this live NPC. */
    @RuntimeOnly
    private long contactVersion;
    /** Index of the next authored patrol destination. */
    @ManualAttributes("waypoint")
    private volatile int waypoint;
    /** Current health of this NPC. */
    @ManualAttributes("health")
    private volatile int health;
    /** This area's NPC owns the remaining absorption budget. */
    @ManualAttributes("defense")
    private volatile NpcDefense defense;
    /** Current immutable progress value of this NPC's optional behavior. */
    @ManualAttributes("behavior")
    private volatile Optional<NpcBehaviorProgress> behavior;
    /** Original private attempt and authored slot of a body created by that attempt. */
    @ManualAttributes("summon")
    private Optional<Summoned> summon = Optional.empty();
    /** Absolute deadline belonging to the current authored return or rest phase, if scheduled. */
    @ManualAttributes("huntTiming")
    private volatile Optional<NpcHuntTiming> huntTiming = Optional.empty();

    /**
     * Create a new NPC with independent state at full health.
     * @param template reusable initial state
     */
    public Npc(NpcTemplate template) {
        this(template, Optional.empty(), UUID.randomUUID(), 1);
    }

    /**
     * Create an independent NPC at a fixed map placement.
     * @param template reusable initial state
     * @param placement definition for this NPC in the map
     * @return new NPC with the given position
     * @throws IllegalArgumentException if the template does not match the placement
     */
    public static Npc atPlacement(NpcTemplate template, NpcPlacement placement) {
        return atPlacement(template, placement, UUID.randomUUID());
    }

    /**
     * Create an independent NPC using the exact already reserved identity for a placement cycle.
     * @param template reusable initial state
     * @param placement definition for the new occupant
     * @param id exact reserved NPC identity
     * @return placed NPC
     * @throws IllegalArgumentException if the template does not match the placement
     */
    public static Npc atPlacement(NpcTemplate template, NpcPlacement placement, UUID id) {
        if (!template.id().equals(placement.templateId())) {
            throw new IllegalArgumentException("Wrong template for placement " + placement.id());
        }
        int minimum = placement.habitat().minimumLevel();
        int span = placement.habitat().maximumLevel() - minimum + 1;
        int level = minimum + Math.floorMod(id.hashCode(), span);
        return new Npc(template, Optional.of(new Placement(placement.id(), placement.position())), id, level);
    }

    /**
     * Create one bounded encounter-owned actor on its exact authored summon cell.
     * @param template reusable validated NPC definition
     * @param plan captured slot and home owned by the active encounter
     * @param attempt original attempt identity
     * @param id reserved identity for this particular body
     * @param level checked level shared by the originating boss
     * @return new exact body distinct from independently authored helpers
     */
    public static Npc atSummon(NpcTemplate template, BossEncounter.Summon plan, UUID attempt, UUID id, int level) {
        var owner = new Summoned(attempt, plan.id(), plan.home(), false);
        var npc = atPlacement(template, owner.placement(template.id(), level), id);
        npc.summon = Optional.of(owner);
        return npc;
    }

    /**
     * Derive a dynamic placement from the exact published metadata rather than altering the map.
     * @return configured placement for an encounter summon, or empty for an authored map occupant
     */
    public Optional<NpcPlacement> summonedPlacement() {
        return summon.map(owner -> owner.placement(templateId, level));
    }

    /**
     * Recreate just this boss at its authored home with a fresh identity and the original drawn level.
     * @param template reusable matching NPC definition
     * @param placement confirmed authored home in this area
     * @param original exact prior boss
     * @return replacement never addressable by old action targets
     * @throws IllegalArgumentException if the placements or template do not agree
     */
    public static Npc recreate(NpcTemplate template, NpcPlacement placement, Npc original) {
        if (!template.id().equals(placement.templateId()) || !template.id().equals(original.templateId)
                || original.placement.filter(saved -> saved.id().equals(placement.id())).isEmpty()) {
            throw new IllegalArgumentException("Wrong template or original boss placement");
        }
        return new Npc(template, Optional.of(new Placement(placement.id(), placement.position())), UUID.randomUUID(), original.level);
    }

    /**
     * Create an NPC with or without a map placement.
     * @param template reusable initial state
     * @param placement initial placement, if any
     * @param id identity selected for this placement cycle
     * @param level level captured at creation
     */
    private Npc(NpcTemplate template, Optional<Placement> placement, UUID id, int level) {
        super(template.name());
        npcId = Objects.requireNonNull(id, "NPC ID");
        this.level = level;
        templateId = template.id();
        species = template.species();
        factionProtection = template.factionProtection();
        lootAccess = template.loot().map(NpcLoot::access).orElse(NpcLoot.Access.ORDINARY);
        balance = template.assess(level).map(NpcBalance.Assessment::effective);
        maxHealth = balance.map(NpcBalance.Stats::health).orElse(template.maxHealth());
        this.placement = placement;
        health = maxHealth;
        defense = template.defense();
        behavior = template.behavior().map(NpcBehaviorProgress::start);
    }

    /**
     * Recreate the captured boss with a new identity while keeping the original level and effective values of the run.
     * @param original exact body from the previous confirmed attempt
     * @param template reusable matching definition for the finite initial defense
     * @param placement original authored boss position
     * @return new confirmed actor with the captured combat values and behavior configuration
     */
    public static Npc recreateCaptured(Npc original, NpcTemplate template, NpcPlacement placement) {
        return new Npc(original, template, placement);
    }

    /**
     * Initialize a new body from the run's already drawn values.
     * @param original previous exact body carrying the immutable authored selections
     * @param template authorized definition for a fresh finite defense
     * @param placement original authored home of the encounter
     */
    private Npc(Npc original, NpcTemplate template, NpcPlacement placement) {
        super(original.name());
        if (!original.templateId.equals(template.id()) || !placement.templateId().equals(template.id())) {
            throw new IllegalArgumentException("Recreation must retain the original encounter template");
        }
        npcId = UUID.randomUUID();
        templateId = original.templateId;
        species = original.species;
        factionProtection = original.factionProtection;
        lootAccess = original.lootAccess;
        maxHealth = original.maxHealth;
        balance = original.balance;
        level = original.level;
        this.placement = Optional.of(new Placement(placement.id(), placement.position()));
        health = maxHealth;
        defense = template.defense();
        behavior = original.behavior.map(progress -> NpcBehaviorProgress.start(progress.reference()));
    }

    /**
     * Restore an existing NPC with its own identity and state.
     * @param attributes saved NPC data
     * @throws IllegalArgumentException if the identity, resources, level or motion is invalid for this actor
     */
    @RestoreConstructor
    Npc(Attributes attributes) {
        super(attributes);
        String saved = attributes.require("npcId", String.class);
        npcId = UUID.fromString(saved);
        if (!npcId.toString().equals(saved)) {
            throw new IllegalArgumentException("Non-canonical NPC ID: " + saved);
        }
        templateId = NpcTemplate.requireId(attributes.require("template", String.class));
        species = Species.read(attributes);
        factionProtection = NpcTemplate.readFactionProtection(attributes);
        lootAccess = attributes.map().values().containsKey("lootAccess")
                ? NpcLoot.Access.read(attributes.require("lootAccess", AttributeMap.class)) : NpcLoot.Access.ORDINARY;
        if (lootAccess.openDragon() && species.filter(Species.DRAGON::equals).isEmpty()) {
            throw new IllegalArgumentException("Non-dragon cannot restore late dragon loot authority");
        }
        maxHealth = NpcTemplate.requireMaxHealth(attributes.require("maxHealth", BigInteger.class).intValueExact());
        balance = attributes.map().values().containsKey("balance")
                ? Optional.of(NpcBalance.Stats.read(attributes.require("balance", AttributeMap.class))) : Optional.empty();
        if (balance.filter(value -> value.health() != maxHealth).isPresent()) {
            throw new IllegalArgumentException("Captured balance health does not match NPC maximum health");
        }
        defense = attributes.map().values().containsKey("defense") ? attributes.object("defense", NpcDefense.class) : NpcDefense.none();
        placement = attributes.map().values().containsKey("placement")
                ? Optional.of(Placement.read(attributes.require("placement", AttributeMap.class))) : Optional.empty();
        level = attributes.valueOr("level", BigInteger.class, BigInteger.ONE).intValueExact();
        waypoint = attributes.valueOr("waypoint", BigInteger.class, BigInteger.ZERO).intValueExact();
        motion = Motion.valueOf(attributes.valueOr("motion", String.class, Motion.IDLE.name()));
        if (level < 1 || level > 100 || waypoint < 0 || waypoint > 32 || (placement.isEmpty() && motion != Motion.IDLE)) {
            throw new IllegalArgumentException("Invalid saved NPC movement or level");
        }
        behavior = attributes.map().values().containsKey("behavior")
                ? Optional.of(NpcBehaviorProgress.read(attributes.require("behavior", AttributeMap.class)))
                : Optional.empty();
        requireMotion(motion, waypoint);
        if (attributes.map().values().containsKey("summon")) {
            var owner = Summoned.read(attributes.require("summon", AttributeMap.class));
            if (placement.filter(value -> value.id().equals(owner.placementId())).isEmpty()
                    || owner.dormant() && motion != Motion.WAITING) {
                throw new IllegalArgumentException("Summoned NPC placement does not match its original attempt slot");
            }
            summon = Optional.of(owner);
        }
        if (balance.isEmpty() && behavior.filter(value -> value.reference().parameters().values().containsKey("hunt")).isPresent()) {
            throw new IllegalArgumentException("behavior.parameters.hunt requires captured balance stats");
        }
        if (attributes.map().values().containsKey("huntTiming")) {
            var restored = NpcHuntTiming.read(attributes.require("huntTiming", AttributeMap.class));
            confirmHuntTiming(restored);
        }
        health = requireHealth(attributes.require("health", BigInteger.class).intValueExact());
    }

    /**
     * Set this NPC's current health.
     * @param health health from zero to the maximum
     * @throws IllegalArgumentException if health is outside that interval
     */
    public void setHealth(int health) {
        requireHealth(health);
        if ((this.health == 0) != (health == 0)) {
            contactVersion++;
        }
        this.health = health;
    }

    /**
     * Apply confirmed combat health and remember the step for hit or death playback.
     * @param health confirmed remaining health
     * @param step current simulation step
     */
    public void confirmImpact(int health, long step) {
        if (health < this.health) {
            impactStep = step;
        }
        setHealth(health);
    }

    /**
     * Validate the amount without changing runtime contact state.
     * @param health candidate health
     * @return checked health
     */
    private int requireHealth(int health) {
        if (health < 0 || health > maxHealth) {
            throw new IllegalArgumentException("NPC health is outside its maximum");
        }
        return health;
    }

    /** @return whether this actor occupies a confirmed ground cell for players */
    public boolean blocksPlayers() {
        return health > 0 && !motion.airborne() && motion != Motion.WAITING;
    }

    /** @return whether this actor occupies a confirmed ground cell for other NPCs */
    public boolean blocksNpcs() {
        return health > 0 && !motion.airborne() && motion != Motion.WAITING;
    }

    /** @return whether a legal harmful action can affect this living actor */
    public boolean vulnerable() {
        return health > 0 && motion != Motion.RETURNING && motion != Motion.WAITING && !motion.airborne();
    }

    /**
     * Publish one movement decision already validated by the owning area.
     * @param cell new confirmed position
     * @param next next movement phase
     * @param waypoint next ordered waypoint index
     * @throws IllegalArgumentException if the phase or waypoint is incompatible with the registered behavior
     * @throws java.util.NoSuchElementException if this NPC has no placement
     */
    public synchronized void confirmMotion(Cell cell, Motion next, int waypoint) {
        confirmMotion(cell, next, waypoint, -1);
    }

    /**
     * Publish one movement decision on the owning area's simulation clock.
     * @param cell new confirmed position
     * @param next next movement phase
     * @param waypoint next ordered waypoint index
     * @param step current simulation step, or minus one for an untimed administrative change
     * @throws IllegalArgumentException if the phase or waypoint is incompatible with the registered behavior
     * @throws java.util.NoSuchElementException if this NPC has no placement
     */
    public synchronized void confirmMotion(Cell cell, Motion next, int waypoint, long step) {
        Placement previous = placement.orElseThrow();
        requireMotion(next, waypoint);
        var position = Objects.requireNonNull(cell, "NPC cell");
        boolean displaced = !previous.position().equals(position);
        if (next != motion || displaced) {
            contactVersion++;
        }
        if (displaced) {
            heading = Math.atan2(position.x() - previous.position().x(), previous.position().y() - position.y());
        }
        if (next != motion || motionStartStep < 0 || next == Motion.FIRE && step >= 0) {
            motionStartStep = step;
        }
        placement = Optional.of(new Placement(previous.id(), position));
        if (motion != next) {
            huntTiming = Optional.empty();
        }
        motion = next;
        this.waypoint = waypoint;
    }

    /**
     * Keep an authoritative field deadline on the actor whose registered behavior is using it.
     * A change of confirmed motion discards the old phase's deadline.
     * @param timing bounded schedule for the current returning or resting phase
     * @throws IllegalArgumentException if the authored behavior, phase or interval does not match the deadline
     */
    public synchronized void confirmHuntTiming(NpcHuntTiming timing) {
        var profile = behavior.flatMap(progress -> NpcBehaviorRegistry.builtIns().fieldRule(progress)
                .flatMap(rule -> rule.profile(progress.reference().parameters()).hunt()));
        if (profile.isEmpty() || placement.isEmpty() || !timingMatches(profile.orElseThrow(), timing)) {
            throw new IllegalArgumentException("huntTiming does not match the NPC's stored behavior and phase");
        }
        huntTiming = Optional.of(timing);
    }

    /**
     * Check that a deadline can belong to the actor's current authored phase.
     * @param profile exact registered hunt settings captured at spawn
     * @param timing candidate saved deadline
     * @return whether the phase allows the deadline at its original duration
     */
    private boolean timingMatches(NpcHuntProfile profile, NpcHuntTiming timing) {
        boolean rest = timing.kind() == NpcHuntTiming.Kind.REST;
        int seconds = rest ? profile.restSeconds() : profile.regenSeconds();
        return motion == (rest ? Motion.RESTING : Motion.RETURNING) && (rest || profile.regenPercent() > 0)
                && java.time.Duration.between(timing.startedAt(), timing.dueAt()).equals(java.time.Duration.ofSeconds(seconds));
    }

    /**
     * Validate phases and their progress against the stored behavior reference.
     * @param phase candidate phase already chosen by the area's runtime or read from attributes
     * @param progress patrol index to validate even when not moving
     * @throws IllegalArgumentException if the registered actor cannot enter the phase
     */
    private void requireMotion(Motion phase, int progress) {
        Objects.requireNonNull(phase, "NPC motion");
        if (progress < 0 || progress > 32) {
            throw new IllegalArgumentException("Invalid NPC patrol index: " + progress);
        }
        if ((phase.airborne() || phase == Motion.LANDING || phase == Motion.FIRE)
                && !behavior.flatMap(NpcBehaviorRegistry.builtIns()::fieldRule).filter(NpcFieldRule::supportsFlight).isPresent()) {
            throw new IllegalArgumentException("NPC behavior does not allow flight or ground fire");
        }
    }

    /**
     * Return an existing encounter-owned body to its original home with its original identity and captured level.
     * @param home checked cell available to the body's own placement
     * @param template current definition supplying the initial finite defense
     * @param waiting whether ground occupancy must wait for the checked cell to clear
     */
    public synchronized void resetEncounterBody(Cell home, NpcTemplate template, boolean waiting) {
        if (!templateId.equals(template.id())) {
            throw new IllegalArgumentException("Encounter body reset requires its original template");
        }
        confirmMotion(home, waiting ? Motion.WAITING : Motion.IDLE, 0);
        setHealth(maxHealth);
        defense = template.defense();
        behavior = behavior.map(progress -> NpcBehaviorProgress.start(progress.reference()));
        impactStep = -1;
    }

    /**
     * Publish a previously committed reset on this same live body while keeping its reference and identity.
     * @param committed exact detached state that has already been accepted for this NPC
     */
    public synchronized void publishEncounterReset(Npc committed) {
        if (!npcId.equals(committed.npcId)) {
            throw new IllegalArgumentException("Encounter body reset changed the identity");
        }
        var at = committed.placement.orElseThrow();
        confirmMotion(at.position(), committed.motion, committed.waypoint);
        health = committed.health;
        defense = committed.defense;
        behavior = committed.behavior;
        huntTiming = committed.huntTiming;
        summon = committed.summon;
        impactStep = -1;
        contactVersion++;
    }

    /**
     * Keep an existing body at home until an exact later attempt adopts the original summon slot.
     * @throws IllegalStateException if this body has no summon owner or is already active elsewhere
     */
    public synchronized void waitForEncounter() {
        var owner = summon.orElseThrow(() -> new IllegalStateException("Expected encounter summon"));
        confirmMotion(owner.home(), Motion.WAITING, 0);
        summon = Optional.of(new Summoned(owner.attempt(), owner.slot(), owner.home(), true));
    }

    /**
     * Make a prepared original body eligible to appear in the next exact attempt without renewing its identity.
     * @param attempt exact new encounter that owns this slot
     * @throws IllegalStateException if the saved body is not waiting for an attempt
     */
    public synchronized void adoptEncounter(UUID attempt) {
        var owner = summon.filter(Summoned::dormant).orElseThrow(() -> new IllegalStateException("Expected waiting encounter summon"));
        summon = Optional.of(new Summoned(attempt, owner.slot(), owner.home(), false));
        placement = Optional.of(new Placement(summon.orElseThrow().placementId(), owner.home()));
        confirmMotion(owner.home(), Motion.IDLE, 0);
    }

    /**
     * Deliver a gate observation through the server's registry, if the NPC has behavior.
     * @param behaviors configured server registry
     * @param open whether the observed gate is open
     * @throws IllegalArgumentException if the registration is missing or returns incompatible state
     */
    public synchronized void observeGate(NpcBehaviorRegistry behaviors, boolean open) {
        behavior = behavior.map(progress -> behaviors.observeGate(progress, open));
    }

    /**
     * Publish already staged consumption of this NPC's own shield.
     * @param updated defensive profile and remaining finite budget
     */
    public synchronized void publishDefense(NpcDefense updated) {
        defense = Objects.requireNonNull(updated, "NPC protection profile");
    }

    /** {@inheritDoc} */
    @Override
    protected synchronized void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        species.ifPresent(value -> attributes.put("species", value.key()));
        factionProtection.ifPresent(value -> attributes.put("factionProtection", value.attributes()));
        if (!NpcLoot.Access.ORDINARY.equals(lootAccess)) {
            attributes.put("lootAccess", lootAccess.attributes());
        }
        attributes.put("npcId", npcId.toString());
        attributes.put("template", templateId);
        attributes.put("maxHealth", maxHealth);
        balance.ifPresent(value -> attributes.put("balance", value.attributes()));
        attributes.put("health", health);
        if (level != 1) {
            attributes.put("level", level);
        }
        if (motion != Motion.IDLE) {
            attributes.put("motion", motion.name());
        }
        if (waypoint != 0) {
            attributes.put("waypoint", waypoint);
        }
        placement.ifPresent(value -> attributes.put("placement", value.attributes()));
        behavior.ifPresent(value -> attributes.put("behavior", value.attributes()));
        huntTiming.ifPresent(value -> attributes.put("huntTiming", value.attributes()));
        summon.ifPresent(value -> attributes.put("summon", value.attributes()));
        if (!defense.empty()) {
            attributes.put("defense", defense.attributes());
        }
    }

    /**
     * Non-map ownership of a summoned body, retained with that exact NPC in the private area snapshot.
     * @param attempt original attempt that first admitted the body
     * @param slot original authored summon key
     * @param home original encounter cell used for recovery
     * @param dormant whether a retained original body is awaiting the next confirmed attempt
     */
    public record Summoned(UUID attempt, String slot, Cell home, boolean dormant) {
        /** Validate the authored slot address before it participates in a dynamic placement. */
        public Summoned {
            Objects.requireNonNull(attempt, "summon attempt");
            Objects.requireNonNull(home, "summon home");
            if (!slot.matches("[a-z0-9][a-z0-9_-]{0,62}")) {
                throw new IllegalArgumentException("Invalid summon slot");
            }
        }

        /** {@return dynamic placement name belonging only to this original attempt slot} */
        private String placementId() {
            return "summon-" + attempt + "-" + slot;
        }

        /**
         * Resolve the normal placement interface without adding an authored map entry.
         * @param template captured reusable NPC template
         * @param level original boss level used by this body
         * @return non-replenishing dynamic placement
         */
        private NpcPlacement placement(String template, int level) {
            return new NpcPlacement(placementId(), home, template,
                    new NpcHabitat(java.util.List.of(), 8, level, level, NpcHabitat.Respawn.NONE));
        }

        /** @return original owned spawn metadata */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("attempt", attempt.toString(), "slot", slot, "home", home.attributes(), "dormant", dormant));
        }

        /**
         * Restore an exact original summon and its recovery cell.
         * @param map saved ownership metadata
         * @return checked association to the owning attempt
         */
        private static Summoned read(AttributeMap map) {
            String raw = map.require("attempt", String.class);
            UUID attempt = UUID.fromString(raw);
            if (!attempt.toString().equals(raw)) {
                throw new IllegalArgumentException("Non-canonical summon attempt");
            }
            return new Summoned(attempt, map.require("slot", String.class), Cell.read(map.require("home", AttributeMap.class)),
                    map.values().containsKey("dormant") && map.require("dormant", Boolean.class));
        }
    }

    /** Confirmed server movement and encounter phase. */
    public enum Motion {
        /** Initial or restored actor awaiting a physically usable confirmed cell. */
        WAITING,
        /** Stationary actor. */
        IDLE,
        /** Walking the authored patrol. */
        PATROL,
        /** Running after a selected opponent. */
        CHASING,
        /** Protected path back to the authored home. */
        RETURNING,
        /** Briefly passive at home or after spawn, until attacked. */
        RESTING,
        /** Airborne route without blocking either group on the ground. */
        FLYING,
        /** Ground occupancy confirmed after a checked landing. */
        LANDING,
        /** Harmless display of fire while stationary. */
        FIRE;

        /** @return whether the actor is currently airborne */
        public boolean airborne() {
            return this == FLYING;
        }
    }

    /**
     * Saved identity and position of a placed NPC.
     * @param id stable map placement ID
     * @param position saved position of this NPC
     */
    public record Placement(String id, Cell position) {
        /**
         * Restore the placement from NPC attributes.
         * @param attributes saved placement
         * @return placement with its saved position
         */
        private static Placement read(AttributeMap attributes) {
            return new Placement(attributes.require("id", String.class),
                    Cell.read(attributes.require("position", AttributeMap.class)));
        }

        /**
         * Store this NPC's placement and position.
         * @return detached placement attributes
         */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("id", id, "position", position.attributes()));
        }
    }
}
