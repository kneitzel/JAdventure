package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.application.world.PlayerVisits.SimulationArea;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.craft.CraftBook;
import de.jadventure.business.world.dungeon.InstanceRun.Attempt;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.item.PossessionReceipt.Action;
import de.jadventure.business.world.item.PossessionReceipt.Order;
import de.jadventure.business.world.item.PossessionReceipt.Result;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.quest.QuestBook;
import de.jadventure.business.world.quest.QuestRun;
import de.jadventure.business.world.reward.LootClaim;
import de.jadventure.business.world.reward.LootClaim.Quality;
import de.jadventure.business.world.reward.NpcDefeat;
import de.jadventure.business.world.reward.RewardBook;
import de.jadventure.business.world.reward.VictoryReceipt;
import de.jadventure.business.world.reward.VictoryReceipt.Award;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * Book witnessed NPC victories and administer claims for the eligible characters.
 *
 * <p>Settlement consumes the confirmed defeat and its contributions from the active area. The service commits the
 * result alongside the changed world and personal reward state. A separate claim uses the original award and piece
 * identities, so a replay retrieves the established result.</p>
 *
 * <p>{@link RewardEligibility} defines who contributed and witnessed the encounter. {@link PossessionService} supplies
 * the ownership boundary for claiming pieces. Private-stage progression shares the same booking through {@link
 * RunLedger}.</p>
 */
@Singleton
public final class RewardService {
    /** Single aggregate snapshot committed together with the affected game-object snapshots. */
    private static final String BOOK_ADDRESS = "reward/world";
    /** Ordinary loot is held for seven days after confirmation. */
    private static final Duration CLAIM_LIFETIME = Duration.ofDays(7);
    /** Ensures local operations stage one reward book version while holding their own active visits. */
    private final Object booking = new Object();
    /** Authority for live player and area lifetime during writes. */
    private final PlayerVisits visits;
    /** Ordinary snapshot and atomic batch service. */
    private final Persistence persistence;
    /** Confirms the same player snapshot basis as an ordinary possession order. */
    private final PossessionService possessions;
    /** Roll source used only while staging a previously unseen victory. */
    private final RandomGenerator rolls;

    /**
     * Connect reward booking to ordinary world persistence and confirmed ownership.
     * @param visits active area and character authority
     * @param persistence attribute snapshot service
     * @param possessions same ownership rules as regular possession orders
     */
    @Inject
    public RewardService(PlayerVisits visits, Persistence persistence, PossessionService possessions) {
        this(visits, persistence, possessions, RandomGenerator.getDefault());
    }

    /**
     * Construct with a controlled roll source for reproducible simulation checks.
     * @param visits active area and character authority
     * @param persistence attribute snapshot service
     * @param possessions ordinary ownership rules
     * @param rolls controlled source of bounded random decisions
     */
    public RewardService(PlayerVisits visits, Persistence persistence, PossessionService possessions, RandomGenerator rolls) {
        this.visits = Objects.requireNonNull(visits, "visits");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.possessions = Objects.requireNonNull(possessions, "possessions");
        this.rolls = Objects.requireNonNull(rolls, "reward rolls");
    }

    /**
     * Confirm a witnessed victory or return the original result visible to this participant.
     * @param visit current visit in the area that witnessed the defeat
     * @param npc defeated exemplar UUID
     * @param now authoritative server time
     * @return the caller's original award, empty for an unrelated observer or missing victory
     * @throws IllegalStateException if the visit is no longer active
     * @throws IOException if a snapshot cannot be read or the complete booking cannot commit
     */
    public Optional<Award> confirm(Visit visit, UUID npc, Instant now) throws IOException {
        Objects.requireNonNull(npc, "defeated NPC");
        requireTime(now);
        return visits.duringVisit(visit, (player, area, location) -> {
            synchronized (booking) {
                return settleVictory(area, location.areaId(), npc, now)
                        .flatMap(receipt -> awardFor(receipt, visit.playerId()));
            }
        });
    }

