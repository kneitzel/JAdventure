package de.jadventure.business.world.npc.behavior;

import de.jadventure.business.world.npc.Npc.Motion;
import de.jadventure.model.world.AttributeMap;

import java.util.Optional;

/**
 * Registered world behavior that selects an intent from server-confirmed observations.
 *
 * <p>The observation gives the rule only the current facts it needs to choose an intent.
 * {@link #decide(Observation)} proposes the next behavior phase or destination. The owning
 * simulation decides whether and when to apply it. {@link Profile} describes the capabilities
 * used to interpret those decisions.</p>
 */
public interface NpcFieldRule extends NpcBehavior {
    /**
     * Choose how the actor should continue in its own habitat.
     * @param observation confirmed encounter and route facts supplied by the area
     * @return intent to validate and apply through the area simulation
     */
    Intent decide(Observation observation);

    /** @return whether the rule can request flight, landing and harmless fire phases */
    default boolean supportsFlight() {
        return false;
    }

    /**
     * Resolve capability settings for this registered implementation.
     * @param parameters saved behavior settings, validated by the registry
     * @return immutable applied profile
     */
    Profile profile(AttributeMap parameters);

    /**
     * Minimal world facts used by a rule to choose a movement or stationary phase.
     * @param motion current confirmed phase
     * @param hasOpponent whether an eligible current opponent has been selected
     * @param hasPatrol whether there is an authored route
     * @param landingClear whether the current cell can gain ground occupancy
     * @param step current simulation step
     */
    record Observation(Motion motion, boolean hasOpponent, boolean hasPatrol, boolean landingClear, long step) {
    }

    /**
     * Configured capabilities, independent of the NPC's mutable state.
     * @param aggressive whether proximity may start a fight
     * @param sight maximum viewing distance in cells
     * @param interval movement cadence in simulation steps
     * @param helpers maximum other pack members recruited by the initial attacker
     * @param packMember whether a call may select this actor
     * @param hunt optional checked outbound recruitment and durable recovery settings
     */
    record Profile(boolean aggressive, int sight, int interval, int helpers, boolean packMember,
                   Optional<NpcHuntProfile> hunt) {
        /** {@return maximum separation allowed when attempting to recruit a helper} */
        public int callRadius() {
            return hunt.map(NpcHuntProfile::callRadius).orElse(5);
        }
    }

    /** Separate intended modes, later checked against terrain and physical occupancy. */
    enum Intent {
        /** Stay without moving. */
        WAIT,
        /** Follow the authored ground patrol. */
        PATROL,
        /** Pursue the selected current opponent. */
        CHASE,
        /** Return through available terrain to the authored home. */
        RETURN,
        /** Follow the patrol while airborne. */
        FLY,
        /** Return to ground occupancy on the current cell. */
        LAND,
        /** Show a stationary fire phase without creating a harmful release. */
        FIRE
    }
}
