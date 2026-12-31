package de.jadventure.application.world;

import de.jadventure.application.account.AccountWorld;
import de.jadventure.application.account.LocalAccounts;
import de.jadventure.application.world.CombatService.Decision;
import de.jadventure.application.world.CombatService.NpcTarget;
import de.jadventure.application.world.CombatService.Order;
import de.jadventure.application.world.CombatService.PlayerTarget;
import de.jadventure.application.world.CombatService.Target;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.combat.CombatEffects;
import de.jadventure.business.world.combat.CombatEffects.Aura;
import de.jadventure.business.world.combat.CombatEffects.Kind;
import de.jadventure.business.world.combat.CombatRatings;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions.Hand;
import de.jadventure.business.world.reward.NpcDefeat;
import de.jadventure.business.world.trade.Market;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.PersonalEffect;
import de.jadventure.facade.game.client.protocol.Play;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verify that a confirmed career governs class equipment, training and resources.
 *
 * <p>Exercise the real visit and combat paths with persistent snapshots. The examples distinguish newly granted
 * equipment from owned gear, prove training uses confirmed course actions, and verify private projection and restored
 * career state.</p>
 */
class CareerServiceTest {
    /** Fixed clock for all reward bookings. */
    private static final Instant NOW = Instant.parse("2026-01-03T10:00:00Z");
    /** Independent store per class and fresh runtime against the same directory on restart. */
    @TempDir
    Path directory;

    /**
     * Compare each class in one version of the same encounter and confirm the exact granted kit.
     * @param profession selected permanent class
     * @param weapon authenticated main-hand template
     * @param cost total paid before regeneration
     * @param effect effective health lost or healed
     * @throws IOException if a snapshot cannot be read or written
     */
    @ParameterizedTest
    @CsvSource({"WARRIOR,sword,4,10", "MAGE,wand,10,9", "PRIEST,staff,12,48",
            "ROGUE,dagger,5,7", "PALADIN,mace,12,32"})
    @Tag("JADV-233/A")
    @Tag("JADV-233/B")
    void grantsOneKitAndFiresItsClassTechnique(Profession profession, String weapon, int cost, int effect)
            throws IOException {
        var runtime = new Runtime(directory);
        var area = runtime.fixture();
        var visit = runtime.enter(area);
        assertTrue(runtime.careers.view(visit, NOW).isEmpty());
        var career = runtime.careers.choose(visit, profession, NOW);
        var confirmed = visit.player().ownership();
        var hand = confirmed.possessions().hands().get(Hand.MAIN);
        assertEquals("item:starter-" + weapon, hand.templateId());
        assertEquals(new ItemPiece.StarterBinding(visit.playerId(), "GREY", 1, profession == Profession.ROGUE ? 3 : 4),
                hand.starter());
        assertThrows(IllegalArgumentException.class, () -> confirmed.possessions().drop(hand.pieceId()));
        assertEquals(1, career.level());
        assertEquals(60, career.stats().stream().mapToInt(Integer::intValue).sum());
        assertEquals(profession.resource(), visit.player().combatVitals().resource());
        assertEquals(BigInteger.valueOf(5), quantity(confirmed.possessions().carried(), "bread"));
        if (profession == Profession.ROGUE) {
            assertEquals(BigInteger.valueOf(40), quantity(confirmed.possessions().carried(), "arrows"));
            assertEquals(BigInteger.ONE, quantity(confirmed.possessions().carried(), "side-dagger"));
            assertEquals(BigInteger.ONE, quantity(confirmed.possessions().carried(), "bow"));
        }
        if (profession == Profession.MAGE || profession == Profession.PRIEST) {
            assertEquals(BigInteger.ONE, quantity(confirmed.possessions().carried(), "robe"));
        }
        assertEquals(career.attributes(), runtime.careers.choose(visit, profession, NOW).attributes());
        assertSame(confirmed, visit.player().ownership());
        var other = profession == Profession.MAGE ? Profession.WARRIOR : Profession.MAGE;
        assertThrows(IllegalArgumentException.class, () -> runtime.careers.choose(visit, other, NOW));

        var npc = runtime.worlds.openZone("map:practice").npcs().getFirst();
        var hostile = new NpcTarget(npc.npcId());
        boolean restorative = profession == Profession.PRIEST || profession == Profession.PALADIN;
        Target target = restorative ? new PlayerTarget(visit.playerId()) : hostile;
        var initial = visit.player().combatVitals();
        if (restorative) {
            visit.player().publishCombatVitals(initial.withValues(12, initial.energy()));
        }
        if (profession == Profession.MAGE) {
            assertEquals(172, initial.resourceLimit());
        }
        runtime.combat.advance(visit, 0);
        var foreign = new Order(UUID.randomUUID(), other.technique(), hostile);
        assertEquals(Decision.TRAINING, runtime.combat.submit(visit, foreign).decision());
        var technique = new Order(UUID.randomUUID(), profession.technique(), target);
        assertEquals(Decision.ACCEPTED, runtime.combat.submit(visit, technique).decision());
        var releases = new ArrayList<CombatService.Release>();
        for (long step = 1; step <= 12; step++) {
            releases.addAll(runtime.combat.advance(visit, step));
        }
        assertEquals(profession == Profession.PRIEST ? 6 : 1,
                releases.stream().filter(release -> release.result() == Decision.ACCEPTED).count());
        assertEquals(initial.energy() - cost, visit.player().combatVitals().energy());
        assertEquals(effect, restorative ? visit.player().combatVitals().health() - 12 : 100 - npc.health());

        var restarted = new Runtime(directory);
        var saved = restarted.persistence.<Player>load("player/robin");
        assertEquals(profession, saved.career().orElseThrow().profession());
        assertEquals(hand.pieceId(), saved.ownership().possessions().hands().get(Hand.MAIN).pieceId());
    }

