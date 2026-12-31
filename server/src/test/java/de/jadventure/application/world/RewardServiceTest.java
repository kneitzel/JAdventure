package de.jadventure.application.world;

import de.jadventure.application.world.CombatService.NpcTarget;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.item.EquipmentValue;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.ItemTemplate.Kind;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.item.PossessionReceipt.Action;
import de.jadventure.business.world.item.PossessionReceipt.Order;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions;
import de.jadventure.business.world.quest.QuestBook;
import de.jadventure.business.world.quest.QuestDefinition;
import de.jadventure.business.world.quest.QuestRun;
import de.jadventure.business.world.reward.LootBatch;
import de.jadventure.business.world.reward.LootClaim;
import de.jadventure.business.world.reward.NpcDefeat;
import de.jadventure.business.world.reward.NpcLoot;
import de.jadventure.business.world.reward.VictoryReceipt.Award;
import de.jadventure.business.world.trade.Wallet;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static de.jadventure.application.world.CombatService.Decision.ACCEPTED;
import static de.jadventure.business.world.combat.CombatActionId.ATTACK;
import static de.jadventure.business.world.combat.CombatActionId.PROVOKE;
import static de.jadventure.business.world.item.PossessionReceipt.Result.APPLIED;
import static de.jadventure.business.world.item.PossessionReceipt.Result.REJECTED;
import static de.jadventure.business.world.item.PossessionReceipt.Result.UNAVAILABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise durable victory booking and original personal claims through fixed-clock combat.
 *
 * <p>Check eligible contributions, circle timing and distinct participant state. The fixtures reload or lose
 * acknowledgements around victory and claim commits to detect duplicate grants.</p>
 */
class RewardServiceTest {
    /** Controlled time for the original booking. */
    private static final Instant NOW = Instant.parse("2026-01-03T10:00:00Z");
    /** Isolated disk snapshots reloaded by a fresh set of services. */
    @TempDir
    Path directory;
    /** File store with explicit pre- and post-commit failure injection. */
    private TestStore store;
    /** Snapshot loading, including ordinary persistence of an unconfirmed defeat. */
    private Persistence persistence;
    /** Independent area directory. */
    private WorldMaps worlds;
    /** Admission and exact location authority. */
    private PlayerVisits visits;
    /** Inventory operations through the same receipt history as reward collection. */
    private PossessionService possessions;
    /** Authoritative fixed-step combat. */
    private CombatService combat;
    /** Atomic defeat confirmation and claims. */
    private RewardService rewards;
    /** Number of rolls used by the controlled loot source. */
    private final AtomicInteger rolls = new AtomicInteger();

    /** Start a new runtime against the existing snapshots. */
    @BeforeEach
    void start() {
        store = new TestStore(directory);
        persistence = new Persistence(store);
        var objects = new ObjectManagement(persistence);
        worlds = new WorldMaps(objects);
        visits = new PlayerVisits(objects, worlds);
        possessions = new PossessionService(visits, persistence);
        combat = new CombatService(visits);
        rewards = new RewardService(visits, persistence, possessions, () -> {
            rolls.incrementAndGet();
            return 0L;
        });
    }