    /**
     * Confirm every pending defeat against this exact load after the world step released its registry monitor.
     * @param prepared authoritative handle used by the world step
     * @param now authoritative server time
     * @throws IOException if the area unloads or a confirmation cannot commit
     */
    void settlePending(SimulationArea prepared, Instant now) throws IOException {
        Area area = prepared.area();
        synchronized (area) {
            if (prepared.handle().reference().orElse(null) != area) {
                throw new IOException("Area unloaded before reward booking: " + prepared.id().value());
            }
            var pending = area.pendingVictories();
            if (!pending.isEmpty()) {
                synchronized (booking) {
                    for (UUID npc : pending) {
                        settleVictory(area, prepared.id(), npc, now);
                    }
                }
            }
        }
    }

    /**
     * Mark an ongoing boss attempt after the first actual hostile contribution in this private load.
     * @param prepared exact area handle used by the in-memory simulation
     * @param contributions effective hostile and friendly contributions from this step
     * @param now authoritative time when the effect was confirmed
     * @throws IOException if a qualifying private attempt cannot be saved
     */
    void startPrivateAttempt(SimulationArea prepared, List<CombatService.NpcContribution> contributions, Instant now)
            throws IOException {
        if (!(prepared.area() instanceof Instance area) || contributions.isEmpty()) {
            return;
        }
        synchronized (area) {
            if (prepared.handle().reference().orElse(null) != area) {
                throw new IOException("Area unloaded before recording its boss attempt");
            }
            synchronized (persistence) {
                var book = persistence.runBook();
                var selected = book.run(prepared.id()).filter(run -> run.openAt(now) && run.attempt().isEmpty());
                if (selected.isEmpty()) {
                    return;
                }
                var run = selected.orElseThrow();
                var boss = RunLedger.definition(persistence, run.mapId()).flatMap(definition -> definition.boss());
                if (boss.isEmpty() || run.objectives().contains(boss.orElseThrow().placement())) {
                    return;
                }
                String placement = boss.orElseThrow().placement();
                var active = area.npcs().stream().filter(npc -> npc.health() > 0
                        && npc.placement().filter(place -> place.id().equals(placement)).isPresent()).findFirst();
                if (active.isPresent() && contributions.stream().anyMatch(event -> event.npc().id().equals(active.orElseThrow().npcId())
                        && event.kind() != CombatService.ContributionKind.HEALING)) {
                    var exact = new Attempt(UUID.randomUUID(), active.orElseThrow().npcId(), now);
                    persistence.commitPrivate(book.update(run.attempt(Optional.of(exact))), null, null);
                }
            }
        }
    }

    /**
     * Check the clock before any simulation or booking that may create an ordinary claim deadline.
     * @param now authoritative server time
     * @throws IllegalArgumentException if the time cannot represent the full claim lifetime
     */
    static void requireTime(Instant now) {
        if (Objects.requireNonNull(now, "server time").isAfter(Instant.MAX.minus(CLAIM_LIFETIME))) {
            throw new IllegalArgumentException("Reward time outside the supported range");
        }
    }

    /**
     * Read only the current character's claims and experience.
     * @param visit current visit authorized for the recipient
     * @param now authoritative server time
     * @return private inbox view
     * @throws IllegalStateException if the visit is no longer active
     * @throws IOException if the persisted results cannot be read
     */
    public Inbox inbox(Visit visit, Instant now) throws IOException {
        Objects.requireNonNull(now, "server time");
        return visits.duringVisit(visit, (player, area, location) -> {
            synchronized (booking) {
                RewardBook book = book();
                return new Inbox(book.experience(visit.playerId()), book.claims(visit.playerId(), now));
            }
        });
    }

    /**
     * Transfer one personal claim into confirmed inventory or reproduce the original decision.
     * @param visit current visit authorized for the recipient
     * @param order exact claim UUID and stable request UUID with action CLAIM
     * @param now authoritative server time
     * @return committed inventory decision
     * @throws IllegalStateException if the visit is no longer active
     * @throws IllegalArgumentException if the order is invalid or reused with different content
     * @throws IOException if the batch cannot be read or committed
     */
    public PossessionReceipt collect(Visit visit, Order order, Instant now) throws IOException {
        Objects.requireNonNull(order, "claim order");
        Objects.requireNonNull(now, "server time");
        if (order.action() != Action.CLAIM) {
            throw new IllegalArgumentException("Expected a personal claim order");
        }
        return visits.duringVisit(visit, (player, area, location) -> {
            synchronized (booking) {
                return collectFor(visit.playerId(), player, order, now);
            }
        });
    }

