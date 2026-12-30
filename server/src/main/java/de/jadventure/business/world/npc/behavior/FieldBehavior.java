package de.jadventure.business.world.npc.behavior;

import de.jadventure.business.world.npc.Npc.Motion;
import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.Map;
import java.util.Set;

/**
 * Registered patrol, prey, pack and dragon implementations for the grid simulation.
 *
 * <p>Each implementation chooses a field intent from the {@link NpcFieldRule.Observation} supplied
 * by the area simulation. Authored parameters are validated against the registered field rule.
 * The implementation supplies capabilities to its callers; placement, movement and the outcomes
 * of combat remain decisions of the simulation.</p>
 */
enum FieldBehavior implements NpcFieldRule {
    /** Aggressive walking guard with configurable perception and patrol cadence. */
    GUARD(true, 0, false),
    /** A passive animal which responds only when lawfully attacked. */
    PREY(false, 0, false),
    /** Aggressive pack member that may enlist one visible helper. */
    PACK(true, 1, true),
    /** Aggressive pack leader that may enlist two visible helpers. */
    ALPHA(true, 2, true),
    /** Aggressive grounded opponent with independent airborne and idle display phases. */
    DRAGON(true, 0, false);

    /** Parameter names defined by all registered world rules. */
    private static final Set<String> FIELDS = Set.of("sight", "interval");
    /** World rules store position and phase on the NPC. */
    private static final AttributeMap EMPTY = new AttributeMap(Map.of());
    /** Whether the profile may engage by proximity. */
    private final boolean aggressive;
    /** Maximum helpers for a directly started encounter. */
    private final int helpers;
    /** Whether this profile can enlist in a compatible pack. */
    private final boolean packMember;

    /**
     * Bind the closed policy for a species or role.
     * @param aggressive proximity-based aggression flag
     * @param helpers maximum recruit count
     * @param packMember whether eligible as a pack helper
     */
    FieldBehavior(boolean aggressive, int helpers, boolean packMember) {
        this.aggressive = aggressive;
        this.helpers = helpers;
        this.packMember = packMember;
    }

    /** {@inheritDoc} */
    @Override
    public void validateParameters(AttributeMap parameters) {
        if (!FIELDS.containsAll(parameters.values().keySet())) {
            throw new IllegalArgumentException("Unknown NPC field rule parameter");
        }
        profile(parameters);
    }

    /** {@inheritDoc} */
    @Override
    public void validateState(AttributeMap parameters, AttributeMap state) {
        if (!state.values().isEmpty()) {
            throw new IllegalArgumentException("NPC field rule state belongs to the confirmed NPC movement attributes");
        }
    }

    /** {@inheritDoc} */
    @Override
    public AttributeMap initialState(AttributeMap parameters) {
        return EMPTY;
    }

    /** {@inheritDoc} */
    @Override
    public AttributeMap observeGate(AttributeMap parameters, AttributeMap state, boolean open) {
        return state;
    }

    /** {@inheritDoc} */
    @Override
    public Profile profile(AttributeMap parameters) {
        return new Profile(aggressive, bound(parameters, "sight", 6, 12), bound(parameters, "interval", 4, 100),
                helpers, packMember);
    }

    /** {@inheritDoc} */
    @Override
    public boolean supportsFlight() {
        return this == DRAGON;
    }

    /** {@inheritDoc} */
    @Override
    public Intent decide(Observation observation) {
        Motion motion = observation.motion();
        if (motion == Motion.RETURNING) {
            return Intent.RETURN;
        }
        if (motion == Motion.FLYING) {
            return observation.landingClear() && (observation.hasOpponent() || observation.step() % 6 == 5)
                    ? Intent.LAND : Intent.FLY;
        }
        if (observation.hasOpponent()) {
            return Intent.CHASE;
        }
        if (motion == Motion.RESTING) {
            return Intent.WAIT;
        }
        if (motion == Motion.LANDING) {
            return observation.hasPatrol() ? Intent.PATROL : Intent.WAIT;
        }
        if (this == DRAGON && observation.hasPatrol() && observation.step() % 6 == 2) {
            return Intent.FLY;
        }
        if (this == DRAGON && observation.step() % 6 == 0) {
            return Intent.FIRE;
        }
        return observation.hasPatrol() ? Intent.PATROL : Intent.WAIT;
    }

    /**
     * Validate an optional rule parameter in its supported range.
     * @param parameters saved settings
     * @param name requested setting
     * @param fallback default when absent
     * @param max inclusive maximum
     * @return validated value
     */
    private int bound(AttributeMap parameters, String name, int fallback, int max) {
        int value = parameters.values().containsKey(name) ? parameters.require(name, BigInteger.class).intValueExact()
                : fallback;
        if (value <= 0 || value > max) {
            throw new IllegalArgumentException("NPC field rule " + name + " must be in [1, " + max + "]");
        }
        return value;
    }
}