    /**
     * Already booked experience alone can unlock trainer courses. Practice progress is visit-bound.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-233/C")
    void spendsConfirmedPointsAndSwitchesOnlyIndependentlyTrainedDirections() throws IOException {
        var runtime = new Runtime(directory);
        var area = runtime.fixture();
        var visit = runtime.enter(area);
        runtime.careers.choose(visit, Profession.MAGE, NOW);
        assertThrows(IllegalArgumentException.class, () -> runtime.careers.beginTrial(visit, "arcane", 0, NOW));
        var zone = runtime.worlds.openZone("map:practice");
        for (int victory = 0; victory < 6; victory++) {
            var id = UUID.randomUUID();
            zone.recordDefeat(new NpcDefeat(id, "npc:reference", 100,
                    List.of(new NpcDefeat.Contributor(visit.playerId(), 1, 1, 1))));
            assertEquals(750, runtime.rewards.confirm(visit, id, NOW).orElseThrow().experience());
        }

        var promoted = runtime.careers.view(visit, NOW).orElseThrow();
        assertEquals(10, promoted.level());
        assertEquals(18, promoted.freePoints());
        assertEquals(105, promoted.stats().stream().mapToInt(Integer::intValue).sum() + promoted.freePoints());
        var allocated = runtime.careers.allocate(visit, Career.Attribute.INTELLIGENCE, promoted.version(), NOW);
        assertEquals(17, allocated.freePoints());
        assertThrows(IllegalArgumentException.class,
                () -> runtime.careers.allocate(visit, Career.Attribute.INTELLIGENCE, promoted.version(), NOW));
        assertThrows(IllegalArgumentException.class, () -> runtime.careers.specialize(visit, "frost", allocated.version(), NOW));
        var arcane = runtime.careers.beginTrial(visit, "arcane", 80, NOW);
        assertThrows(IllegalArgumentException.class, () -> runtime.careers.practice(visit, arcane.id(), "INTERRUPT", 80, NOW));
        var casting = runtime.careers.practice(visit, arcane.id(), "WAIT", 80, NOW).exercise().orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> runtime.careers.practice(visit, arcane.id(), "INTERRUPT", 99, NOW));
        var trained = runtime.careers.practice(visit, arcane.id(), casting.nextAction(), 100, NOW);
        assertTrue(trained.exercise().isEmpty());
        var selected = runtime.careers.specialize(visit, "arcane", trained.career().version(), NOW);
        assertEquals("arcane", selected.active());
        assertEquals(11, de.jadventure.business.world.combat.CombatActions.resolve(CombatActionId.FIREBALL,
                visit.player().ownership().possessions().hands(), visit.player().career()).orElseThrow().amount());

        var frost = runtime.careers.beginTrial(visit, "frost", 101, NOW);
        var first = runtime.careers.practice(visit, frost.id(), frost.nextAction(), 101, NOW).exercise().orElseThrow();
        var second = runtime.careers.practice(visit, frost.id(), first.nextAction(), 102, NOW).exercise().orElseThrow();
        var trainedAgain = runtime.careers.practice(visit, frost.id(), second.nextAction(), 103, NOW).career();
        var changed = runtime.careers.specialize(visit, "frost", trainedAgain.version(), NOW);
        assertEquals("frost", changed.active());
        assertTrue(changed.learned().containsAll(List.of("frost", "arcane")));
        assertEquals(4_500, runtime.rewards.inbox(visit, NOW).experience());
        assertEquals(17, changed.freePoints());

        var token = runtime.careers.beginTrial(visit, "fire", 104, NOW);
        runtime.visits.leave(visit);
        var current = runtime.visits.restore(runtime.persistence.load("player/robin"));
        assertThrows(CareerService.Rejected.class,
                () -> runtime.careers.practice(current, token.id(), token.nextAction(), 105, NOW));
        assertEquals(changed.attributes(), runtime.careers.view(current, NOW).orElseThrow().attributes());
    }

    /**
     * Recalculate class maxima with progression and publish proportionate or absolute live resources by combat state.
     * @throws IOException if a confirmed reward or class state cannot be stored
     */
    @Test
    @Tag("JADV-245/A")
    void preservesRelativeRestingResourcesAndAbsoluteCombatResources() throws IOException {
        var runtime = new Runtime(directory);
        var area = runtime.fixture();
        var visit = runtime.enter(area);
        var career = runtime.careers.choose(visit, Profession.WARRIOR, NOW);
        var original = career.fullVitals();
        var depleted = original.withValues(30, 20);
        runtime.visits.publishCombat(visit, depleted);
        var zone = runtime.worlds.openZone("map:practice");

        var first = UUID.randomUUID();
        zone.recordDefeat(new NpcDefeat(first, "npc:reference", 20,
                List.of(new NpcDefeat.Contributor(visit.playerId(), 1, 1, 1))));
        runtime.rewards.confirm(visit, first, NOW).orElseThrow();
        var resting = runtime.careers.view(visit, NOW).orElseThrow();
        assertTrue(resting.level() > career.level());
        assertEquals(depleted.scaleTo(resting.fullVitals()).attributes(), visit.player().combatVitals().attributes());

        runtime.combat.advance(visit, 0);
        var opponent = new CombatService.NpcTarget(zone.npcs().getFirst().npcId());
        var strike = new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK, opponent);
        assertEquals(CombatService.Decision.ACCEPTED, runtime.combat.submit(visit, strike).decision());
        runtime.combat.advance(visit, 1);
        runtime.combat.advance(visit, 2);
        assertTrue(runtime.combat.inCombat(visit));
        var active = visit.player().combatVitals();
        var second = UUID.randomUUID();
        zone.recordDefeat(new NpcDefeat(second, "npc:reference", 100,
                List.of(new NpcDefeat.Contributor(visit.playerId(), 1, 1, 1))));
        runtime.rewards.confirm(visit, second, NOW).orElseThrow();
        var promoted = runtime.careers.view(visit, NOW).orElseThrow();
        assertTrue(promoted.level() > resting.level());
        assertTrue(promoted.fullVitals().healthLimit() > active.healthLimit());
        assertEquals(active.health(), visit.player().combatVitals().health());
        assertEquals(active.energy(), visit.player().combatVitals().energy());
        Player reopened = runtime.persistence.load(PersistenceId.getId(visit.player()));
        assertEquals(visit.player().combatVitals().attributes(), reopened.combatVitals().attributes());
    }

    /**
     * The defender course requires two binds followed by ten distinct one-second protection steps.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-233/C")
    void enforcesTimedDefenseBeforeConfirmingTheCourse() throws IOException {
        var runtime = new Runtime(directory);
        var area = runtime.fixture();
        var visit = runtime.enter(area);
        runtime.careers.choose(visit, Profession.WARRIOR, NOW);
        var zone = runtime.worlds.openZone("map:practice");
        var practiceCredit = UUID.randomUUID();
        zone.recordDefeat(new NpcDefeat(practiceCredit, "npc:reference", 600,
                List.of(new NpcDefeat.Contributor(visit.playerId(), 1, 1, 1))));
        runtime.rewards.confirm(visit, practiceCredit, NOW).orElseThrow();

        var issued = runtime.careers.beginTrial(visit, "defender", 100, NOW);
        runtime.careers.practice(visit, issued.id(), "BIND", 100, NOW);
        assertThrows(IllegalArgumentException.class, () -> runtime.careers.practice(visit, issued.id(), "BIND", 100, NOW));
        runtime.careers.practice(visit, issued.id(), "BIND", 101, NOW);
        for (long step = 121; step < 301; step += 20) {
            long early = step - 1;
            assertThrows(IllegalArgumentException.class, () -> runtime.careers.practice(visit, issued.id(), "BLOCK", early, NOW));
            assertTrue(runtime.careers.practice(visit, issued.id(), "BLOCK", step, NOW).exercise().isPresent());
        }
        var finished = runtime.careers.practice(visit, issued.id(), "BLOCK", 301, NOW);
        assertTrue(finished.exercise().isEmpty());
        assertTrue(finished.career().learned().contains("defender"));
        assertEquals(4_500, runtime.rewards.inbox(visit, NOW).experience());
    }

    /**
     * Exercise every course through the trainer and prove that earlier interactions grant no progression.
     * @throws IOException if a confirmed career or staged ordinary reward cannot be stored
     */
    @Test
    @Tag("JADV-233/F")
    void allFifteenCoursesRequireTheirOwnTargetsAndGrantOnlyTheLearnedDirection() throws IOException {
        int completed = 0;
        for (Profession profession : Profession.values()) {
            var runtime = new Runtime(java.nio.file.Files.createDirectory(directory.resolve(profession.name())));
            var area = runtime.fixture();
            var visit = runtime.enter(area);
            runtime.careers.choose(visit, profession, NOW);
            UUID victory = UUID.randomUUID();
            runtime.worlds.openZone("map:practice").recordDefeat(new NpcDefeat(victory, "npc:reference", 600,
                    List.of(new NpcDefeat.Contributor(visit.playerId(), 1, 1, 1))));
            runtime.rewards.confirm(visit, victory, NOW).orElseThrow();
            var original = runtime.careers.view(visit, NOW).orElseThrow();
            var vitals = visit.player().combatVitals();
            var ownership = runtime.persistence.snapshot(visit.player().ownership().possessions());
            long step = 100;
            for (String direction : profession.paths()) {
                var trial = runtime.careers.beginTrial(visit, direction, step, NOW);
                var targets = new java.util.HashSet<UUID>();
                int paced = 0;
                while (true) {
                    var displayed = trial;
                    var cue = displayed.cue();
                    targets.add(cue.target());
                    assertEquals(CareerService.Refusal.PRACTICE_TARGET, assertThrows(CareerService.Rejected.class,
                            () -> runtime.careers.practice(visit, displayed.id(), UUID.randomUUID(),
                                    displayed.nextAction(), cue.due(), NOW)).reason());
                    assertEquals(CareerService.Refusal.PRACTICE_ACTION, assertThrows(CareerService.Rejected.class,
                            () -> runtime.careers.practice(visit, displayed.id(), cue.id(),
                                    "UNREGISTERED", cue.due(), NOW)).reason());
                    assertEquals(CareerService.Refusal.PRACTICE_EARLY, assertThrows(CareerService.Rejected.class,
                            () -> runtime.careers.practice(visit, displayed.id(), cue.id(),
                                    displayed.nextAction(), cue.due() - 1, NOW)).reason());
                    if ("CASTING".equals(cue.phase())) {
                        assertEquals(cue.opened() + 20, cue.due());
                    }
                    if (direction.equals("defender") && "INCOMING_STRIKE".equals(cue.phase())) {
                        assertEquals(step + 19, cue.due());
                        paced++;
                    }
                    step = cue.due() + 1;
                    var answer = runtime.careers.practice(visit, displayed.id(), cue.id(), displayed.nextAction(), cue.due(), NOW);
                    if (answer.exercise().isEmpty()) {
                        var learned = answer.career();
                        assertTrue(learned.learned().contains(direction));
                        assertEquals(original.freePoints(), learned.freePoints());
                        assertEquals(ownership, runtime.persistence.snapshot(visit.player().ownership().possessions()));
                        assertEquals(vitals, visit.player().combatVitals());
                        var active = runtime.careers.specialize(visit, direction, learned.version(), NOW);
                        assertFalse(de.jadventure.business.world.combat.DirectionTechniques.active(active).isEmpty());
                        completed++;
                        break;
                    }
                    trial = answer.exercise().orElseThrow();
                }
                if (direction.equals("defender")) {
                    assertEquals(2, targets.size());
                    assertEquals(10, paced);
                }
            }
            assertEquals(4_500, runtime.rewards.inbox(visit, NOW).experience());
            assertEquals(profession.paths().size(), runtime.careers.view(visit, NOW).orElseThrow().learned().size());
        }
        assertEquals(15, completed);
    }

    /**
     * Stop an expired cast and discard its challenge before it can train the arcane direction.
     * @throws IOException if the course's intended progression cannot be staged
     */
    @Test
    @Tag("JADV-233/F")
    void rejectsAnInterruptAfterTheAnnouncedTrainerCastFinishes() throws IOException {
        var runtime = new Runtime(directory);
        var visit = runtime.enter(runtime.fixture());
        runtime.careers.choose(visit, Profession.MAGE, NOW);
        UUID victory = UUID.randomUUID();
        runtime.worlds.openZone("map:practice").recordDefeat(new NpcDefeat(victory, "npc:reference", 600,
                List.of(new NpcDefeat.Contributor(visit.playerId(), 1, 1, 1))));
        runtime.rewards.confirm(visit, victory, NOW).orElseThrow();
        var ready = runtime.careers.beginTrial(visit, "arcane", 100, NOW);
        var timed = runtime.careers.practice(visit, ready.id(), ready.cue().id(), "WAIT", 101, NOW)
                .exercise().orElseThrow();
        assertEquals(ready.cue().target(), timed.cue().target());
        assertEquals("CASTING", timed.cue().phase());
        assertEquals(CareerService.Refusal.PRACTICE_PHASE_ENDED, assertThrows(CareerService.Rejected.class,
                () -> runtime.careers.practice(visit, timed.id(), timed.cue().id(), "INTERRUPT", timed.cue().until(), NOW)).reason());
        assertFalse(runtime.careers.view(visit, NOW).orElseThrow().learned().contains("arcane"));
    }

    /**
     * Verify the authorized owner receives their own class, effective values, effects, and exact item data.
     * @throws IOException if account world admission or a confirmed class cannot be stored
     */
    @Test
    @Tag("JADV-233/D")
    @Tag("JADV-244")
    @Tag("JADV-245")
    void projectsOnlyOwnCharacterDataThroughTheAuthenticatedPlayAdapter() throws IOException {
        var runtime = new Runtime(directory);
        var views = new PersonalViews(runtime.visits, runtime.persistence, runtime.combat);
        var world = new AccountWorld(runtime.worlds, runtime.visits, runtime.possessions, runtime.persistence, views,
                new TravelService(runtime.visits, runtime.combat, runtime.persistence),
                new SocialService(runtime.visits, runtime.combat, runtime.persistence), runtime.careers,
                new QuestService(views, runtime.rewards, runtime.combat, runtime.persistence), runtime.combat, null,
                new RunService(runtime.visits, runtime.worlds, runtime.combat, runtime.persistence,
                        new TravelService(runtime.visits, runtime.combat, runtime.persistence), runtime.possessions), runtime.rewards,
                new TownTrade(views, new TradeService(runtime.visits, runtime.combat, runtime.persistence)));
        var robinHero = new LocalAccounts.Hero(UUID.randomUUID(), "Robin", "human", "");
        var miraHero = new LocalAccounts.Hero(UUID.randomUUID(), "Mira", "human", "");
        assertEquals("", world.rosterVocation(robinHero));
        Visit robin = world.enter(robinHero);
        Visit mira = world.enter(miraHero);
        var choose = Play.newBuilder().setCareerOrder(CareerOrder.newBuilder().setOperation(CareerOrder.Operation.CHOOSE)
                .setChoice("mage")).build();
        var answer = world.play(robin, choose, 1).getPlay().getCareerState();
        assertEquals("MAGE", answer.getProfession());
        assertEquals("MAGE", world.rosterVocation(robinHero));
        assertEquals("", world.rosterVocation(miraHero));
        assertEquals(172, answer.getResourceLimit());
        assertFalse(answer.getTechnique().isEmpty());
        var started = Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MILLIS);
        var focus = robin.player().ownership().possessions().equipped().getFirst().pieceId();
        var effects = CombatEffects.empty()
                .install(new Aura(UUID.randomUUID(), Kind.RESTORATION, robin.playerId(), UUID.randomUUID(),
                        1, started, 10_000, 60))
                .install(Aura.fromEquipment(UUID.randomUUID(), Kind.RESTORATION, robin.playerId(), UUID.randomUUID(),
                        focus, 2, started.plusMillis(1), 10_000, 10))
                .install(new Aura(UUID.randomUUID(), Kind.RESOURCE, mira.playerId(), UUID.randomUUID(),
                        1, started, 10_000, 30));
        runtime.visits.publishCombat(robin, robin.player().combatVitals(), effects);
        var robinView = world.observe(robin);
        var miraView = world.observe(mira);
        var observed = world.personalFrame(robin, robinView, 0);
        assertEquals(100, observed.getActorsList().stream().filter(actor -> actor.hasInspection()).findFirst()
                .orElseThrow().getInspection().getLifePercent());
        var personal = observed.getCombatState();
        assertEquals(CombatRatings.rate(robin.player().career(), robin.player().ownership().possessions().equipped()).values(),
                personal.getRatingsMap());
        assertEquals(List.of(
                PersonalEffect.newBuilder().setKind("RESTORATION").setSource("SELF")
                        .setExpiresAtMs(started.plusSeconds(600).toEpochMilli()).setSourceSlot(1).setSuppressed(true).build(),
                PersonalEffect.newBuilder().setKind("RESTORATION").setSource("SELF")
                        .setExpiresAtMs(started.plusSeconds(100).plusMillis(1).toEpochMilli()).setSourceSlot(2)
                        .setSourceKind(PersonalEffect.SourceKind.EQUIPMENT).build(),
                PersonalEffect.newBuilder().setKind("RESOURCE")
                        .setExpiresAtMs(started.plusSeconds(300).toEpochMilli()).build()),
                personal.getEffectsList());
        var other = world.personalFrame(mira, miraView, 0);
        assertTrue(other.getCombatState().getEffectsList().isEmpty());
        assertEquals("MAGE", other.getActorsList().stream().filter(actor -> "Robin".equals(actor.getName()))
                .findFirst().orElseThrow().getVocation());
        assertEquals(0, other.getCombatState().getRatingsOrThrow("INTELLIGENCE"));
        assertTrue(personal.getRatingsOrThrow("INTELLIGENCE") > 0);
        assertEquals("VIEW_REQUIRED", assertThrows(IllegalArgumentException.class,
                () -> world.personalFrame(robin, miraView, 0)).getMessage());
        assertFalse(world.frame(robin).hasCombatState());
        var combat = Play.newBuilder().setCombatOrder(CombatOrder.getDefaultInstance()).build();
        var statusResponse = world.play(robin, combat, 5, robinView).getPlay().getCombatState();
        assertEquals(personal.getRatingsMap(), statusResponse.getRatingsMap());
        assertEquals(personal.getEffectsList(), statusResponse.getEffectsList());

        var inventory = Play.newBuilder().setAction("inventory").build();
        var pieces = world.play(robin, inventory, 6, robinView).getPlay().getCarryingState().getPiecesList();
        var wand = pieces.stream().filter(piece -> "item:starter-wand".equals(piece.getTemplate())).findFirst().orElseThrow();
        assertTrue(wand.hasQualityGrade());
        assertEquals(1, wand.getQualityGrade());
        assertTrue(wand.hasUnitGrams());
        assertEquals(240, wand.getUnitGrams());
        var bread = pieces.stream().filter(piece -> "item:starter-bread".equals(piece.getTemplate())).findFirst().orElseThrow();
        assertFalse(bread.hasQualityGrade());
        assertTrue(bread.hasUnitGrams());
        assertEquals(90, bread.getUnitGrams());
        assertTrue(world.play(mira, inventory, 7, miraView).getPlay().getCarryingState().getPiecesList().isEmpty());
        var status = Play.newBuilder().setCareerOrder(CareerOrder.getDefaultInstance()).build();
        assertEquals(answer, world.play(robin, status, 2).getPlay().getCareerState());
        assertTrue(world.play(mira, status, 3).getPlay().getCareerState().getProfession().isEmpty());
        var course = Play.newBuilder().setCareerOrder(CareerOrder.newBuilder().setOperation(CareerOrder.Operation.START_EXERCISE)
                .setChoice("arcane")).build();
        assertEquals("CAREER_COURSE_UNAVAILABLE", world.play(robin, course, 4).getMessage());
    }

    /**
     * The commerce authority uses zero starting currency and refuses a bound starter piece before reserving it.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-233/A")
    void startsWithZeroCurrencyAndRejectsADirectTradeOfBoundGear() throws IOException {
        var runtime = new Runtime(directory);
        var area = runtime.fixture();
        var robin = runtime.enter(area);
        var mira = runtime.visits.enter(new Player("Mira", new Inventory(List.of())), area, "start");
        var trades = new TradeService(runtime.visits, runtime.combat, runtime.persistence);
        assertEquals(0, trades.balance(robin));
        runtime.careers.choose(robin, Profession.WARRIOR, NOW);
        assertEquals(0, trades.balance(robin));
        var armor = robin.player().ownership().possessions().carried().stream().filter(item -> item.starter() != null)
                .findFirst().orElseThrow();
        var proposal = trades.openSwap(robin, mira, NOW);
        assertThrows(IllegalArgumentException.class, () -> trades.offer(robin, proposal.id(),
                new TradeService.Terms(List.of(armor.pieceId()), 0), NOW));
        assertThrows(IllegalArgumentException.class, () -> new Market("practice-merchant", area, "reference",
                List.of(new Market.Rate(armor.templateId(), 1, 1)), List.of(armor)));
    }

    /**
     * A confirmed advancement invalidates the shown version even before the next status request.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-233/C")
    void refusesAllocationFromAnEarlierConfirmedLevel() throws IOException {
        var runtime = new Runtime(directory);
        var area = runtime.fixture();
        var visit = runtime.enter(area);
        var initial = runtime.careers.choose(visit, Profession.MAGE, NOW);
        var zone = runtime.worlds.openZone("map:practice");
        var victory = UUID.randomUUID();
        zone.recordDefeat(new NpcDefeat(victory, "npc:reference", 14,
                List.of(new NpcDefeat.Contributor(visit.playerId(), 1, 1, 1))));
        assertEquals(105, runtime.rewards.confirm(visit, victory, NOW).orElseThrow().experience());

        var refused = assertThrows(CareerService.Rejected.class,
                () -> runtime.careers.allocate(visit, Career.Attribute.INTELLIGENCE, initial.version(), NOW));
        assertEquals(CareerService.Refusal.VERSION, refused.reason());
        var updated = runtime.careers.view(visit, NOW).orElseThrow();
        assertEquals(2, updated.level());
        assertEquals(2, updated.freePoints());
    }

    /**
     * A lost acknowledgment and a failed read withdraw only the affected visit and its old resource cache.
     * @throws IOException if a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-233/D")
    void restoresTheCommittedClassWithoutPoisoningOtherVisits() throws IOException {
        var store = new FaultStore(directory);
        var runtime = new Runtime(store);
        var views = new PersonalViews(runtime.visits, runtime.persistence, runtime.combat);
        var world = new AccountWorld(runtime.worlds, runtime.visits, runtime.possessions, runtime.persistence, views,
                new TravelService(runtime.visits, runtime.combat, runtime.persistence),
                new SocialService(runtime.visits, runtime.combat, runtime.persistence), runtime.careers,
                new QuestService(views, runtime.rewards, runtime.combat, runtime.persistence), runtime.combat, null,
                new RunService(runtime.visits, runtime.worlds, runtime.combat, runtime.persistence,
                        new TravelService(runtime.visits, runtime.combat, runtime.persistence), runtime.possessions), runtime.rewards,
                new TownTrade(views, new TradeService(runtime.visits, runtime.combat, runtime.persistence)));
        var hero = new LocalAccounts.Hero(UUID.randomUUID(), "Robin", "human", "");
        var robin = world.enter(hero);
        var mira = world.enter(new LocalAccounts.Hero(UUID.randomUUID(), "Mira", "human", ""));
        runtime.visits.publishCombat(robin, new CombatVitals(15, 6));
        store.loseConfirmation = true;
        var choose = Play.newBuilder().setCareerOrder(CareerOrder.newBuilder().setOperation(CareerOrder.Operation.CHOOSE)
                .setChoice("mage")).build();
        assertThrows(CareerService.UncertainCommit.class, () -> world.play(robin, choose, 1));
        world.advance(System.nanoTime());
        assertEquals(mira.location(), runtime.visits.requireCurrent(mira));
        assertTrue(world.finishLeave(robin, NOW, null));
        var restored = world.enter(hero);
        assertEquals(172, restored.player().combatVitals().resourceLimit());
        assertEquals(86, restored.player().combatVitals().energy());
        world.suspend(restored, NOW);
        assertTrue(world.finishLeave(restored, NOW, null));
        assertEquals(172, world.enter(hero).player().combatVitals().resourceLimit());
    }

    /**
     * Count units of a template in carried inventory independently of the generated UUIDs.
     * @param items confirmed carried pieces
     * @param template approved starter key suffix
     * @return exact count of matching units
     */
    private static BigInteger quantity(List<ItemPiece> items, String template) {
        return items.stream().filter(item -> item.templateId().equals("item:starter-" + template))
                .map(ItemPiece::quantity).reduce(BigInteger.ZERO, BigInteger::add);
    }

    /** Independent services over the real JSON attribute store and registered content. */
    private static final class Runtime {
        /** Attribute-backed authoring and saved object access. */
        private final Persistence persistence;
        /** Map and loaded zone authority. */
        private final WorldMaps worlds;
        /** Current visit authority. */
        private final PlayerVisits visits;
        /** Ownership authority. */
        private final PossessionService possessions;
        /** Authoritative confirmed XP. */
        private final RewardService rewards;
        /** Fixed-step combat. */
        private final CombatService combat;
        /** Class and local trainer commands. */
        private final CareerService careers;

        /**
         * Start a fresh runtime.
         * @param directory current snapshot directory
         */
        private Runtime(Path directory) {
            this(new JsonAttributeStore(directory));
        }

        /** @param store normal snapshots with optional controlled failure injection */
        private Runtime(Store store) {
            persistence = new Persistence(store);
            var objects = new ObjectManagement(persistence);
            worlds = new WorldMaps(objects);
            visits = new PlayerVisits(objects, worlds);
            possessions = new PossessionService(visits, persistence);
            rewards = new RewardService(visits, persistence, possessions);
            combat = new CombatService(visits, rewards);
            careers = new CareerService(visits, combat, possessions, rewards, persistence);
        }

        /**
         * Build one reproducible open trainer area containing a regular NPC.
         * @return opened public zone
         * @throws IOException if fixture attributes cannot be saved or loaded
         */
        private AreaId fixture() throws IOException {
            var chunk = new Chunk(new ChunkPosition(0, 0), List.of(".....", ".....", ".....", ".....", "....."));
            persistence.save(new NpcTemplate("reference", "Reference", 100));
            persistence.save(new Map("practice", new Terrain(5, 5, List.of(chunk)), new Cell(1, 1), java.util.Map.of(),
                    List.of(new NpcPlacement("reference", new Cell(2, 1), "npc:reference")),
                    java.util.Map.of("trainer", new Cell(1, 2)), List.of()));
            worlds.openZone("map:practice");
            return new AreaId("zone:practice");
        }

        /**
         * Enter through the actual visit authority.
         * @param area authored public training zone
         * @return current confirmed visit
         * @throws IOException if the zone cannot be loaded
         */
        private Visit enter(AreaId area) throws IOException {
            return visits.enter(new Player("Robin", new Inventory(List.of())), area, "start");
        }
    }

    /** Real persistence with an injected lost batch confirmation followed by one unreadable snapshot. */
    private static final class FaultStore implements Store {
        /** Actual atomic JSON snapshot implementation. */
        private final JsonAttributeStore storage;
        /** Next batch commits but its acknowledgement fails. */
        private boolean loseConfirmation;
        /** The read directly after the failed acknowledgment also fails. */
        private boolean failRead;

        /** @param directory isolated persisted fixture */
        private FaultStore(Path directory) {
            storage = new JsonAttributeStore(directory);
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap attributes) throws IOException {
            storage.save(id, attributes);
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            if (failRead) {
                failRead = false;
                throw new IOException("Controlled readback failure");
            }
            return storage.load(id);
        }

        /** {@inheritDoc} */
        @Override
        public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            storage.saveAll(snapshots);
            if (loseConfirmation) {
                loseConfirmation = false;
                failRead = true;
                throw new IOException("Controlled commit acknowledgment failure");
            }
        }
    }
}