    /**
     * Validate the witnessed defeat against its area before rolling and committing the complete award.
     * @param area live area guarded by its monitor
     * @param areaId canonical address of the live area
     * @param npc defeated exemplar UUID
     * @param now authoritative server time
     * @return original victory receipt in this area, including every qualified beneficiary
     * @throws IOException if the batch cannot be read or committed
     */
    private Optional<VictoryReceipt> settleVictory(Area area, AreaId areaId, UUID npc, Instant now)
            throws IOException {
        RewardBook book = book();
        var prior = book.victory(npc);
        if (prior.isPresent()) {
            if (prior.orElseThrow().area().equals(areaId) && area.pendingVictory(npc).isPresent()) {
                Area committed = persistence.load(PersistenceId.getId(area));
                area.recoverVictory(npc, committed);
                if (area instanceof Instance live && committed instanceof Instance snapshot) {
                    live.publishPrivate(snapshot, null);
                }
            }
            return prior.filter(receipt -> receipt.area().equals(areaId));
        }
        var pending = area.pendingVictory(npc);
        if (pending.isEmpty()) {
            return Optional.empty();
        }
        NpcDefeat defeat = pending.orElseThrow();
        synchronized (persistence) {
            var candidate = persistence.copyArea(area);
            var stage = RunLedger.stage(persistence, area, candidate, areaId, defeat, now);
            VictoryReceipt receipt = stage.suppress() ? new VictoryReceipt(areaId, defeat, now, defeat.contributors().stream()
                    .map(contributor -> new Award(contributor.character(), 0, List.of())).toList()) : prepareVictory(areaId, defeat, now);
            candidate.stageVictory(npc);
            persistence.commitVictory(candidate, book.confirm(receipt), stage.runs(), stage.suppress() ? List.of() : questProofs(receipt));
            area.publishVictory(candidate);
            if (stage.runs() != null && area instanceof Instance live && candidate instanceof Instance snapshot) {
                live.publishPrivate(snapshot, null);
            }
            return Optional.of(receipt);
        }
    }

    /**
     * Stage progress for personal witnesses of the original event, independently of loot eligibility.
     * @param receipt pending authoritative victory distribution
     * @return changed personal books to include in the same commit
     * @throws IOException if a saved personal book cannot be restored
     */
    private List<QuestBook> questProofs(VictoryReceipt receipt) throws IOException {
        var defeat = receipt.defeat();
        var time = defeat.occurredAt();
        if (time.isEmpty()) {
            return List.of();
        }
        var progress = new ArrayList<QuestBook>();
        for (String witness : defeat.questWitnesses()) {
            var previous = persistence.questBook(witness);
            var next = previous.prove(defeat.npc(), defeat.template(), receipt.area(), time.orElseThrow());
            if (next != previous) {
                progress.add(next);
            }
        }
        return progress;
    }

    /**
     * Hold the same booking monitor for validation and mutation of a personal quest book.
     * The caller enters with its exact visit and area already guarded.
     * @param operation quest read or atomic change
     * @param <T> private operation result
     * @return result of the guarded operation
     * @throws IOException if a saved object cannot be read or written
     */
    <T> T duringQuestBooking(QuestBooking<T> operation) throws IOException {
        synchronized (booking) {
            return operation.apply();
        }
    }

    /**
     * Stage cumulative experience and publish it together with the original personal completion.
     * Invoked inside the shared reward booking monitor.
     * @param quests updated book with the successful completion and current reputation
     * @param character canonical owner of the updated book
     * @param experience original payout
     * @throws IOException if a saved object cannot be read or the batch cannot commit
     */
    void completeQuest(QuestBook quests, String character, long experience) throws IOException {
        persistence.commitQuest(quests, book().awardQuest(character, experience));
    }

