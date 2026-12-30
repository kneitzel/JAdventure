package de.jadventure.business.world.player;

import de.jadventure.business.world.item.ItemPiece;
import java.math.BigInteger;

/**
 * Carrying policy applied to a confirmed inventory and the character's current effective strength.
 *
 * <p>{@link #capacity(int)} derives the threshold from effective strength. Use
 * {@link #load(BigInteger, long)} to classify the complete carried mass for movement and intake.
 * {@link #permits(Possessions, Possessions, long)} compares an original and proposed inventory
 * so a character already over a threshold can still reduce their carried load.</p>
 */
public final class CarryingRules {
    /** Total personal entry cap, including storage, equipped items and containers. */
    public static final int OWNED_ENTRIES = 256;
    /** Base capacity of a player without a career-derived value yet. */
    public static final int LEGACY_CAPACITY = 25_000;
    /** Number of separately bookable entries within an equipped container. */
    public static final int BAG_ENTRIES = 8;
    /** Integer precision used at the exact 125 percent cut-off. */
    private static final BigInteger SLOW_LIMIT_PERCENT = BigInteger.valueOf(125);
    /** Integer precision used at the exact 150 percent cut-off. */
    private static final BigInteger HEAVY_LIMIT_PERCENT = BigInteger.valueOf(150);
    /** Conversion denominator for comparing grams by threshold. */
    private static final BigInteger PERCENT = BigInteger.valueOf(100);

    /** Rules are stateless and shared by booking and movement. */
    private CarryingRules() { }

    /**
     * Derive a carrying capacity using the V1 strength scale.
     * @param strength confirmed effective strength
     * @return normal carried weight threshold in grams
     * @throws IllegalArgumentException if the strength is negative
     */
    public static long capacity(int strength) {
        if (strength < 0) {
            throw new IllegalArgumentException("Invalid effective strength");
        }
        return 10_000L + 2_000L * strength;
    }

    /**
     * Derive the movement and intake rules from the complete carried mass.
     * @param grams confirmed total mass in grams
     * @param capacity normal carried weight threshold
     * @return current load band, inclusive on the lighter side of each threshold
     */
    public static Load load(BigInteger grams, long capacity) {
        var normal = BigInteger.valueOf(capacity);
        if (grams.compareTo(normal) <= 0) {
            return Load.NORMAL;
        }
        var actual = grams.multiply(PERCENT);
        if (actual.compareTo(normal.multiply(SLOW_LIMIT_PERCENT)) <= 0) {
            return Load.SLOW;
        }
        return actual.compareTo(normal.multiply(HEAVY_LIMIT_PERCENT)) <= 0 ? Load.HEAVY : Load.IMMOBILE;
    }

    /**
     * Reject a weight increase when it would leave the player immobile.
     * @param before previous confirmed inventory
     * @param after candidate inventory
     * @param capacity current normal load in grams
     * @return whether the mass increase is viable, or existing mass is retained or reduced
     */
    public static boolean permits(Possessions before, Possessions after, long capacity) {
        return load(after.carriedGrams(), capacity) != Load.IMMOBILE
                || after.carriedGrams().compareTo(before.carriedGrams()) <= 0;
    }

    /**
     * Weigh a whole entry, then apply an equipped pack's mass reduction when present.
     * @param piece item stack or individual item
     * @param packed whether it is held by a weight-reducing pack
     * @return effective grams rounded up per packed item stack
     */
    static BigInteger mass(ItemPiece piece, boolean packed) {
        var mass = piece.quantity().multiply(BigInteger.valueOf(piece.unitGrams()));
        if (piece.value() != null && piece.value().stone().isPresent()) {
            mass = mass.add(mass(piece.value().stone().orElseThrow(), false));
        }
        return packed ? mass.add(BigInteger.valueOf(3)).divide(BigInteger.valueOf(4)) : mass;
    }

    /** Movement bands derived from the exact complete carried mass. */
    public enum Load {
        /** Usual gait at or below normal mass. */
        NORMAL,
        /** Moderate penalty to either gait. */
        SLOW,
        /** Walking only with the heavy weight penalty. */
        HEAVY,
        /** No ordinary movement while excess mass remains. */
        IMMOBILE;

        /**
         * Resolve the server's next movement interval after confirmed inventory and strength changes.
         * @param requested requested gait
         * @return time before a movement step, or zero when no normal step is possible
         */
        public long stepNanos(GridMovement.Gait requested) {
            return switch (this) {
                case NORMAL -> requested.stepNanos();
                case SLOW -> requested.stepNanos() * 5 / 4;
                case HEAVY -> GridMovement.Gait.WALK.stepNanos() * 5 / 2;
                case IMMOBILE -> 0;
            };
        }
    }
}
