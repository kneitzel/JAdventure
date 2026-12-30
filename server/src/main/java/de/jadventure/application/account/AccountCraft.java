package de.jadventure.application.account;

import de.jadventure.application.world.CraftService;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.craft.CraftBook;
import de.jadventure.facade.game.client.protocol.CraftExchange;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Validate and project workshop commands for the authenticated account protocol.
 *
 * <p>Use the caller's current character visit with the decoded exchange. Each operation has an allow-list of input
 * fields. A begin request must include both the recipe version and the inventory revision, including when either value
 * is zero.</p>
 *
 * <p>{@link de.jadventure.application.world.CraftService} owns workshop timing, material changes and original receipts.
 * This adapter returns bounded summaries and private results to the requesting character.</p>
 */
final class AccountCraft {
    /** Translate protocol shapes through static entry points. */
    private AccountCraft() { }

    /**
     * Translate a single authenticated invitation to the private workshop.
     * @param crafts authoritative workshop service
     * @param visit current authorized character
     * @param request complete decoded wire command
     * @return bounded confirmed workshop response
     * @throws IOException if a confirmed input or output cannot be saved or restored
     * @throws IllegalArgumentException if the request shape or its current basis is invalid
     */
    static CraftExchange execute(CraftService crafts, Visit visit, CraftExchange request) throws IOException {
        validate(request);
        Instant now = Instant.now();
        return switch (request.getOperation()) {
            case STATUS -> status(crafts.status(visit));
            case LEARN -> {
                var recipe = crafts.learn(visit, request.getRecipe());
                yield CraftExchange.newBuilder().setRecipe(recipe.name()).setRecipeVersion(recipe.revision())
                        .setOriginalLevel(recipe.level()).setQuality(recipe.quality().name()).putAllMaterials(recipe.materials())
                        .setToolTemplate(recipe.tool()).build();
            }
            case BEGIN -> {
                var selected = request.getPiece().isEmpty() ? Optional.<UUID>empty() : Optional.of(UUID.fromString(request.getPiece()));
                var intent = new CraftService.Intent(UUID.fromString(request.getOrder()),
                        CraftBook.Action.valueOf(request.getAction().name()), request.getRecipe(), request.getRecipeVersion(),
                        request.getInventoryRevision(), UUID.fromString(request.getTool()), selected);
                var booking = crafts.begin(visit, intent, now);
                yield booking.receipt().map(AccountCraft::receipt).orElseGet(() -> CraftExchange.newBuilder()
                        .setOrder(booking.work().order().toString()).setReadyMs(booking.work().ready().toEpochMilli())
                        .setExpiresMs(booking.work().expires().toEpochMilli()).build());
            }
            case FINISH -> receipt(crafts.finish(visit, UUID.fromString(request.getOrder()), now));
            case CANCEL -> {
                crafts.cancel(visit, UUID.fromString(request.getOrder()));
                yield CraftExchange.newBuilder().setOrder(request.getOrder()).build();
            }
            case RECEIPT -> receipt(crafts.receipt(visit, UUID.fromString(request.getOrder())));
            case COMPARE -> comparison(crafts.compare(visit, UUID.fromString(request.getPiece())));
            case UNRECOGNIZED -> throw new IllegalArgumentException("WORK_UNAVAILABLE");
        };
    }

    /**
     * Limit each operation to its own request fields.
     * @param request decoded source fields
     * @throws IllegalArgumentException if output or unrelated input fields are sent
     */
    private static void validate(CraftExchange request) {
        var allowed = switch (request.getOperation()) {
            case STATUS -> Set.<Integer>of();
            case LEARN -> Set.of(1, 2);
            case BEGIN -> Set.of(1, 2, 3, 4, 5, 6, 7, 8);
            case FINISH, CANCEL, RECEIPT -> Set.of(1, 3);
            case COMPARE -> Set.of(1, 5);
            default -> throw new IllegalArgumentException("WORK_UNAVAILABLE");
        };
        if (request.getAllFields().keySet().stream().anyMatch(field -> !allowed.contains(field.getNumber()))
                || request.getOperation() == CraftExchange.Operation.BEGIN && (!request.hasRecipeVersion() || !request.hasInventoryRevision())) {
            throw new IllegalArgumentException("WORK_UNAVAILABLE");
        }
    }

    /**
     * Show only the owner's registered occupations and recipes.
     * @param book exact confirmed private book
     * @return private summary
     */
    private static CraftExchange status(CraftBook book) {
        return CraftExchange.newBuilder().addAllKnown(book.known().stream().sorted().limit(64).toList())
                .putAllExperience(book.experience()).build();
    }

    /**
     * Preserve exact result and tool wear on replay.
     * @param receipt original committed output
     * @return private result for that order
     */
    private static CraftExchange receipt(CraftBook.Receipt receipt) {
        return CraftExchange.newBuilder().setOrder(receipt.order().toString())
                .setRemainingUses(receipt.remaining()).addAllResults(receipt.pieces().stream().map(UUID::toString).toList()).build();
    }

    /**
     * Display only the owner's exact values and displaced equipment.
     * @param comparison confirmed private comparison
     * @return private effective rating
     */
    private static CraftExchange comparison(CraftService.Comparison comparison) {
        var rating = comparison.effective();
        var reply = CraftExchange.newBuilder().setPiece(comparison.piece().pieceId().toString())
                .setOriginalLevel(rating.originalLevel()).setGlobalLevel(rating.globalLevel()).setUsableLevel(rating.usableLevel())
                .setQuality(comparison.piece().value().quality().name()).setComparison(comparison.difference())
                .addAllDisplaced(comparison.displaced().stream().map(UUID::toString).toList())
                .addAllDormant(rating.dormant().stream().map(bonus -> bonus.statistic() + " " + bonus.level() + "/" + bonus.primary()).toList());
        rating.points().forEach((statistic, points) -> reply.putPoints(statistic, points.toPlainString()));
        return reply.build();
    }
}
