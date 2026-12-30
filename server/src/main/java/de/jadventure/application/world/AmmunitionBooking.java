package de.jadventure.application.world;

import de.jadventure.application.world.Persistence.AmmoCharge;
import de.jadventure.business.world.player.Player;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.util.List;

/**
 * Confirm released projectile consumption as one coordinated ownership change.
 *
 * <p>The area simulation supplies staged charges for its current ordered release. On an uncertain storage result, read
 * back the exact saved player state and require the expected identity and revision before recognizing the charge.
 * {@link CombatService} owns release scheduling and resumes the ordered phase only after it can determine the booking
 * outcome.</p>
 */
@Singleton
final class AmmunitionBooking {
    /** Contains concrete player and identified inventory snapshots. */
    private final Persistence persistence;

    /**
     * Use the same versioned snapshot authority as every other item operation.
     * @param persistence shared player snapshot service
     */
    AmmunitionBooking(Persistence persistence) {
        this.persistence = persistence;
    }

    /**
     * Write the exact batch once, resolving a lost acknowledgment using the durable snapshots.
     * @param charges already checked source, stack, quiver, inventory revision and costs for the one area
     * @return true for confirmed booking and false for proven absence
     * @throws IOException if the store has not provided either proof
     */
    boolean confirm(List<AmmoCharge> charges) throws IOException {
        try {
            persistence.commitAmmunition(charges);
            return true;
        } catch (IOException writeFailure) {
            try {
                return readBack(charges);
            } catch (IOException unreadable) {
                unreadable.addSuppressed(writeFailure);
                throw unreadable;
            }
        }
    }

    /**
     * Read the exact candidates without writing or inferring the outcome from unavailability.
     * @param charges original batch after an ambiguous response
     * @return true for the complete committed batch and false if every original version is still present
     * @throws IOException if any snapshot is unavailable or the batch outcome is inconsistent
     */
    boolean readBack(List<AmmoCharge> charges) throws IOException {
        int committed = 0;
        int unchanged = 0;
        for (var charge : charges) {
            var saved = savedShooter(charge);
            if (!saved.sameOwnershipBasis(charge.live())) {
                throw new IOException("Projectile booking identity could not be verified");
            }
            var durable = saved.ownership();
            if (sameOwnership(durable, charge.ownership())
                    && saved.combatVitals().attributes().equals(charge.resources().attributes())) {
                committed++;
            } else if (sameOwnership(durable, charge.live().ownership())) {
                unchanged++;
            }
        }
        if (committed == charges.size()) {
            return true;
        }
        if (unchanged == charges.size()) {
            return false;
        }
        throw new IOException("Projectile booking revision could not be verified");
    }

    /**
     * Load the exact actor snapshot and treat a mismatched class as missing proof.
     * @param charge original candidate and actor address
     * @return latest durable actor
     * @throws IOException if the snapshot cannot be read as a player
     */
    private Player savedShooter(AmmoCharge charge) throws IOException {
        var saved = persistence.load(PersistenceId.getId(charge.live()));
        if (saved instanceof Player player) {
            return player;
        }
        throw new IOException("Projectile booking snapshot is not a player");
    }

    /**
     * Compare the exact inventory revision, including the original or newly confirmed order receipt.
     * @param durable state read from the store
     * @param candidate ownership version to verify
     * @return whether the stored version and its contents match
     */
    private static boolean sameOwnership(Player.Ownership durable, Player.Ownership candidate) {
        return durable.snapshotVersion() == candidate.snapshotVersion()
                && durable.possessions().attributes().equals(candidate.possessions().attributes());
    }
}
