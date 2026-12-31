package de.jadventure.application.account;

import de.jadventure.application.world.PersonalViews;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.application.world.PossessionService;
import de.jadventure.application.world.QuestService;
import de.jadventure.application.world.RewardService;
import de.jadventure.application.world.TownTrade;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.facade.game.client.protocol.CraftExchange;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;

/**
 * Resolve comparison input through the source that issued its private presentation identity.
 *
 * <p>Access remains with the ordinary storage, personal view, merchant, trade, loot or quest authority.
 * A source passes only one immutable piece into the workshop's equipment projection and exposes
 * neither another player's holdings nor hidden world objects.</p>
 *
 * @param possessions private holdings and current access to storage
 * @param views current personal observations for ground aliases
 * @param rewards current private reward claims
 * @param trade personally scoped market and direct swap operations
 * @param quests current private quest selection
 */
record EquipmentInspection(PossessionService possessions, PersonalViews views, RewardService rewards, TownTrade trade,
                           QuestService quests) {
    /**
     * Resolve the exact offered piece without transferring or learning other source state.
     * @param visit current authenticated player visit
     * @param view current personal observation for sources that depend on sight
     * @param choice validated source binding and selected identity
     * @param now shared authoritative time when rechecking source access
     * @return exact immutable candidate exposed by the authorized source
     * @throws IOException if the confirmed source cannot be loaded
     * @throws IllegalArgumentException with {@code WORK_ITEM_UNAVAILABLE} if the piece is unavailable
     */
    ItemPiece piece(Visit visit, PersonalViews.Session view, CraftExchange choice, Instant now) throws IOException {
        String handle = choice.getPiece();
        if (choice.getComparisonSource() == CraftExchange.ComparisonSource.GROUND) {
            if (view == null) {
                throw unavailable();
            }
            return views.comparisonGround(view, handle, now).orElseThrow(EquipmentInspection::unavailable);
        }
        try {
            UUID piece = UUID.fromString(handle);
            if (!piece.toString().equals(handle)) {
                throw unavailable();
            }
            return switch (choice.getComparisonSource()) {
                case OWN -> {
                    var owned = possessions.inventory(visit).possessions();
                    yield owned.findPiece(piece).filter(item -> !owned.stored().contains(item))
                            .orElseThrow(EquipmentInspection::unavailable);
                }
                case STORAGE -> possessions.inventory(visit).availableStorage().stream()
                        .filter(item -> item.pieceId().equals(piece)).findFirst().orElseThrow(EquipmentInspection::unavailable);
                case SHOP, BUYBACK -> trade.comparison(visit, view, choice.getIdentifiedContact(), null, 0, piece,
                        choice.getComparisonSource() == CraftExchange.ComparisonSource.BUYBACK, now);
                case SWAP -> trade.comparison(visit, view, 0, UUID.fromString(choice.getSourceOrder()),
                        choice.getSourceVersion(), piece, false, now);
                case QUEST -> quests.comparisonReward(visit, view, UUID.fromString(choice.getSourceOrder()), piece, now);
                case LOOT -> rewards.inbox(visit, now).openClaims().stream().map(claim -> claim.piece())
                        .filter(item -> item.pieceId().equals(piece)).findFirst().orElseThrow(EquipmentInspection::unavailable);
                default -> throw unavailable();
            };
        } catch (IllegalArgumentException denied) {
            throw unavailable();
        }
    }

    /** @return indistinguishable denial of an absent or inaccessible comparison piece */
    private static IllegalArgumentException unavailable() {
        return new IllegalArgumentException("WORK_ITEM_UNAVAILABLE");
    }
}