    /**
     * Verify the confirmed profession, owned item and original workshop receipt for a new assignment.
     * @param visit currently authorized character
     * @param template exact required template address or empty
     * @param recipe personally confirmed source recipe of the same piece or empty
     * @param profession whether the assignment requires a confirmed profession
     * @return whether the character meets the authored individual prerequisites
     * @throws IOException if confirmed ownership or workshop evidence cannot be read
     */
    boolean meetsQuestRequirements(Visit visit, String template, String recipe, boolean profession) throws IOException {
        if (template.isEmpty() && !profession) {
            return true;
        }
        var saved = possessions.committedPlayer(visit.player());
        if (profession && saved.career().isEmpty()) {
            return false;
        }
        if (template.isEmpty()) {
            return true;
        }
        var owned = saved.ownership().possessions();
        var pieces = java.util.stream.Stream.concat(owned.carried().stream(), owned.equipped().stream())
                .filter(piece -> piece.templateId().equals(template)).map(ItemPiece::pieceId)
                .collect(java.util.stream.Collectors.toSet());
        if (pieces.isEmpty() || recipe.isEmpty()) {
            return !pieces.isEmpty();
        }
        try {
            CraftBook workshop = persistence.load(CraftBook.address(visit.playerId()));
            return workshop.receipts().stream().filter(receipt -> receipt.work().action() == CraftBook.Action.FORGE
                    && receipt.work().recipe().equals(recipe)).flatMap(receipt -> receipt.pieces().stream()).anyMatch(pieces::contains);
        } catch (NoSuchFileException absent) {
            return false;
        }
    }

    /**
     * Identify a carried, unreserved single piece awarded personally during a matching victory of this run.
     * @param visit current authorized character
     * @param run personal accepted assignment with verified victory proofs
     * @param now authoritative decision time used for reservations
     * @return exact piece and current saved owner snapshot when available
     * @throws IOException if confirmed reward or ownership state cannot be loaded
     */
    Optional<Delivery> questDelivery(Visit visit, QuestRun run, Instant now) throws IOException {
        String template = run.definition().delivery();
        Player saved = possessions.committedPlayer(visit.player());
        var held = visits.tradeHold(visit, now);
        var carried = saved.ownership().possessions().carried().stream().filter(piece -> template.equals(piece.templateId())
                && piece.quantity().equals(java.math.BigInteger.ONE)
                && (held == null || !held.items().contains(piece.pieceId()))).toList();
        if (carried.isEmpty()) {
            return Optional.empty();
        }
        var original = book().collectedPieces(visit.playerId(), victory -> victory.defeat().occurredAt()
                .filter(occurred -> run.matchesVictory(victory.defeat().template(), victory.area(), occurred)).isPresent());
        return carried.stream().filter(piece -> original.contains(piece.pieceId()))
                .findFirst().map(piece -> new Delivery(piece.pieceId(), saved));
    }

    /**
     * Commit delivery, quest decision and earned experience together before publishing owner state.
     * @param quests staged quest book
     * @param visit current admitted character
     * @param experience original payout
     * @param delivery original requested and revalidated owned piece
     * @throws IOException if the shared transaction or reward read fails
     */
    void completeQuest(QuestBook quests, Visit visit, long experience, Delivery delivery) throws IOException {
        var saved = delivery.saved();
        var owned = saved.ownership().possessions();
        var remained = owned.transferred(owned.carried().stream().filter(piece -> !piece.pieceId().equals(delivery.piece())).toList());
        var ownership = new Player.Ownership(Math.incrementExact(saved.ownership().snapshotVersion()), remained);
        persistence.commitQuestDelivery(quests, book().awardQuest(visit.playerId(), experience), visit.player(),
                ownership, saved.name());
        visit.player().publishOwnership(ownership);
    }

    /**
     * Reconcile a previously confirmed personal delivery before projecting a repeated result.
     * @param visit exact current authorized owner
     * @throws IOException if the committed ownership cannot be read
     */
    void refreshQuestDelivery(Visit visit) throws IOException {
        visit.player().publishOwnership(possessions.committedPlayer(visit.player()).ownership());
    }

