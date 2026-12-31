package de.jadventure.business.world.career;

import de.jadventure.persistence.Derived;
import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.StoredAttribute;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.player.CarryingRules;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.combat.CombatRatings;
import de.jadventure.model.world.Attributes;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Permanent, versioned class selection, training and progression embedded in a player snapshot.
 *
 * <p>Choose a {@link Profession} to create a level-one career. Pass the confirmed cumulative experience
 * to {@link #advance(long)}, then apply eligible learning or attribute increments to the returned
 * value. Spending points and equipping a learned direction use the expected snapshot version to
 * reject stale training previews.</p>
 *
 * <p>Progression methods return replacement values for the player's next confirmed snapshot.
 * {@link #fullVitals()} derives the full resources provided by the confirmed career.</p>
 */
@Getter
@Accessors(fluent = true)
public final class Career extends GameObject {
    /** Maximum level before experience is converted to banked credit. */
    public static final int CAP = 50;
    /** First level eligible for the independent course trials. */
    public static final int TRAINING_LEVEL = 10;
    /** Experience needed per current level until the cap. */
    private static final long PROMOTION_UNIT = 100;
    /** Experience per banked point at the cap. */
    private static final long BANKED_UNIT = 5_000;

    /** Class identity is permanent and has no account permissions. */
    @Derived
    private final Profession profession;
    /** Published level and remaining experience. */
    @StoredAttribute("level")
    private final int level;
    /** Unspent experience following all acquired level thresholds. */
    @StoredAttribute("rest")
    private final long rest;
    /** Total durable experience already reflected in this career. */
    @StoredAttribute("experience")
    private final long experience;
    /** Earned credit held after reaching the cap. */
    @StoredAttribute("bankedPoints")
    private final long bankedPoints;
    /** Unallocated personal attribute points. */
    @StoredAttribute("freePoints")
    private final int freePoints;
    /** Fixed-order attributes including predetermined and freely spent increases. */
    @ManualAttributes("stats")
    private final List<Integer> stats;
    /** Directions from independently completed exercises. */
    @ManualAttributes("learned")
    private final Set<String> learned;
    /** Current active direction, empty for unspecialized characters. */
    @StoredAttribute("active")
    private final String active;
    /** Exact displayed state used to confirm point spending and direction changes. */
    @StoredAttribute("version")
    private final long version;

    /**
     * Start a permanent level-one career before applying any previously confirmed experience.
     * @param profession selected allowed class
     */
    public Career(Profession profession) {
        this(profession, 1, 0, 0, 0, 0, profession.initial(), Set.of(), "", 1);
    }

    /**
     * Restore the published progression and trained choices from Attributes.
     * @param attributes saved class fields
     * @param level saved level value
     * @param rest saved rest value
     * @param experience saved experience value
     * @param bankedPoints saved bankedPoints value
     * @param freePoints saved freePoints value
     * @param active saved active value
     * @param version saved version value
     * @throws IllegalArgumentException if the saved class, limits or learned direction are invalid
     * @throws ArithmeticException if a stored value is outside its numeric range
     */
    @RestoreConstructor
    Career(Attributes attributes,
            int level,
            long rest,
            long experience,
            long bankedPoints,
            int freePoints,
            String active,
            long version) {
        this(Profession.valueOf(attributes.require("name", String.class)), level, rest, experience,
                bankedPoints, freePoints, attributes.map().requireList("stats", BigInteger.class).stream()
                .map(BigInteger::intValueExact).toList(), Set.copyOf(attributes.map().requireList("learned",
                String.class)), active, version);
    }

    /**
     * Form one immutable progression publication.
     * @param profession permanent class
     * @param level current level
     * @param rest unallocated experience
     * @param experience total applied durable experience
     * @param bankedPoints credit at the cap
     * @param freePoints unallocated attribute points
     * @param stats fixed-order confirmed attribute values
     * @param learned independently earned directions
     * @param active currently active learned direction
     * @param version displayed training and progression version
     */
    private Career(Profession profession, int level, long rest, long experience, long bankedPoints, int freePoints,
                   List<Integer> stats, Set<String> learned, String active, long version) {
        super(profession.name());
        this.profession = profession;
        this.level = level;
        this.rest = rest;
        this.experience = experience;
        this.bankedPoints = bankedPoints;
        this.freePoints = freePoints;
        this.stats = List.copyOf(stats);
        this.learned = Set.copyOf(learned);
        this.active = Objects.requireNonNull(active, "active direction");
        this.version = version;
        if (level < 1 || level > CAP || rest < 0 || experience < rest || bankedPoints < 0 || version < 1
                || freePoints < 0 || freePoints > 2 * (level - 1) || stats.size() != Attribute.values().length
                || stats.stream().anyMatch(value -> value < 0)
                || stats.stream().mapToLong(Integer::longValue).sum() != 60L + 5L * (level - 1) - freePoints
                || !profession.paths().containsAll(learned) || (!active.isEmpty() && !learned.contains(active))
                || (level < TRAINING_LEVEL && !learned.isEmpty())) {
            throw new IllegalArgumentException("Invalid character career attributes");
        }
    }

    /**
     * Bring progression to the previously confirmed cumulative reward amount.
     * @param confirmed total durable experience owned by the character
     * @return the same state on replay or a newly promoted and versioned state
     * @throws IllegalArgumentException if the total would reverse confirmed progression
     */
    public Career advance(long confirmed) {
        if (confirmed < experience) {
            throw new IllegalArgumentException("Confirmed experience would move backwards");
        }
        if (confirmed == experience) {
            return this;
        }
        long points = rest + (confirmed - experience);
        long credit = bankedPoints;
        int nextLevel = level;
        var promoted = new ArrayList<>(stats);
        while (nextLevel < CAP && points >= nextLevel * PROMOTION_UNIT) {
            points -= nextLevel * PROMOTION_UNIT;
            nextLevel++;
            for (int index : profession.growth()) {
                promoted.set(index, Math.incrementExact(promoted.get(index)));
            }
        }
        if (nextLevel == CAP) {
            credit += points / BANKED_UNIT;
            points %= BANKED_UNIT;
        }
        return new Career(profession, nextLevel, points, confirmed, credit, freePoints + 2 * (nextLevel - level),
                promoted, learned, active, Math.incrementExact(version));
    }

    /**
     * Store the successful result of one authorized trial without altering other learned directions.
     * @param direction exact passed course
     * @return career with that course independently learned
     * @throws IllegalArgumentException if the direction is outside the character's class or level
     */
    public Career learn(String direction) {
        if (level < TRAINING_LEVEL || !profession.paths().contains(direction)) {
            throw new IllegalArgumentException("Training not available for this character");
        }
        if (learned.contains(direction)) {
            return this;
        }
        var completed = new HashSet<>(learned);
        completed.add(direction);
        return new Career(profession, level, rest, experience, bankedPoints, freePoints,
                stats, completed, active, Math.incrementExact(version));
    }

    /**
     * Equip one already learned direction, bound to the displayed version.
     * @param direction selected learned direction or empty for an unspecialized profile
     * @param expectedVersion exact displayed career revision
     * @return confirmed replacement or unchanged career for same selection
     * @throws IllegalArgumentException if the revision or selected direction is not valid
     */
    public Career specialize(String direction, long expectedVersion) {
        requireVersion(expectedVersion);
        if (!direction.isEmpty() && !learned.contains(direction)) {
            throw new IllegalArgumentException("Direction has not been learned");
        }
        return direction.equals(active) ? this : new Career(profession, level, rest, experience, bankedPoints,
                freePoints, stats, learned, direction, Math.incrementExact(version));
    }

    /**
     * Spend a single unallocated point on a confirmed attribute.
     * @param attribute stat selected in the previously displayed state
     * @param expectedVersion exact displayed revision including level and free-point count
     * @return updated career
     * @throws IllegalArgumentException if the preview is stale or no point is available
     */
    public Career spend(Attribute attribute, long expectedVersion) {
        requireVersion(expectedVersion);
        if (freePoints == 0) {
            throw new IllegalArgumentException("No unallocated attribute point");
        }
        var next = new ArrayList<>(stats);
        int index = attribute.ordinal();
        next.set(index, Math.incrementExact(next.get(index)));
        return new Career(profession, level, rest, experience, bankedPoints, freePoints - 1,
                next, learned, active, Math.incrementExact(version));
    }

    /** @return normal carried weight capacity based on the currently confirmed strength */
    public long carryingCapacityGrams() {
        return CarryingRules.capacity(stats.get(Attribute.STRENGTH.ordinal()));
    }

    /** @return health maximum and class-specific resource maximum derived from verified attributes */
    public CombatVitals fullVitals() {
        return CombatRatings.classVitals(this);
    }

    /**
     * Reject a confirmation against a stale training preview.
     * @param expected revision the actor previously received
     */
    private void requireVersion(long expected) {
        if (expected != version) {
            throw new IllegalArgumentException("Career preview has changed");
        }
    }

    /**
     * Read a whole-number career field.
     * @param attributes saved career
     * @param key required field
     * @return exact long value
     */
    private static long number(Attributes attributes, String key) {
        return attributes.require(key, BigInteger.class).longValueExact();
    }

    /**
     * Read a bounded whole-number career field.
     * @param attributes saved career
     * @param key required field
     * @return exact int value
     */
    private static int integer(Attributes attributes, String key) {
        return attributes.require(key, BigInteger.class).intValueExact();
    }

    /** {@inheritDoc} */
    @Override
    protected void writeAttributes(Map<String, Object> attributes) {
        super.writeAttributes(attributes);
        attributes.put("stats", stats);
        attributes.put("learned", learned.stream().sorted().toList());
    }

    /** Attribute order used in starting profiles and progression storage. */
    public enum Attribute {
        /** Physical strength. */
        STRENGTH,
        /** Dexterity. */
        DEXTERITY,
        /** Constitution. */
        CONSTITUTION,
        /** Intelligence. */
        INTELLIGENCE,
        /** Wisdom. */
        WISDOM,
        /** Charisma. */
        CHARISMA
    }
}