    /**
     * Two real hits defeat one NPC. The entire result is confirmed once and projected only to owners.
     * @throws Exception if a fixture, award or concurrent confirmation fails
     */
    @Test
    @Tag("JADV-229")
    @Tag("JADV-229/A")
    void booksOneRealVictoryForDistinctEligibleCharacters() throws Exception {
        var fight = defeatOrc();
        Visit observer = enter(player("Lina"), fight.area(), "observer");
        var source = fight.area().pendingVictory(fight.npc()).orElseThrow();
        assertEquals(2, source.contributors().size());
        assertEquals(30, source.contributors().stream().mapToLong(NpcDefeat.Contributor::effective).sum());
        assertEquals(0, fight.area().npcs().getFirst().health());
        assertEquals(0, rewards.inbox(observer, NOW).experience());

        var startTogether = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = threads.submit(() -> {
                startTogether.await();
                return rewards.confirm(fight.first(), fight.npc(), NOW).orElseThrow();
            });
            var second = threads.submit(() -> {
                startTogether.await();
                return rewards.confirm(fight.second(), fight.npc(), NOW).orElseThrow();
            });
            startTogether.countDown();
            Award one = first.get(5, TimeUnit.SECONDS);
            Award two = second.get(5, TimeUnit.SECONDS);
            assertEquals(3L, one.experience());
            assertEquals(3L, two.experience());
            assertEquals(2, one.claims().size());
            assertEquals(2, two.claims().size());
            assertNotEquals(one.claims().getFirst().name(), two.claims().getFirst().name());
        }
        assertEquals(4, rolls.get());
        assertTrue(rewards.confirm(observer, fight.npc(), NOW).isEmpty());
        assertTrue(rewards.inbox(observer, NOW).openClaims().isEmpty());
        assertEquals(3L, rewards.inbox(fight.first(), NOW).experience());
        assertTrue(fight.area().pendingVictories().isEmpty());
        Instance saved = persistence.load("instance/" + fight.area().instanceId());
        assertTrue(saved.pendingVictories().isEmpty());
        assertEquals(0, saved.npcs().getFirst().health());
    }

    /**
     * Restore a pending victory and include a disconnected contributor in the same booking.
     * @throws IOException if a real snapshot or claim cannot be read or written
     */
    @Test
    @Tag("JADV-229")
    @Tag("JADV-229/B")
    void restoresPendingDefeatAndReplaysOriginalClaimsAcrossProcesses() throws IOException {
        var fight = defeatOrc();
        persistence.save(fight.area());
        start();
        Visit resumed = restore("player/alva");
        var award = rewards.confirm(resumed, fight.npc(), NOW).orElseThrow();
        UUID piece = award.claims().getFirst().piece().pieceId();
        var order = claim(piece);
        var receipt = rewards.collect(resumed, order, NOW);
        assertEquals(APPLIED, receipt.result());

        start();
        resumed = restore("player/alva");
        Visit offlineRecipient = restore("player/beni");
        assertEquals(award.attributes(), rewards.confirm(resumed, fight.npc(), NOW.plusSeconds(5)).orElseThrow().attributes());
        assertEquals(receipt.attributes(), rewards.collect(resumed, order, NOW.plusSeconds(5)).attributes());
        assertEquals(List.of(piece), resumed.player().ownership().possessions().carried().stream().map(ItemPiece::pieceId).toList());
        assertEquals(3L, rewards.inbox(offlineRecipient, NOW).experience());
        assertEquals(2, rewards.inbox(offlineRecipient, NOW).openClaims().size());
        assertEquals(4, rolls.get());
    }

    /**
     * Retain a defeated area's pending state on failure and reconcile a committed confirmation whose reply was lost.
     * @throws IOException if the fixture or recovery probe fails
     */
    @Test
    @Tag("JADV-229")
    @Tag("JADV-229/C")
    void reconcilesAmbiguousVictoryAndClaimCommitResponses() throws IOException {
        var fight = defeatOrc();
        store.nextFailure = Failure.BEFORE;
        assertThrows(IOException.class, () -> rewards.confirm(fight.first(), fight.npc(), NOW));
        assertTrue(fight.area().pendingVictory(fight.npc()).isPresent());
        assertEquals(0, rewards.inbox(fight.first(), NOW).experience());

        store.nextFailure = Failure.AFTER;
        assertThrows(IOException.class, () -> rewards.confirm(fight.first(), fight.npc(), NOW));
        int bookedRolls = rolls.get();
        UUID piece = rewards.inbox(fight.first(), NOW).openClaims().getFirst().piece().pieceId();
        assertEquals(piece, rewards.confirm(fight.first(), fight.npc(), NOW.plusSeconds(1)).orElseThrow()
                .claims().getFirst().piece().pieceId());
        assertTrue(fight.area().pendingVictories().isEmpty());
        persistence.save(fight.area());
        assertEquals(bookedRolls, rolls.get());

        var order = claim(piece);
        store.nextFailure = Failure.BEFORE;
        assertThrows(IOException.class, () -> rewards.collect(fight.first(), order, NOW));
        assertTrue(fight.first().player().ownership().possessions().carried().isEmpty());
        assertTrue(rewards.inbox(fight.first(), NOW).openClaims().stream().anyMatch(claim -> claim.piece().pieceId().equals(piece)));
        store.nextFailure = Failure.AFTER;
        assertThrows(IOException.class, () -> rewards.collect(fight.first(), order, NOW));
        assertEquals(APPLIED, rewards.collect(fight.first(), order, NOW.plusSeconds(1)).result());
        assertEquals(UNAVAILABLE, rewards.collect(fight.first(), claim(piece), NOW.plusSeconds(1)).result());
        assertEquals(1, fight.first().player().ownership().possessions().carried().size());
    }

    /**
     * Hide foreign and expired claims, preserve a full-inventory claim, and fence a stale visit.
     * @throws IOException if a player snapshot or claim cannot be booked
     */
    @Test
    @Tag("JADV-229")
    @Tag("JADV-229/D")
    void protectsPrivateClaimsAndFullOrExpiredInventories() throws IOException {
        var fight = defeatOrc();
        var own = rewards.confirm(fight.first(), fight.npc(), NOW).orElseThrow().claims();
        var other = rewards.inbox(fight.second(), NOW).openClaims().getFirst().piece().pieceId();
        assertEquals(UNAVAILABLE, rewards.collect(fight.first(), claim(other), NOW).result());
        assertEquals(2, rewards.inbox(fight.second(), NOW).openClaims().size());

        var pieces = new ArrayList<ItemPiece>();
        for (int i = 0; i < Possessions.CARRY_SLOTS; i++) {
            pieces.add(new ItemPiece(new ItemTemplate("test-stone", "Test stone", Kind.MATERIAL, "1/20")));
        }
        Player full = new Player("Cato", new Inventory(List.copyOf(pieces)));
        Visit fullVisit = enter(full, fight.area(), "observer");
        // An isolated pending-defeat fixture covers capacity without altering ownership after admission.
        UUID extra = UUID.randomUUID();
        fight.area().recordDefeat(new NpcDefeat(extra, "npc:ork-soldat", 1,
                List.of(new NpcDefeat.Contributor(fullVisit.playerId(), 1, 1, 6))));
        var before = rewards.confirm(fullVisit, extra, NOW).orElseThrow().claims().getFirst();
        var blocked = claim(before.piece().pieceId());
        assertEquals(REJECTED, rewards.collect(fullVisit, blocked, NOW).result());
        assertEquals(2, rewards.inbox(fullVisit, NOW).openClaims().size());
        assertEquals(Possessions.CARRY_SLOTS, full.ownership().possessions().carried().size());
        var expire = NOW.plus(Duration.ofDays(7));
        assertEquals(UNAVAILABLE, rewards.collect(fight.first(), claim(own.getFirst().piece().pieceId()), expire).result());
        assertTrue(rewards.inbox(fight.first(), expire).openClaims().isEmpty());
        assertTrue(visits.leave(fullVisit));
        assertThrows(IllegalStateException.class, () -> rewards.collect(fullVisit, blocked, NOW));
    }

    /** Verify the final rounding and the denominator containing a zero-experience eligible player. */
    @Test
    @Tag("JADV-229")
    @Tag("JADV-229/E")
    void calculatesPersonalExperienceOnlyAfterSharedDistribution() {
        var levelOne = new NpcDefeat.Contributor("player:alva", 1, 1, 1);
        var noExperience = new NpcDefeat.Contributor("player:beni", 30, 30, 1);
        var circlePenalty = new NpcDefeat.Contributor("player:cato", 3, 13, 1);
        assertEquals(5, RewardService.experience(1, 1, levelOne));
        assertEquals(3, RewardService.experience(1, 2, levelOne));
        assertEquals(0, RewardService.experience(1, 2, noExperience));
        assertEquals(5, RewardService.experience(3, 2, circlePenalty));
    }

    /** Check eligibility at the exact shared-circle opening boundary. */
    @Test
    @Tag("JADV-229")
    @Tag("JADV-229/F")
    void creditsMembersOfAnOpenedCircleAndExcludesTheTwentiethStep() {
        var eligible = new RewardEligibility();
        eligible.credit("player:alva", "group-1", 2, 45, false);
        eligible.credit("player:alva", "group-1", 4, 45, true);
        eligible.credit("player:beni", null, 3, 64, true);
        eligible.credit("player:cato", null, 5, 65, true);
        eligible.credit("player:dena", "group-1", 2, 70, false);
        eligible.credit("player:ella", "group-2", 3, 71, false);
        assertEquals(List.of("player:alva", "player:beni", "player:dena"), eligible.recipients().stream()
                .map(NpcDefeat.Contributor::character).toList());
        assertEquals(List.of(4L, 3L, 2L), eligible.recipients().stream().map(NpcDefeat.Contributor::effective).toList());
    }

    /** Check original circle continuity, authorized proximity and explicitly open late dragon combat. */
    @Test
    @Tag("JADV-229/L")
    void sealsOnlyLawfulOriginalCirclesAndKeepsLateQuestWitnesses() {
        var eligible = new RewardEligibility();
        eligible.credit("player:alva", "first", 1, 0, true, 4, Profession.WARRIOR, false);
        eligible.credit("player:beni", "other", 2, 19, true, 2, Profession.MAGE, false);
        eligible.credit("player:cato", "late", 3, 20, true, 3, Profession.ROGUE, false);
        eligible.includeNearby("player:dena", "first", 2, Profession.PRIEST);
        eligible.includeNearby("player:ella", "late", 2, Profession.PRIEST);
        eligible.credit("player:fynn", "dragon-open", 1, 21, true, 1, Profession.PALADIN, true);
        eligible.forfeit("player:alva", true);
        eligible.includeNearby("player:alva", "first", 4, Profession.WARRIOR);
        assertEquals(List.of("player:dena"), eligible.firstCircleRecipients());
        assertEquals(List.of("player:beni", "player:dena", "player:fynn"), eligible.recipients().stream()
                .map(NpcDefeat.Contributor::character).toList());
        assertTrue(eligible.recipients().get(1).proximity());
        assertTrue(eligible.witnesses().contains("player:cato"));
        assertFalse(eligible.witnesses().contains("player:ella"));
    }

    /**
     * Show exact original copper, a persistent quest item, and one bounded batch across two lost acknowledgments.
     * @throws IOException if a local snapshot or original confirmation cannot be saved and recovered
     */
    @Test
    @Tag("JADV-229/L")
    @Tag("JADV-229/M")
    void preservesOriginalWeightedPayoutAndTenClaimBatchAcrossRestart() throws IOException {
        weightedOrc();
        var fight = defeatOrc();
        var areaId = fight.first().location().areaId();
        Instant occurred = fight.area().pendingVictory(fight.npc()).orElseThrow().occurredAt().orElseThrow();
        var quest = new QuestDefinition("fetch-proof", 1, new QuestDefinition.Text("Guard proof", "Find the proof.", "Return it."),
                "npc:ork-soldat", new QuestDefinition.Objective("npc:ork-soldat", areaId, 3, 1, 1),
                new QuestDefinition.Terms("guard-watch", 0, 0, 0, 300, false), "npc:ork-soldat",
                "item:required-proof", "", "", "", false);
        var questRun = UUID.randomUUID();
        var acceptance = new QuestRun.Receipt(UUID.randomUUID(), UUID.randomUUID(), questRun,
                QuestRun.Action.ACCEPT, occurred.minusSeconds(1), 0, 0, 0);
        persistence.commitQuest(new QuestBook(fight.second().playerId()).accept(quest, acceptance), null);
        rewards.minimumQuality(fight.second(), NpcLoot.DECLINE_ALL);
        persistence.save(fight.area());

        store.nextFailure = Failure.AFTER;
        assertThrows(IOException.class, () -> rewards.confirm(fight.first(), fight.npc(), NOW));
        int bookedRolls = rolls.get();
        start();
        var first = restore("player/alva");
        var second = restore("player/beni");
        var award = rewards.confirm(first, fight.npc(), NOW.plusSeconds(5)).orElseThrow();
        assertEquals(bookedRolls, rolls.get());
        assertEquals(3, award.copper());
        assertEquals(3, rewards.inbox(first, NOW).copperBalance());
        assertEquals(2, rewards.inbox(second, NOW).copperBalance());
        assertEquals(3, award.experience());
        assertEquals(List.of("item:green-spoil"), award.claims().stream().filter(claim -> claim.quality() == LootClaim.Quality.GREEN)
                .map(claim -> claim.piece().templateId()).toList());
        var questOnly = rewards.inbox(second, NOW.plus(Duration.ofDays(8))).openClaims();
        assertEquals(1, questOnly.size());
        assertTrue(questOnly.getFirst().permanent());
        assertEquals("item:required-proof", questOnly.getFirst().piece().templateId());

        UUID order = UUID.randomUUID();
        var ordered = award.claims().stream().map(claim -> claim.piece().pieceId()).toList();
        store.nextFailure = Failure.AFTER;
        assertThrows(IOException.class, () -> rewards.collectBatch(first, order, List.of(), NOW.plusSeconds(5)));
        start();
        var resumed = restore("player/alva");
        var other = restore("player/beni");
        var original = rewards.batchReceipt(resumed, order);
        assertEquals(ordered.subList(0, 10), original.claimed());
        assertTrue(original.more());
        assertEquals(original, rewards.collectBatch(resumed, order, List.of(), NOW.plusSeconds(6)));
        assertEquals(LootBatch.Status.UNAVAILABLE, rewards.batchReceipt(other, order).status());
        assertEquals(Optional.of(true), rewards.inbox(resumed, NOW.plusSeconds(6)).moreClaims());
        assertEquals(ordered.subList(10, ordered.size()), rewards.collectBatch(resumed, UUID.randomUUID(), List.of(),
                NOW.plusSeconds(6)).claimed());
        assertTrue(rewards.inbox(resumed, NOW.plusSeconds(6)).moreClaims().isEmpty());
        assertEquals(3, rewards.inbox(resumed, NOW.plusSeconds(6)).copperBalance());
        assertEquals(ordered, resumed.player().ownership().possessions().carried().stream().map(ItemPiece::pieceId).toList());
        var previousBook = store.load("reward/world");
        UUID unavailable = UUID.randomUUID();
        assertEquals(LootBatch.Status.UNAVAILABLE, rewards.collectBatch(resumed, unavailable, List.of(), NOW.plusSeconds(7)).status());
        assertEquals(previousBook, store.load("reward/world"));
    }

    /**
     * Redistribute copper from a full wallet without blocking another eligible fighter's original reward.
     * @throws IOException if the wallet, fight or original receipt cannot be confirmed
     */
    @Test
    @Tag("JADV-229/M")
    void fullWalletRetainsOriginalBalanceAndTheOtherRecipientGetsTheRemainingCopper() throws IOException {
        weightedOrc();
        var fight = defeatOrc();
        persistence.save(new Wallet("alva", Long.MAX_VALUE));
        var first = rewards.confirm(fight.first(), fight.npc(), NOW).orElseThrow();
        var other = rewards.confirm(fight.second(), fight.npc(), NOW).orElseThrow();
        assertEquals(0, first.copper());
        assertEquals(5, other.copper());
        assertEquals(Long.MAX_VALUE, rewards.inbox(fight.first(), NOW).copperBalance());
        assertEquals(5, rewards.inbox(fight.second(), NOW).copperBalance());
        assertTrue(first.experience() > 0 && other.experience() > 0);
    }

    /**
     * Exclude a permanently retired account participant before experience, copper and personal claims are divided.
     * @throws IOException if a real account snapshot or settlement cannot be read or written
     */
    @Test
    @Tag("JADV-229/L")
    void retiredAccountParticipantIsExcludedBeforeTheFinalSplit() throws IOException {
        weightedOrc();
        var retired = "hero-" + UUID.randomUUID();
        var fight = defeatOrc("Alva", retired);
        String owner = "player/" + retired;
        store.delegate.saveAll(java.util.Map.of(), java.util.Set.of(owner, "wallet/" + retired));
        var first = rewards.confirm(fight.first(), fight.npc(), NOW).orElseThrow();
        assertEquals(5, first.copper());
        assertEquals(5, first.experience());
        assertEquals(0, rewards.inbox(fight.second(), NOW).experience());
        assertTrue(rewards.inbox(fight.second(), NOW).openClaims().isEmpty());
        assertThrows(java.nio.file.NoSuchFileException.class, () -> store.load("wallet/" + retired));
    }

    /**
     * Turn in the permanent original from a confirmed late witness who earned no ordinary loot.
     * @throws IOException if a real combat phase, private collection or quest completion cannot be saved
     */
    @Test
    @Tag("JADV-229/L")
    void lateQuestOnlyWitnessTurnsInAnIndivisibleRequiredPiece() throws IOException {
        weightedOrc();
        String source = "npc/ork-soldat";
        var definition = new java.util.LinkedHashMap<>(store.load(source).values());
        definition.put("behavior", new AttributeMap(java.util.Map.of("id", "npc-behavior:patrol-guard",
                "parameters", new AttributeMap(java.util.Map.of("sight", 6)))));
        store.save(source, new AttributeMap(definition));
        var enemy = "npc:ork-soldat";
        var chunk = new Chunk(new ChunkPosition(0, 0), List.of("......", "......", "......", "......"));
        var map = new Map("late-witness", new Terrain(6, 4, List.of(chunk)), new Cell(1, 1), java.util.Map.of(),
                List.of(new NpcPlacement("guard", new Cell(3, 1), enemy)),
                java.util.Map.of("near", new Cell(3, 2)), List.of());
        persistence.save(map);
        var area = worlds.createInstance(map.id());
        var first = equip("Alva", area, "start");
        var late = equip("Beni", area, "near");
        var id = late.location().areaId();
        var quest = new QuestDefinition("fetch-proof", 1, new QuestDefinition.Text("Guard proof", "Find the proof.", "Return it."),
                enemy, new QuestDefinition.Objective(enemy, id, 3, 1, 1), new QuestDefinition.Terms("guard-watch", 0, 0, 0, 300, false),
                enemy, "item:required-proof", "", "", "", false);
        var runId = UUID.randomUUID();
        var acceptance = new QuestRun.Receipt(UUID.randomUUID(), UUID.randomUUID(), runId, QuestRun.Action.ACCEPT,
                NOW.minusSeconds(1), 0, 0, 0);
        persistence.commitQuest(new QuestBook(late.playerId()).accept(quest, acceptance), null);

        var guard = area.npcs().getFirst();
        var target = new NpcTarget(guard.npcId());
        areaStep(id, 0, NOW);
        assertEquals(ACCEPTED, combat.submit(first, new CombatService.Order(UUID.randomUUID(), ATTACK, target)).decision());
        long step = 1;
        while (step <= 8 && guard.health() == guard.maxHealth()) {
            areaStep(id, step, NOW.plusMillis(step * 50));
            step++;
        }
        assertTrue(guard.health() > 0 && guard.health() < guard.maxHealth());
        long firstHit = step - 1;
        while (step <= firstHit + 20) {
            areaStep(id, step, NOW.plusMillis(step * 50));
            step++;
        }
        guard.setHealth(1);
        assertEquals(ACCEPTED, combat.submit(late, new CombatService.Order(UUID.randomUUID(), ATTACK, target)).decision());
        long deadline = step + 6;
        while (guard.health() > 0 && step <= deadline) {
            areaStep(id, step, NOW.plusMillis(step * 50));
            step++;
        }
        assertEquals(0, guard.health());
        assertTrue(rewards.confirm(late, guard.npcId(), NOW.plusSeconds(2)).isEmpty());
        assertEquals(0, rewards.inbox(late, NOW.plusSeconds(2)).experience());
        var book = persistence.questBook(late.playerId());
        var run = book.run(runId).orElseThrow();
        assertTrue(run.ready());
        var required = rewards.inbox(late, NOW.plusSeconds(2)).openClaims().getFirst();
        assertTrue(required.permanent());
        assertEquals(java.math.BigInteger.ONE, required.piece().quantity());
        assertTrue(required.piece().stackSize().isEmpty());
        var decision = rewards.collectBatch(late, UUID.randomUUID(), List.of(required.piece().pieceId()), NOW.plusSeconds(2));
        assertEquals(LootBatch.Status.APPLIED, decision.status());
        assertEquals(REJECTED, possessions.submit(late,
                new Order(UUID.randomUUID(), Action.DESTROY, required.piece().pieceId()), NOW.plusSeconds(2)).result());
        var delivery = rewards.questDelivery(late, run, NOW.plusSeconds(3)).orElseThrow();
        assertEquals(required.piece().pieceId(), delivery.piece());
        var completion = new QuestRun.Receipt(runId, UUID.randomUUID(), runId, QuestRun.Action.COMPLETE,
                NOW.plusSeconds(3), 0, 0, 0);
        assertTrue(rewards.questItem(late.playerId(), completion.order()).isEmpty());
        var prize = new ItemPiece(new ItemTemplate("delivery-prize", "Delivery prize", Kind.SWORD, ""));
        rewards.completeQuestReward(book.close(completion), late, completion.order(), 0, delivery, prize, completion.at());
        assertEquals(QuestRun.Phase.COMPLETED, persistence.questBook(late.playerId()).run(runId).orElseThrow().phase(completion.at()));
        assertTrue(late.player().ownership().possessions().carried().isEmpty());
        assertEquals(prize.pieceId(), rewards.questItem(late.playerId(), completion.order()).orElseThrow());
    }

    /**
     * Store one authored payout with a rated original sword, eleven distinct materials and a quest-only proof.
     * @throws IOException if a supporting fixture definition cannot be written
     */
    private void weightedOrc() throws IOException {
        var grade = EquipmentValue.Quality.GREEN;
        var rating = new EquipmentValue("item:green-spoil", 1, EquipmentValue.Slot.MAIN_HAND, grade, 3,
                BigDecimal.valueOf(6), java.util.Map.of("PRIMARY", BigDecimal.valueOf(6)));
        store.save("item/green-spoil", AttributeMap.of(ItemTemplate.class, java.util.Map.of("key", "green-spoil",
                "name", "Green spoil", "kind", "SWORD", "initialRating", rating.attributes())));
        var grades = new EnumMap<EquipmentValue.Quality, Integer>(EquipmentValue.Quality.class);
        for (var entry : EquipmentValue.Quality.values()) {
            grades.put(entry, entry == grade ? NpcLoot.MARKS : 0);
        }
        var rule = new NpcLoot(5, false, 0, List.of(new NpcLoot.Source("gear", 0, grades,
                List.of(new NpcLoot.Choice(grade, "item:green-spoil", Set.of(), 1)))),
                List.of(new NpcLoot.Required("fetch-proof", "item:required-proof")));
        var materials = new ArrayList<String>();
        for (int i = 0; i < 11; i++) {
            var material = new ItemTemplate("weighted-spoil-" + i, "Spoil " + i, Kind.MATERIAL, "1/20");
            persistence.save(material);
            materials.add(material.id());
        }
        persistence.save(new ItemTemplate("required-proof", "Required proof", Kind.MATERIAL, "3/20"));
        store.save("npc/ork-soldat", AttributeMap.of(NpcTemplate.class, java.util.Map.of("name", "Trial orc",
                "key", "ork-soldat", "maxHealth", 20, "rewardMaterials", materials, "loot", rule.attributes())));
    }

    /**
     * Let the normal area clock confirm older pending rewards even after restart with an empty area.
     * @throws IOException if a test area or a reward cannot be stored
     */
    @Test
    @Tag("JADV-229")
    @Tag("JADV-229/G")
    void settlesPendingRewardsInAnEmptyReopenedArea() throws IOException {
        var fight = defeatOrc();
        persistence.save(fight.area());
        var id = new AreaId("instance:" + fight.area().instanceId());
        start();
        combat = new CombatService(visits, rewards);
        assertThrows(IllegalArgumentException.class, () -> areaStep(id, 0, Instant.MAX.minus(Duration.ofDays(6))));
        store.nextFailure = Failure.BEFORE;
        assertThrows(IOException.class, () -> areaStep(id, 0, NOW));
        areaStep(id, 1, NOW);
        Instance saved = persistence.load("instance/" + fight.area().instanceId());
        assertTrue(saved.pendingVictories().isEmpty());
        Visit offlineRecipient = restore("player/alva");
        assertEquals(3L, rewards.inbox(offlineRecipient, NOW).experience());
        assertEquals(2, rewards.inbox(offlineRecipient, NOW).openClaims().size());
    }

    /**
     * Credit an actually resolved provocation as a hostile contribution before the first damage lands.
     * @throws IOException if an area, equipment or reward cannot be stored
     */
    @Test
    @Tag("JADV-229")
    @Tag("JADV-229/H")
    void effectiveProvocationEarnsAnAwardThroughTheAuthoritativeStep() throws IOException {
        combat = new CombatService(visits, rewards);
        var area = guardArea("provocation", 10);
        var id = new AreaId("instance:" + area.instanceId());
        var npc = area.npcs().getFirst();
        Visit defender = enter(player("Nell"), area, "near");
        Visit fighter = equip("Tia", area, "start");
        areaStep(id, 0, NOW);
        assertEquals(ACCEPTED, combat.submit(defender, new CombatService.Order(UUID.randomUUID(), PROVOKE,
                new NpcTarget(npc.npcId()))).decision());
        assertEquals(0, rewards.inbox(defender, NOW).experience());
        var provoked = areaStep(id, 1, NOW);
        assertEquals(List.of(CombatService.ContributionKind.PROVOCATION), provoked.contributions().stream()
                .map(CombatService.NpcContribution::kind).toList());
        assertEquals(defender.playerId(), provoked.contributions().getFirst().playerId());
        assertEquals(10, npc.health());
        assertEquals(ACCEPTED, combat.submit(fighter, new CombatService.Order(UUID.randomUUID(), ATTACK,
                new NpcTarget(npc.npcId()))).decision());
        areaStep(id, 2, NOW);
        assertEquals(npc.npcId(), areaStep(id, 3, NOW).defeated().getFirst().id());
        assertTrue(area.pendingVictories().isEmpty());
        assertEquals(3, rewards.inbox(defender, NOW).experience());
        assertEquals(3, rewards.inbox(fighter, NOW).experience());
    }

    /**
     * Reset an unfinished encounter on actual total target loss before another player defeats that same NPC.
     * @throws IOException if an area, actor or reward cannot be stored
     */
    @Test
    @Tag("JADV-229")
    @Tag("JADV-229/I")
    void closesAnOldAttemptWhenTheSameGuardReturnsHome() throws IOException {
        combat = new CombatService(visits, rewards);
        var area = guardArea("second-attempt", 18);
        var id = new AreaId("instance:" + area.instanceId());
        var npc = area.npcs().getFirst();
        var target = new NpcTarget(npc.npcId());
        Player departing = player("Ora");
        Visit first = enter(departing, area, "near");
        areaStep(id, 0, NOW);
        assertEquals(ACCEPTED, combat.submit(first, new CombatService.Order(UUID.randomUUID(), ATTACK, target)).decision());
        areaStep(id, 1, NOW);
        areaStep(id, 2, NOW);
        assertEquals(12, npc.health());
        assertTrue(visits.leave(first));
        areaStep(id, 3, NOW);
        assertEquals(18, npc.health());
        areaStep(id, 24, NOW);

        Visit winner = equip("Sia", area, "near");
        areaStep(id, 25, NOW);
        assertEquals(ACCEPTED, combat.submit(winner, new CombatService.Order(UUID.randomUUID(), ATTACK, target)).decision());
        areaStep(id, 26, NOW);
        areaStep(id, 27, NOW);
        var next = combat.submit(winner, new CombatService.Order(UUID.randomUUID(), ATTACK, target));
        assertEquals(ACCEPTED, next.decision());
        assertEquals(30, next.dueStep());
        areaStep(id, 28, NOW);
        areaStep(id, 29, NOW);
        areaStep(id, 30, NOW);
        assertEquals(0, npc.health());
        assertEquals(5, rewards.inbox(winner, NOW).experience());
        assertEquals(0, rewards.inbox(enter(departing, area, "observer"), NOW).experience());
    }

    /**
     * Build a placed registered guard without requiring a third-party fixture.
     * @param key map and template names used in the test store
     * @param health original guard health
     * @return active instance with its registered guard
     * @throws IOException if a definition cannot be persisted or opened
     */
    private Instance guardArea(String key, int health) throws IOException {
        var behavior = new AttributeMap(java.util.Map.of("id", "npc-behavior:patrol-guard", "parameters",
                new AttributeMap(java.util.Map.of("sight", 6, "interval", 1))));
        store.save("npc/" + key, AttributeMap.of(NpcTemplate.class, java.util.Map.of("name", key, "key", key,
                "maxHealth", health, "behavior", behavior)));
        var chunk = new Chunk(new ChunkPosition(0, 0), List.of("......", "......", "......", "......"));
        var map = new Map(key, new Terrain(6, 4, List.of(chunk)), new Cell(1, 1), java.util.Map.of(),
                List.of(new NpcPlacement("guard", new Cell(3, 1), "npc:" + key)),
                java.util.Map.of("near", new Cell(3, 2), "observer", new Cell(5, 3)), List.of());
        persistence.save(map);
        return worlds.createInstance(map.id());
    }

    /**
     * Drive the public authenticated-area executor including post-step award settlement.
     * @param id the simulation area
     * @param step controlled logical step
     * @param now controlled wall time
     * @return confirmed simulation events
     * @throws IOException if the area cannot be opened or pending rewards cannot commit
     */
    private CombatService.SimulationStep areaStep(AreaId id, long step, Instant now) throws IOException {
        return combat.advance(id, step, now, java.util.Map.of());
    }

    /**
     * Submit two lawful attacks that reduce a real placed orc to zero health.
     * @return the defeated area's exact participants, still admitted
     * @throws IOException if the area or equipment cannot be stored
     */
    private Fight defeatOrc() throws IOException {
        return defeatOrc("Alva", "Beni");
    }

    /**
     * Defeat the original fixture orc with two exact named identities.
     * @param firstName first authorized character
     * @param secondName second authorized character
     * @return the defeated area and both current visits
     * @throws IOException if the fixture or a participant cannot be restored
     */
    private Fight defeatOrc(String firstName, String secondName) throws IOException {
        var chunk = new Chunk(new ChunkPosition(0, 0), List.of("......", "......", "......", "......"));
        var map = new Map("siegesprobe", new Terrain(6, 4, List.of(chunk)), new Cell(1, 1), java.util.Map.of(),
                List.of(new NpcPlacement("guard", new Cell(3, 1), "npc:ork-soldat")),
                java.util.Map.of("near", new Cell(3, 2), "observer", new Cell(5, 3)), List.of());
        persistence.save(map);
        Instance area = worlds.createInstance(map.id());
        Visit first = equip(firstName, area, "start");
        Visit second = equip(secondName, area, "near");
        var npc = area.npcs().getFirst().npcId();
        combat.advance(first, 0);
        for (Visit participant : List.of(first, second)) {
            var order = new CombatService.Order(UUID.randomUUID(), ATTACK, new NpcTarget(npc));
            assertEquals(ACCEPTED, combat.submit(participant, order).decision());
        }
        combat.advance(first, 1);
        assertEquals(2, combat.advance(first, 2).size());
        return new Fight(area, npc, first, second);
    }

    /**
     * Admit a player with one confirmed two-handed piece in their hands.
     * @param name test character display name
     * @param area active exercise instance
     * @param entry named safe cell near the enemy
     * @return active visit
     * @throws IOException if a snapshot cannot be read or committed
     */
    private Visit equip(String name, Instance area, String entry) throws IOException {
        var weapon = new ItemPiece(new ItemTemplate("test-weapon", "Test weapon", Kind.TWO_HANDED, ""));
        Visit visit = enter(new Player(name, new Inventory(List.of(weapon))), area, entry);
        var order = new Order(UUID.randomUUID(), Action.EQUIP, weapon.pieceId());
        assertEquals(APPLIED, possessions.submit(visit, order, NOW).result());
        return visit;
    }

    /**
     * Admit a character to an exact active instance.
     * @param character fixture player
     * @param area selected instance
     * @param entry named starting cell
     * @return active visit
     * @throws IOException if a required snapshot is unavailable
     */
    private Visit enter(Player character, Instance area, String entry) throws IOException {
        return visits.enter(character, new AreaId("instance:" + area.instanceId()), entry);
    }

    /**
     * Restore a character through the new runtime and its saved location.
     * @param address stored player address
     * @return new active visit
     * @throws IOException if restoration fails
     */
    private Visit restore(String address) throws IOException {
        Player player = persistence.load(address);
        return visits.restore(player);
    }

    /**
     * Create a new claim command for the exact offered piece.
     * @param piece reserved item UUID
     * @return distinct collection order
     */
    private static Order claim(UUID piece) {
        return new PossessionReceipt.Order(UUID.randomUUID(), Action.CLAIM, piece);
    }

    /**
     * Create a spectator with no inventory.
     * @param name spectator name
     * @return independent character
     */
    private static Player player(String name) {
        return new Player(name, new Inventory(List.of()));
    }

    /**
     * An actual completed contest through the production combat engine.
     * @param area area that witnessed the defeat
     * @param npc defeated exemplar UUID
     * @param first first eligible fighter
     * @param second second eligible fighter
     */
    private record Fight(Instance area, UUID npc, Visit first, Visit second) { }

    /** Timing of an injected atomic store failure. */
    private enum Failure {
        /** Refuse the initial write before it reaches the backing store. */
        BEFORE,
        /** Write the result and then lose the acknowledgement. */
        AFTER
    }

    /** Simulate a failed write or a lost acknowledgement with the real persistent batch. */
    private static final class TestStore implements Store {
        /** Unmodified persistent JSON implementation. */
        private final JsonAttributeStore delegate;
        /** One-shot fault to apply to the next atomic save. */
        private Failure nextFailure;

        /** @param directory isolated snapshot directory */
        private TestStore(Path directory) {
            delegate = new JsonAttributeStore(directory);
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            delegate.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            return delegate.load(id);
        }

        /** {@inheritDoc} */
        @Override
        public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            Failure failure = nextFailure;
            nextFailure = null;
            if (failure == Failure.BEFORE) {
                throw new IOException("Injected pre-commit failure");
            }
            delegate.saveAll(snapshots);
            if (failure == Failure.AFTER) {
                throw new IOException("Injected lost acknowledgement");
            }
        }
    }
}
