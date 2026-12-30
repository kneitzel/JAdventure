package de.jadventure.application.cluster;

import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.business.world.dungeon.InstanceRun;
import de.jadventure.model.world.AttributeMap;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Assign cluster private runs and authorize individual handoffs under the existing area fences.
 *
 * <p>The run service stages ordinary instance, index and character attributes. This port owns the
 * capacity limits, provisional destination, verified load and original seat holds. A placement is
 * informational until the owning destination confirms its load and the source books its exact visit.
 * Successful handoffs leave the regular account entry path responsible for opening the next visit.</p>
 */
public interface ClusterRuns {
    /**
     * Register separate load and group-admission limits for the current authenticated node process.
     * @param capacity maximum open private instances
     * @param starts maximum simultaneous pending run starts
     * @param groups maximum simultaneous groups with held but unused places
     * @throws IOException if the current database session cannot advertise capacity
     */
    void configure(int capacity, int starts, int groups) throws IOException;

    /**
     * Open any locally assigned starts using the supplied normal world loader.
     * @param warm initializer that restores one saved instance by area ID
     * @throws IOException if the owning backend cannot read or confirm assignments
     */
    void initialize(Initializer warm) throws IOException;

    /**
     * Find the original compatible placement or reserve exactly one start and group hold.
     * @param proposal detached inputs from a currently authorized visit
     * @return chosen active or pending placement
     * @throws IOException if current authority or a new snapshot cannot be confirmed
     * @throws IllegalArgumentException if no node or place can be made available
     */
    Placement reserve(Proposal proposal) throws IOException;

    /**
     * Consume this character's exact place and atomically publish the prepared player, index and receipt.
     * @param placement original placement and group hold
     * @param order client's original stable request
     * @param owner canonical player ID
     * @param source exact source visit position
     * @param snapshots complete staged attribute roots
     * @throws IOException if the metadata or snapshot commit cannot be confirmed
     * @throws IllegalArgumentException if the seat or an original assignment became unavailable
     */
    void enter(Placement placement, UUID order, String owner, PlayerLocation source,
               Map<String, AttributeMap> snapshots) throws IOException;

    /**
     * Commit a bound player's return on the current source and destination assignments.
     * @param owner canonical player ID
     * @param source exact current private instance position
     * @param destination original saved public return point
     * @param snapshots complete staged attribute roots
     * @return stable node serving the public return
     * @throws IOException if the destination or snapshots cannot be checked
     */
    String leave(String owner, PlayerLocation source, PlayerLocation destination,
                 Map<String, AttributeMap> snapshots) throws IOException;

    /**
     * Restore a disconnected character directly to their public entrance after the saved run closes.
     * @param owner canonical player ID
     * @param source original saved private position
     * @param destination original saved public return point
     * @param snapshots complete staged attributes for the return
     * @throws IOException if the current public authority or snapshots cannot be checked
     */
    void recover(String owner, PlayerLocation source, PlayerLocation destination,
                 Map<String, AttributeMap> snapshots) throws IOException;

    /** Load or restore a saved instance before confirming assignment readiness. */
    @FunctionalInterface
    interface Initializer {
        /**
         * Load the exact assigned map instance.
         * @param area durable instance ID
         * @throws IOException if the instance cannot be restored
         */
        void warm(AreaId area) throws IOException;
    }

    /**
     * An admission request using the current game's group or solo binding and a possible new instance.
     * @param map current authored map address
     * @param cohort stable group ID or exact solo character
     * @param owner authorized requesting character
     * @param eligible canonical characters in this group's captured roster
     * @param source exact source area and cell
     * @param preferred original still-valid bound instance when known
     * @param fresh provisional new instance attributes and directory revision, if a new run is necessary
     */
    record Proposal(String map, String cohort, String owner, Set<String> eligible, PlayerLocation source,
                    Optional<AreaId> preferred, Optional<NewRun> fresh) {
        /** Capture one immutable roster for this request. */
        public Proposal {
            eligible = Set.copyOf(eligible);
        }
    }

    /**
     * Initial normal V2 snapshots for an independently addressed run.
     * @param area proposed exact instance address
     * @param instance detached saved instance containing the map ID and its initial state
     * @param state original run to add to the current durable directory
     */
    record NewRun(AreaId area, AttributeMap instance, InstanceRun state) { }

    /**
     * An authenticated source's view of a group hold and the currently assigned incarnation.
     * @param area exact reserved instance ID
     * @param node stable destination login node
     * @param revision current assignment generation
     * @param hold group reservation identity, shared by every eligible member
     * @param ready whether the original local owner has loaded the instance
     * @param until exclusive expiry of the current held places
     */
    record Placement(AreaId area, String node, long revision, UUID hold, boolean ready, Instant until) { }
}
