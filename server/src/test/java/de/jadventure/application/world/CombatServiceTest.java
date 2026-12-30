package de.jadventure.application.world;

import de.jadventure.application.account.AccountWorld;
import de.jadventure.application.world.CombatService.NpcTarget;
import de.jadventure.application.world.CombatService.Order;
import de.jadventure.application.world.CombatService.PlayerTarget;
import de.jadventure.application.world.CombatService.Target;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.ProtectionZone;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.combat.CombatActions.Weapon;
import de.jadventure.business.world.combat.NpcDefense;
import de.jadventure.business.world.combat.WeaponPractice;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.dungeon.RunCatalog;
import de.jadventure.business.world.dungeon.RunDefinition;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.ItemTemplate.Kind;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions.Hand;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.facade.game.client.protocol.ActorGesture;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static de.jadventure.application.world.CombatService.Decision.ACCEPTED;
import static de.jadventure.application.world.CombatService.Decision.BLOCKED;
import static de.jadventure.application.world.CombatService.Decision.DEAD;
import static de.jadventure.application.world.CombatService.Decision.EQUIPMENT;
import static de.jadventure.application.world.CombatService.Decision.INTERRUPTED;
import static de.jadventure.application.world.CombatService.Decision.PROTECTED;
import static de.jadventure.application.world.CombatService.Decision.RANGE;
import static de.jadventure.application.world.CombatService.Decision.RESOURCE;
import static de.jadventure.application.world.CombatService.Decision.TARGET;
import static de.jadventure.business.world.combat.CombatActionId.ATTACK;
import static de.jadventure.business.world.combat.CombatActionId.BLOCK;
import static de.jadventure.business.world.combat.CombatActionId.CHANNEL_HEAL;
import static de.jadventure.business.world.combat.CombatActionId.HEAL;
import static de.jadventure.business.world.player.GridMovement.Gait.RUN;
import static de.jadventure.business.world.player.GridMovement.Gait.WALK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise ordered combat using the bundled exercise NPC and managed player visits.
 *
 * <p>Use a fixed clock to observe windup, release, cancellation, recovery, effect pulses and revival. The cases also
 * verify persistence reconciliation and that unrelated area clocks are unaffected.</p>
 */
class CombatServiceTest {
    /** Bundled map with the authored orc placement. */
    private static final String EXERCISE = "map:uebungsplatz";
    /** Bundled NPC template used for the same placement in the focused fixtures. */
    private static final String ORC = "npc:ork-soldat";
    /** Separate storage for each isolated test. */
    @TempDir
    Path directory;
    /** Reopens the same real JSON snapshots for restart checks. */
    private Persistence persistence;
    /** Opens and publishes areas independently. */
    private WorldMaps worlds;
    /** Admits actual active actors in test areas. */
    private PlayerVisits visits;
    /** Performs the normal confirmed equipment order. */
    private PossessionService possessions;
    /** Fixed-step combat entry point. */
    private CombatService combat;

    /** Create fresh application services using the test's isolated file store. */
    @BeforeEach
    void start() {
        persistence = new Persistence(new JsonAttributeStore(directory));
        var objects = new ObjectManagement(persistence);
        worlds = new WorldMaps(objects);
        visits = new PlayerVisits(objects, worlds);
        possessions = new PossessionService(visits, persistence);
        combat = new CombatService(visits);
    }

    /**
     * Keep an exact combat visit through ten quiet seconds and retry its final write without replacing it.
     * @throws IOException if a test fixture cannot be initialized
     */
    @Test
    @Tag("JADV-246")
    @Tag("JADV-246/B")
    void holdsAndRetriesOnlyTheExactCombatVisit() throws IOException {
        var area = worlds.createInstance(EXERCISE);
        var sword = piece(Kind.SWORD);
        var actor = enter(player("Ada", sword), area, "start");
        equip(actor, sword);
        combat.advance(actor, 0);
        visits.requestMove(actor, new Cell(3, 2), RUN, 0);
        advance(actor, 1, 15);
        assertEquals(ACCEPTED, combat.submit(actor, order(ATTACK, orc(area))).decision());
        assertTrue(combat.advance(actor, 16).isEmpty());
        Instant strike = Instant.parse("2026-04-04T10:00:00Z");
        var release = combat.advance(actor.location().areaId(), 17, strike, java.util.Map.of());
        assertTrue(release.releases().stream().anyMatch(hit -> hit.result() == ACCEPTED));
        assertEquals(ACCEPTED, combat.submit(actor, order(ATTACK, orc(area))).decision());
        combat.stopControls(actor);
        assertTrue(combat.advance(actor.location().areaId(), 18, strike, java.util.Map.of()).releases().isEmpty());
        assertFalse(combat.finishLeaving(actor, strike.plusSeconds(10).minusNanos(1), persistence));
        assertEquals(new Cell(3, 2), visits.requireCurrent(actor).cell());
        var unavailable = new Persistence(new JsonAttributeStore(directory.resolve("missing")));
        assertThrows(IOException.class, () -> combat.finishLeaving(actor, strike.plusSeconds(10), unavailable));
        assertEquals(new Cell(3, 2), visits.requireCurrent(actor).cell());
        assertTrue(combat.finishLeaving(actor, strike.plusSeconds(10), persistence));
        assertThrows(IllegalStateException.class, () -> visits.requireCurrent(actor));
        Player stored = persistence.load("player/ada");
        assertEquals(new Cell(3, 2), stored.location().orElseThrow().cell());
    }