    /**
     * Original exact item and the durable ownership basis used for a delivery decision.
     * @param piece claimed item identity
     * @param saved current durable player
     */
    record Delivery(UUID piece, Player saved) { }

    /**
     * Quest operation sharing the normal reward booking lock.
     * @param <T> private operation result
     */
    @FunctionalInterface
    interface QuestBooking<T> {
        /**
         * Execute within the caller's active visit and reward booking scope.
         * @return confirmed operation result
         * @throws IOException if persistence fails
         */
        T apply() throws IOException;
    }

    /**
     * Select only one beneficiary's original award from the same authorized area.
     * @param receipt committed victory receipt
     * @param character authorized character address
     * @return original award visible to the caller
     */
    private static Optional<Award> awardFor(VictoryReceipt receipt, String character) {
        return receipt.awards().stream().filter(award -> award.name().equals(character)).findFirst();
    }

    /**
     * Resolve original reward rules, compute the shared share and roll once for every eligible character.
     * @param area canonical area of the victory
     * @param defeat witnessed contribution data
     * @param now authoritative confirmation time
     * @return detached full victory receipt
     * @throws IOException if a configured item template is unavailable
     */
    private VictoryReceipt prepareVictory(AreaId area, NpcDefeat defeat, Instant now) throws IOException {
        var awards = new ArrayList<Award>();
        int participants = defeat.contributors().size();
        Instant expires = now.plus(CLAIM_LIFETIME);
        var materials = participants == 0 ? List.<ItemTemplate>of() : rewardMaterials(defeat.template());
        for (var contributor : defeat.contributors()) {
            long experience = experience(defeat.level(), participants, contributor);
            awards.add(new Award(contributor.character(), experience, rollLoot(defeat.template(), materials, expires)));
        }
        return new VictoryReceipt(area, defeat, now, awards);
    }

    /**
     * Calculate the published ordinary-enemy experience, rounding only the final personal amount.
     * @param opponent opponent level
     * @param participants all eligible contributors, including characters whose reward rounds to zero
     * @param personal individual factors
     * @return rounded personal experience
     */
    static long experience(int opponent, int participants, NpcDefeat.Contributor personal) {
        long levelFactor = Math.clamp(10L + opponent - personal.level(), 0, 15);
        long circleGap = Math.max(0, (long) personal.highestCircleLevel() - personal.level() - 5);
        long circleFactor = Math.max(0, 10 - circleGap);
        return BigDecimal.valueOf(opponent).multiply(BigDecimal.valueOf(participants + 4L))
                .multiply(BigDecimal.valueOf(levelFactor)).multiply(BigDecimal.valueOf(circleFactor))
                .divide(BigDecimal.valueOf(100L * participants), 0, RoundingMode.HALF_UP).longValueExact();
    }

    /**
     * Resolve the definition's guaranteed personal material claims using the current offline catalogue.
     * @param template confirmed enemy template address
     * @return checked material definitions
     * @throws IOException if a configured material is missing or has an invalid type
     */
    private List<ItemTemplate> rewardMaterials(String template) throws IOException {
        NpcTemplate source;
        try {
            source = persistence.load(template.replace(':', '/'));
        } catch (NoSuchFileException absent) {
            // An older pending defeat can outlive an offline retirement of its original template.
            return List.of();
        }
        var materials = new ArrayList<ItemTemplate>();
        for (String id : source.rewardMaterials()) {
            var object = persistence.load(id.replace(':', '/'));
            if (!(object instanceof ItemTemplate material) || material.kind() != ItemTemplate.Kind.MATERIAL) {
                throw new IOException("NPC reward is not a material: " + id);
            }
            materials.add(material);
        }
        return materials;
    }

