package de.jadventure.application.world;

import de.jadventure.application.world.PersonalViews.Session;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.NpcHabitat;
import de.jadventure.business.world.area.NpcHabitat.Respawn;
import de.jadventure.business.world.area.NpcHabitat.RespawnKind;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.dungeon.BossEncounter;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.quest.QuestCatalog;
import de.jadventure.business.world.quest.QuestBook;
import de.jadventure.business.world.quest.QuestDefinition;
import de.jadventure.business.world.quest.VisitorCondition.Membership;
import de.jadventure.business.world.reward.NpcDefeat;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.QuestExchange;
import de.jadventure.facade.game.client.protocol.QuestExchange.Choice;
import de.jadventure.facade.game.client.protocol.QuestExchange.Command;
import de.jadventure.facade.game.client.protocol.QuestOffer;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise dialogue, witnessing and persistence through authorized personal views.
 *
 * <p>Test original quest proof and completion after uncertainty in the store reply. The cases also check event windows,
 * faction limits and privacy of identifications and remembered coordinates.</p>
 */
class QuestServiceTest {
    /** Controlled authoritative test clock. */
    private static final Instant NOW = Instant.parse("2026-01-03T11:00:00Z");
    /** Shared exercise zone known to both characters. */
    private static final AreaId SQUARE = new AreaId("zone:quest-square");
    /** Stable key for the authored assignment. */
    private static final String QUEST = "watch-the-trail";
    /** Disposable snapshots for the complete exercise. */
    @TempDir
    Path directory;
    /** Real store with injectable lost acknowledgment. */
    private FaultStore store;
    /** Current authoritative runtime. */
    private World world;
    /** Both independently authorized recipients. */
    private Actor first;
    /** Second recipient has the same speaker within range. */
    private Actor second;
    /** Original defeated exemplar used for exact personal credit. */
    private UUID supplier;