    /**
     * Recover a possession batch committed before its live publication during ordinary visit cleanup.
     * @throws IOException if a fixture or the final snapshot cannot be saved
     */
    @Test
    @Tag("JADV-246")
    @Tag("JADV-246/B")
    void retainsAnUnacknowledgedPossessionBookingWhenTheVisitLeaves() throws IOException {
        var area = worlds.createInstance(EXERCISE);
        var sword = piece(Kind.SWORD);
        var player = player("Ada", sword);
        var actor = enter(player, area, "start");
        var order = new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.EQUIP, sword.pieceId());
        var equipped = player.ownership().possessions().equip(sword.pieceId());
        var receipt = new PossessionReceipt(order, PossessionReceipt.Result.APPLIED, sword.pieceId(), equipped.revision(), Instant.EPOCH);
        persistence.commitPossession(player, new Player.Ownership(1, equipped.confirmed(receipt)), player.name(), null);
        assertEquals(0, player.ownership().snapshotVersion());
        visits.requestMove(actor, new Cell(3, 2), RUN, 0);
        for (long step = 1; step <= 15; step++) {
            visits.advance(actor, step * CombatService.STEP_NANOS);
        }
        assertTrue(combat.finishLeaving(actor, Instant.EPOCH, persistence));
        Player stored = persistence.load("player/ada");
        assertEquals(new Cell(3, 2), stored.location().orElseThrow().cell());
        var recovered = stored.ownership().possessions().receipt(order.id()).orElseThrow();
        assertEquals(order, recovered.order());
        assertEquals(PossessionReceipt.Result.APPLIED, recovered.result());
        assertEquals(sword.pieceId(), recovered.affectedPiece());
        assertTrue(stored.ownership().possessions().hands().values().stream().anyMatch(piece -> piece.pieceId().equals(sword.pieceId())));
    }

    /**
     * Walk toward the bundled orc, bind a confirmed sword and prove no hit or cost before release or on replay.
     * @throws IOException if a fixture or equipment booking cannot be read or written
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/A")
    void releasesOneConfirmedAttackAgainstTheBundledOrc() throws IOException {
        Instance first = worlds.createInstance(EXERCISE);
        Instance second = worlds.createInstance(EXERCISE);
        var sword = piece(Kind.SWORD);
        Player actor = player("Ada", sword);
        Visit visit = enter(actor, first, "start");
        equip(visit, sword);
        combat.advance(visit, 0);
        assertEquals(RANGE, combat.submit(visit, order(ATTACK, orc(first))).decision());
        assertEquals(TARGET, combat.submit(visit, order(ATTACK, orc(second))).decision());
        assertEquals(TARGET, combat.submit(visit, order(ATTACK, target(visit))).decision());
        assertEquals(CombatActionId.ATTACK, CombatActionId.parse("combat-action:attack"));
        assertThrows(IllegalArgumentException.class, () -> CombatActionId.parse("combat-action:unknown"));

        assertEquals(PlayerVisits.MoveResult.ACCEPTED, visits.requestMove(visit, new Cell(3, 2), RUN, 0));
        advance(visit, 1, 15);
        assertEquals(new Cell(3, 2), visit.location().cell());
        Order attack = order(ATTACK, orc(first));
        var receipt = combat.submit(visit, attack);
        assertEquals(ACCEPTED, receipt.decision());
        assertEquals(17, receipt.dueStep());
        assertEquals(receipt, combat.submit(visit, attack));
        assertTrue(combat.advance(visit, 16).isEmpty());
        assertEquals(30, first.npcs().getFirst().health());
        assertEquals(12, actor.combatVitals().energy());
        assertEquals(ACCEPTED, combat.advance(visit, 17).getFirst().result());
        assertEquals(18, first.npcs().getFirst().health());
        assertEquals(30, second.npcs().getFirst().health());
        assertEquals(10, actor.combatVitals().energy());
        assertEquals(12, combat.threat(visit, orc(first)));
        assertEquals(receipt, combat.submit(visit, attack));
        assertEquals(10, actor.combatVitals().energy());
        assertThrows(IllegalArgumentException.class, () -> combat.submit(visit, new Order(attack.id(), HEAL, target(visit))));
        assertThrows(IllegalStateException.class, () -> combat.advance(visit, 17));
        assertThrows(IllegalStateException.class, () -> combat.advance(visit, 19));
    }

    /**
     * Award an exact confirmed sword tenth after release, and retain it across replacement, booking and restart.
     * @throws IOException if a real fixture or durable booking cannot be read or written
     */
    @Test
    @Tag("JADV-245/L")
    void practicesTheActualWeaponAndRetainsItsOriginalReceipt() throws IOException {
        var area = run("practice-arena", false, false, false);
        var sword = piece(Kind.SWORD);
        var player = player("Ada", sword);
        var visit = enter(player, area, "near");
        equip(visit, sword);
        assertFalse(persistence.<Player>load("player/ada").attributes().values().containsKey("weaponPractice"));
        assertEquals(150, player.weaponPractice().rank(Weapon.SWORD));
        combat.advance(visit, 0);
        var current = combat.personal(visit, null, Instant.EPOCH);
        var binding = current.abilities().getFirst();
        assertEquals(150, current.practice().get("SWORD"));
        assertEquals(sword.pieceId().toString(), binding.equipment());
        assertTrue(combat.personal(visit, null).practice().isEmpty());
        assertEquals(TARGET, combat.submit(visit, order(ATTACK, target(visit))).decision());
        var attack = new Order(UUID.randomUUID(), ATTACK, orc(area), false, 0, binding);
        var receipt = combat.submit(visit, attack);
        assertEquals(ACCEPTED, receipt.decision());
        combat.advance(visit, 1);
        assertEquals(150, player.weaponPractice().rank(Weapon.SWORD));
        assertEquals(ACCEPTED, combat.advance(visit, 2).getFirst().result());
        assertEquals(151, player.weaponPractice().rank(Weapon.SWORD));
        assertEquals(150, player.weaponPractice().rank(Weapon.FIST));
        assertEquals(receipt, combat.submit(visit, attack));
        var staleRank = new Order(UUID.randomUUID(), ATTACK, orc(area), false, 0, binding);
        assertEquals(CombatService.Decision.ABILITY_CHANGED, combat.submit(visit, staleRank).decision());

        Player former = persistence.load("player/ada");
        assertEquals(150, former.weaponPractice().rank(Weapon.SWORD));
        Visit replacement = enter(former, area, "near");
        assertEquals(151, former.weaponPractice().rank(Weapon.SWORD));
        book(replacement, PossessionReceipt.Action.UNEQUIP, sword);
        persistence.save(area);
        start();
        Player restored = persistence.load("player/ada");
        assertEquals(151, restored.weaponPractice().rank(Weapon.SWORD));
        assertEquals(150, restored.weaponPractice().rank(Weapon.FIST));
        var restoredVisit = visits.restore(restored);
        assertTrue(combat.personal(restoredVisit, attack.id()).practiceBooked());
        assertEquals(CombatService.Decision.RELEASE_RECORDED, combat.submit(restoredVisit, attack).decision());

        var views = new PersonalViews(visits, persistence, combat);
        var account = accountWorld(views);
        var status = Play.newBuilder().setCombatOrder(CombatOrder.newBuilder().setOperation(CombatOrder.Operation.STATUS)
                .setOrderId(attack.id().toString())).build();
        var original = account.play(restoredVisit, status, 1, views.open(restoredVisit)).getPlay().getCombatState();
        assertEquals(CombatService.Decision.RELEASE_RECORDED.name(), original.getDecision());
        assertEquals(attack.id().toString(), original.getOrderId());
        assertEquals(151, original.getWeaponPracticeOrThrow("SWORD"));
        var witness = visits.enter(player("Witness"), restoredVisit.location().areaId(), "far");
        var other = account.play(witness, status, 2, views.open(witness)).getPlay().getCombatState();
        assertTrue(other.getDecision().isEmpty());
        assertEquals(150, other.getWeaponPracticeOrThrow("SWORD"));
        assertEquals(151, restored.weaponPractice().rank(Weapon.SWORD));
    }

    /**
     * Check both level ceilings and exclusions using actual fully mitigated and nonordinary attacks.
     * @throws IOException if the fixture definitions or visits cannot be initialized
     */
    @Test
    @Tag("JADV-245/L")
    void excludesFullyDefendedTargetsBossesAndIsolatedBalanceProbes() throws IOException {
        var shielded = new NpcTemplate("practice-shield", "Practice shield", 30,
                new NpcDefense(0, 10_000, 10_000, 0, 0, "", 0));
        persistence.save(shielded);
        var map = new Map("training-shield", 6, 3, new Cell(2, 1), java.util.Map.of(),
                List.of(new NpcPlacement("guard", new Cell(3, 1), "npc:practice-shield")));
        persistence.save(map);
        var defended = worlds.createInstance(map.id());
        var trainee = player("Mira");
        var defendedVisit = enter(trainee, defended, "start");
        combat.advance(defendedVisit, 0);
        assertEquals(ACCEPTED, combat.submit(defendedVisit, order(ATTACK, orc(defended))).decision());
        combat.advance(defendedVisit, 1);
        var stopped = combat.advance(defendedVisit, 2).getFirst();
        assertEquals(0, stopped.damage());
        assertEquals(150, trainee.weaponPractice().rank(Weapon.FIST));

        var bossMap = run("practice-boss", false, false, false);
        var config = new RunDefinition("practice-boss", new AreaId("zone:uebungsplatz"), new Cell(0, 0), "near",
                new RunDefinition.Limits(2, 60, 30, 10), List.of(),
                List.of(new RunDefinition.Stage("victory", "guard", true, "")));
        persistence.save(new RunCatalog(List.of(config)));
        var bossVisit = enter(player("Kai"), bossMap, "near");
        Instant time = Instant.parse("2026-04-04T10:00:00Z");
        combat.advance(bossVisit, 3, time, java.util.Map.of());
        assertEquals(ACCEPTED, combat.submit(bossVisit, order(ATTACK, orc(bossMap))).decision());
        combat.advance(bossVisit, 4, time, java.util.Map.of());
        var bossHit = combat.advance(bossVisit, 5, time, java.util.Map.of()).releases().getFirst();
        assertTrue(bossHit.damage() > 0);
        assertEquals(150, bossVisit.player().weaponPractice().rank(Weapon.FIST));

        var trialArea = run("practice-probe", false, false, false);
        var trialVisit = enter(player("Sam"), trialArea, "near");
        var probe = CombatService.forBalanceTrial(visits, null, new java.util.Random(1));
        probe.advance(trialVisit, 0);
        assertEquals(ACCEPTED, probe.submit(trialVisit, order(ATTACK, orc(trialArea))).decision());
        probe.advance(trialVisit, 1);
        assertTrue(probe.advance(trialVisit, 2).getFirst().damage() > 0);
        assertEquals(150, trialVisit.player().weaponPractice().rank(Weapon.FIST));

        var practice = WeaponPractice.baseline();
        for (int count = 0; count < 30; count++) {
            practice = practice.advance(UUID.randomUUID(), java.util.Map.of(Weapon.SWORD, 1));
        }
        assertEquals(170, practice.rank(Weapon.SWORD));
        practice = practice.advance(UUID.randomUUID(), java.util.Map.of(Weapon.SWORD, 2, Weapon.DAGGER, 2));
        assertEquals(171, practice.rank(Weapon.SWORD));
        assertEquals(151, practice.rank(Weapon.DAGGER));
        practice = practice.advance(UUID.randomUUID(), java.util.Map.of(Weapon.SWORD, 1));
        assertEquals(171, practice.rank(Weapon.SWORD));
    }

    /**
     * Reject a class shortcut with an equal rank supplied by a different active direction.
     * @throws IOException if the visit cannot be initialized
     */
    @Test
    @Tag("JADV-233/E")
    void revalidatesTheExactClassSourceWhenDue() throws IOException {
        var area = run("practice-specialization", false, false, false);
        var actor = player("Jo");
        var career = new Career(Profession.MAGE).advance(4_500).learn("fire").learn("frost");
        career = career.specialize("fire", career.version());
        actor.publishCareer(career, career.fullVitals());
        var visit = enter(actor, area, "near");
        combat.advance(visit, 0);
        var binding = combat.personal(visit, null, Instant.EPOCH).abilities().stream()
                .filter(ability -> ability.action() == CombatActionId.FIREBALL).findFirst().orElseThrow();
        var action = new Order(UUID.randomUUID(), CombatActionId.FIREBALL, orc(area), false, 0, binding);
        assertEquals(ACCEPTED, combat.submit(visit, action).decision());
        var frost = career.specialize("frost", career.version());
        actor.publishCareer(frost, frost.fullVitals());
        var current = combat.personal(visit, null, Instant.EPOCH).abilities().stream()
                .filter(ability -> ability.action() == CombatActionId.FIREBALL).findFirst().orElseThrow();
        assertEquals(binding.rankTenths(), current.rankTenths());
        assertFalse(binding.source().equals(current.source()));
        combat.advance(visit, 1);
        assertEquals(CombatService.Decision.ABILITY_CHANGED, combat.advance(visit, 2).getFirst().result());
    }

    /**
     * Keep an independently paid mage school locked without blocking another school.
     * @throws IOException if the fixture or its authorized actors cannot be restored
     */
    @Test
    @Tag("JADV-225/Q")
    void locksOnlyTheReleasedSchoolAndProjectsItsExactDirectionRank() throws IOException {
        var area = run("separate-schools", false, false, false);
        var actor = player("Sian");
        train(actor, Profession.MAGE, "fire");
        var visit = enter(actor, area, "near");
        var npc = orc(area);
        combat.advance(visit, 0);
        assertEquals(CombatService.Decision.TRAINING, combat.submit(visit, order(CombatActionId.ARCANE_SCHOOL, npc)).decision());
        var rule = combat.personal(visit, null, Instant.EPOCH).abilities().stream()
                .filter(ability -> ability.action() == CombatActionId.FIRE_SCHOOL).findFirst().orElseThrow();
        assertEquals(10, rule.rankTenths());
        assertEquals(ACCEPTED, combat.submit(visit, order(CombatActionId.FIRE_SCHOOL, npc)).decision());
        combat.advance(visit, 1);
        assertTrue(combat.advance(visit, 2).stream().anyMatch(release -> release.damage() > 0));
        assertEquals(CombatService.Decision.COOLDOWN, combat.submit(visit, order(CombatActionId.FIREBALL, npc)).decision());
        assertEquals(ACCEPTED, combat.submit(visit, order(CombatActionId.FROST_FIELD, npc)).decision());
    }

    /**
     * Cancel a double strike when its second original weapon has changed during windup.
     * @throws IOException if a persistent equipment operation cannot complete
     */
    @Test
    @Tag("JADV-225/Q")
    void doubleStrikeBindsBothOriginalWeaponsBeforeItsRelease() throws IOException {
        var area = run("double-strike", false, false, false);
        var sword = piece(Kind.SWORD);
        var dagger = piece(Kind.OFF_HAND_BLADE);
        var replacement = piece(Kind.OFF_HAND_BLADE);
        var actor = player("Rowan", sword, dagger, replacement);
        train(actor, Profession.WARRIOR, "arms");
        var visit = enter(actor, area, "near");
        equip(visit, sword);
        combat.advance(visit, 0);
        var npc = orc(area);
        assertEquals(EQUIPMENT, combat.submit(visit, order(CombatActionId.DOUBLE_STRIKE, npc)).decision());
        equip(visit, dagger);
        var shown = combat.personal(visit, null, Instant.EPOCH).abilities().stream()
                .filter(ability -> ability.action() == CombatActionId.DOUBLE_STRIKE).findFirst().orElseThrow();
        assertEquals(sword.pieceId().toString(), shown.equipment());
        assertEquals(dagger.pieceId().toString(), shown.offHand());
        var original = order(CombatActionId.DOUBLE_STRIKE, npc);
        assertEquals(ACCEPTED, combat.submit(visit, original).decision());
        book(visit, PossessionReceipt.Action.UNEQUIP, dagger);
        equip(visit, replacement);
        combat.advance(visit, 1);
        assertEquals(EQUIPMENT, combat.advance(visit, 2).getFirst().result());
        var next = combat.submit(visit, order(CombatActionId.DOUBLE_STRIKE, npc));
        assertEquals(ACCEPTED, next.decision());
        combat.advance(visit, 3);
        assertTrue(combat.advance(visit, 4).stream().anyMatch(release -> release.damage() > 0));
    }

    /**
     * Grant a nearby observer visibility while withdrawing the exact prior alias from a distant observer.
     * @throws IOException if a visit or personal fog snapshot cannot be created
     */
    @Test
    @Tag("JADV-225/Q")
    void grantsConcealmentSeparatelyForEachObserver() throws IOException {
        var area = run("observer-concealment", false, false, false);
        var actor = player("Rowan");
        train(actor, Profession.ROGUE, "assassin");
        var rogue = enter(actor, area, "near");
        var nearby = enter(player("Mira"), area, "far");
        var distant = enter(player("Tarin"), area, "start");
        var observer = new PersonalViews(visits, persistence, combat);
        var closeFrame = observer.open(nearby);
        var farFrame = observer.open(distant);
        combat.advance(rogue, 0);
        long original = observer.frame(farFrame, 0, true).getActorsList().stream()
                .filter(visible -> "Rowan".equals(visible.getName())).findFirst().orElseThrow().getReference();
        assertTrue(combat.observable(distant, rogue));
        assertEquals(ACCEPTED, combat.submit(rogue, order(CombatActionId.STEALTH, target(rogue))).decision());
        combat.advance(rogue, 1);
        assertTrue(combat.observable(nearby, rogue));
        assertFalse(combat.observable(distant, rogue));
        assertTrue(observer.combatTarget(farFrame, original).isEmpty());
        assertFalse(observer.approach(farFrame, original, CombatService.STEP_NANOS));
        assertTrue(observer.frame(closeFrame, 0, true).getActorsList().stream().anyMatch(visible -> "Rowan".equals(visible.getName())));
        assertFalse(observer.frame(farFrame, 0, true).getActorsList().stream().anyMatch(visible -> "Rowan".equals(visible.getName())));
    }

    /**
     * Recheck the original group at every fixed healing pulse.
     * @throws IOException if a confirmed encounter cannot be initialized
     */
    @Test
    @Tag("JADV-245/P")
    void groupCircleOnlyHealsPresentMembersOfTheCurrentGroup() throws IOException {
        var area = run("circle-membership", false, false, false);
        var priest = player("Priest");
        train(priest, Profession.PRIEST, "renewal");
        var caster = enter(priest, area, "near");
        var ally = enter(player("Ally"), area, "far");
        wound(caster, 10);
        wound(ally, 5);
        var group = java.util.Map.of(caster.playerId(), "party", ally.playerId(), "party");
        combat.advance(caster, 0, Instant.EPOCH, group);
        var spell = order(CombatActionId.GROUP_CIRCLE, target(caster));
        assertEquals(ACCEPTED, combat.submit(caster, spell).decision());
        var first = combat.advance(caster, 1, Instant.EPOCH.plusMillis(50), group);
        assertEquals(11, first.releases().getFirst().healing());
        int withdrawn = ally.player().combatVitals().health();
        combat.advance(caster, 2, Instant.EPOCH.plusMillis(100), java.util.Map.of());
        var following = combat.advance(caster, 3, Instant.EPOCH.plusMillis(150), java.util.Map.of());
        assertEquals(4, following.releases().getFirst().healing());
        assertEquals(withdrawn, ally.player().combatVitals().health());
    }

    /**
     * Reject a lethal expense and then publish the exact 15 percent debit jointly with effective healing.
     * @throws IOException if the current participants cannot be stored
     */
    @Test
    @Tag("JADV-245/P")
    void sacrificeChargesTheOriginalHealthLimitAndLeavesAtLeastOneLife() throws IOException {
        var area = run("sacrifice-reserve", false, false, false);
        var paladin = player("Paladin");
        train(paladin, Profession.PALADIN, "vindicator");
        var source = enter(paladin, area, "near");
        var ally = enter(player("Ally"), area, "far");
        var group = java.util.Map.of(source.playerId(), "party", ally.playerId(), "party");
        int expense = (int) Math.ceilDiv(15L * paladin.combatVitals().healthLimit(), 100L);
        wound(source, paladin.combatVitals().healthLimit() - expense);
        wound(ally, 10);
        combat.advance(source, 0, Instant.EPOCH, group);
        assertEquals(RESOURCE, combat.submit(source, order(CombatActionId.SACRIFICE, target(ally))).decision());
        wound(source, paladin.combatVitals().healthLimit() - expense - 1);
        assertEquals(ACCEPTED, combat.submit(source, order(CombatActionId.SACRIFICE, target(ally))).decision());
        var confirmed = combat.advance(source, 1, Instant.EPOCH.plusMillis(50), group);
        assertEquals(1, paladin.combatVitals().health());
        assertEquals(expense, confirmed.usage().get(source.playerId()).life());
        assertEquals(10, confirmed.releases().getFirst().healing());
    }

    /**
     * Keep the short combat recall scoped to the current death, original caster, and current group.
     * @throws IOException if a current exact actor cannot be restored
     */
    @Test
    @Tag("JADV-245/P")
    void recallsOnlyTheBoundDeathAndConsumesTheOriginalOfferOnce() throws IOException {
        var area = run("bounded-recall", false, false, false);
        var priest = player("Priest");
        train(priest, Profession.PRIEST, "devotion");
        var caster = enter(priest, area, "near");
        var dead = enter(player("Ally"), area, "far");
        wound(dead, dead.player().combatVitals().healthLimit());
        var group = java.util.Map.of(caster.playerId(), "party", dead.playerId(), "party");
        combat.advance(caster, 0, Instant.EPOCH, group);
        var order = order(CombatActionId.COMBAT_RECALL, target(dead));
        assertEquals(ACCEPTED, combat.submit(caster, order).decision());
        combat.advance(caster, 1, Instant.EPOCH.plusMillis(50), group);
        combat.advance(caster, 2, Instant.EPOCH.plusMillis(100), group);
        assertEquals(order.id(), combat.revivalOffer(dead).orElseThrow().id());
        var position = dead.location();
        assertFalse(combat.revive(dead, UUID.randomUUID()));
        assertFalse(combat.revive(dead, order.id(), java.util.Map.of()));
        assertFalse(order.id().equals(combat.personal(dead, null, Instant.EPOCH, java.util.Map.of()).revival().id()));
        assertFalse(dead.player().combatVitals().alive());
        assertTrue(combat.revive(dead, order.id()));
        assertFalse(combat.revive(dead, order.id()));
        assertEquals(position, dead.location());
        assertEquals(Math.max(1, dead.player().combatVitals().healthLimit() / 4), dead.player().combatVitals().health());
    }

    /**
     * Keep a legal attack on its original target if the guardian is within ally range but outside the NPC's reach.
     * @throws IOException if the fixture or its visits cannot be initialized
     */
    @Test
    @Tag("JADV-225/Q")
    void interceptChecksTheAttackersCurrentReachToTheGuard() throws IOException {
        var area = run("interception-reach", false, false, false);
        var defender = player("Defender");
        train(defender, Profession.WARRIOR, "defender");
        var guard = enter(defender, area, "far");
        var ally = enter(player("Ally"), area, "near");
        var group = java.util.Map.of(guard.playerId(), "party", ally.playerId(), "party");
        int before = ally.player().combatVitals().health();
        int guardsLife = guard.player().combatVitals().health();
        combat.advance(ally, 0, Instant.EPOCH, group);
        assertEquals(ACCEPTED, combat.submit(guard, order(CombatActionId.INTERCEPT, target(ally))).decision());
        assertEquals(ACCEPTED, combat.submit(ally, order(ATTACK, orc(area))).decision());
        for (long step = 1; step <= 3; step++) {
            combat.advance(ally, step, Instant.EPOCH.plusMillis(step * 50), group);
        }
        assertTrue(ally.player().combatVitals().health() < before);
        assertEquals(guardsLife, guard.player().combatVitals().health());
    }

    /**
     * Keep the bounded spirit tied to the original caster and hostile target across its paid releases.
     * @throws IOException if the fixture or its visits cannot be initialized
     */
    @Test
    @Tag("JADV-245/P")
    void elementalSpiritMakesExactlyThreePaidReleasesWithoutCreatingALootActor() throws IOException {
        var area = run("bound-spirit", false, false, false);
        var mage = player("Mage");
        train(mage, Profession.MAGE, "arcane");
        var caster = enter(mage, area, "near");
        var target = orc(area);
        area.npcs().getFirst().setHealth(30);
        combat.advance(caster, 0);
        var order = order(CombatActionId.ELEMENTAL_SPIRIT, target);
        assertEquals(ACCEPTED, combat.submit(caster, order).decision());
        var released = new java.util.ArrayList<Long>();
        for (long step = 1; step <= 23; step++) {
            combat.advance(caster, step).stream().filter(result -> result.order().equals(order) && result.result() == ACCEPTED)
                    .map(CombatService.Release::step).forEach(released::add);
        }
        assertEquals(List.of(2L, 12L, 22L), released);
        assertEquals(1, area.npcs().size());
        assertEquals(target, orc(area));
    }

    /**
     * Prepare an exact health deficit while preserving ordinary resource limits and effects.
     * @param visit current fixture actor
     * @param missing confirmed amount below full health
     */
    private void wound(Visit visit, int missing) {
        var vitals = visit.player().combatVitals();
        visits.publishCombat(visit, vitals.withValues(vitals.healthLimit() - missing, vitals.energy()), visit.player().combatEffects());
    }

    /**
     * Give an authorized fixture character one confirmed direction without sharing runtime state.
     * @param actor fixture character before admission
     * @param profession original class
     * @param direction exact learned direction of that class
     */
    private static void train(Player actor, Profession profession, String direction) {
        var learned = new Career(profession).advance(4_500).learn(direction);
        var career = learned.specialize(direction, learned.version());
        actor.publishCareer(career, career.fullVitals());
    }

    /**
     * Verify the harmful segment and both admission-time and release-time line checks.
     * @throws IOException if fixture or equipment snapshots cannot be read or written
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/B")
    @Tag("JADV-245/I")
    void rejectsIntermediateGateTerrainAndProtection() throws IOException {
        var weapon = piece(Kind.TWO_HANDED);
        Player actor = player("Ari", weapon);
        Instance gateRun = run("gate-arena", true, false, false);
        Visit gate = enter(actor, gateRun, "start");
        equip(gate, weapon);
        combat.advance(gate, 0);
        assertEquals(BLOCKED, combat.submit(gate, order(ATTACK, orc(gateRun))).decision());
        gateRun.setGateOpen("barrier", true);
        Order attack = order(ATTACK, orc(gateRun));
        assertEquals(ACCEPTED, combat.submit(gate, attack).decision());
        combat.advance(gate, 1);
        gateRun.setGateOpen("barrier", false);
        assertEquals(BLOCKED, combat.advance(gate, 2).getFirst().result());
        assertEquals(30, gateRun.npcs().getFirst().health());
        assertEquals(12, actor.combatVitals().energy());
        assertEquals(0, combat.threat(gate, orc(gateRun)));
        assertFalse(combat.inCombat(gate));

        Instance protectedRun = run("protected-arena", false, true, false);
        Visit protectedVisit = enter(actor, protectedRun, "start");
        combat.advance(protectedVisit, 2);
        assertEquals(PROTECTED, combat.submit(protectedVisit, order(ATTACK, orc(protectedRun))).decision());
        var target = protectedRun.npcs().getFirst();
        var protectedHint = combat.attackHints(protectedVisit, List.of(target)).get(target.npcId());
        assertEquals(PROTECTED, protectedHint.decision());
        assertEquals(2, protectedHint.range());
        assertTrue(protectedHint.protectedPath());
        assertFalse(protectedRun.map().isProtected(protectedVisit.location().cell()));
        assertFalse(protectedRun.map().isProtected(protectedRun.npcs().getFirst().placement().orElseThrow().position()));

        Instance wallRun = run("wall-arena", false, false, true);
        Visit wallVisit = enter(actor, wallRun, "start");
        combat.advance(wallVisit, 2);
        assertEquals(BLOCKED, combat.submit(wallVisit, order(ATTACK, orc(wallRun))).decision());
    }

    /**
     * Require the exact equipment piece and visit even after an order has been accepted.
     * @throws IOException if equipment or area snapshots cannot be read or written
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/C")
    void cancelsWindupOnEquipmentChangeAndReentry() throws IOException {
        var firstWeapon = piece(Kind.SWORD);
        var secondWeapon = piece(Kind.SWORD);
        Player actor = player("Mika", firstWeapon, secondWeapon);
        Instance area = run("reentry", false, false, false);
        Visit original = enter(actor, area, "near");
        equip(original, firstWeapon);
        combat.advance(original, 0);
        assertEquals(ACCEPTED, combat.submit(original, order(ATTACK, orc(area))).decision());
        combat.advance(original, 1);
        book(original, PossessionReceipt.Action.UNEQUIP, firstWeapon);
        equip(original, secondWeapon);
        assertEquals(EQUIPMENT, combat.advance(original, 2).getFirst().result());
        assertEquals(30, area.npcs().getFirst().health());

        Order action = order(ATTACK, orc(area));
        var receipt = combat.submit(original, action);
        var replacement = enter(actor, area, "near");
        assertThrows(IllegalStateException.class, () -> combat.submit(original, action));
        assertEquals(INTERRUPTED, combat.advance(replacement, 3).getFirst().result());
        assertEquals(receipt, combat.submit(replacement, action));
        combat.advance(replacement, 4);
        assertEquals(30, area.npcs().getFirst().health());
        assertEquals(12, actor.combatVitals().energy());
    }

    /**
     * Decide a defense, a heal and lethal incoming damage from the same pre-effect health.
     * @throws IOException if a fixture cannot be read or written
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/D")
    void combinesDefenseDamageAndHealingBeforeDecidingDeath() throws IOException {
        var sword = piece(Kind.SWORD);
        var shield = piece(Kind.SHIELD);
        Instance area = run("effect-arena", false, false, false);
        Player fighter = player("Fia", sword, shield);
        fighter.publishCombatVitals(new CombatVitals(1, 12));
        Player support = player("Kim");
        Visit near = enter(fighter, area, "near");
        Visit ally = enter(support, area, "far");
        equip(near, sword);
        equip(near, shield);
        combat.advance(near, 0);
        assertEquals(EQUIPMENT, combat.submit(ally, order(BLOCK, target(ally))).decision());
        assertEquals(TARGET, combat.submit(near, order(BLOCK, target(ally))).decision());
        assertEquals(ACCEPTED, combat.submit(near, order(ATTACK, orc(area))).decision());
        advance(near, 1, 2);
        assertEquals(ACCEPTED, combat.submit(near, order(BLOCK, target(near))).decision());
        assertEquals(ACCEPTED, combat.submit(ally, order(HEAL, target(near))).decision());
        assertEquals(2, combat.advance(near, 3).size());
        assertEquals(4, fighter.combatVitals().health());
        assertEquals(9, fighter.combatVitals().energy());
        assertEquals(10, support.combatVitals().energy());
        assertTrue(combat.revivalOffer(near).isEmpty());
        assertTrue(combat.inCombat(near));

        assertEquals(ACCEPTED, combat.submit(ally, order(HEAL, target(near))).decision());
        combat.advance(near, 4);
        assertEquals(12, fighter.combatVitals().health());
        assertEquals(ACCEPTED, combat.submit(near, order(ATTACK, orc(area))).decision());
        advance(near, 5, 6);
        assertEquals(12, fighter.combatVitals().health());
        combat.advance(near, 7);
        assertEquals(2, fighter.combatVitals().health());
    }

    /**
     * Verify the independent clocks and authority of an identified gait and a released block.
     * @throws IOException if a test fixture or personal projection cannot be persisted
     */
    @Test
    @Tag("JADV-219")
    @Tag("JADV-219/H")
    @Tag("JADV-245")
    @Tag("JADV-245/K")
    void runningPlayerKeepsConfirmedGaitAcrossReleasedBlockAndEquipmentChange() throws IOException {
        var floors = new Chunk(new ChunkPosition(0, 0), java.util.Collections.nCopies(3, ".".repeat(24)));
        var map = new Map("stride-view", new Terrain(24, 3, List.of(floors)), new Cell(1, 1), java.util.Map.of(),
                List.of(), java.util.Map.of("near", new Cell(1, 2), "late", new Cell(1, 0), "far", new Cell(22, 1)), List.of());
        persistence.save(map);
        var area = worlds.createInstance(map.id());
        var shield = piece(Kind.SHIELD);
        var actor = enter(player("Cai", shield), area, "start");
        var views = new PersonalViews(visits, persistence, combat);
        var witness = views.open(enter(player("Nia"), area, "near"));
        var far = views.open(enter(player("Uli"), area, "far"));
        equip(actor, shield);
        combat.advance(actor, 0);
        assertEquals(PlayerVisits.MoveResult.ACCEPTED, visits.requestMove(actor, new Cell(9, 1), RUN, 0));
        assertEquals("IDLE", animationMember(views, witness, "Cai").getAnimation());
        advance(actor, 1, 5);
        var running = animationMember(views, witness, "Cai");
        assertEquals("RUN", running.getAnimation());
        assertEquals(2.5, running.getX());
        assertEquals(Math.PI / 2, running.getHeading());
        assertEquals(5, running.getAnimationStartStep());

        var accepted = combat.submit(actor, order(BLOCK, target(actor)));
        assertEquals(ACCEPTED, accepted.decision());
        assertFalse(animationMember(views, witness, "Cai").hasGesture());
        combat.advance(actor, accepted.dueStep());
        var blocking = animationMember(views, witness, "Cai");
        assertEquals("RUN", blocking.getAnimation());
        assertEquals(running.getAnimationStartStep(), blocking.getAnimationStartStep());
        assertEquals(ActorGesture.Kind.BLOCK, blocking.getGesture().getKind());
        assertEquals(accepted.dueStep(), blocking.getGesture().getStartStep());
        assertFalse(blocking.hasTargetX());
        assertFalse(blocking.hasTargetY());
        assertFalse(blocking.hasInspection());
        var anonymous = views.frame(far, 0, true).getActorsList().stream()
                .filter(row -> row.getX() == running.getX()).findFirst().orElseThrow();
        assertEquals(0, anonymous.getReference());
        assertFalse(anonymous.hasAnimationStartStep());
        assertFalse(anonymous.hasGesture());

        var late = views.open(enter(player("Mara"), area, "late"));
        combat.advance(actor, 7);
        var later = animationMember(views, late, "Cai");
        assertEquals(.1, later.getElapsed(), 1e-9);
        assertEquals(.05, later.getGesture().getElapsed(), 1e-9);
        assertEquals(blocking.getGesture().getStartStep(), later.getGesture().getStartStep());
        book(actor, PossessionReceipt.Action.UNEQUIP, shield);
        combat.advance(actor, 8);
        var unblocked = animationMember(views, witness, "Cai");
        assertEquals("RUN", unblocked.getAnimation());
        assertEquals(running.getAnimationStartStep(), unblocked.getAnimationStartStep());
        assertFalse(unblocked.hasGesture());

        equip(actor, shield);
        assertEquals(ACCEPTED, combat.submit(actor, order(BLOCK, target(actor))).decision());
        combat.advance(actor, 9);
        assertTrue(animationMember(views, witness, "Cai").hasGesture());
        combat.stopControls(actor);
        assertFalse(animationMember(views, witness, "Cai").hasGesture());
        assertEquals(PlayerVisits.MoveResult.ACCEPTED,
                visits.requestMove(actor, new Cell(4, 1), WALK, 9 * CombatService.STEP_NANOS));
        advance(actor, 10, 19);
        var walking = animationMember(views, witness, "Cai");
        assertEquals("WALK", walking.getAnimation());
        assertEquals(19, walking.getAnimationStartStep());
        assertEquals(3.5, walking.getX());
    }

    /**
     * Read a known player from a fresh personally filtered frame at the current area step.
     * @param views server projection service
     * @param observer exact viewing session
     * @param name display name of the identified actor
     * @return currently released appearance at identity detail
     * @throws IOException if the personal view cannot be read or saved
     */
    private static VisibleActor animationMember(PersonalViews views, PersonalViews.Session observer, String name) throws IOException {
        return views.frame(observer, 0, true).getActorsList().stream().filter(row -> name.equals(row.getName()))
                .findFirst().orElseThrow();
    }

    /**
     * Revalidate each paid channel pulse and interrupt on confirmed movement or insufficient energy.
     * @throws IOException if the test world cannot be opened
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/E")
    void channelsUseSeparatePaymentsAndStopBeforeAnInvalidPulse() throws IOException {
        Instance area = run("channel-arena", false, false, false);
        Player moving = player("Lou");
        Player tired = player("Pat");
        moving.publishCombatVitals(new CombatVitals(5, 12));
        tired.publishCombatVitals(new CombatVitals(5, 3));
        Visit mover = enter(moving, area, "start");
        Visit drained = enter(tired, area, "far");
        combat.advance(mover, 0);
        Order channel = order(CHANNEL_HEAL, target(mover));
        var receipt = combat.submit(mover, channel);
        assertEquals(ACCEPTED, receipt.decision());
        assertEquals(ACCEPTED, combat.submit(drained, order(CHANNEL_HEAL, target(drained))).decision());
        assertEquals(PlayerVisits.MoveResult.ACCEPTED, visits.requestMove(mover, new Cell(1, 2), RUN, 0));
        advance(mover, 1, 3);
        var second = combat.advance(mover, 4);
        assertEquals(List.of(ACCEPTED, RESOURCE), second.stream().map(CombatService.Release::result).toList());
        assertEquals(9, tired.combatVitals().health());
        assertEquals(1, tired.combatVitals().energy());
        assertEquals(13, moving.combatVitals().health());
        assertEquals(8, moving.combatVitals().energy());
        assertEquals(INTERRUPTED, combat.advance(mover, 5).getFirst().result());
        assertEquals(new Cell(1, 2), mover.location().cell());
        assertTrue(combat.advance(mover, 6).isEmpty());
        assertEquals(receipt, combat.submit(mover, channel));
        assertEquals(13, moving.combatVitals().health());
        assertEquals(8, moving.combatVitals().energy());
    }

    /**
     * Check the sole exact revival token, the personal tail and a blocked start with an independent visit.
     * @throws IOException if a fixture cannot be read or written
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/F")
    @Tag("JADV-225/O")
    void revivesOnlyWithAnExactOfferAfterTheTailAndCheckedEntry() throws IOException {
        Instance area = run("revival-arena", false, false, false);
        Player actor = player("Pax");
        actor.publishCombatVitals(new CombatVitals(10, 12));
        Visit visit = enter(actor, area, "near");
        combat.advance(visit, 0);
        assertEquals(ACCEPTED, combat.submit(visit, order(ATTACK, orc(area))).decision());
        advance(visit, 1, 3);
        assertEquals(0, actor.combatVitals().health());
        var offer = combat.revivalOffer(visit).orElseThrow();
        assertEquals(8, offer.earliestStep());
        assertEquals(offer, combat.revivalOffer(visit).orElseThrow());
        assertFalse(combat.personal(visit, null).revivalReady());
        assertEquals(DEAD, combat.submit(visit, order(HEAL, target(visit))).decision());
        assertEquals(PlayerVisits.MoveResult.UNREACHABLE, visits.requestMove(visit, new Cell(2, 2), RUN, 0));
        assertFalse(combat.revive(visit, offer.id()));

        assertTrue(visits.leave(visit));
        Player staleActor = player("Pax");
        Visit returned = enter(staleActor, area, "near");
        assertFalse(staleActor.combatVitals().alive());
        assertTrue(combat.inCombat(returned));
        Player guest = player("Jo");
        Visit guestVisit = enter(guest, area, "start");
        advance(returned, 4, 7);
        assertFalse(combat.revive(returned, offer.id()));
        combat.advance(returned, 8);
        assertFalse(combat.inCombat(returned));
        assertEquals(offer, combat.personal(returned, null).revival());
        assertFalse(combat.personal(returned, null).revivalReady());
        assertFalse(combat.personal(guestVisit, null).revivalReady());
        assertFalse(combat.revive(returned, offer.id()));
        assertTrue(visits.leave(guestVisit));
        assertTrue(combat.personal(returned, null).revivalReady());
        assertFalse(combat.revive(returned, UUID.randomUUID()));
        persistence.save(staleActor);
        Player beforeRevival = persistence.load("player/pax");
        assertEquals(new Cell(3, 2), beforeRevival.location().orElseThrow().cell());
        assertFalse(beforeRevival.combatVitals().alive());
        assertTrue(combat.revive(returned, offer.id()));
        assertFalse(combat.personal(returned, null).revivalReady());
        assertEquals(area.map().start(), returned.location().cell());
        assertEquals(30, staleActor.combatVitals().health());
        persistence.save(staleActor);
        Player afterRevival = persistence.load("player/pax");
        assertEquals(area.map().start(), afterRevival.location().orElseThrow().cell());
        assertEquals(30, afterRevival.combatVitals().health());
        assertFalse(combat.revive(returned, offer.id()));
    }

    /**
     * Restore durable resource and NPC attributes while leaving a prior process's action timing behind.
     * @throws IOException if a fixture or saved state cannot be read or written
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/G")
    void restoresCombatVitalsAndNpcThroughExistingSnapshots() throws IOException {
        Instance area = run("saved-arena", false, false, false);
        Player actor = player("Lee");
        actor.publishCombatVitals(new CombatVitals(16, 12));
        Visit visit = enter(actor, area, "near");
        combat.advance(visit, 100);
        assertEquals(ACCEPTED, combat.submit(visit, order(ATTACK, orc(area))).decision());
        advance(visit, 101, 103);
        assertEquals(6, actor.combatVitals().health());
        assertEquals(11, actor.combatVitals().energy());
        persistence.save(actor);
        persistence.save(area);
        start();
        Player restored = persistence.load("player/lee");
        Visit current = visits.restore(restored);
        Instance restoredArea = persistence.load("instance/" + area.instanceId());
        assertEquals(area.npcs().getFirst().npcId(), restoredArea.npcs().getFirst().npcId());
        assertEquals(24, restoredArea.npcs().getFirst().health());
        assertEquals(6, restored.combatVitals().health());
        assertEquals(11, restored.combatVitals().energy());
        assertTrue(combat.advance(current, 0).isEmpty());
        assertFalse(combat.inCombat(current));
        assertEquals(30, persistence.copy(player("Old")).combatVitals().health());
    }

    /**
     * Verify the disjoint combat and ownership parts of the same snapshot at the normal booking entry point.
     * @throws IOException if a fixture or the committed snapshots cannot be read or written
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/H")
    void booksLivingPossessionsWithCurrentCombatStateAndReplaysAfterDeath() throws IOException {
        var sword = piece(Kind.SWORD);
        var shield = piece(Kind.SHIELD);
        Instance area = run("combined-arena", false, false, false);
        Player actor = player("Ram", sword, shield);
        actor.publishCombatVitals(new CombatVitals(16, 12));
        Visit visit = enter(actor, area, "near");
        equip(visit, sword);
        combat.advance(visit, 0);
        assertEquals(ACCEPTED, combat.submit(visit, order(ATTACK, orc(area))).decision());
        advance(visit, 1, 3);
        assertEquals(6, actor.combatVitals().health());
        assertEquals(10, actor.combatVitals().energy());

        var blockOrder = new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.EQUIP, shield.pieceId());
        var equipped = possessions.submit(visit, blockOrder, Instant.EPOCH);
        assertEquals(PossessionReceipt.Result.APPLIED, equipped.result());
        Player saved = persistence.load("player/ram");
        assertEquals(6, saved.combatVitals().health());
        assertEquals(10, saved.combatVitals().energy());

        assertEquals(ACCEPTED, combat.submit(visit, order(ATTACK, orc(area))).decision());
        advance(visit, 4, 6);
        assertEquals(0, actor.combatVitals().health());
        assertEquals(equipped.attributes(), possessions.submit(visit, blockOrder, Instant.EPOCH).attributes());
        var newOrder = new PossessionReceipt.Order(UUID.randomUUID(), PossessionReceipt.Action.UNEQUIP, shield.pieceId());
        assertEquals(PossessionReceipt.Result.REJECTED, possessions.submit(visit, newOrder, Instant.EPOCH).result());
        Player confirmed = persistence.load("player/ram");
        assertEquals(0, confirmed.combatVitals().health());
        assertEquals(8, confirmed.combatVitals().energy());
        assertEquals(shield.pieceId(), confirmed.ownership().possessions().hands()
                .get(Hand.OFF).pieceId());
    }

    /**
     * Stop a windup or remaining channel pulses only with the exact owning visit and request ID.
     * @throws IOException if the exercise area cannot be opened
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/I")
    @Tag("JADV-225/O")
    void cancelsTheExactOrderBeforeAReleaseAndBetweenChannelPulses() throws IOException {
        Instance area = run("cancel-arena", false, false, false);
        Player actor = player("Uma");
        actor.publishCombatVitals(new CombatVitals(8, 12));
        Visit original = enter(actor, area, "near");
        Visit other = enter(player("Bo"), area, "far");
        combat.advance(original, 0);
        Order attack = order(ATTACK, orc(area));
        Order channel = order(CHANNEL_HEAL, target(original));
        var attackReceipt = combat.submit(original, attack);
        assertEquals(ACCEPTED, attackReceipt.decision());
        assertEquals(List.of(new CombatService.PendingAction(attack.id(), ATTACK, attackReceipt.dueStep(), false)),
                combat.personal(original, null).pending());
        assertTrue(combat.personal(other, null).pending().isEmpty());
        assertFalse(combat.cancel(original, channel.id()));
        assertFalse(combat.cancel(other, attack.id()));
        assertTrue(combat.cancel(original, attack.id()));
        assertTrue(combat.cancel(original, attack.id()));
        assertEquals(attackReceipt, combat.submit(original, attack));
        assertTrue(combat.personal(original, null).pending().isEmpty());
        assertEquals(CombatService.Decision.CANCELLED, combat.personal(original, attack.id()).outcomes().getFirst().result());
        assertTrue(combat.personal(other, attack.id()).outcomes().isEmpty());
        advance(original, 1, 2);
        assertEquals(30, area.npcs().getFirst().health());
        assertEquals(12, actor.combatVitals().energy());
        assertFalse(combat.inCombat(original));

        var channelReceipt = combat.submit(original, channel);
        assertEquals(ACCEPTED, channelReceipt.decision());
        combat.advance(original, 3);
        assertEquals(ACCEPTED, combat.advance(original, 4).getFirst().result());
        assertEquals(12, actor.combatVitals().health());
        assertEquals(10, actor.combatVitals().energy());
        assertTrue(combat.cancel(original, attack.id()));
        assertTrue(combat.cancel(original, channel.id()));
        assertTrue(combat.cancel(original, channel.id()));
        var replacement = enter(actor, area, "near");
        assertThrows(IllegalStateException.class, () -> combat.cancel(original, channel.id()));
        assertFalse(combat.cancel(replacement, channel.id()));
        assertEquals(channelReceipt, combat.submit(replacement, channel));
        assertTrue(combat.personal(replacement, null).pending().isEmpty());
        advance(replacement, 5, 8);
        assertEquals(12, actor.combatVitals().health());
        assertEquals(10, actor.combatVitals().energy());
    }

    /**
     * Resume an idle but still loaded area at the shared current world step with no old phases inherited.
     * @throws IOException if a test area cannot be opened
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/J")
    void resumesAnIdleAreaAtTheCurrentWorldStep() throws IOException {
        Instance first = run("idle-area", false, false, false);
        Instance other = run("working-area", false, false, false);
        Player actor = player("Tia");
        Visit departing = enter(actor, first, "near");
        Visit running = enter(player("Sol"), other, "near");
        combat.advance(departing, 10);
        combat.advance(running, 10);
        Order obsolete = order(ATTACK, orc(first));
        var receipt = combat.submit(departing, obsolete);
        assertEquals(12, receipt.dueStep());
        assertTrue(visits.leave(departing));
        advance(running, 11, 100);

        Visit returning = enter(actor, first, "near");
        Order current = order(ATTACK, orc(first));
        assertThrows(IllegalStateException.class, () -> combat.submit(returning, current));
        assertThrows(IllegalStateException.class, () -> combat.advance(returning, 99));
        var abandoned = combat.advance(returning, 100);
        assertEquals(1, abandoned.size());
        assertEquals(obsolete, abandoned.getFirst().order());
        assertEquals(INTERRUPTED, abandoned.getFirst().result());
        assertEquals(receipt, combat.submit(returning, obsolete));
        assertEquals(12, actor.combatVitals().energy());
        assertEquals(30, first.npcs().getFirst().health());
        assertEquals(102, combat.submit(returning, current).dueStep());
        assertThrows(IllegalStateException.class, () -> combat.advance(returning, 102));
        advance(returning, 101, 102);
        assertEquals(24, first.npcs().getFirst().health());
    }

    /**
     * Report both a successful pulse and the distinct end of future pulses when the caster dies in the same step.
     * @throws IOException if a world or equipment snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/K")
    void reportsTheEndOfOutstandingPulsesExactlyOnceOnDeath() throws IOException {
        Instance area = run("pulse-death", false, false, false);
        var sword = piece(Kind.SWORD);
        Player actor = player("Ira", sword);
        actor.publishCombatVitals(new CombatVitals(16, 12));
        Visit fighter = enter(actor, area, "near");
        Visit helper = enter(player("Bea"), area, "near");
        equip(fighter, sword);
        combat.advance(fighter, 0);
        assertEquals(ACCEPTED, combat.submit(fighter, order(ATTACK, orc(area))).decision());
        combat.advance(fighter, 1);
        assertEquals(ACCEPTED, combat.submit(helper, order(ATTACK, orc(area))).decision());
        combat.advance(fighter, 2);
        Order channel = order(CHANNEL_HEAL, target(fighter));
        var receipt = combat.submit(fighter, channel);
        assertEquals(4, receipt.dueStep());
        combat.advance(fighter, 3);
        assertEquals(6, actor.combatVitals().health());
        var releases = combat.advance(fighter, 4);
        assertTrue(releases.stream().allMatch(result -> result.order().equals(channel)));
        assertEquals(List.of(ACCEPTED, DEAD), releases.stream().map(CombatService.Release::result).toList());
        assertEquals(0, actor.combatVitals().health());
        assertEquals(8, actor.combatVitals().energy());
        assertEquals(receipt, combat.submit(fighter, channel));
        assertTrue(combat.advance(fighter, 5).isEmpty());
        assertTrue(combat.advance(fighter, 6).isEmpty());
    }

    /**
     * Reject a distant NPC on an implicitly open legacy map before walking the full action line.
     * @throws IOException if the large map cannot be read or written
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/L")
    void hugeImplicitMapCannotOverflowCombatRange() throws IOException {
        int size = Integer.MAX_VALUE;
        var map = new Map("large-legacy-area", size, size, new Cell(0, 0), java.util.Map.of(),
                List.of(new NpcPlacement("far-guard", new Cell(size - 1, size - 1), ORC)));
        persistence.save(map);
        Instance area = worlds.createInstance(map.id());
        Player actor = player("Dev");
        Visit visit = enter(actor, area, "start");
        combat.advance(visit, 0);
        assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> assertEquals(RANGE, combat.submit(visit, order(ATTACK, orc(area))).decision()));
        assertEquals(12, actor.combatVitals().energy());
    }

    /**
     * Let a continuing area catch up without backdating newly admitted participants or accepting stale orders.
     * @throws IOException if a test area cannot be opened
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/M")
    void catchesUpAnActiveAreaWithoutRewindingTheWorldClock() throws IOException {
        Instance first = run("fast-area", false, false, false);
        Instance second = run("slow-area", false, false, false);
        Visit fast = enter(player("Nell"), first, "near");
        Visit slow = enter(player("Sia"), second, "near");
        Visit healer = enter(player("Oren"), second, "far");
        combat.advance(fast, 0);
        combat.advance(slow, 0);
        Order pending = order(ATTACK, orc(second));
        assertEquals(2, combat.submit(slow, pending).dueStep());
        Player patient = player("Nia");
        patient.publishCombatVitals(new CombatVitals(9, 12));
        Visit patientVisit = enter(patient, second, "far");
        Order heal = order(HEAL, target(patientVisit));
        assertEquals(1, combat.submit(healer, heal).dueStep());
        advance(fast, 1, 2);

        Visit newVisit = enter(player("Wren"), second, "start");
        assertEquals(PlayerVisits.MoveResult.ACCEPTED,
                visits.requestMove(newVisit, new Cell(1, 2), RUN, -5 * CombatService.STEP_NANOS));
        var healedDuringCatchup = combat.advance(slow, 1);
        assertEquals(1, healedDuringCatchup.size());
        assertEquals(heal, healedDuringCatchup.getFirst().order());
        assertEquals(ACCEPTED, healedDuringCatchup.getFirst().result());
        assertEquals(17, patient.combatVitals().health());
        assertEquals(new Cell(1, 1), newVisit.location().cell());
        assertThrows(IllegalStateException.class, () -> combat.submit(slow, order(HEAL, target(slow))));
        assertEquals(4, combat.submit(fast, order(ATTACK, orc(first))).dueStep());
        assertEquals(ACCEPTED, combat.advance(slow, 2).getFirst().result());
        assertEquals(new Cell(1, 2), newVisit.location().cell());
        assertEquals(24, second.npcs().getFirst().health());
    }

    /**
     * Query the personal tail in a fresh zone before any combat clock starts there.
     * @throws IOException if a test area cannot be opened
     */
    @Test
    @Tag("JADV-225")
    @Tag("JADV-225/N")
    void readsThePersonalTailWithoutStartingTheNewAreaClock() throws IOException {
        AreaId meadow = new AreaId("zone:fundwiese");
        Player actor = player("Finn");
        Visit beforeCombat = visits.enter(actor, meadow, "start");
        assertFalse(combat.inCombat(beforeCombat));
        Instance instance = run("tail-arena", false, false, false);
        Visit fighter = enter(actor, instance, "near");
        Visit witness = enter(player("Robin"), instance, "far");
        combat.advance(fighter, 0);
        assertEquals(2, combat.submit(fighter, order(ATTACK, orc(instance))).dueStep());
        advance(fighter, 1, 2);
        Visit returned = visits.enter(actor, meadow, "start");
        assertThrows(IllegalStateException.class, () -> combat.inCombat(fighter));
        assertTrue(combat.inCombat(returned));
        advance(witness, 3, 6);
        assertTrue(combat.inCombat(returned));
        combat.advance(witness, 7);
        assertFalse(combat.inCombat(returned));
    }

    /**
     * Replace only the waiting attack, retain the first booking, and enforce recovery before the next release.
     * @throws IOException if a test area or possession cannot be stored
     */
    @Test
    @Tag("JADV-245")
    @Tag("JADV-245/B")
    @Tag("JADV-225/O")
    void carriesOneReplaceableWeaponFollowupThroughRecovery() throws IOException {
        var sword = piece(Kind.SWORD);
        Instance area = run("followup", false, false, false);
        Player fighter = player("Fighter", sword);
        Visit visit = enter(fighter, area, "near");
        equip(visit, sword);
        combat.advance(visit, 0);
        var target = orc(area);
        var first = order(ATTACK, target);
        var removed = new Order(UUID.randomUUID(), ATTACK, target, true);
        var next = new Order(UUID.randomUUID(), ATTACK, target, true);
        assertEquals(2, combat.submit(visit, first).dueStep());
        assertEquals(6, combat.submit(visit, removed).dueStep());
        assertEquals(6, combat.submit(visit, next).dueStep());
        assertEquals(List.of(new CombatService.PendingAction(first.id(), ATTACK, 2, false),
                new CombatService.PendingAction(next.id(), ATTACK, 6, true)), combat.personal(visit, null).pending());
        var replaced = combat.personal(visit, removed.id()).outcomes().getFirst();
        assertEquals(CombatService.Decision.REPLACED, replaced.result());
        assertEquals(12, fighter.combatVitals().energy());
        advance(visit, 1, 2);
        assertEquals(List.of(new CombatService.PendingAction(next.id(), ATTACK, 6, false)),
                combat.personal(visit, null).pending());
        var strike = combat.personal(visit, first.id()).outcomes().getFirst();
        assertEquals(12, strike.damage());
        assertEquals("SWORD", strike.weapon());
        assertEquals(10, fighter.combatVitals().energy());
        assertEquals(CombatService.Decision.BUSY, combat.submit(visit, order(ATTACK, target)).decision());
        advance(visit, 3, 5);
        assertEquals(10, fighter.combatVitals().energy());
        var second = combat.advance(visit, 6).getFirst();
        assertEquals(next, second.order());
        assertEquals(12, second.damage());
        assertEquals(8, fighter.combatVitals().energy());
        assertEquals(8, combat.submit(visit, order(ATTACK, target)).dueStep());
        assertEquals(1, combat.personal(visit, removed.id()).outcomes().size());
    }

    /**
     * Advance a contiguous interval of steps using the production entry point.
     * @param anchor current authorization for this area
     * @param first first step inclusive
     * @param last last step inclusive
     */
    private void advance(Visit anchor, long first, long last) {
        for (long step = first; step <= last; step++) {
            combat.advance(anchor, step);
        }
    }

    /**
     * Store a small map with named entry points, the bundled NPC and optional intermediate barriers.
     * @param name test map key
     * @param gate whether to put a gate between start and the NPC
     * @param protection whether the intervening cell belongs to settlement protection
     * @param wall whether the intervening terrain cell is blocked
     * @return the active independent run
     * @throws IOException if the map or template cannot be read or written
     */
    private Instance run(String name, boolean gate, boolean protection, boolean wall) throws IOException {
        var floors = new Chunk(new ChunkPosition(0, 0), List.of("......", wall ? "..#..." : "......", "......"));
        var map = new Map(name, new Terrain(6, 3, List.of(floors)), new Cell(1, 1),
                gate ? java.util.Map.of("barrier", new Cell(2, 1)) : java.util.Map.of(),
                List.of(new NpcPlacement("guard", new Cell(3, 1), ORC)),
                java.util.Map.of("near", new Cell(3, 2), "far", new Cell(5, 2)),
                protection ? List.of(new ProtectionZone(2, 1, 1, 1)) : List.of());
        persistence.save(map);
        return worlds.createInstance(map.id());
    }

    /**
     * Build the normal generated account command route over the current restored fixtures.
     * @param views private observation scopes of the restored world
     * @return account entry point for generated combat status and order queries
     */
    private AccountWorld accountWorld(PersonalViews views) {
        var rewards = new RewardService(visits, persistence, possessions);
        var travel = new TravelService(visits, combat, persistence);
        return new AccountWorld(worlds, visits, possessions, persistence, views, travel,
                new SocialService(visits, combat, persistence),
                new CareerService(visits, combat, possessions, rewards, persistence),
                new QuestService(views, rewards, combat, persistence), combat, null,
                new RunService(visits, worlds, combat, persistence, travel, possessions), rewards,
                new TownTrade(views, new TradeService(visits, combat, persistence)));
    }

    /**
     * Admit through a named map entry on the normal visit service.
     * @param actor admitted player
     * @param area selected run
     * @param entry configured map entry
     * @return active visit
     * @throws IOException if the area cannot be opened
     */
    private Visit enter(Player actor, Instance area, String entry) throws IOException {
        return visits.enter(actor, new AreaId("instance:" + area.instanceId()), entry);
    }

    /**
     * Book real equipment before using it in a combat action.
     * @param visit current actor
     * @param piece identified inventory piece
     * @throws IOException if confirmation cannot be saved
     */
    private void equip(Visit visit, ItemPiece piece) throws IOException {
        book(visit, PossessionReceipt.Action.EQUIP, piece);
    }

    /**
     * Book a possession change in the real persistent service.
     * @param visit current actor
     * @param action requested inventory operation
     * @param piece identified inventory piece
     * @throws IOException if confirmation cannot be saved
     */
    private void book(Visit visit, PossessionReceipt.Action action, ItemPiece piece) throws IOException {
        var order = new PossessionReceipt.Order(UUID.randomUUID(), action, piece.pieceId());
        assertEquals(PossessionReceipt.Result.APPLIED, possessions.submit(visit, order, Instant.EPOCH).result());
    }

    /**
     * Create an original isolated fixture piece independently of world media or existing saves.
     * @param kind requested equipment role
     * @return identified fixture piece
     */
    private ItemPiece piece(Kind kind) {
        return new ItemPiece(new ItemTemplate("test-piece", "Test piece", kind, ""));
    }

    /**
     * Create a fixture character with an ordered inventory.
     * @param name display name
     * @param pieces pieces to book as equipment later
     * @return player before any confirmed combat
     */
    private Player player(String name, ItemPiece... pieces) {
        return new Player(name, new Inventory(List.of(pieces)));
    }

    /**
     * Bind the target identity to the placed orc in this fixture.
     * @param area instance owning the NPC
     * @return typed NPC target
     */
    private NpcTarget orc(Instance area) {
        return new NpcTarget(area.npcs().getFirst().npcId());
    }

    /**
     * Use the server's canonical player address for a beneficial target.
     * @param visit current or proposed target
     * @return player target
     */
    private PlayerTarget target(Visit visit) {
        return new PlayerTarget(visit.playerId());
    }

    /**
     * Create a distinct request, then reuse the record for replay when needed.
     * @param action registered action
     * @param target desired actor
     * @return immutable request
     */
    private Order order(CombatActionId action, Target target) {
        return new Order(UUID.randomUUID(), action, target);
    }
}
