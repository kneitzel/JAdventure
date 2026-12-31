package de.jadventure.application.account;

import de.jadventure.application.world.CraftService;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.craft.CraftBook;
import de.jadventure.business.world.craft.CraftBook.Unit;
import de.jadventure.facade.game.client.protocol.CraftExchange;
import de.jadventure.facade.game.client.protocol.EquipmentAlternative;
import de.jadventure.business.world.item.ItemPiece;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Validate and project workshop commands for the authenticated account protocol.
 *
 * <p>Use the caller's current character visit with the decoded exchange. Each operation has an allow-list of input
 * fields. A begin request includes the displayed work definition and inventory
 * revisions. A serial forge command binds its series, unit and count
 * together. Present the same terms when finishing or canceling that unit.</p>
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
     * @param comparisonInput adapter reusing the normal current authority for a private comparison
     * @return bounded confirmed workshop response
     * @throws IOException if a confirmed input or output cannot be saved or restored
     * @throws IllegalArgumentException if the request shape or its current basis is invalid
     */
    static CraftExchange execute(CraftService crafts, Visit visit, CraftExchange request, ComparisonInput comparisonInput) throws IOException {
        validate(request);
        Instant now = Instant.now();
        return switch (request.getOperation()) {
            case STATUS -> status(crafts.status(visit));
            case LEARN -> {
                var recipe = crafts.learn(visit, request.getRecipe());
                yield CraftExchange.newBuilder().setRecipe(recipe.name()).setRecipeVersion(recipe.revision())
                        .setOriginalLevel(recipe.level()).setQuality(recipe.quality().name()).putAllMaterials(recipe.materials())
                        .setToolTemplate(recipe.tool()).setMinimumExperience(recipe.minimumExperience())
                        .setTrainingLimit(recipe.trainingLimit()).build();
            }
            case SITE -> {
                var choice = crafts.source(visit, request.getRecipe());
                var source = choice.definition();
                yield CraftExchange.newBuilder().setRecipe(source.name()).setRecipeVersion(source.revision())
                        .setToolTemplate(source.tool()).setMaterialTemplate(source.material()).setSourceRemaining(choice.remaining())
                        .setMinimumExperience(source.minimumExperience()).setTrainingLimit(source.trainingLimit()).build();
            }
            case BEGIN -> {
                var booking = crafts.begin(visit, intent(request), now);
                yield booking.receipt().map(AccountCraft::receipt).orElseGet(() -> {
                    var work = booking.work();
                    var reply = CraftExchange.newBuilder().setOrder(work.order().toString()).setReadyMs(work.ready().toEpochMilli())
                            .setExpiresMs(work.expires().toEpochMilli());
                    work.unit().ifPresent(binding -> serial(reply, binding));
                    return reply.build();
                });
            }
            case FINISH -> receipt(crafts.finish(visit, UUID.fromString(request.getOrder()), unit(request), now));
            case CANCEL -> {
                var unit = unit(request);
                crafts.cancel(visit, UUID.fromString(request.getOrder()), unit);
                var reply = CraftExchange.newBuilder().setOrder(request.getOrder());
                unit.ifPresent(binding -> serial(reply, binding));
                yield reply.build();
            }
            case RECEIPT -> receipt(crafts.receipt(visit, UUID.fromString(request.getOrder())));
            case COMPARE -> comparison(crafts.compare(visit, comparisonInput.piece(request, now), now)).build();
            case UPGRADE_PREVIEW -> {
                var preview = crafts.previewUpgrade(visit, intent(request), now);
                var before = crafts.compare(visit, preview.before(), now);
                var reply = comparison(crafts.compare(visit, preview.after(), now)).setUpgradePreview(preview.id().toString())
                        .setExpiresMs(preview.expires().toEpochMilli());
                before.effective().points().forEach((stat, amount) -> reply.putPreviousPoints(stat, amount.toPlainString()));
                yield reply.build();
            }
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
            case LEARN, SITE -> Set.of(1, 2);
            case BEGIN -> Set.of(1, 2, 3, 4, 5, 6, 7, 8, CraftExchange.SERIES_FIELD_NUMBER,
                    CraftExchange.SERIES_UNIT_FIELD_NUMBER, CraftExchange.SERIES_COUNT_FIELD_NUMBER, 39, 40);
            case UPGRADE_PREVIEW -> Set.of(1, 2, 3, 4, 5, 6, 7, 8, 40);
            case FINISH, CANCEL -> Set.of(1, 3, CraftExchange.SERIES_FIELD_NUMBER, CraftExchange.SERIES_UNIT_FIELD_NUMBER,
                    CraftExchange.SERIES_COUNT_FIELD_NUMBER);
            case RECEIPT -> Set.of(1, 3);
            case COMPARE -> switch (request.getComparisonSource()) {
                case OWN, STORAGE, LOOT, GROUND -> Set.of(1, 5, 35);
                case SHOP, BUYBACK -> Set.of(1, 5, 35, 36);
                case QUEST -> Set.of(1, 5, 35, 37);
                case SWAP -> Set.of(1, 5, 35, 37, 38);
                default -> Set.of();
            };
            default -> throw new IllegalArgumentException("WORK_UNAVAILABLE");
        };
        if (!request.getUnknownFields().asMap().isEmpty()
                || request.getAllFields().keySet().stream().anyMatch(field -> !allowed.contains(field.getNumber()))
                || Set.of(CraftExchange.Operation.BEGIN, CraftExchange.Operation.UPGRADE_PREVIEW).contains(request.getOperation())
                && (!request.hasRecipeVersion() || !request.hasInventoryRevision())) {
            throw new IllegalArgumentException("WORK_UNAVAILABLE");
        }
    }

    /**
     * Decode the exact identities shared by detached revision previews and ordinary work reservations.
     * @param request checked set of request fields
     * @return exact selected terms
     * @throws IllegalArgumentException if one of the selected identities is malformed
     */
    private static CraftService.Intent intent(CraftExchange request) {
        return new CraftService.Intent(UUID.fromString(request.getOrder()), CraftBook.Action.valueOf(request.getAction().name()),
                request.getRecipe(), request.getRecipeVersion(), request.getInventoryRevision(), UUID.fromString(request.getTool()),
                identity(request.getPiece()), unit(request), identity(request.getUpgradePreview()), identity(request.getStone()));
    }

    /**
     * Decode an optional exact selected identity.
     * @param value supplied UUID or empty generated default
     * @return parsed nonempty value if sent
     */
    private static Optional<UUID> identity(String value) {
        if (value.isEmpty()) {
            return Optional.empty();
        }
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) {
            throw new IllegalArgumentException("WORK_UNAVAILABLE");
        }
        return Optional.of(id);
    }

    /**
     * Decode the exact optional unit without permitting partially bound serial orders.
     * @param request decoded begin, finish or cancel
     * @return complete serial binding, or empty for an independent order
     * @throws IllegalArgumentException if some serial fields are missing or invalid
     */
    private static Optional<Unit> unit(CraftExchange request) {
        if (request.getSeries().isEmpty() && !request.hasSeriesUnit() && !request.hasSeriesCount()) {
            return Optional.empty();
        }
        if (request.getSeries().isEmpty() || !request.hasSeriesUnit() || !request.hasSeriesCount()) {
            throw new IllegalArgumentException("WORK_SERIES_CHANGED");
        }
        var id = UUID.fromString(request.getSeries());
        if (!id.toString().equals(request.getSeries())) {
            throw new IllegalArgumentException("WORK_SERIES_CHANGED");
        }
        return Optional.of(new Unit(id, request.getSeriesUnit(), request.getSeriesCount()));
    }

    /**
     * Project the exact accepted serial coordinates in a private result.
     * @param reply related booking, canceled reservation or original receipt
     * @param unit confirmed series identity and unit
     */
    private static void serial(CraftExchange.Builder reply, Unit unit) {
        reply.setSeries(unit.series().toString()).setSeriesUnit(unit.number()).setSeriesCount(unit.count());
    }

    /**
     * Show only the owner's registered occupations and recipes.
     * @param book exact confirmed private book
     * @return private summary
     */
    private static CraftExchange status(CraftBook book) {
        var reply = CraftExchange.newBuilder().addAllKnown(book.known().stream().sorted().limit(64).toList())
                .putAllExperience(book.experience());
        book.series().ifPresent(plan -> reply.setSeries(plan.id().toString()).setSeriesCount(plan.count())
                .setCompletedUnits(plan.completed()).setRecipe(plan.recipe()).setRecipeVersion(plan.revision()));
        return reply.build();
    }

    /**
     * Preserve exact result and tool wear on replay.
     * @param receipt original committed output
     * @return private result for that order
     */
    private static CraftExchange receipt(CraftBook.Receipt receipt) {
        var reply = CraftExchange.newBuilder().setOrder(receipt.order().toString())
                .setRemainingUses(receipt.remaining()).addAllResults(receipt.pieces().stream().map(UUID::toString).toList());
        receipt.work().unit().ifPresent(binding -> serial(reply, binding));
        receipt.sourceRemaining().ifPresent(reply::setSourceRemaining);
        return reply.build();
    }

    /**
     * Display only the owner's exact values and displaced equipment.
     * @param comparison confirmed private comparison
     * @return private effective rating
     */
    private static CraftExchange.Builder comparison(CraftService.Comparison comparison) {
        var rating = comparison.effective();
        var reply = CraftExchange.newBuilder().setPiece(comparison.piece().pieceId().toString())
                .setOriginalLevel(rating.originalLevel()).setGlobalLevel(rating.globalLevel()).setUsableLevel(rating.usableLevel())
                .setQuality(comparison.piece().value().quality().name()).setComparison(comparison.difference())
                .addAllDisplaced(comparison.displaced().stream().map(UUID::toString).toList())
                .addAllDormant(rating.dormant().stream().map(bonus -> bonus.statistic() + " " + bonus.level() + "/" + bonus.primary()).toList());
        rating.points().forEach((statistic, points) -> reply.putPoints(statistic, points.toPlainString()));
        var stored = comparison.piece().value();
        reply.setBaseBudget(stored.budget().toPlainString());
        stored.points().forEach((statistic, points) -> reply.putAllocatedPoints(statistic, points.toPlainString()));
        stored.socketCapacity().ifPresent(capacity -> reply.setSocketBudget(capacity.toPlainString()));
        stored.stone().ifPresent(stone -> reply.setStone(stone.pieceId().toString()));
        rating.potentialPoints().forEach((statistic, points) -> reply.putPotentialPoints(statistic, points.toPlainString()));
        comparison.unavailable().ifPresent(reply::setUnavailable);
        for (var option : comparison.alternatives()) {
            var row = EquipmentAlternative.newBuilder().addAllSlots(option.slots()).setComparison(option.difference())
                    .addAllDisplaced(option.displaced().stream().map(UUID::toString).toList());
            option.changes().forEach((statistic, points) -> row.putChanges(statistic, points.toPlainString()));
            option.unavailable().ifPresent(row::setUnavailable);
            reply.addAlternatives(row);
        }
        return reply;
    }

    /** Authorizes one currently addressable piece using the normal private source control. */
    @FunctionalInterface
    interface ComparisonInput {
        /**
         * Resolve the source selected in the request at the authoritative decision time.
         * @param request exact selected private source and display identity
         * @param now common authoritative time
         * @return the exact currently authorized immutable piece
         * @throws IOException if the confirmed source cannot be read
         */
        ItemPiece piece(CraftExchange request, Instant now) throws IOException;
    }
}