    /**
     * Build a fresh authored exercise with a living speaker and a nearby one-hit opponent.
     * @throws IOException if a test definition cannot be saved or opened
     */
    @BeforeEach
    void prepare() throws IOException {
        store = new FaultStore(new JsonAttributeStore(directory));
        world = world();
        world.persistence().save(new NpcTemplate("trail-speaker", "Trail Keeper", 30));
        world.persistence().save(new NpcTemplate("trail-source", "Thorn Beast", 10));
        var open = ".".repeat(32);
        var wall = ".".repeat(15) + "#" + ".".repeat(16);
        var chunk = new Chunk(new ChunkPosition(0, 0), List.of(open, wall, wall, wall));
        var map = new Map("quest-square", new Terrain(32, 4, List.of(chunk)), new Cell(1, 1), java.util.Map.of(),
                List.of(new NpcPlacement("keeper", new Cell(2, 1), "npc:trail-speaker"),
                        new NpcPlacement("supplier", new Cell(1, 2), "npc:trail-source")),
                java.util.Map.of("other", new Cell(2, 2)), List.of(), List.of(), List.of(),
                java.util.Map.of("chest", new Cell(1, 1)));
        world.persistence().save(map);
        var zone = world.maps().openZone(map.id());
        world.persistence().save(zone);
        supplier = zone.npcs().stream().filter(npc -> npc.templateId().equals("npc:trail-source")).findFirst().orElseThrow().npcId();
        world.persistence().save(new QuestCatalog(List.of(definition(1, "Watch the trail", 120, SQUARE))));
        var weapon = new ItemPiece(new ItemTemplate("test-staff", "Test staff", ItemTemplate.Kind.TWO_HANDED, ""));
        Player ready = new Player("Alva", new Inventory(List.of(weapon)));
        Visit alva = world.visits().enter(ready, SQUARE, "start");
        world.possessions().submit(alva, new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.EQUIP,
                weapon.pieceId()), NOW);
        first = observe(world, alva);
        second = observe(world, world.visits().enter(new Player("Beni", new Inventory(List.of())), SQUARE, "other"));
    }

    /**
     * Use the same membership facts for offered options, previews and original confirmations.
     * A change that still meets the threshold nevertheless invalidates the previously shown quote.
     * @throws IOException if a test definition or personal book cannot be saved
     */
    @Test
    @Tag("JADV-236")
    void requiresANewDialoguePreviewWhenTheOriginalMembershipFactsChange() throws IOException {
        var terms = new QuestDefinition.Terms("trail-watch", 0, 12, 40, 120, true, 3, Membership.MEMBER);
        var open = new QuestDefinition(QUEST, 2, new QuestDefinition.Text("Watch the trail", "Watch the trail.", "Help the keeper."),
                "npc:trail-speaker", new QuestDefinition.Objective("npc:trail-source", SQUARE, 29, 1, 1), terms);
        world.persistence().save(new QuestCatalog(List.of(open)));
        assertTrue(talk(first, NOW).getQuest().getOptionsList().isEmpty());
        var book = world.persistence().questBook(first.visit().playerId());
        world.persistence().commitQuest(book.withMembership("trail-watch", 3), null);
        var preview = acceptPreview(first, NOW);
        var confirmed = world.persistence().questBook(first.visit().playerId());
        world.persistence().commitQuest(confirmed.withMembership("trail-watch", 4), null);
        assertThrows(IllegalArgumentException.class, () -> confirm(first, preview, NOW, UUID.randomUUID()));
        assertTrue(talk(second, NOW).getQuest().getOptionsList().isEmpty());
        var accepted = confirm(first, acceptPreview(first, NOW), NOW, UUID.randomUUID()).getQuest().getDecision();
        assertEquals(Choice.ACCEPT, accepted.getChoice());
        assertEquals(0, accepted.getReputationAfter());
    }

    /**
     * Bind two different issued letters to their own runs and require the exclusive partial-delivery deadline.
     * @throws IOException if a confirmed item or quest snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-236/G")
    void booksOnlyTheCurrentOriginalPieceAndRecoversItsReceiptAtTheExclusiveDeadline() throws IOException {
        installStagedDefinition();
        var own = confirm(first, acceptPreview(first, NOW), NOW, UUID.randomUUID()).getQuest().getDecision();
        var other = confirm(second, acceptPreview(second, NOW), NOW, UUID.randomUUID()).getQuest().getDecision();
        UUID letter = UUID.fromString(own.getStagePiece());
        UUID unrelated = UUID.fromString(other.getStagePiece());
        assertFalse(letter.equals(unrelated));
        assertTrue(first.visit().player().ownership().possessions().carried().stream().anyMatch(piece -> piece.pieceId().equals(letter)
                && piece.stackSize().isEmpty() && piece.quantity().intValueExact() == 1));
        assertFalse(QuestCustody.protectedPieces(world.persistence(), second.visit().playerId(), NOW).contains(letter));
        assertTrue(QuestCustody.protectedPieces(world.persistence(), first.visit().playerId(), NOW).contains(letter));
        assertEquals(0, world.persistence().questBook(first.visit().playerId()).prove(supplier, "npc:trail-source",
                SQUARE, NOW.plusSeconds(1)).run(UUID.fromString(own.getRun())).orElseThrow().proofs().size());

        Instant deadline = NOW.plusSeconds(120);
        Instant justBefore = deadline.minusNanos(1);
        talk(first, justBefore);
        var delivery = request(first, justBefore, preview(Choice.DELIVER).setSpeaker(first.speaker())
                .setRun(own.getRun())).getQuest().getOffer();
        assertEquals(letter.toString(), delivery.getStagePiece());
        talk(second, justBefore);
        var otherDelivery = request(second, justBefore, preview(Choice.DELIVER).setSpeaker(second.speaker())
                .setRun(other.getRun())).getQuest().getOffer();
        assertEquals(unrelated.toString(), otherDelivery.getStagePiece());
        assertThrows(IllegalArgumentException.class, () -> confirm(second, delivery, justBefore, UUID.randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> confirm(second, otherDelivery, deadline, UUID.randomUUID()));

        UUID order = UUID.randomUUID();
        store.loseNext = true;
        assertThrows(IOException.class, () -> confirm(first, delivery, justBefore, order));
        var restoredBook = world.persistence().questBook(first.visit().playerId());
        var acceptedRun = restoredBook.run(UUID.fromString(own.getRun())).orElseThrow();
        assertEquals(1, acceptedRun.deliveries().size());
        assertFalse(acceptedRun.letterPending());
        assertEquals(letter, acceptedRun.deliveries().getFirst().piece().orElseThrow());
        var original = request(first, deadline, QuestExchange.newBuilder().setCommand(Command.RECEIPT).setOrder(order.toString()))
                .getQuest().getDecision();
        assertEquals(letter.toString(), original.getStagePiece());
        assertEquals(Choice.DELIVER, original.getChoice());
        assertEquals(0, original.getExperience());
        assertFalse(first.visit().player().ownership().possessions().carried().stream().anyMatch(piece -> piece.pieceId().equals(letter)));
        assertTrue(second.visit().player().ownership().possessions().carried().stream().anyMatch(piece -> piece.pieceId().equals(unrelated)));
        assertFalse(QuestCustody.protectedPieces(world.persistence(), second.visit().playerId(), deadline).contains(unrelated));
        assertThrows(IllegalArgumentException.class, () -> request(second, deadline,
                QuestExchange.newBuilder().setCommand(Command.RECEIPT).setOrder(order.toString())));
    }

    /**
     * Allocate two exact originals to a late witness, count the stored piece against the quota, and keep the
     * independent supplier and recipient marks while one exact carried item can already be delivered.
     * @throws IOException if a confirmed item or quest snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-236/G")
    void reservesMandatoryMaterialForTheRunIndependentlyOfOrdinaryLootAndStorage() throws IOException {
        installStagedDefinition();
        var own = confirm(first, acceptPreview(first, NOW), NOW, UUID.randomUUID()).getQuest().getDecision();
        talk(first, NOW);
        confirm(first, request(first, NOW, preview(Choice.DELIVER).setSpeaker(first.speaker()).setRun(own.getRun()))
                .getQuest().getOffer(), NOW, UUID.randomUUID());
        Instant firstWin = NOW.plusSeconds(1);
        materialVictory(firstWin);
        assertTrue(run(first, Command.JOURNAL, firstWin).getQuest().getSuppliersList().contains(first.supplier()));
        assertFalse(run(second, Command.JOURNAL, firstWin).getQuest().getSuppliersList().contains(second.supplier()));
        var single = world.rewards().inbox(first.visit(), firstWin).openClaims().getFirst().piece();
        assertTrue(single.stackSize().isEmpty());
        assertEquals(1, single.quantity().intValueExact());
        var claim = single.pieceId();
        assertEquals(0, world.rewards().inbox(first.visit(), firstWin).experience());
        var collect = new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.CLAIM, claim);
        assertEquals(PossessionReceipt.Result.APPLIED, world.rewards().collect(first.visit(), collect, firstWin).result());
        var marks = run(first, Command.JOURNAL, firstWin).getQuest().getSuppliersList();
        assertTrue(marks.contains(first.supplier()) && marks.contains(first.speaker()));
        assertEquals(PossessionReceipt.Result.APPLIED, world.possessions().submit(first.visit(),
                new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.STORE, claim), firstWin).result());
        talk(first, firstWin);
        assertThrows(IllegalArgumentException.class, () -> request(first, firstWin,
                preview(Choice.DELIVER).setSpeaker(first.speaker()).setRun(own.getRun())));

        Instant secondWin = NOW.plusSeconds(2);
        materialVictory(secondWin);
        materialVictory(NOW.plusSeconds(3));
        var pending = world.rewards().inbox(first.visit(), secondWin).openClaims();
        assertEquals(1, pending.size());
        UUID next = pending.getFirst().piece().pieceId();
        assertEquals(PossessionReceipt.Result.APPLIED, world.rewards().collect(first.visit(),
                new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.CLAIM, next), secondWin).result());
        assertFalse(run(first, Command.JOURNAL, secondWin).getQuest().getSuppliersList().contains(first.supplier()));
        var firstPart = request(first, secondWin, preview(Choice.DELIVER).setSpeaker(first.speaker()).setRun(own.getRun()))
                .getQuest().getOffer();
        assertEquals(next.toString(), firstPart.getStagePiece());
        confirm(first, firstPart, secondWin, UUID.randomUUID());
        assertEquals(PossessionReceipt.Result.APPLIED, world.possessions().submit(first.visit(),
                new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.RETRIEVE, claim), secondWin).result());
        var lastPart = request(first, secondWin, preview(Choice.DELIVER).setSpeaker(first.speaker()).setRun(own.getRun()))
                .getQuest().getOffer();
        assertEquals(claim.toString(), lastPart.getStagePiece());
        confirm(first, lastPart, secondWin, UUID.randomUUID());
        var complete = request(first, secondWin, preview(Choice.COMPLETE).setSpeaker(first.speaker()).setRun(own.getRun()))
                .getQuest().getOffer();
        assertEquals("npc:trail-speaker", confirm(first, complete, secondWin, UUID.randomUUID()).getQuest().getDecision().getRecipient());
    }

    /**
     * Complete an older accepted run using its original ordinary claim after the staged revision is published.
     * @throws IOException if a confirmed item or quest snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-236/G")
    void preservesAnUnfilledOriginalDeliveryFromBeforeTheStagedEdition() throws IOException {
        world.persistence().save(new ItemTemplate("test-grain", "Collected grain", ItemTemplate.Kind.MATERIAL, ""));
        var original = new java.util.LinkedHashMap<>(definition(1, "Deliver the grain", 120, SQUARE).attributes().values());
        original.put("delivery", "item:test-grain");
        var old = world.persistence().restoreDetached(new AttributeMap(original), QuestDefinition.class);
        world.persistence().save(new QuestCatalog(List.of(old)));
        var accepted = confirm(first, acceptPreview(first, NOW), NOW, UUID.randomUUID()).getQuest().getDecision();
        installStagedDefinition();
        store.save("npc/trail-source", AttributeMap.of(NpcTemplate.class, java.util.Map.of(
                "name", "Thorn Beast", "key", "trail-source", "maxHealth", 10, "rewardMaterials", List.of("item:test-grain"))));
        Instant after = NOW.plusSeconds(1);
        var zone = world.maps().openZone("map:quest-square");
        var defeated = UUID.randomUUID();
        zone.recordDefeat(new NpcDefeat(defeated, "npc:trail-source", 1, List.of(
                new NpcDefeat.Contributor(first.visit().playerId(), 1, 1, 1)), Optional.of(after)));
        assertTrue(world.rewards().confirm(first.visit(), defeated, after).isPresent());
        var claim = world.rewards().inbox(first.visit(), after).openClaims().getFirst().piece().pieceId();
        assertEquals(PossessionReceipt.Result.APPLIED, world.rewards().collect(first.visit(),
                new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.CLAIM, claim), after).result());
        talk(first, after);
        var offer = request(first, after, preview(Choice.COMPLETE).setSpeaker(first.speaker()).setRun(accepted.getRun())).getQuest().getOffer();
        assertEquals(1, offer.getRevision());
        var result = confirm(first, offer, after, UUID.randomUUID()).getQuest().getDecision();
        assertEquals(40, result.getExperience());
        assertTrue(result.getRecipient().isEmpty());
        assertFalse(first.visit().player().ownership().possessions().carried().stream().anyMatch(piece -> piece.pieceId().equals(claim)));
    }

    /**
     * Personally identified temporary bodies remain visible but cannot impersonate an authored supplier or contact.
     * @throws IOException if the test visit or authorized quest cannot be read or written
     */
    @Test
    @Tag("JADV-227/U")
    void ignoresVisibleSummonsOfTheSameTemplateForGuidanceAndConversation() throws IOException {
        var instance = world.maps().createInstance("map:quest-square");
        var area = new AreaId("instance:" + instance.instanceId());
        var attempt = UUID.randomUUID();
        var speaker = new BossEncounter.Summon("false-keeper", "npc:trail-speaker", new Cell(1, 0), "", 0, 0);
        var supplier = new BossEncounter.Summon("false-source", "npc:trail-source", new Cell(0, 1), "", 0, 0);
        instance.stageSummons(List.of(Npc.atSummon(world.persistence().load("npc/trail-speaker"), speaker,
                        attempt, UUID.randomUUID(), 1),
                Npc.atSummon(world.persistence().load("npc/trail-source"), supplier, attempt, UUID.randomUUID(), 1)), Set.of());
        world.persistence().save(new QuestCatalog(List.of(definition(2, "Watch the real trail", 120, area))));
        var visit = world.visits().enter(new Player("Caro", new Inventory(List.of())), area, "start");
        var session = world.views().open(visit);
        var frame = world.views().frame(session, 0, true);
        long speakerRef = roleAt(frame, 2, 1);
        long supplierRef = roleAt(frame, 1, 2);
        long falseSpeaker = roleAt(frame, 1, 0);
        long falseSupplier = roleAt(frame, 0, 1);
        assertTrue(speakerRef > 0 && supplierRef > 0 && falseSpeaker > 0 && falseSupplier > 0);
        var exact = new Actor(visit, session, speakerRef, supplierRef);
        assertThrows(IllegalArgumentException.class, () -> request(exact, NOW,
                QuestExchange.newBuilder().setCommand(Command.TALK).setSpeaker(falseSpeaker)));
        confirm(exact, acceptPreview(exact, NOW), NOW, UUID.randomUUID());
        assertEquals(List.of(supplierRef), run(exact, Command.JOURNAL, NOW).getQuest().getSuppliersList());
    }

    /**
     * Resolve an actor at its exact confirmed cell in the scenario.
     * @param frame current personal actor slice
     * @param east cell east coordinate
     * @param north cell north coordinate
     * @return exact released reference
     */
    private static long roleAt(Play frame, int east, int north) {
        return frame.getActorsList().stream().filter(actor -> actor.getX() == east + .5 && actor.getY() == north + .5)
                .findFirst().orElseThrow().getReference();
    }

    /**
     * Register a real scoped victory with an ordinary participant and an independently eligible late witness.
     * @param occurred original authoritative occurrence time
     * @throws IOException if the original result cannot be booked
     */
    private void materialVictory(Instant occurred) throws IOException {
        var zone = world.maps().openZone("map:quest-square");
        var defeated = UUID.randomUUID();
        zone.recordDefeat(new NpcDefeat(defeated, "npc:trail-source", 1, List.of(
                new NpcDefeat.Contributor(second.visit().playerId(), 1, 1, 1)), Optional.of(occurred),
                List.of(first.visit().playerId(), second.visit().playerId())));
        assertTrue(world.rewards().confirm(second.visit(), defeated, occurred).isPresent());
    }

    /**
     * Use a two-piece authored requirement to exercise partial delivery and the exact stored quota.
     * @throws IOException if the test templates or definition cannot be saved
     */
    private void installStagedDefinition() throws IOException {
        world.persistence().save(new ItemTemplate("test-letter", "Original letter", ItemTemplate.Kind.MATERIAL, "3/20"));
        world.persistence().save(new ItemTemplate("test-grain", "Collected grain", ItemTemplate.Kind.MATERIAL, "1/100"));
        var attributes = new java.util.LinkedHashMap<>(definition(2, "Deliver the letter", 120, SQUARE).attributes().values());
        attributes.put("delivery", "item:test-grain");
        attributes.put("deliveryPlan", new AttributeMap(java.util.Map.of(
                "required", 2, "recipients", List.of(), "letter", "item:test-letter",
                "letterGuide", new AttributeMap(java.util.Map.of("supplier", "npc:trail-speaker", "area", SQUARE.value(),
                        "east", 2, "north", 1, "required", 1)))));
        var staged = world.persistence().restoreDetached(new AttributeMap(attributes), QuestDefinition.class);
        world.persistence().save(new QuestCatalog(List.of(staged)));
    }

    /**
     * Prove an actual qualifying victory, then confirm quest experience and reputation once despite a lost ACK.
     * @throws IOException if the production save or restored visit cannot be exercised
     */
    @Test
    @Tag("JADV-236")
    @Tag("JADV-236/A")
    @Tag("JADV-236/C")
    @Tag("JADV-237/J")
    void booksOneRealProofAndOneCompletionAcrossAnAmbiguousWrite() throws IOException {
        var originalQuest = new java.util.LinkedHashMap<>(definition(1, "Watch the trail", 120, SQUARE).attributes().values());
        originalQuest.put("rewardRecipe", "schwertprobe");
        var terms = new java.util.LinkedHashMap<>(((AttributeMap) originalQuest.get("terms")).values());
        terms.put("awardedRank", 1);
        originalQuest.put("terms", new AttributeMap(terms));
        var withEquipment = world.persistence().restoreDetached(new AttributeMap(originalQuest), QuestDefinition.class);
        world.persistence().save(new QuestCatalog(List.of(withEquipment)));
        var accepted = confirm(first, acceptPreview(first, NOW), NOW, UUID.randomUUID());
        assertEquals(Choice.ACCEPT, accepted.getQuest().getDecision().getChoice());
        String run = accepted.getQuest().getDecision().getRun();
        assertEquals(List.of(first.supplier()), run(first, Command.JOURNAL, NOW).getQuest().getSuppliersList());
        assertTrue(run(second, Command.JOURNAL, NOW).getQuest().getJournalList().isEmpty());
        assertTrue(run(second, Command.JOURNAL, NOW).getQuest().getSuppliersList().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> request(second, NOW,
                QuestExchange.newBuilder().setCommand(Command.TALK).setSpeaker(first.speaker())));
        assertThrows(IllegalArgumentException.class, () -> request(first, NOW,
                preview(Choice.COMPLETE).setRun(run).setSpeaker(first.speaker())));

        world.combat().advance(SQUARE, 0, NOW, java.util.Map.of());
        var attack = new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, new CombatService.NpcTarget(supplier));
        assertEquals(CombatService.Decision.ACCEPTED, world.combat().submit(first.visit(), attack).decision());
        for (int step = 1; step <= 8; step++) {
            world.combat().advance(SQUARE, step, NOW.plusMillis(step * 50), java.util.Map.of());
        }
        Instant completedAt = NOW.plusSeconds(2);
        var mine = run(first, Command.JOURNAL, completedAt).getQuest();
        assertEquals(1, mine.getJournal(0).getProgress());
        assertEquals("READY", mine.getJournal(0).getPhase());
        assertTrue(mine.getSuppliersList().isEmpty());
        assertTrue(run(second, Command.JOURNAL, completedAt).getQuest().getJournalList().isEmpty());
        long fightExperience = world.rewards().inbox(first.visit(), completedAt).experience();
        assertTrue(fightExperience > 0);
        assertEquals(Choice.COMPLETE, talk(first, completedAt).getQuest().getOptions(0).getChoice());
        var offer = request(first, completedAt, preview(Choice.COMPLETE).setRun(run).setSpeaker(first.speaker()))
                .getQuest().getOffer();
        assertEquals(40, offer.getExperience());
        assertEquals(12, offer.getReputationAfter());
        assertEquals(1, offer.getMembershipRankAfter());
        UUID rewardId = UUID.fromString(offer.getRewardPiece());
        UUID previewId = UUID.fromString(offer.getId());
        var exactReward = world.quests().comparisonReward(first.visit(), first.session(), previewId, rewardId, completedAt);
        assertEquals(rewardId, exactReward.pieceId());
        assertEquals("item:schmiedeschwert", exactReward.templateId());
        assertThrows(IllegalArgumentException.class,
                () -> world.quests().comparisonReward(second.visit(), second.session(), previewId, rewardId, completedAt));
        assertTrue(world.rewards().inbox(first.visit(), completedAt).openClaims().stream()
                .noneMatch(claim -> claim.piece().pieceId().equals(rewardId)));
        UUID order = UUID.randomUUID();
        store.loseNext = true;
        assertThrows(IOException.class, () -> confirm(first, offer, completedAt, order));
        var original = confirm(first, offer, completedAt.plusSeconds(1), UUID.randomUUID()).getQuest().getDecision();
        assertEquals(order.toString(), original.getOrder());
        assertEquals(40, original.getExperience());
        assertEquals(12, original.getReputationAfter());
        assertEquals(offer.getRewardPiece(), original.getRewardPiece());
        assertEquals(offer.getMembershipRankAfter(), original.getMembershipRankAfter());
        var awarded = world.rewards().inbox(first.visit(), completedAt).openClaims().stream()
                .filter(claim -> claim.piece().pieceId().equals(rewardId)).findFirst().orElseThrow().piece();
        assertEquals(exactReward.attributes(), awarded.attributes());
        assertTrue(world.rewards().inbox(second.visit(), completedAt).openClaims().stream()
                .noneMatch(claim -> claim.piece().pieceId().equals(rewardId)));
        assertEquals(fightExperience + 40, world.rewards().inbox(first.visit(), completedAt).experience());
        assertEquals(0, world.rewards().inbox(second.visit(), completedAt).experience());
        assertThrows(IllegalArgumentException.class, () -> request(second, completedAt,
                QuestExchange.newBuilder().setCommand(Command.RECEIPT).setOrder(order.toString())));

        world = world();
        Player saved = world.persistence().load("player/alva");
        var restored = observe(world, world.visits().restore(saved));
        var after = run(restored, Command.JOURNAL, completedAt).getQuest();
        assertEquals("COMPLETED", after.getJournal(0).getPhase());
        assertEquals(1, after.getJournal(0).getProgress());
        assertEquals(12, after.getFactions(0).getReputation());
        assertEquals(1, after.getFactions(0).getMembershipRank());
        assertEquals(original, request(restored, completedAt, QuestExchange.newBuilder().setCommand(Command.RECEIPT)
                .setOrder(order.toString())).getQuest().getDecision());
        assertEquals(fightExperience + 40, world.rewards().inbox(restored.visit(), completedAt).experience());
    }

    /**
     * A victory already pending when the run was accepted cannot become a proof by booking late.
     * @throws IOException if the pending victory or quest cannot be committed
     */
    @Test
    @Tag("JADV-236")
    @Tag("JADV-236/A")
    void acceptsOnlyAnEventFromTheOriginalRunWindow() throws IOException {
        var zone = world.maps().openZone("map:quest-square");
        var source = zone.npcs().stream().filter(npc -> npc.npcId().equals(supplier)).findFirst().orElseThrow();
        source.setHealth(0);
        zone.recordDefeat(new NpcDefeat(supplier, "npc:trail-source", 1,
                List.of(new NpcDefeat.Contributor(first.visit().playerId(), 1, 1, 10)), Optional.of(NOW.minusMillis(1))));
        confirm(first, acceptPreview(first, NOW), NOW, UUID.randomUUID());
        assertTrue(world.rewards().confirm(first.visit(), supplier, NOW.plusSeconds(1)).isPresent());
        assertEquals(0, run(first, Command.JOURNAL, NOW.plusSeconds(1)).getQuest().getJournal(0).getProgress());
        assertTrue(world.rewards().inbox(first.visit(), NOW.plusSeconds(1)).experience() > 0);
    }

    /**
     * Revalidate moved contacts and re-published definitions, and exactly check run and offer deadlines.
     * @throws IOException if the store or observation fails during the controlled sequence
     */
    @Test
    @Tag("JADV-236")
    @Tag("JADV-236/A")
    void rejectsStaleOffersAndConfirmsAbandonmentAndExpiry() throws IOException {
        var fenced = acceptPreview(first, NOW);
        world.quests().withdraw(first.visit());
        assertThrows(IllegalArgumentException.class, () -> confirm(first, fenced, NOW, UUID.randomUUID()));
        var old = acceptPreview(first, NOW);
        move(first.visit(), new Cell(0, 1), 0);
        move(first.visit(), new Cell(1, 1), 2);
        assertThrows(IllegalArgumentException.class, () -> confirm(first, old, NOW, UUID.randomUUID()));
        var beforeRevision = acceptPreview(first, NOW);
        world.persistence().save(new QuestCatalog(List.of(definition(2, "Your trail watch", 2, SQUARE))));
        assertThrows(IllegalArgumentException.class, () -> confirm(first, beforeRevision, NOW, UUID.randomUUID()));
        var beforeDeadline = acceptPreview(first, NOW);
        assertThrows(IllegalArgumentException.class, () -> confirm(first, beforeDeadline, NOW.plusSeconds(30), UUID.randomUUID()));
        var accepted = confirm(first, acceptPreview(first, NOW), NOW, UUID.randomUUID()).getQuest().getDecision();
        var decline = request(first, NOW.plusSeconds(1), preview(Choice.ABANDON).setRun(accepted.getRun())).getQuest().getOffer();
        assertEquals(NOW.plusSeconds(2).toEpochMilli(), decline.getUntilMs());
        assertThrows(IllegalArgumentException.class, () -> confirm(first, decline, NOW.plusSeconds(2), UUID.randomUUID()));
        assertEquals("EXPIRED", run(first, Command.JOURNAL, NOW.plusSeconds(2)).getQuest().getJournal(0).getPhase());
        var next = confirm(first, acceptPreview(first, NOW.plusSeconds(3)), NOW.plusSeconds(3), UUID.randomUUID())
                .getQuest().getDecision();
        assertFalse(next.getRun().equals(accepted.getRun()));
        var quit = request(first, NOW.plusSeconds(4), preview(Choice.ABANDON).setRun(next.getRun())).getQuest().getOffer();
        assertEquals(Choice.ABANDON, confirm(first, quit, NOW.plusSeconds(4), UUID.randomUUID()).getQuest().getDecision().getChoice());
        assertEquals("ABANDONED", run(first, Command.JOURNAL, NOW.plusSeconds(4)).getQuest().getJournal(0).getPhase());
        assertEquals(0, world.rewards().inbox(first.visit(), NOW.plusSeconds(4)).experience());
    }

    /**
     * Repeatable quests earn at most 60 positive standing for the same faction in one UTC day.
     * @throws IOException if a confirmed assignment or original proof cannot be stored
     */
    @Test
    @Tag("JADV-236")
    @Tag("JADV-236/C")
    void persistsTheDailyFactionAllowanceAcrossQuestRuns() throws IOException {
        world.persistence().save(new QuestCatalog(List.of(definition(2, "Watch the trail again", 180, SQUARE))));
        var square = world.maps().openZone("map:quest-square");
        var start = Instant.parse("2026-01-03T23:59:30Z");
        for (int attempt = 0; attempt < 7; attempt++) {
            Instant at = attempt < 6 ? start.plusSeconds(3L * attempt) : start.plusSeconds(30);
            var accepted = confirm(first, acceptPreview(first, at), at, UUID.randomUUID()).getQuest().getDecision();
            UUID witness = UUID.randomUUID();
            square.recordDefeat(new NpcDefeat(witness, "npc:trail-source", 1,
                    List.of(new NpcDefeat.Contributor(first.visit().playerId(), 1, 1, 2)), Optional.of(at.plusSeconds(1))));
            world.rewards().confirm(first.visit(), witness, at.plusSeconds(1)).orElseThrow();
            talk(first, at.plusSeconds(2));
            var offer = request(first, at.plusSeconds(2),
                    preview(Choice.COMPLETE).setRun(accepted.getRun()).setSpeaker(first.speaker())).getQuest().getOffer();
            int expected = attempt < 6 ? Math.min((attempt + 1) * 12, 60) : 72;
            assertEquals(expected, offer.getReputationAfter());
            confirm(first, offer, at.plusSeconds(2), UUID.randomUUID());
            assertEquals(expected, world.persistence().questBook(first.visit().playerId()).standing("trail-watch"));
        }
    }

    /**
     * Limit each faction response while letting the same authorized owner access the rest.
     * @throws IOException if the personal state cannot be saved or read
     */
    @Test
    @Tag("JADV-236")
    @Tag("JADV-236/B")
    void pagesLongFactionHistoryWithoutReleasingItToAnotherVisit() throws IOException {
        String owner = first.visit().playerId();
        var attributes = new java.util.LinkedHashMap<>(new QuestBook(owner).attributes().values());
        var factions = new java.util.LinkedHashMap<String, Object>();
        for (int i = 0; i < 36; i++) {
            factions.put("faction-" + i, i);
        }
        attributes.put("factions", new AttributeMap(factions));
        store.save(QuestBook.address(owner), new AttributeMap(attributes));
        var firstPage = run(first, Command.JOURNAL, NOW).getQuest();
        assertEquals(32, firstPage.getFactionsCount());
        assertEquals(1, firstPage.getNextFactionPage());
        var secondPage = request(first, NOW, QuestExchange.newBuilder().setCommand(Command.JOURNAL)
                .setFactionPage(firstPage.getNextFactionPage())).getQuest();
        assertEquals(4, secondPage.getFactionsCount());
        assertFalse(secondPage.hasNextFactionPage());
        assertEquals(0, run(second, Command.JOURNAL, NOW).getQuest().getFactionsCount());
    }

    /**
     * Recover both original quest proofs and let the late helper personally earn the delivery on a later hunt.
     * @throws IOException if a test area's definitions or original receipts cannot be stored
     */
    @Test
    @Tag("JADV-238")
    @Tag("JADV-238/B")
    void recordsLateEffectiveCombatForTheQuestWithoutChangingLoot() throws IOException {
        var area = new AreaId("zone:late-witness");
        var behavior = new AttributeMap(java.util.Map.of("id", "npc-behavior:patrol-guard", "parameters",
                new AttributeMap(java.util.Map.of("sight", 4, "interval", 100))));
        store.save("npc/referenz-hase", AttributeMap.of(NpcTemplate.class, java.util.Map.of("name", "Feldhase",
                "key", "referenz-hase", "maxHealth", 30, "behavior", behavior, "rewardMaterials", List.of("item:hasenohren"))));
        var map = new Map("late-witness", 32, 8, new Cell(1, 1), java.util.Map.of(),
                List.of(new NpcPlacement("keeper", new Cell(2, 1), "npc:trail-speaker"),
                        new NpcPlacement("hare", new Cell(1, 2), "npc:referenz-hase",
                                new NpcHabitat(List.of(), 8, 1, 1, new Respawn(RespawnKind.FIXED, 2, 0, "")))));
        world.persistence().save(map);
        var original = definition(2, "Late witness", 120, area);
        var authored = new QuestDefinition(QUEST, 2, original.text(), original.speaker(),
                new QuestDefinition.Objective("npc:referenz-hase", area, 1, 2, 1), original.terms(),
                original.speaker(), "item:hasenohren", "", "", "", false);
        world.persistence().save(new QuestCatalog(List.of(authored)));
        var zone = world.maps().openZone(map.id());
        var opponent = zone.npcs().stream().filter(npc -> npc.templateId().equals("npc:referenz-hase")).findFirst().orElseThrow();
        Actor early = armedWitness("Edda", area);
        Actor late = armedWitness("Falk", area);
        confirm(early, acceptPreview(early, NOW), NOW, UUID.randomUUID());
        String run = confirm(late, acceptPreview(late, NOW), NOW, UUID.randomUUID()).getQuest().getDecision().getRun();
        world.combat().advance(area, 0, NOW, java.util.Map.of());
        attack(early, opponent.npcId());
        steps(area, 1, 24);
        attack(late, opponent.npcId());
        steps(area, 25, 34);
        assertEquals(0, opponent.health());

        var afterFirst = NOW.plusSeconds(2);
        assertTrue(world.rewards().confirm(early.visit(), opponent.npcId(), afterFirst).isPresent());
        assertTrue(world.rewards().confirm(late.visit(), opponent.npcId(), afterFirst).isEmpty());
        assertEquals(0, world.rewards().inbox(late.visit(), afterFirst).experience());
        assertTrue(world.rewards().inbox(late.visit(), afterFirst).openClaims().isEmpty());
        assertEquals("READY", run(late, Command.JOURNAL, afterFirst).getQuest().getJournal(0).getPhase());
        assertTrue(talk(late, afterFirst).getQuest().getOptionsList().isEmpty());

        steps(area, 35, 75);
        var successor = zone.npcs().stream().filter(npc -> npc.templateId().equals("npc:referenz-hase")
                && !npc.npcId().equals(opponent.npcId())).findFirst().orElseThrow();
        attack(late, successor.npcId());
        steps(area, 76, 80);
        attack(late, successor.npcId());
        steps(area, 81, 92);
        assertEquals(0, successor.health());
        var afterSecond = NOW.plusSeconds(7);
        var claim = world.rewards().inbox(late.visit(), afterSecond).openClaims().getFirst().piece().pieceId();
        var order = new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.CLAIM, claim);
        assertEquals(PossessionReceipt.Result.APPLIED, world.rewards().collect(late.visit(), order, afterSecond).result());
        assertEquals(Choice.COMPLETE, talk(late, afterSecond).getQuest().getOptions(0).getChoice());

        var offer = request(late, afterSecond, preview(Choice.COMPLETE).setRun(run).setSpeaker(late.speaker())).getQuest().getOffer();
        UUID completion = UUID.randomUUID();
        var receipt = confirm(late, offer, afterSecond, completion).getQuest().getDecision();
        assertEquals(Choice.COMPLETE, receipt.getChoice());
        assertEquals(receipt, confirm(late, offer, afterSecond.plusMillis(1), completion).getQuest().getDecision());

        var reopened = world();
        assertEquals(List.of(opponent.npcId()), reopened.persistence().questBook(early.visit().playerId()).runs().getFirst().proofs());
        var durable = reopened.persistence().questBook(late.visit().playerId()).runs().getFirst();
        assertEquals(List.of(opponent.npcId()), durable.proofs());
        assertEquals("COMPLETED", durable.phase(afterSecond).name());
        Player saved = reopened.persistence().load(late.visit().playerId().replace(':', '/'));
        assertTrue(saved.ownership().possessions().carried().stream().noneMatch(piece -> piece.pieceId().equals(claim)));
        assertEquals(0, reopened.persistence().questBook(first.visit().playerId()).runs().size());
    }

    /**
     * Submit a normal attack at the currently released NPC.
     * @param actor exact authorized fighter
     * @param target original NPC UUID
     */
    private void attack(Actor actor, UUID target) {
        assertEquals(CombatService.Decision.ACCEPTED, world.combat().submit(actor.visit(),
                new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, new CombatService.NpcTarget(target))).decision());
    }

    /**
     * Run each authoritative step without jumping past a pending release.
     * @param area exact simulation area
     * @param start first step
     * @param end last step
     * @throws IOException if a victory cannot be booked
     */
    private void steps(AreaId area, int start, int end) throws IOException {
        for (int step = start; step <= end; step++) {
            world.combat().advance(area, step, NOW.plusMillis(step * 50L), java.util.Map.of());
        }
    }

    /**
     * Admit an independently equipped participant to the same witness area.
     * @param name test character identity
     * @param area authored test area
     * @return exact visit and its own private observation references
     * @throws IOException if admission, equipment booking or view fails
     */
    private Actor armedWitness(String name, AreaId area) throws IOException {
        var weapon = new ItemPiece(new ItemTemplate("test-staff", "Test staff", ItemTemplate.Kind.TWO_HANDED, ""));
        var visit = world.visits().enter(new Player(name, new Inventory(List.of(weapon))), area, "start");
        world.possessions().submit(visit, new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.EQUIP,
                weapon.pieceId()), NOW);
        return observe(world, visit);
    }

    /**
     * Give two independently pinned guides only the coordinates recorded in their own exploration.
     * @throws IOException if the personal view or pin cannot be saved
     */
    @Test
    @Tag("JADV-236")
    @Tag("JADV-236/B")
    void releasesOnlyPersonalIdentificationsAndPersonallyRememberedCoordinates() throws IOException {
        var firstRun = confirm(first, acceptPreview(first, NOW), NOW, UUID.randomUUID()).getQuest().getDecision().getRun();
        var secondRun = confirm(second, acceptPreview(second, NOW), NOW, UUID.randomUUID()).getQuest().getDecision().getRun();
        assertThrows(IllegalArgumentException.class, () -> request(second, NOW,
                QuestExchange.newBuilder().setCommand(Command.PIN).setRun(firstRun)));
        assertEquals(9, request(first, NOW, QuestExchange.newBuilder().setCommand(Command.PIN).setRun(firstRun))
                .getQuestGuides(0).getDirection());
        assertEquals(9, request(second, NOW, QuestExchange.newBuilder().setCommand(Command.PIN).setRun(secondRun))
                .getQuestGuides(0).getDirection());
        move(first.visit(), new Cell(1, 0), 0);
        for (int east = 2; east <= 28; east++) {
            move(first.visit(), new Cell(east, 0), 2L * east);
        }
        world.views().frame(first.session(), 0, true);
        var firstJournal = run(first, Command.JOURNAL, NOW.plusSeconds(1));
        assertEquals(ViewWire.pair(29, 1), firstJournal.getQuestGuides(0).getExploredCell());
        assertTrue(firstJournal.getQuest().getJournal(0).getPinned());
        assertTrue(firstJournal.getQuest().getSuppliersList().isEmpty());
        var secondJournal = run(second, Command.JOURNAL, NOW.plusSeconds(1));
        assertEquals(9, secondJournal.getQuestGuides(0).getDirection());
        assertFalse(secondJournal.getQuestGuides(0).hasExploredCell());
        assertEquals(List.of(second.supplier()), secondJournal.getQuest().getSuppliersList());
    }

    /**
     * Publish one controlled move and update the logical movement time.
     * @param visit current actor
     * @param cell destination
     * @param seconds monotonic offset for this move
     */
    private void move(Visit visit, Cell cell, long seconds) {
        long at = java.time.Duration.ofSeconds(seconds).toNanos();
        assertEquals(PlayerVisits.MoveResult.ACCEPTED, world.visits().requestMove(visit, cell, Gait.WALK, at));
        assertEquals(cell, world.visits().advance(visit, at + java.time.Duration.ofSeconds(2).toNanos()).cell());
    }

    /**
     * Build the same real persistence and service wiring for one isolated runtime.
     * @return independently constructed world along the production boundaries
     */
    private World world() {
        var persistence = new Persistence(store);
        var objects = new ObjectManagement(persistence);
        var maps = new WorldMaps(objects);
        var visits = new PlayerVisits(objects, maps);
        var possessions = new PossessionService(visits, persistence);
        var rewards = new RewardService(visits, persistence, possessions, () -> Long.MAX_VALUE);
        var combat = new CombatService(visits, rewards);
        var views = new PersonalViews(visits, persistence, combat);
        return new World(persistence, maps, visits, possessions, rewards, combat, views, new QuestService(views, rewards, combat, persistence));
    }

    /**
     * Resolve independently issued actor references from a confirmed view.
     * @param runtime active world facade
     * @param visit exact admitted actor
     * @return test recipient scope
     * @throws IOException if observation fails
     */
    private static Actor observe(World runtime, Visit visit) throws IOException {
        Session session = runtime.views().open(visit);
        var actors = runtime.views().frame(session, 0, true).getActorsList();
        long speaker = actors.stream().filter(actor -> "Trail Keeper".equals(actor.getName())).findFirst().orElseThrow().getReference();
        long supplier = actors.stream().filter(actor -> "Thorn Beast".equals(actor.getName())).findFirst()
                .map(actor -> actor.getReference()).orElse(0L);
        return new Actor(visit, session, speaker, supplier);
    }

    /**
     * Build one synthetic published assignment.
     * @param version published revision
     * @param title public title
     * @param seconds duration of one accepted run
     * @param area authored destination area
     * @return original test definition
     */
    private static QuestDefinition definition(long version, String title, long seconds, AreaId area) {
        return new QuestDefinition(QUEST, version, new QuestDefinition.Text(title, "The trail needs a watch.", "Help the keeper."),
                "npc:trail-speaker", new QuestDefinition.Objective("npc:trail-source", area, 29, 1, 1),
                new QuestDefinition.Terms("trail-watch", 0, 12, 40, seconds, true));
    }

    /**
     * Open the exact conversation and preview accepting its current authored revision.
     * @param actor authorized recipient
     * @param now authoritative timestamp
     * @return displayed offer
     * @throws IOException if the private book or catalogue is unreadable
     */
    private QuestOffer acceptPreview(Actor actor, Instant now) throws IOException {
        assertTrue(talk(actor, now).getQuest().getOptionsList().stream().anyMatch(option -> option.getChoice() == Choice.ACCEPT));
        return request(actor, now, preview(Choice.ACCEPT).setQuest(QUEST).setSpeaker(actor.speaker())).getQuest().getOffer();
    }

    /**
     * Open the observed actor's currently permitted dialogue.
     * @param actor authorized recipient
     * @param now operation time
     * @return personally available choices
     * @throws IOException if an underlying snapshot is unreadable
     */
    private Play talk(Actor actor, Instant now) throws IOException {
        return request(actor, now, QuestExchange.newBuilder().setCommand(Command.TALK).setSpeaker(actor.speaker()));
    }

    /**
     * Confirm a shown option with a stable order identity.
     * @param actor authorized recipient
     * @param offer exact shown preview
     * @param now authoritative time
     * @param order exact idempotent request
     * @return original result
     * @throws IOException if the real commit fails or its reply is lost
     */
    private Play confirm(Actor actor, QuestOffer offer, Instant now, UUID order) throws IOException {
        return request(actor, now, QuestExchange.newBuilder().setCommand(Command.CONFIRM).setOfferId(offer.getId()).setOrder(order.toString()));
    }

    /**
     * Make an otherwise argument-free command, such as a private journal read.
     * @param actor authorized recipient
     * @param command exact choice of command
     * @param now authoritative time
     * @return private reply
     * @throws IOException if a required snapshot is unreadable
     */
    private Play run(Actor actor, Command command, Instant now) throws IOException {
        return request(actor, now, QuestExchange.newBuilder().setCommand(command));
    }

    /**
     * Call the same generated command dispatcher used by authenticated world play.
     * @param actor authorized recipient
     * @param now authoritative time
     * @param request generated request
     * @return reply under the exact personal scope
     * @throws IOException if a read or write fails
     */
    private Play request(Actor actor, Instant now, QuestExchange.Builder request) throws IOException {
        return world.quests().execute(actor.session(), request.build(), () -> now);
    }

    /**
     * Build only the base of a preview command before filling its exact arguments.
     * @param choice closure or acceptance to display before confirming
     * @return generated request builder
     */
    private static QuestExchange.Builder preview(Choice choice) {
        return QuestExchange.newBuilder().setCommand(Command.PREVIEW).setChoice(choice);
    }

    /**
     * Authorized test character and its own issued references.
     * @param visit exact active character
     * @param session private view
     * @param speaker issued keeper reference
     * @param supplier issued source reference or zero when absent
     */
    private record Actor(Visit visit, Session session, long speaker, long supplier) { }

    /**
     * Independently restartable application wiring.
     * @param persistence ordinary snapshot service
     * @param maps authoritative area directory
     * @param visits active admissions
     * @param possessions authoritative inventory
     * @param rewards shared reward ledger
     * @param combat effective combat simulator
     * @param views private observations
     * @param quests personal quests
     */
    private record World(Persistence persistence, WorldMaps maps, PlayerVisits visits, PossessionService possessions,
                         RewardService rewards, CombatService combat, PersonalViews views, QuestService quests) { }

    /** Write through the actual atomic store, optionally losing one success response. */
    private static final class FaultStore implements Store {
        /** Underlying production JSON store. */
        private final Store disk;
        /** Simulate one lost response after a complete batch. */
        private boolean loseNext;

        /**
         * Wrap the production store used throughout the scenario.
         * @param disk real local snapshot store
         */
        private FaultStore(Store disk) {
            this.disk = disk;
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            return disk.load(id);
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            disk.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            disk.saveAll(snapshots);
            if (loseNext) {
                loseNext = false;
                throw new IOException("Synthetic lost successful response");
            }
        }
    }
}
