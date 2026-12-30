package de.jadventure.application.world;

import de.jadventure.business.world.quest.QuestRun;
import de.jadventure.business.world.reward.RewardBook;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Read original pieces whose accepted personal delivery stage still protects them.
 *
 * <p>Protection follows the exact item identity and owning {@link QuestRun} across ordinary
 * carried and stored locations. A template match alone cannot protect an unrelated piece.
 * Call under the same exact visit scope as the proposed loss or transfer. The quest booking
 * service consumes the specifically confirmed piece in its separate atomic delivery.</p>
 */
final class QuestCustody {
    /** Stateless authority for the ordinary possession, workshop and trade paths. */
    private QuestCustody() { }

    /**
     * Find the owner's issued letters and mandatory material claims for still-open assignments.
     * @param persistence current confirmed books
     * @param owner canonical current character address
     * @param now authoritative decision time
     * @return exact protected originals, including stored pieces where present
     * @throws IOException if the existing owner state or required claim ledger cannot be read safely
     */
    static Set<UUID> protectedPieces(Persistence persistence, String owner, Instant now) throws IOException {
        var open = persistence.questBook(owner).runs().stream().filter(run -> run.active(now)).toList();
        if (open.isEmpty()) {
            return Set.of();
        }
        var protectedItems = new LinkedHashSet<UUID>();
        for (var run : open) {
            run.acceptance().piece().ifPresent(protectedItems::add);
            protectedItems.addAll(run.materialClaims());
        }
        var legacyDeliveries = open.stream().filter(run -> run.definition().deliveryPlan() == null
                && !run.definition().delivery().isEmpty()).toList();
        if (!legacyDeliveries.isEmpty()) {
            try {
                RewardBook ledger = persistence.load("reward/world");
                legacyDeliveries.forEach(run -> ledger.requiredQuestItem(owner, run.id()).ifPresent(protectedItems::add));
            } catch (NoSuchFileException initial) {
                return Set.copyOf(protectedItems);
            }
        }
        return Set.copyOf(protectedItems);
    }
}