    /**
     * Apply authored guaranteed materials and retain the established exercise-orc rolls.
     * @param template confirmed enemy template address
     * @param materials checked guaranteed material definitions
     * @param expires common exclusive deadline for the original claims
     * @return private claims with reserved identities
     * @throws IOException if a selected item template cannot be loaded
     */
    private List<LootClaim> rollLoot(String template, List<ItemTemplate> materials, Instant expires) throws IOException {
        var guaranteed = materials.stream().map(material -> new LootClaim(new ItemPiece(material), Quality.MATERIAL, expires)).toList();
        if (!"npc:ork-soldat".equals(template)) {
            return guaranteed;
        }
        var claims = new ArrayList<>(guaranteed);
        if (rolls.nextInt(100) < 70) {
            claims.add(claim("item/flusskiesel", Quality.MATERIAL, expires));
        }
        int equipment = rolls.nextInt(100);
        if (equipment < 10) {
            claims.add(claim("item/verstaerkter-schild", Quality.GREEN, expires));
        } else if (equipment < 35) {
            claims.add(claim("item/uebungsschild", Quality.WHITE, expires));
        }
        return List.copyOf(claims);
    }

    /**
     * Reserve a piece from a checked stored definition.
     * @param address stored item template address
     * @param quality selected equipment or material quality
     * @param expires exclusive claim expiry
     * @return immutable personal claim
     * @throws IOException if the template is not available
     */
    private LootClaim claim(String address, Quality quality, Instant expires) throws IOException {
        ItemTemplate template = persistence.load(address);
        return new LootClaim(new ItemPiece(template), quality, expires);
    }

    /**
     * Stage and atomically confirm one claim or a durable rejection.
     * @param character authorized character address
     * @param player currently admitted player
     * @param order complete submitted order
     * @param now authoritative server time
     * @return original or newly confirmed possession receipt
     * @throws IOException if the batch cannot be read or written
     */
    private PossessionReceipt collectFor(String character, Player player, Order order, Instant now) throws IOException {
        Player saved = possessions.committedPlayer(player);
        var previous = saved.ownership();
        var owned = previous.possessions();
        var prior = owned.receipt(order.id());
        if (prior.isPresent()) {
            if (!prior.orElseThrow().order().equals(order)) {
                throw new IllegalArgumentException("Possession order ID already used: " + order.id());
            }
            player.publishOwnership(previous);
            return prior.orElseThrow();
        }
        RewardBook book = book();
        var claim = book.claims(character, now).stream().filter(candidate -> candidate.piece().pieceId().equals(order.pieceId()))
                .findFirst();
        var next = owned;
        Result result;
        if (claim.isEmpty()) {
            result = Result.UNAVAILABLE;
        } else if (!player.combatVitals().alive()) {
            result = Result.REJECTED;
        } else {
            try {
                var received = owned.receive(claim.orElseThrow().piece());
                if (player.acceptsCarriedSlots(owned, received)) {
                    next = received;
                }
            } catch (IllegalArgumentException rejected) {
                // The usual possession limits leave the personal claim available for a later order.
            }
            result = next == owned ? Result.REJECTED : Result.APPLIED;
        }
        boolean applied = result == Result.APPLIED;
        var receipt = new PossessionReceipt(order, result, applied ? order.pieceId() : null,
                applied ? Math.incrementExact(owned.revision()) : owned.revision(), now);
        var ownership = new Player.Ownership(Math.incrementExact(previous.snapshotVersion()), next.confirmed(receipt));
        persistence.commitRewardClaim(player, ownership, saved.name(), applied ? book.collect(order.pieceId()) : null);
        player.publishOwnership(ownership);
        return receipt;
    }

    /**
     * Load the authoritative book on each operation, including after an ambiguous commit response.
     * @return previous reward state or the initial empty book when none was ever saved
     * @throws IOException if a present ledger cannot be decoded
     */
    private RewardBook book() throws IOException {
        try {
            return persistence.load(BOOK_ADDRESS);
        } catch (NoSuchFileException absent) {
            return new RewardBook();
        }
    }

    /**
     * Player-specific rewards visible after confirmation.
     * @param experience total confirmed experience from victories
     * @param openClaims currently available personal claims
     */
    public record Inbox(long experience, List<LootClaim> openClaims) {
        /** Retain a read-only list of the owner's current offers. */
        public Inbox {
            openClaims = List.copyOf(openClaims);
        }
    }
}
