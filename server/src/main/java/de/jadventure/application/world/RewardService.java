package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.application.world.PlayerVisits.SimulationArea;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.craft.CraftBook;
import de.jadventure.business.world.dungeon.InstanceRun.Attempt;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.item.PossessionReceipt.Action;
import de.jadventure.business.world.item.PossessionReceipt.Order;
import de.jadventure.business.world.item.PossessionReceipt.Result;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.quest.QuestBook;
import de.jadventure.business.world.quest.QuestRun;
import de.jadventure.business.world.reward.LootBatch;
import de.jadventure.business.world.reward.LootClaim;
import de.jadventure.business.world.reward.LootClaim.Quality;
import de.jadventure.business.world.reward.NpcDefeat;
import de.jadventure.business.world.reward.NpcLoot;
import de.jadventure.business.world.reward.RewardBook;
import de.jadventure.business.world.reward.VictoryReceipt;
import de.jadventure.business.world.reward.VictoryReceipt.Award;
import de.jadventure.business.world.trade.Wallet;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.UUID;
import java.util.WeakHashMap;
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
    /** Uncommitted openings for exact live instances, guarded by the private booking monitor in persistence. */
    private final Map<Instance, BossEncounters.Opening> pendingBossStarts = new WeakHashMap<>();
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
     * Mark or advance an original private boss attempt after the authoritative combat phase.
     * @param prepared exact area handle used by the in-memory simulation
     * @param contributions effective hostile and friendly contributions from this step
     * @param now authoritative time when the effect was confirmed
     * @param recoveryCells currently available local recovery positions for an originally admitted defeated visitor
     * @return original targets whose pending phases end after a confirmed reset
     * @throws IOException if a qualifying private attempt cannot be saved
     */
    Set<UUID> startPrivateAttempt(SimulationArea prepared, List<CombatService.NpcContribution> contributions, Instant now,
                                  Function<Visit, List<Cell>> recoveryCells) throws IOException {
        if (!(prepared.area() instanceof Instance area) || prepared.bossPlacement().isEmpty()) {
            return Set.of();
        }
        synchronized (area) {
            if (prepared.handle().reference().orElse(null) != area) {
                throw new IOException("Area unloaded before recording its boss attempt");
            }
            synchronized (persistence) {
                var book = persistence.runBook();
                var selected = book.run(prepared.id()).filter(run -> run.openAt(now));
                if (selected.isEmpty()) {
                    pendingBossStarts.remove(area);
                    return Set.of();
                }
                var run = selected.orElseThrow();
                var definition = RunLedger.definition(persistence, run.mapId());
                var stage = definition.flatMap(value -> value.boss());
                if (stage.isEmpty() || run.objectives().contains(stage.orElseThrow().placement())) {
                    pendingBossStarts.remove(area);
                    return Set.of();
                }
                String placement = stage.orElseThrow().placement();
                var active = area.npcs().stream().filter(npc -> npc.placement()
                        .filter(place -> place.id().equals(placement)).isPresent()).findFirst();
                if (active.isEmpty()) {
                    pendingBossStarts.remove(area);
                    return Set.of();
                }
                var boss = active.orElseThrow();
                boolean hit = contributions.stream().anyMatch(event -> event.npc().id().equals(boss.npcId())
                        && !event.kind().support());
                if (stage.orElseThrow().encounter().isPresent() || run.attempt().flatMap(Attempt::encounter).isPresent()) {
                    var opening = pendingBossStarts.get(area);
                    if (opening != null && !opening.boss().equals(boss.npcId())) {
                        pendingBossStarts.remove(area);
                        opening = null;
                    }
                    if (run.attempt().isEmpty() && hit && opening == null) {
                        RunLedger.validate(definition.orElseThrow(), area);
                        String gate = stage.orElseThrow().encounter().orElseThrow().gate();
                        opening = new BossEncounters.Opening(UUID.randomUUID(), boss.npcId(), now,
                                !gate.isEmpty() && area.isGateOpen(gate));
                        pendingBossStarts.put(area, opening);
                    }
                    Set<UUID> retired = boss.health() > 0 || run.attempt().isEmpty() && opening != null
                            ? BossEncounters.advance(persistence, visits, area, book, run, stage.orElseThrow(), boss, now, opening, recoveryCells)
                            : Set.of();
                    pendingBossStarts.remove(area);
                    return retired;
                }
                if (run.attempt().isEmpty() && hit && boss.health() > 0) {
                    var exact = new Attempt(UUID.randomUUID(), boss.npcId(), now);
                    persistence.commitPrivate(book.update(run.attempt(Optional.of(exact))), null, null);
                }
                return Set.of();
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
                String owner = visit.playerId();
                return new Inbox(book.experience(owner), book.claims(owner, now), wallet(owner).balance(),
                        book.minimumQuality(owner), book.moreClaims(owner, now));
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
     * Confirm a private optional-equipment preference for the current authorized character.
     * @param visit current authorized character
     * @param floor lowest accepted grade or decline-all
     * @return the owner's confirmed preference
     * @throws IOException if the book cannot be saved
     */
    public int minimumQuality(Visit visit, int floor) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            synchronized (booking) {
                var current = book();
                var next = current.minimumQuality(visit.playerId(), floor);
                if (next != current) {
                    persistence.commitLootState(next);
                }
                return floor;
            }
        });
    }

    /**
     * Collect at most ten original personal claims and record the precise result with ownership.
     * @param visit current authorized owner
     * @param order stable original request ID
     * @param requested exact original selection, or empty to consider the oldest available
     * @param now authoritative collection time
     * @return original private result, without repeating a confirmed transfer
     * @throws IOException if the authoritative view or atomic write fails
     */
    public LootBatch collectBatch(Visit visit, UUID order, List<UUID> requested, Instant now) throws IOException {
        var selection = LootBatch.checked(requested);
        return visits.duringVisit(visit, (player, area, location) -> {
            synchronized (booking) {
                return collectBatchFor(visit.playerId(), player, order, selection, now);
            }
        });
    }

    /**
     * Look up only the exact current owner's original batch receipt and refresh a proven delivery.
     * @param visit exact authenticated owner
     * @param order original collector order
     * @return original private result or an indistinguishable unavailable response
     * @throws IOException if the original receipt or its confirmed ownership cannot be read
     */
    public LootBatch batchReceipt(Visit visit, UUID order) throws IOException {
        return visits.duringVisit(visit, (player, area, location) -> {
            synchronized (booking) {
                String owner = visit.playerId();
                var found = book().batch(owner, order);
                if (found.filter(batch -> batch.status() == LootBatch.Status.APPLIED).isPresent()) {
                    player.publishOwnership(possessions.committedPlayer(player).ownership());
                }
                return found.orElseGet(() -> new LootBatch(owner, order, List.of(), List.of(), false, LootBatch.Status.UNAVAILABLE));
            }
        });
    }

    /**
     * Select available original pieces in deterministic order and publish only a proven booked ownership.
     * @param owner exact authorized character
     * @param player live character controls
     * @param order stable batch identity
     * @param selection originally requested claims, or empty for oldest available
     * @param now authoritative claim time
     * @return private result for this order
     * @throws IOException if checked persistence rejects the batch
     */
    private LootBatch collectBatchFor(String owner, Player player, UUID order, List<UUID> selection, Instant now) throws IOException {
        var book = book();
        var saved = possessions.committedPlayer(player);
        var original = saved.ownership();
        var prior = book.batch(owner, order).orElse(null);
        if (prior != null) {
            player.publishOwnership(original);
            return prior.requested().equals(selection) ? prior
                    : new LootBatch(owner, order, selection, List.of(), false, LootBatch.Status.ORDER_MISMATCH);
        }
        var owned = original.possessions();
        var open = book.claims(owner, now);
        var selected = selection.isEmpty() ? open.stream().limit(LootBatch.LIMIT).toList()
                : selection.stream().flatMap(id -> open.stream().filter(claim -> claim.piece().pieceId().equals(id))).toList();
        var next = owned;
        var claimed = new ArrayList<UUID>();
        if (player.combatVitals().alive()) {
            for (LootClaim claim : selected) {
                try {
                    var candidate = next.receive(claim.piece());
                    if (player.acceptsCarriedSlots(owned, candidate)) {
                        next = candidate;
                        claimed.add(claim.piece().pieceId());
                    }
                } catch (IllegalArgumentException full) {
                    // A later original piece may still fit. Keep this one in the personal inbox.
                }
            }
        }
        boolean delivered = !claimed.isEmpty();
        var status = delivered ? LootBatch.Status.APPLIED
                : selected.isEmpty() || !player.combatVitals().alive() ? LootBatch.Status.UNAVAILABLE : LootBatch.Status.FULL;
        var receipt = new LootBatch(owner, order, selection, claimed, open.size() > claimed.size(), status);
        if (!delivered) {
            return receipt;
        }
        var booked = book.collect(receipt);
        var ownership = new Player.Ownership(Math.incrementExact(original.snapshotVersion()), owned.transferred(next.carried()));
        persistence.commitRewardClaim(player, ownership, saved.name(), booked);
        player.publishOwnership(ownership);
        return receipt;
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
                    var retained = snapshot.npcs().stream().map(Npc::npcId).collect(java.util.stream.Collectors.toUnmodifiableSet());
                    var removed = live.npcs().stream().filter(body -> body.summon().isPresent() && !retained.contains(body.npcId()))
                            .map(body -> body.placement().orElseThrow().id()).collect(java.util.stream.Collectors.toUnmodifiableSet());
                    live.publishEncounter(snapshot, removed);
                }
            }
            return prior.filter(receipt -> receipt.area().equals(areaId));
        }
        var pending = area.pendingVictory(npc);
        if (pending.isEmpty()) {
            return Optional.empty();
        }
        synchronized (persistence) {
            var witnesses = pending.orElseThrow();
            var owners = survivingOwners(witnesses);
            var defeat = witnesses.retaining(character -> !accountCharacter(character) || owners.contains(playerAddress(character)));
            var candidate = persistence.copyArea(area);
            var stage = RunLedger.stage(persistence, area, candidate, areaId, defeat, now);
            var progress = stage.suppress() ? new PendingQuestProgress(List.of(), List.of(), java.util.Map.of())
                    : questProgress(areaId, defeat);
            var payout = stage.suppress()
                    ? new Payout(new VictoryReceipt(areaId, defeat, now, defeat.contributors().stream()
                    .map(contributor -> new Award(contributor.character(), 0, List.of())).toList()), List.of())
                    : prepareVictory(areaId, defeat, now, stage.experience(), book, progress.replacedMaterials());
            var receipt = payout.receipt();
            candidate.stageVictory(npc);
            var required = new ArrayList<>(progress.materials());
            if (!stage.suppress()) {
                required.addAll(requiredLoot(book, receipt));
            }
            persistence.commitVictory(candidate, book.confirm(receipt, required), stage.runs(),
                    progress.books(), payout.wallets(), owners);
            area.publishVictory(candidate);
            if (stage.runs() != null && area instanceof Instance live && candidate instanceof Instance snapshot) {
                live.publishEncounter(snapshot, stage.removed());
            }
            return Optional.of(receipt);
        }
    }

    /**
     * Resolve account-owned original witnesses and omit permanently removed characters.
     * @param defeat original witness and contributor identities
     * @return exact live player addresses rechecked atomically by the store
     * @throws IOException if an existing character snapshot cannot be read
     */
    private Set<String> survivingOwners(NpcDefeat defeat) throws IOException {
        var owners = new HashSet<String>();
        for (String owner : defeat.questWitnesses()) {
            if (accountCharacter(owner)) {
                String address = playerAddress(owner);
                try {
                    persistence.<Player>load(address);
                    owners.add(address);
                } catch (NoSuchFileException retired) {
                    // Archived identity has no authority for a new award.
                }
            }
        }
        return Set.copyOf(owners);
    }

    /**
     * Identify account-controlled characters that carry permanent retirement identity.
     * @param owner canonical player address
     * @return whether the ordinary account registry allocated the durable hero key
     */
    private static boolean accountCharacter(String owner) {
        return owner.startsWith("player:hero-");
    }

    /**
     * Encode the canonical authority as one still-existing persisted character.
     * @param owner canonical player address
     * @return ordinary store address for that exact identity
     */
    private static String playerAddress(String owner) {
        return owner.replace(':', '/');
    }

    /**
     * Resolve authoritative wallet state for a recipient or inbox owner.
     * @param owner canonical player address
     * @return current confirmed balance, or the ordinary zero initial value
     * @throws IOException if a currently saved wallet is unavailable
     */
    private Wallet wallet(String owner) throws IOException {
        String key = owner.substring("player:".length());
        try {
            return persistence.load("wallet/" + key);
        } catch (NoSuchFileException absent) {
            return new Wallet(key, 0);
        }
    }

    /**
     * Split copper into original shares and distribute any overflow to the same eligible order.
     * @param defeat original eligible recipient order
     * @param purse total authored copper
     * @return actual paid amounts and staged next wallet versions, including any unpayable remainder
     * @throws IOException if a confirmed wallet cannot be loaded
     */
    private CopperShares distributeCopper(NpcDefeat defeat, int purse) throws IOException {
        int count = defeat.contributors().size();
        if (purse == 0 || count == 0) {
            return new CopperShares(Map.of(), List.of(), 0);
        }
        var original = new ArrayList<Wallet>();
        long[] paid = new long[count];
        int remaining = purse;
        for (int i = 0; i < count; i++) {
            var wallet = wallet(defeat.contributors().get(i).character());
            original.add(wallet);
            long share = purse / count + (i < purse % count ? 1 : 0);
            paid[i] = Math.min(share, Long.MAX_VALUE - wallet.balance());
            remaining -= (int) paid[i];
        }
        var amounts = new LinkedHashMap<String, Long>();
        var wallets = new ArrayList<Wallet>();
        for (int i = 0; i < count; i++) {
            var wallet = original.get(i);
            long remainingCapacity = Long.MAX_VALUE - wallet.balance() - paid[i];
            int overflow = (int) Math.min(remaining, remainingCapacity);
            paid[i] += overflow;
            remaining -= overflow;
            if (paid[i] > 0) {
                amounts.put(defeat.contributors().get(i).character(), paid[i]);
                wallets.add(wallet.withBalance(wallet.balance() + paid[i]));
            }
        }
        return new CopperShares(Map.copyOf(amounts), List.copyOf(wallets), remaining);
    }

    /**
     * Exact monetary portion of an original payout.
     * @param amounts actual credited copper by original recipient
     * @param wallets next versions for nonzero transfers
     * @param uncredited remainder when all surviving wallets were full
     */
    private record CopperShares(Map<String, Long> amounts, List<Wallet> wallets, long uncredited) { }

    /**
     * Exact original receipt and the wallets booked alongside it.
     * @param receipt prepared and validated distribution
     * @param wallets exact changed wallet snapshots
     */
    private record Payout(VictoryReceipt receipt, List<Wallet> wallets) { }

    /**
     * Reserve a permanent delivery piece once for the matching active accepted quest.
     * @param book authoritative original reward state
     * @param receipt confirmed defeat and surviving quest witnesses
     * @return exact private claims staged with the optional victory rewards
     * @throws IOException if a checked quest or item definition cannot be loaded
     */
    private List<RewardBook.QuestItem> requiredLoot(RewardBook book, VictoryReceipt receipt) throws IOException {
        var defeat = receipt.defeat();
        var occurred = defeat.occurredAt();
        if (occurred.isEmpty() || defeat.questWitnesses().isEmpty()) {
            return List.of();
        }
        var entries = rewardSource(defeat.template()).flatMap(NpcTemplate::loot).map(NpcLoot::required).orElse(List.of());
        if (entries.isEmpty()) {
            return List.of();
        }
        var awarded = new ArrayList<RewardBook.QuestItem>();
        for (String witness : defeat.questWitnesses()) {
            for (QuestRun run : persistence.questBook(witness).runs()) {
                if (run.definition().deliveryPlan() != null
                        || !run.matchesVictory(defeat.template(), receipt.area(), occurred.orElseThrow())
                        || book.requiredQuestItem(witness, run.id()).isPresent()) {
                    continue;
                }
                for (var entry : entries) {
                    if (run.definition().name().equals(entry.quest()) && run.definition().delivery().equals(entry.template())) {
                        ItemTemplate item = persistence.load(entry.template().replace(':', '/'));
                        awarded.add(new RewardBook.QuestItem(witness, run.id(),
                                LootClaim.required(ItemPiece.questOriginal(item), Quality.MATERIAL)));
                    }
                }
            }
        }
        return awarded;
    }

    /**
     * Stage each witness's private progress and mandatory material, independently of the ordinary payout.
     * @param area exact confirmed source area
     * @param defeat original witnessed defeat and time
     * @return changed personal books and their exact material claims for the same atomic commit
     * @throws IOException if a saved quest book or authored material cannot be restored
     */
    private PendingQuestProgress questProgress(AreaId area, NpcDefeat defeat) throws IOException {
        var time = defeat.occurredAt();
        if (time.isEmpty()) {
            return new PendingQuestProgress(List.of(), List.of(), java.util.Map.of());
        }
        Instant occurred = time.orElseThrow();
        var progress = new ArrayList<QuestBook>();
        var materials = new ArrayList<RewardBook.QuestItem>();
        var replacedMaterials = new java.util.HashMap<String, java.util.Set<String>>();
        for (String witness : defeat.questWitnesses()) {
            var previous = persistence.questBook(witness);
            var claims = new java.util.HashMap<UUID, UUID>();
            var stagedMaterials = new java.util.HashSet<String>();
            var legacyMaterials = new java.util.HashSet<String>();
            for (var run : previous.runs()) {
                if (!run.matchesVictory(defeat.template(), area, occurred) || run.definition().delivery().isEmpty()) {
                    continue;
                }
                String material = run.definition().delivery();
                if (run.definition().deliveryPlan() == null) {
                    legacyMaterials.add(material);
                    continue;
                }
                stagedMaterials.add(material);
                if (run.needsMaterial()) {
                    ItemTemplate template = persistence.load(material.replace(':', '/'));
                    var piece = ItemPiece.questOriginal(template);
                    materials.add(new RewardBook.QuestItem(witness, UUID.randomUUID(),
                            LootClaim.required(piece, Quality.MATERIAL, run.deadline())));
                    claims.put(run.id(), piece.pieceId());
                }
            }
            stagedMaterials.removeAll(legacyMaterials);
            if (!stagedMaterials.isEmpty()) {
                replacedMaterials.put(witness, java.util.Set.copyOf(stagedMaterials));
            }
            var next = previous.prove(defeat.npc(), defeat.template(), area, occurred, claims);
            if (next != previous) {
                progress.add(next);
            }
        }
        return new PendingQuestProgress(progress, materials, replacedMaterials);
    }

    /**
     * Both parts of a personal objective stage are written with one original defeat.
     * @param books subsequent private runs with their proofs and exact allocation references
     * @param materials corresponding private mandatory material claims
     * @param replacedMaterials guaranteed ordinary templates replaced by each eligible witness's dedicated quest allocation
     */
    private record PendingQuestProgress(List<QuestBook> books, List<RewardBook.QuestItem> materials,
                                        java.util.Map<String, java.util.Set<String>> replacedMaterials) { }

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
     * Confirm original equipment from the quest offer along with its private journal and experience.
     * @param quests next authorized quest snapshot
     * @param visit current authorized recipient
     * @param order original quest completion receipt
     * @param experience original experience payout
     * @param delivery revalidated piece to consume if the assignment needs it
     * @param reward exact displayed item or null for a proof-only reward
     * @param at original decision time
     * @throws IOException if the shared transaction or reward read fails
     */
    void completeQuestReward(QuestBook quests, Visit visit, UUID order, long experience, Delivery delivery, ItemPiece reward,
                             Instant at) throws IOException {
        var owner = visit.playerId();
        var item = Optional.ofNullable(reward).map(piece -> new RewardBook.QuestItem(owner, order,
                new LootClaim(piece, Quality.GREEN, at.plus(Duration.ofHours(24)))));
        var awarded = book().awardQuest(owner, experience, item);
        if (delivery == null) {
            persistence.commitQuest(quests, awarded);
        } else {
            commitQuestDelivery(quests, visit, delivery, awarded);
        }
    }

    /**
     * Recover the original private equipment claim from a previously confirmed quest action.
     * @param owner exact private recipient
     * @param order already authorized original decision
     * @return exact original claim identity if an equipment piece was awarded
     * @throws IOException if the confirmed ledger cannot be read
     */
    Optional<UUID> questItem(String owner, UUID order) throws IOException {
        return book().questItem(owner, order);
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
     * Determine whether a material already allocated to this run still awaits private collection.
     * @param visit current authorized character
     * @param run personal accepted assignment with exact bound material identities
     * @param now authoritative decision time
     * @return whether the run still has a confirmed original in the owner's inbox
     * @throws IOException if the durable original rewards cannot be read
     */
    boolean hasOpenQuestMaterial(Visit visit, QuestRun run, Instant now) throws IOException {
        return !run.materialClaims().isEmpty() && book().claims(visit.playerId(), now).stream()
                .anyMatch(claim -> run.materialClaims().contains(claim.piece().pieceId()));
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
        return questDelivery(visit, run, now, null);
    }

    /**
     * Revalidate a stage's exact original letter or personally claimed material in confirmed carried items.
     * @param visit current authorized character
     * @param run personal accepted assignment with the currently required stage
     * @param now authoritative decision time used for reservations
     * @param expected exact previously previewed piece, or null to select one available original
     * @return detached original piece and its latest confirmed ownership basis
     * @throws IOException if a confirmed item or reward origin cannot be read
     */
    Optional<Delivery> questDelivery(Visit visit, QuestRun run, Instant now, UUID expected) throws IOException {
        var plan = run.definition().deliveryPlan();
        boolean letter = run.letterPending();
        String template = letter ? plan.letter() : run.definition().delivery();
        Player saved = possessions.committedPlayer(visit.player());
        var held = visits.tradeHold(visit, now);
        var carried = saved.ownership().possessions().carried().stream().filter(piece -> template.equals(piece.templateId())
                && piece.quantity().equals(java.math.BigInteger.ONE)
                && (expected == null || expected.equals(piece.pieceId()))
                && (held == null || !held.items().contains(piece.pieceId()))).toList();
        if (carried.isEmpty()) {
            return Optional.empty();
        }
        Set<UUID> original;
        if (letter) {
            original = Set.of(run.acceptance().piece().orElseThrow());
        } else if (plan != null) {
            original = Set.copyOf(run.materialClaims());
        } else {
            var rewardBook = book();
            original = new HashSet<>(rewardBook.collectedPieces(visit.playerId(), victory -> victory.defeat().occurredAt()
                    .filter(occurred -> run.matchesVictory(victory.defeat().template(), victory.area(), occurred)).isPresent()));
            rewardBook.requiredQuestItem(visit.playerId(), run.id()).ifPresent(original::add);
        }
        return carried.stream().filter(piece -> original.contains(piece.pieceId()))
                .findFirst().map(piece -> new Delivery(piece.pieceId(), saved, piece.name()));
    }

    /**
     * Issue one exact preview letter with acceptance using the same atomic possession and journal booking.
     * @param quests staged new accepted run
     * @param visit original authorized recipient of the issue
     * @param letter exact prepared original, already displayed in the acceptance preview
     * @throws IOException if the committed ownership or joint snapshot cannot be read or written
     * @throws IllegalArgumentException if the remaining capacity cannot receive the issued piece
     */
    void issueQuestLetter(QuestBook quests, Visit visit, ItemPiece letter) throws IOException {
        Player saved = possessions.committedPlayer(visit.player());
        var current = saved.ownership();
        var items = current.possessions().receive(letter);
        if (!visit.player().acceptsCarriedSlots(current.possessions(), items)) {
            throw new IllegalArgumentException("Quest letter cannot be carried");
        }
        var next = new Player.Ownership(Math.incrementExact(current.snapshotVersion()), items);
        persistence.commitQuestDelivery(quests, null, visit.player(), next, saved.name());
        visit.player().publishOwnership(next);
    }

    /**
     * Persist inventory, original quest decision and reward grant as one versioned booking.
     * @param quests staged quest book
     * @param visit current admitted character
     * @param delivery original exact requested piece and confirmed ownership
     * @param awarded next version of the original reward ledger
     * @throws IOException if one of the checked snapshots cannot be committed together
     */
    void commitQuestDelivery(QuestBook quests, Visit visit, Delivery delivery, RewardBook awarded) throws IOException {
        var saved = delivery.saved();
        var owned = saved.ownership().possessions();
        var remained = owned.transferred(owned.carried().stream().filter(piece -> !piece.pieceId().equals(delivery.piece())).toList());
        var ownership = new Player.Ownership(Math.incrementExact(saved.ownership().snapshotVersion()), remained);
        persistence.commitQuestDelivery(quests, awarded, visit.player(),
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
     * @param name display name of the originally authorized carried piece
     */
    record Delivery(UUID piece, Player saved, String name) { }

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
     * @param encounterExperience one bounded bonus from defeated owned summons in this exact encounter
     * @param book authoritative private loot preferences for qualified owners
     * @param replacedMaterials private templates already governed by a staged delivery
     * @return detached original receipt and monetary changes
     * @throws IOException if an item template or beneficiary wallet is unavailable
     */
    private Payout prepareVictory(AreaId area, NpcDefeat defeat, Instant now, int encounterExperience,
                                          RewardBook book,
                                          Map<String, Set<String>> replacedMaterials) throws IOException {
        var awards = new ArrayList<Award>();
        int participants = defeat.contributors().size();
        Instant expires = now.plus(CLAIM_LIFETIME);
        var source = participants == 0 ? Optional.<NpcTemplate>empty() : rewardSource(defeat.template());
        var materials = source.isEmpty() ? List.<ItemTemplate>of() : rewardMaterials(source.orElseThrow());
        var policy = source.flatMap(NpcTemplate::loot);
        var copper = distributeCopper(defeat, policy.map(NpcLoot::copper).orElse(0));
        for (int i = 0; i < participants; i++) {
            var contributor = defeat.contributors().get(i);
            long extra = encounterExperience / participants + (i < encounterExperience % participants ? 1 : 0);
            long experience = experience(defeat.level(), participants, contributor) + extra;
            var replaced = replacedMaterials.getOrDefault(contributor.character(), java.util.Set.of());
            var ordinary = materials.stream().filter(material -> !replaced.contains(material.id())).toList();
            var floor = book.minimumQuality(contributor.character());
            var peers = defeat.firstCircle().contains(contributor.character()) ? defeat.firstCircle().stream()
                    .filter(owner -> !owner.equals(contributor.character())).map(book::minimumQuality).toList() : List.<Integer>of();
            awards.add(new Award(contributor.character(), experience, copper.amounts().getOrDefault(contributor.character(), 0L),
                    rollLoot(defeat.template(), ordinary, policy, contributor, floor, peers, expires)));
        }
        return new Payout(new VictoryReceipt(area, defeat, now, awards, copper.uncredited()), copper.wallets());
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
     * Resolve the current offline original source, tolerating a retired definition after an older save.
     * @param template confirmed enemy template address
     * @return checked definition, when still present
     * @throws IOException if the template is present but cannot be decoded
     */
    private Optional<NpcTemplate> rewardSource(String template) throws IOException {
        try {
            return Optional.of(persistence.load(template.replace(':', '/')));
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
    }

    /**
     * Resolve the definition's guaranteed personal material claims.
     * @param source original reusable NPC definition
     * @return checked material definitions
     * @throws IOException if any configured material is unavailable
     */
    private List<ItemTemplate> rewardMaterials(NpcTemplate source) throws IOException {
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
     * @param policy optional checked authored weighted reward policy
     * @param recipient original personal class and eligibility
     * @param floor minimum accepted optional grade
     * @param peerFloors private floors of original first-circle peers, empty for others
     * @param expires common exclusive deadline for the original claims
     * @return private claims with reserved identities
     * @throws IOException if a selected item template cannot be loaded
     */
    private List<LootClaim> rollLoot(String template, List<ItemTemplate> materials, Optional<NpcLoot> policy,
                                    NpcDefeat.Contributor recipient, int floor, List<Integer> peerFloors, Instant expires) throws IOException {
        var claims = new ArrayList<LootClaim>();
        materials.forEach(material -> claims.add(new LootClaim(new ItemPiece(material), Quality.MATERIAL, expires)));
        if (policy.isPresent()) {
            for (var source : policy.orElseThrow().sources()) {
                var rolled = source.roll(recipient.profession(), floor, peerFloors, rolls);
                if (rolled.isPresent()) {
                    var choice = rolled.orElseThrow();
                    var item = choice.verify(persistence.load(choice.template().replace(':', '/')));
                    claims.add(new LootClaim(new ItemPiece(item), Quality.valueOf(choice.grade().name()), expires));
                }
            }
            return List.copyOf(claims);
        }
        if (!"npc:ork-soldat".equals(template)) {
            return List.copyOf(claims);
        }
        if (rolls.nextInt(100) < 70) {
            claims.add(claim("item/flusskiesel", Quality.MATERIAL, expires));
        }
        int equipment = rolls.nextInt(100);
        if (equipment < 10 && floor <= de.jadventure.business.world.item.EquipmentValue.Quality.GREEN.ordinal()) {
            claims.add(claim("item/verstaerkter-schild", Quality.GREEN, expires));
        } else if (equipment >= 10 && equipment < 35 && floor <= de.jadventure.business.world.item.EquipmentValue.Quality.WHITE.ordinal()) {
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
     * @param copperBalance current exact wallet balance
     * @param minimumQuality confirmed owner's floor for optional equipment
     * @param moreClaims last successful batch hint while a claim is still open
     */
    public record Inbox(long experience, List<LootClaim> openClaims, long copperBalance, int minimumQuality,
                        Optional<Boolean> moreClaims) {
        /** Retain a read-only list of the owner's current offers. */
        public Inbox {
            openClaims = List.copyOf(openClaims);
        }
    }
}
