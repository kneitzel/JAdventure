package de.jadventure.business.world.npc.behavior;

import de.jadventure.model.world.AttributeMap;

import java.math.BigInteger;
import java.util.Map;

/**
 * Counts consecutive open-gate observations up to the configured alert threshold.
 *
 * <p>The persisted counter uses the configured alert threshold. {@link #observeGate(AttributeMap,
 * AttributeMap, boolean)} adds one observation while the gate is open and resets the count when it
 * closes. The shared implementation returns a replacement state for the specific NPC, so one
 * watcher's observations are independent of another's.</p>
 */
final class GateWatch implements NpcBehavior {
    /** Number of consecutive open observations required to reach alert. */
    private static final String THRESHOLD = "checksBeforeAlert";
    /** Number of consecutive open observations up to the threshold. */
    private static final String OPEN_CHECKS = "openChecks";

    /** {@inheritDoc} */
    @Override
    public void validateParameters(AttributeMap parameters) {
        BigInteger limit = readCount(parameters, THRESHOLD);
        if (limit.signum() <= 0 || limit.bitLength() > Integer.SIZE - 1) {
            throw new IllegalArgumentException(THRESHOLD + " must be a positive 32-bit integer");
        }
    }

    /** {@inheritDoc} */
    @Override
    public void validateState(AttributeMap parameters, AttributeMap state) {
        BigInteger openChecks = readCount(state, OPEN_CHECKS);
        if (openChecks.signum() < 0 || openChecks.compareTo(parameters.require(THRESHOLD, BigInteger.class)) > 0) {
            throw new IllegalArgumentException(OPEN_CHECKS + " is outside its configured threshold");
        }
    }

    /** {@inheritDoc} */
    @Override
    public AttributeMap initialState(AttributeMap parameters) {
        return state(0);
    }

    /** {@inheritDoc} */
    @Override
    public AttributeMap observeGate(AttributeMap parameters, AttributeMap state, boolean open) {
        if (!open) {
            return state(0);
        }
        int limit = parameters.require(THRESHOLD, BigInteger.class).intValueExact();
        int openChecks = state.require(OPEN_CHECKS, BigInteger.class).intValueExact();
        return openChecks == limit ? state : state(openChecks + 1);
    }

    /**
     * Read the single expected integer field under the closed data contract.
     * @param attributes settings or state of this behavior
     * @param field expected field name
     * @return decoded integer
     * @throws IllegalArgumentException if the attributes do not contain exactly the expected integer
     */
    private static BigInteger readCount(AttributeMap attributes, String field) {
        if (attributes.values().size() != 1) {
            throw new IllegalArgumentException("Expected exactly one NPC behavior attribute: " + field);
        }
        return attributes.require(field, BigInteger.class);
    }

    /**
     * Make the next state without mutating state held by any NPC.
     * @param openChecks consecutive open observations
     * @return new state
     */
    private static AttributeMap state(int openChecks) {
        return new AttributeMap(Map.of(OPEN_CHECKS, openChecks));
    }
}
