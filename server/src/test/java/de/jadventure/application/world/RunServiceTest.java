package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.dungeon.RunCatalog;
import de.jadventure.business.world.dungeon.RunBook;
import de.jadventure.business.world.dungeon.BossEncounter;
import de.jadventure.business.world.dungeon.RunDefinition;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.career.Profession;
import de.jadventure.business.world.combat.CombatActionId;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.item.PossessionReceipt;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.reward.NpcDefeat;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise private admission, stage progression, and confirmed termination against real snapshots.
 *
 * <p>Verify that lifecycle changes reach existing references and prevent competing reload. Cover recovery after loss of
 * confirmation, seat cleanup and the scope of shared stage state and personal claims.</p>
 */
class RunServiceTest {
    /** Controlled authoritative time before the initial admission. */
    private static final Instant NOW = Instant.parse("2026-02-01T10:00:00Z");
    /** Living occupants in the authentically authored public source. */
    private static final AreaId SQUARE = new AreaId("zone:run-square");
    /** Bare authored key for the private map. */
    private static final String MAP = "trial-map";
    /** Public origin and eventual personal return position. */
    private static final Cell ENTRANCE = new Cell(1, 1);
    /** Independent writable snapshot directory. */
    @TempDir
    Path directory;
    /** Actual atomic store with a one-shot lost acknowledgment. */
    private FaultStore store;
    /** Current runtime with exact visit and resource ownership. */
    private World world;

    /**
     * Install a synthetic private map with one boss, one separate helper and three doors.
     * @throws IOException if a test definition cannot be stored
     */
    @BeforeEach
    void seed() throws IOException {
        store = new FaultStore(new JsonAttributeStore(directory));
        world = world();
        var row = ".".repeat(8);
        var terrain = new Terrain(8, 5, List.of(new Chunk(new ChunkPosition(0, 0), List.of(row, row, row, row, row))));
        world.persistence().save(new Map("run-square", terrain, ENTRANCE, java.util.Map.of(), List.of(), java.util.Map.of(), List.of()));
        world.persistence().save(new Map(MAP, terrain, ENTRANCE,
                java.util.Map.of("personal", new Cell(2, 1), "shared", new Cell(1, 2), "victory", new Cell(4, 1)),
                List.of(new NpcPlacement("boss", new Cell(3, 1), "npc:ork-soldat"),
                        new NpcPlacement("helper", new Cell(6, 1), "npc:trail-helper")),
                java.util.Map.of("arrive", ENTRANCE), List.of()));
        world.persistence().save(new NpcTemplate("trail-helper", "Trail helper", 10));
        var rules = new RunDefinition(MAP, SQUARE, ENTRANCE, "arrive", new RunDefinition.Limits(2, 120, 45, 15),
                List.of(new RunDefinition.Door("personal", true, "item:trial-key", true),
                        new RunDefinition.Door("shared", false, "", false)),
                List.of(new RunDefinition.Stage("boss-cleared", "boss", true, "victory")));
        world.persistence().save(new RunCatalog(List.of(rules)));
    }

    /**
     * Recover a lost termination reply and release the exact load after its final return.
     * @throws IOException if the fixture cannot be prepared or recovered
     */
    @Test
    @Tag("JADV-248")
    void confirmsEndForExistingJavaReferencesAndPreventsReload() throws IOException {
        var visitor = enter(open("Alva"), 0, NOW, java.util.Map.of());
        var id = visitor.location().areaId();
        var original = (Instance) world.visits().currentArea(visitor);
        var handle = world.objects().load(id.value(), Instance.class).reference().orElseThrow();
        assertEquals(GameObject.Status.VALIDATED, original.status());

        var end = NOW.plusSeconds(120);
        store.lose = true;
        store.loseReadback = true;
        assertThrows(IOException.class, () -> world.runs().expireDue(end));
        assertEquals(GameObject.Status.DELETION_PENDING, original.status());
        assertFalse(original.validate().isValid());

        world.runs().expireDue(end);
        assertEquals(GameObject.Status.DELETED, original.status());
        assertFalse(original.validate().isValid());
        assertTrue(handle.reference().isPresent());
        world.runs().renew(visitor, end);
        assertEquals(PlayerVisits.MoveResult.UNREACHABLE,
                world.visits().requestMove(visitor, visitor.location().cell(), Gait.WALK, 0));
        assertEquals(visitor.location(), world.visits().advance(visitor, 1_000_000_000));
        var order = new CombatService.Order(UUID.randomUUID(), CombatActionId.ATTACK,
                new CombatService.NpcTarget(npc(original, "boss").npcId()));
        assertThrows(IllegalStateException.class, () -> world.combat().submit(visitor, order));
        assertThrows(IllegalStateException.class, () -> world.visits().duringVisit(visitor, (player, area, at) -> at));
        assertEquals(SQUARE, world.runs().expired(visitor, 7, end, java.util.Map.of()).orElseThrow().visit().location().areaId());
        world.runs().expireDue(end);
        assertTrue(handle.reference().isEmpty());
        assertEquals(GameObject.Status.DELETED, original.status());
        var restarted = world();
        assertThrows(IOException.class, () -> restarted.objects().load(id.value(), Instance.class));
    }

    /**
     * Hold the address across an unload during a terminal write.
     * @throws IOException if the fixture or termination cannot be committed
     */
    @Test
    @Tag("JADV-248")
    void preventsReplacementLoadBeforeTerminalMarkerCommits() throws IOException {
        var visitor = enter(open("Alva"), 0, NOW, java.util.Map.of());
        var id = visitor.location().areaId();
        var original = (Instance) world.visits().currentArea(visitor);
        store.beforeWrite = () -> {
            assertEquals(GameObject.Status.DELETION_PENDING, original.status());
            world.objects().unload(id.value());
            var failure = assertThrows(IOException.class, () -> world.objects().load(id.value(), Instance.class));
            assertTrue(failure.getMessage().contains("is ending"));
        };

        world.runs().expireDue(NOW.plusSeconds(120));

        assertEquals(GameObject.Status.DELETED, original.status());
        assertThrows(IOException.class, () -> world.objects().load(id.value(), Instance.class));
    }

    /**
     * Keep the original individual binding when groups change and reuse only its original reserved seat.
     * @throws IOException if a transfer or restart cannot be exercised
     */
    @Test
    @Tag("JADV-235")
    @Tag("JADV-235/A")
    void originalBindingBeatsCurrentGroupAndOnlyCurrentSeatsCount() throws IOException {
        var a = open("Alva");
        var b = open("Beni");
        var d = open("Dina");
        var c = open("Ceri");
        String firstGroup = UUID.randomUUID().toString();
        String secondGroup = UUID.randomUUID().toString();
        var groups = java.util.Map.of(a.playerId(), firstGroup, b.playerId(), firstGroup,
                c.playerId(), firstGroup, d.playerId(), secondGroup);
        UUID order = UUID.randomUUID();
        var first = world.runs().enter(a, MAP, order, 0, NOW, groups);
        var inside = first.visit();
        var mate = enter(b, 1, NOW, groups);
        var independent = enter(d, 1, NOW, groups);
        assertEquals(inside.location().areaId(), mate.location().areaId());
        assertNotEquals(inside.location().areaId(), independent.location().areaId());
        assertEquals(first.receipt(), world.runs().enter(inside, MAP, order, 2, NOW, groups).receipt());
        assertThrows(IllegalArgumentException.class, () -> enter(c, 2, NOW, groups));
        assertTrue(world.visits().leave(c));

        var source = world.runs().leave(inside, UUID.randomUUID(), 3, NOW.plusSeconds(1), groups).visit();
        assertEquals(SQUARE, source.location().areaId());
        assertEquals(ENTRANCE, source.location().cell());
        var reassigned = enter(source, 4, NOW.plusSeconds(2), java.util.Map.of(a.playerId(), secondGroup));
        assertEquals(inside.location().areaId(), reassigned.location().areaId());
        world.runs().release(mate, NOW.plusSeconds(3), true);
        assertTrue(world.visits().leave(mate));
        var waiting = open("Ceri");
        assertThrows(IllegalArgumentException.class, () -> enter(waiting, 5, NOW.plusSeconds(32), groups));
        var replacement = enter(waiting, 6, NOW.plusSeconds(33), groups);
        assertEquals(inside.location().areaId(), replacement.location().areaId());
    }

    /**
     * Restore a normally unloaded run and permanently fence the same saved location after its deadline.
     * @throws IOException if the disk snapshot or membership cannot be restored
     */
    @Test
    @Tag("JADV-235")
    @Tag("JADV-235/B")
    void refusesToReopenAnExpiredInstanceEvenWithItsSnapshot() throws IOException {
        var first = enter(open("Alva"), 0, NOW, java.util.Map.of());
        AreaId original = first.location().areaId();
        world.objects().unload(original.value());
        world = world();
        var restored = world.runs().restore(saved("Alva"), NOW.plusSeconds(10)).orElseThrow();
        assertEquals(original, restored.location().areaId());
        var savedBeforeEnd = saved("Alva");
        world = world();
        var returned = world.runs().restore(savedBeforeEnd, NOW.plusSeconds(120)).orElseThrow();
        assertEquals(SQUARE, returned.location().areaId());
        assertEquals(ENTRANCE, returned.location().cell());
        assertTrue(world.persistence().runBook().run(original).orElseThrow().endedAt().isPresent());
        Instance disk = world.persistence().load(original.value().replace(':', '/'));
        assertEquals(original.value(), "instance:" + disk.instanceId());
        var next = enter(returned, 0, NOW.plusSeconds(121), java.util.Map.of());
        assertNotEquals(original, next.location().areaId());
    }

    /**
     * A lost final-save reply leaves both the position and the original seat deadline committed.
     * @throws IOException if a test snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-235/A")
    @Tag("JADV-246/B")
    void retriesPrivateDepartureWithItsOriginalDisconnectTime() throws IOException {
        var visit = enter(open("Alva"), 0, NOW, java.util.Map.of());
        var id = visit.location().areaId();
        var target = new Cell(1, 0);
        assertEquals(PlayerVisits.MoveResult.ACCEPTED, world.visits().requestMove(visit, target, Gait.WALK, 0));
        assertEquals(target, world.visits().advance(visit, 1_000_000_000L).cell());
        Instant disconnected = NOW.plusSeconds(5);
        store.lose = true;
        var lostResponse = assertThrows(IOException.class, () -> world.combat().finishLeaving(visit, NOW.plusSeconds(10),
                player -> world.runs().saveDeparture(visit, NOW.plusSeconds(10), disconnected)));
        assertEquals("Synthetic lost successful response", lostResponse.getMessage());
        assertEquals(target, saved("Alva").location().orElseThrow().cell());
        assertEquals(disconnected.plusSeconds(30), world.persistence().runBook().run(id).orElseThrow()
                .bindings().get(visit.playerId()).heldUntil());
        assertEquals(visit.location(), world.visits().requireCurrent(visit));

        assertTrue(world.combat().finishLeaving(visit, NOW.plusSeconds(20),
                player -> world.runs().saveDeparture(visit, NOW.plusSeconds(20), disconnected)));
        assertEquals(disconnected.plusSeconds(30), world.persistence().runBook().run(id).orElseThrow()
                .bindings().get(visit.playerId()).heldUntil());
        assertThrows(IllegalStateException.class, () -> world.visits().requireCurrent(visit));
    }

    /**
     * Apply a private keyed door only to its owner and reset only the exact live boss in the same run.
     * @throws IOException if authoritative saves or restart fail
     */
    @Test
    @Tag("JADV-235")
    @Tag("JADV-235/C")
    @Tag("JADV-227/N")
    void restoresPersonalDoorsHelperAndExactLiveAttempt() throws IOException {
        var template = new ItemTemplate("trial-key", "Trial key", ItemTemplate.Kind.MATERIAL, "2/5");
        var key = new ItemPiece(template);
        var first = world.visits().enter(new Player("Alva", new Inventory(List.of(key))), SQUARE, "start");
        var second = open("Beni");
        String group = UUID.randomUUID().toString();
        var groups = java.util.Map.of(first.playerId(), group, second.playerId(), group);
        var inside = enter(first, 0, NOW, groups);
        var other = enter(second, 1, NOW, groups);
        var area = (Instance) world.visits().currentArea(inside);
        var views = new PersonalViews(world.visits(), world.persistence(), world.combat());
        var personal = views.open(inside);
        var hidden = views.open(other);
        assertFalse(area.isGateOpen("personal", inside.playerId()));
        store.lose = true;
        world.runs().openDoor(inside, "personal", NOW);
        world.runs().openDoor(inside, "shared", NOW);
        assertTrue(area.isGateOpen("personal", inside.playerId()));
        assertFalse(area.isGateOpen("personal", other.playerId()));
        assertTrue(area.isGateOpen("shared", other.playerId()));
        world.runs().openDoor(inside, "personal", NOW.plusSeconds(1));
        var remaining = saved("Alva").ownership().possessions().carriedPiece(key.pieceId());
        assertEquals(BigInteger.ONE, remaining.quantity());

        var oldBoss = npc(area, "boss");
        var helper = npc(area, "helper");
        var before = views.frame(personal, 0, true, NOW);
        var seen = before.getActorsList().stream().filter(actor -> oldBoss.name().equals(actor.getName()))
                .findFirst().orElseThrow();
        assertFalse(seen.getBossAttemptActive());
        assertTrue(seen.hasInspection());
        assertTrue(seen.getInspection().hasAttackRange());
        assertEquals(new CombatService.NpcTarget(oldBoss.npcId()), views.combatTarget(personal, seen.getReference()).orElseThrow());

        UUID firstAttempt = world.runs().encounter(inside, Optional.empty(), NOW).attempt().orElseThrow();
        var active = views.frame(personal, before.getSequence(), false, NOW);
        var marker = active.getActorsList().stream().filter(VisibleActor::getBossAttemptActive).findFirst().orElseThrow();
        assertEquals(seen.getReference(), marker.getReference());
        assertTrue(views.frame(hidden, 0, true, NOW).getActorsList().stream().noneMatch(VisibleActor::getBossAttemptActive));
        store.failAddress = RunBook.ADDRESS;
        var unavailable = views.frame(personal, active.getSequence(), false, NOW);
        var withoutMarker = unavailable.getActorsList().stream().filter(actor -> actor.getReference() == seen.getReference())
                .findFirst().orElseThrow();
        assertFalse(withoutMarker.getBossAttemptActive());

        assertThrows(IllegalArgumentException.class, () -> world.runs().encounter(inside, Optional.of(UUID.randomUUID()), NOW));
        world.runs().encounter(inside, Optional.of(firstAttempt), NOW);
        var newBoss = npc(area, "boss");
        assertNotEquals(oldBoss.npcId(), newBoss.npcId());
        assertEquals(oldBoss.level(), newBoss.level());
        assertEquals(helper.npcId(), npc(area, "helper").npcId());
        var reset = views.frame(personal, unavailable.getSequence(), false, NOW);
        assertTrue(reset.getRemovedList().contains("actor:" + marker.getReference()));
        assertTrue(reset.getActorsList().stream().noneMatch(VisibleActor::getBossAttemptActive));
        assertTrue(views.combatTarget(personal, marker.getReference()).isEmpty());
        UUID secondAttempt = world.runs().encounter(inside, Optional.empty(), NOW).attempt().orElseThrow();
        assertNotEquals(firstAttempt, secondAttempt);
        world = world();
        var restored = world.runs().restore(saved("Alva"), NOW.plusSeconds(1)).orElseThrow();
        var restoredArea = (Instance) world.visits().currentArea(restored);
        assertEquals(secondAttempt, world.runs().status(restored, NOW.plusSeconds(1)).attempt().orElseThrow());
        assertTrue(restoredArea.isGateOpen("personal", restored.playerId()));
        assertFalse(restoredArea.isGateOpen("personal", other.playerId()));
        assertEquals(helper.npcId(), npc(restoredArea, "helper").npcId());
        assertEquals(newBoss.npcId(), npc(restoredArea, "boss").npcId());
    }

    /**
     * An unreadable acknowledgment invalidates all stale scopes before any opener can consume a second key.
     * @throws IOException if a real snapshot or later admission cannot be read
     */
    @Test
    @Tag("JADV-235")
    @Tag("JADV-235/C")
    @Tag("JADV-235/E")
    void lostGateCommitAndUnreadableReadbackWithdrawTheWholeOldLoad() throws IOException {
        var key = new ItemPiece(new ItemTemplate("trial-key", "Trial key", ItemTemplate.Kind.MATERIAL, "2/5"));
        var first = world.visits().enter(new Player("Alva", new Inventory(List.of(key))), SQUARE, "start");
        var second = open("Beni");
        String group = UUID.randomUUID().toString();
        var groups = java.util.Map.of(first.playerId(), group, second.playerId(), group);
        var opener = enter(first, 0, NOW, groups);
        var witness = enter(second, 1, NOW, groups);
        var stale = world.visits().currentArea(witness);
        store.lose = true;
        store.loseReadback = true;
        assertThrows(TravelService.UncertainCommit.class, () -> world.runs().openDoor(opener, "personal", NOW));
        assertThrows(IllegalStateException.class, () -> world.runs().status(witness, NOW));
        var rejoinedOther = world.runs().restore(saved("Beni"), NOW.plusSeconds(1)).orElseThrow();
        var confirmed = world.visits().currentArea(rejoinedOther);
        assertNotSame(stale, confirmed);
        assertTrue(confirmed.isGateOpen("personal", opener.playerId()));
        assertFalse(confirmed.isGateOpen("personal", witness.playerId()));
        var rejoinedOwner = world.runs().restore(saved("Alva"), NOW.plusSeconds(1)).orElseThrow();
        world.runs().openDoor(rejoinedOwner, "personal", NOW.plusSeconds(1));
        assertEquals(BigInteger.ONE, saved("Alva").ownership().possessions().carriedPiece(key.pieceId()).quantity());
        world = world();
        var restarted = world.runs().restore(saved("Alva"), NOW.plusSeconds(2)).orElseThrow();
        assertTrue(world.visits().currentArea(restarted).isGateOpen("personal", opener.playerId()));
        assertEquals(BigInteger.ONE, saved("Alva").ownership().possessions().carriedPiece(key.pieceId()).quantity());
    }

    /**
     * When a new offline definition withdraws every arrival, public fallback frees the renewed private seat.
     * @throws IOException if the offline revision or original snapshot cannot be read
     */
    @Test
    @Tag("JADV-235")
    @Tag("JADV-235/B")
    @Tag("JADV-235/E")
    void publicRecoveryReleasesTheSeatReservedForAFailedPrivateAdmission() throws IOException {
        var entered = enter(open("Alva"), 0, NOW, java.util.Map.of());
        AreaId area = entered.location().areaId();
        Map original = world.persistence().load("map/" + MAP);
        var solid = "#".repeat(8);
        var blocked = new Terrain(8, 5, List.of(new Chunk(new ChunkPosition(0, 0), List.of(solid, solid, solid, solid, solid))));
        world.persistence().save(new Map(MAP, blocked, ENTRANCE, original.gates(), original.npcPlacements(),
                java.util.Map.of("arrive", ENTRANCE), List.of()));
        world = world();
        Instant now = NOW.plusSeconds(4);
        var returned = world.runs().restore(saved("Alva"), now).orElseThrow();
        assertEquals(SQUARE, returned.location().areaId());
        var run = world.persistence().runBook().run(area).orElseThrow();
        assertEquals(now, run.bindings().get(entered.playerId()).heldUntil());
        assertEquals(now.plusSeconds(45), run.emptyDeadline().orElseThrow());
        assertTrue(run.openAt(now));
    }

    /**
     * Release only the provisional seat after an unavailable private snapshot and preserve the original error.
     * @throws IOException if the fixture or the remaining durable bindings cannot be read
     */
    @Test
    @Tag("JADV-235/A")
    void unreadablePrivateRestoreReleasesItsProvisionalSeat() throws IOException {
        var first = open("Alva");
        var other = open("Beni");
        String group = UUID.randomUUID().toString();
        var groups = java.util.Map.of(first.playerId(), group, other.playerId(), group);
        var original = enter(first, 0, NOW, groups);
        var companion = enter(other, 1, NOW, groups);
        var area = original.location().areaId();
        world = world();
        var old = world.persistence().runBook().run(area).orElseThrow().bindings().get(companion.playerId());
        var savedPlayer = saved("Alva");
        Instant now = NOW.plusSeconds(12);
        store.failAddress = area.value().replace(':', '/');
        IOException originalFailure = assertThrows(IOException.class, () -> world.runs().restore(savedPlayer, now));
        assertEquals("Synthetic unreadable private instance", originalFailure.getMessage());
        var updated = world.persistence().runBook().run(area).orElseThrow();
        assertEquals(now, updated.bindings().get(original.playerId()).heldUntil());
        assertEquals(old, updated.bindings().get(companion.playerId()));
        assertEquals(SQUARE, updated.bindings().get(original.playerId()).returnTo().areaId());
        assertTrue(world.visits().occupiedPlaces(area).isEmpty());
    }

    /**
     * Recover a lost booking response without minting new claims or rolling back the shared door.
     * @throws IOException if any original participant or the recorded stage is unreadable
     */
    @Test
    @Tag("JADV-235")
    @Tag("JADV-235/D")
    void stageAndIndividualClaimsSurviveOneAtomicWriteAndRestart() throws IOException {
        var first = open("Alva");
        var second = open("Beni");
        String group = UUID.randomUUID().toString();
        var groups = java.util.Map.of(first.playerId(), group, second.playerId(), group);
        var one = enter(first, 0, NOW, groups);
        var two = enter(second, 1, NOW, groups);
        var area = (Instance) world.visits().currentArea(one);
        world.runs().encounter(one, Optional.empty(), NOW);
        var boss = npc(area, "boss");
        boss.setHealth(0);
        area.recordDefeat(new NpcDefeat(boss.npcId(), boss.templateId(), boss.level(), List.of(
                new NpcDefeat.Contributor(one.playerId(), 1, 1, 8), new NpcDefeat.Contributor(two.playerId(), 1, 1, 8))));
        store.lose = true;
        assertThrows(IOException.class, () -> world.rewards().confirm(one, boss.npcId(), NOW));
        var savedStage = world.persistence().runBook().run(one.location().areaId()).orElseThrow();
        assertTrue(savedStage.objectives().contains("boss"));
        assertEquals(NOW.plusSeconds(15), savedStage.exitDeadline().orElseThrow());
        var original = world.rewards().inbox(one, NOW).openClaims();
        assertFalse(original.isEmpty());
        var otherClaims = world.rewards().inbox(two, NOW).openClaims();
        assertFalse(otherClaims.isEmpty());
        assertNotEquals(original.getFirst().name(), otherClaims.getFirst().name());
        world.rewards().confirm(one, boss.npcId(), NOW.plusSeconds(1)).orElseThrow();
        assertTrue(area.isGateOpen("victory"));
        world = world();
        var restored = world.runs().restore(saved("Alva"), NOW.plusSeconds(2)).orElseThrow();
        assertEquals(List.of("boss-cleared"), world.runs().status(restored, NOW.plusSeconds(2)).stages());
        assertTrue(((Instance) world.visits().currentArea(restored)).isGateOpen("victory"));
        assertEquals(original.stream().map(claim -> claim.name()).toList(), world.rewards().inbox(restored, NOW.plusSeconds(2))
                .openClaims().stream().map(claim -> claim.name()).toList());
        assertThrows(IllegalArgumentException.class, () -> world.runs().encounter(restored, Optional.empty(), NOW.plusSeconds(2)));
        assertEquals(SQUARE, world.runs().expired(restored, 7, NOW.plusSeconds(15), groups).orElseThrow().visit().location().areaId());
    }

    /**
     * Exercise generated private geometry using real visits, the JSON store and the original booking paths.
     * @param publicationWork isolated workspace separate from live snapshots
     * @throws Exception if a temporary definition, booking, or independent restart cannot be verified
     */
    @Test
    @Tag("JADV-235")
    void generatedGeometryUsesExactActivationAndKeepsConfirmedReceipts(@TempDir Path publicationWork) throws Exception {
        var plan = TimedRunGeometryProbe.generate(1);
        assertEquals(plan, TimedRunGeometryProbe.generate(1));
        var alternate = TimedRunGeometryProbe.generate(2);
        assertNotEquals(plan, alternate);
        TimedRunGeometryProbe.validate(plan, plan.key(), 1);
        TimedRunGeometryProbe.validate(alternate, alternate.key(), 1);
        assertEquals("key requires its own gate", assertThrows(IllegalArgumentException.class,
                () -> TimedRunGeometryProbe.validate(plan, plan.target(), 1)).getMessage());
        assertEquals("helper clearance", assertThrows(IllegalArgumentException.class,
                () -> TimedRunGeometryProbe.validate(plan, plan.key(), 2)).getMessage());
        assertEquals("search budget", assertThrows(IllegalArgumentException.class,
                () -> TimedRunGeometryProbe.requirePath(new Cell(0, 0), new Cell(139, 139),
                        cell -> cell.x() >= 0 && cell.y() >= 0 && cell.x() < 140 && cell.y() < 140, "blocked")).getMessage());

        Map square = world.persistence().load("map/run-square");
        NpcTemplate soldier = world.persistence().load("npc/ork-soldat");
        ItemTemplate pebble = world.persistence().load("item/flusskiesel");
        ItemTemplate shield = world.persistence().load("item/uebungsschild");
        ItemTemplate reinforced = world.persistence().load("item/verstaerkter-schild");
        var firstMap = plan.map("probe-first");
        var secondMap = plan.map("probe-second");
        var rules = new RunCatalog(List.of(probeRules(firstMap), probeRules(secondMap)));
        var local = java.util.Map.of("map/run-square", square.attributes(), "map/probe-first", firstMap.attributes(),
                "map/probe-second", secondMap.attributes(), "npc/ork-soldat", soldier.attributes(),
                RunCatalog.ADDRESS, rules.attributes(), "item/flusskiesel", pebble.attributes(),
                "item/uebungsschild", shield.attributes(), "item/verstaerkter-schild", reinforced.attributes());
        store = new FaultStore(new JsonAttributeStore(Optional.of(directory), Optional.of(local)));
        world = world();
        assertLatePreparationIsDiscarded(firstMap.id());

        var key = new ItemPiece(new ItemTemplate(TimedRunGeometryProbe.KEY, "Trial key", ItemTemplate.Kind.MATERIAL, "2/5"));
        var player = new Player("Alva", new Inventory(List.of(key)));
        var first = world.visits().enter(player, SQUARE, "start");
        var second = open("Beni");
        var one = world.runs().enter(first, firstMap.name(), UUID.randomUUID(), 0, NOW, java.util.Map.of()).visit();
        var two = world.runs().enter(second, secondMap.name(), UUID.randomUUID(), 0, NOW, java.util.Map.of()).visit();
        var firstArea = (Instance) world.visits().currentArea(one);
        var secondArea = (Instance) world.visits().currentArea(two);
        assertNotEquals(firstArea.instanceId(), secondArea.instanceId());
        assertTrue(firstArea.map().isProtected(plan.start()));
        assertFalse(firstArea.map().allowsHarm(plan.key(), plan.start()));
        var boss = npc(firstArea, "boss-c");
        assertNotEquals(boss.npcId(), npc(secondArea, "boss-c").npcId());
        assertFalse(java.nio.file.Files.exists(directory.resolve("map~probe-first.json")));
        var gateApproach = new Cell(plan.gate().x() - 1, plan.gate().y());
        assertEquals(PlayerVisits.MoveResult.ACCEPTED, world.visits().requestMove(one, gateApproach, Gait.WALK, 0));
        long clock = reach(one, gateApproach, 0);
        world.persistence().save(player);
        assertEquals(PlayerVisits.MoveResult.UNREACHABLE, world.visits().requestMove(one, plan.target(), Gait.WALK, clock));

        store.reject = true;
        assertThrows(IOException.class, () -> world.runs().openDoor(one, TimedRunGeometryProbe.GATE, NOW));
        assertFalse(firstArea.isGateOpen(TimedRunGeometryProbe.GATE));
        assertEquals(BigInteger.TWO, saved("Alva").ownership().possessions().carriedPiece(key.pieceId()).quantity());
        store.lose = true;
        store.loseReadback = true;
        assertThrows(TravelService.UncertainCommit.class, () -> world.runs().openDoor(one, TimedRunGeometryProbe.GATE, NOW));
        assertThrows(IllegalStateException.class, () -> world.runs().status(one, NOW));
        assertFalse(secondArea.isGateOpen(TimedRunGeometryProbe.GATE));
        assertEquals(two.location(), world.visits().advance(two, clock));

        var rejoined = world.runs().restore(saved("Alva"), NOW.plusSeconds(1)).orElseThrow();
        var restored = (Instance) world.visits().currentArea(rejoined);
        assertEquals(firstMap.attributes(), restored.map().attributes());
        assertTrue(restored.isGateOpen(TimedRunGeometryProbe.GATE));
        TimedRunGeometryProbe.requirePath(npc(restored, "boss-b").placement().orElseThrow().position(), plan.target(),
                cell -> restored.isCellOpen(cell) && !restored.map().isProtected(cell), "helper route blocked");
        world.runs().openDoor(rejoined, TimedRunGeometryProbe.GATE, NOW.plusSeconds(1));
        assertEquals(BigInteger.ONE, saved("Alva").ownership().possessions().carriedPiece(key.pieceId()).quantity());
        assertEquals(PlayerVisits.MoveResult.ACCEPTED, world.visits().requestMove(rejoined, plan.target(), Gait.WALK, clock));
        reach(rejoined, plan.target(), clock);
        assertTrue(npc(restored, "boss-a").health() > 0);
        assertTrue(npc(restored, "boss-b").health() > 0);
        var defeated = npc(restored, "boss-c");
        defeated.setHealth(0);
        restored.recordDefeat(new NpcDefeat(defeated.npcId(), defeated.templateId(), defeated.level(), List.of(
                new NpcDefeat.Contributor(rejoined.playerId(), 1, 1, 8))));
        store.lose = true;
        assertThrows(IOException.class, () -> world.rewards().confirm(rejoined, defeated.npcId(), NOW.plusSeconds(2)));
        var receipt = world.rewards().confirm(rejoined, defeated.npcId(), NOW.plusSeconds(2)).orElseThrow();
        assertEquals(receipt.attributes(),
                world.rewards().confirm(rejoined, defeated.npcId(), NOW.plusSeconds(3)).orElseThrow().attributes());

        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                TimedRunGeometryProbe.class.getName(), directory.toString(), defeated.npcId().toString(),
                rejoined.location().areaId().value(), NOW.plusSeconds(3).toString(), publicationWork.toString());
        var log = directory.resolve("restart.log");
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(20, java.util.concurrent.TimeUnit.SECONDS), "Restart probe exceeded deadline");
            assertEquals(0, process.exitValue(), () -> readProbeLog(log));
            assertTrue(readProbeLog(log).contains("TIMED_RUN_JSON_RESTART_OK"));
            assertTrue(readProbeLog(log).contains("TIMED_RUN_JSON_PUBLICATION_OK"));
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        var preview = System.getProperty("jadventure.probe.preview");
        if (preview != null) {
            TimedRunGeometryProbe.preview(Path.of(preview), plan, soldier);
        }
    }

    /**
     * Complete a detached build after withdrawing its test reservation and check the actual area directory.
     * @param mapId activation-local map address of the candidate
     * @throws Exception if the asynchronous staging cannot complete within the test deadline
     */
    private void assertLatePreparationIsDiscarded(String mapId) throws Exception {
        var maps = new WorldMaps(world.objects());
        var reservations = java.util.concurrent.ConcurrentHashMap.<UUID>newKeySet();
        var request = UUID.randomUUID();
        reservations.add(request);
        var build = new java.util.concurrent.CompletableFuture<Void>();
        var late = build.thenApplyAsync(ignored -> {
            try {
                var staged = maps.stageInstance(mapId);
                if (reservations.remove(request)) {
                    world.objects().manage(staged);
                }
                return staged;
            } catch (IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        });
        assertTrue(reservations.remove(request));
        assertFalse(reservations.remove(request));
        build.complete(null);
        var discarded = late.get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertThrows(IOException.class, () -> world.objects().load("instance:" + discarded.instanceId(), Instance.class));
        assertThrows(java.nio.file.NoSuchFileException.class, () -> store.load("instance/" + discarded.instanceId()));
    }

    /**
     * Drive one accepted movement order with deterministic time until it reaches its target.
     * @param visit current authorized visit
     * @param target desired cell
     * @param clock time of the accepted request in nanoseconds
     * @return last simulated clock
     */
    private long reach(Visit visit, Cell target, long clock) {
        for (int step = 0; step < 80; step++) {
            clock += 500_000_000L;
            if (world.visits().advance(visit, clock).cell().equals(target)) {
                return clock;
            }
        }
        throw new AssertionError("Visit did not reach " + target);
    }

    /**
     * Bind ordinary V2 admission and booking machinery to this activation's technical map key.
     * @param map generated effective map
     * @return experimental input for the public entry and private gate
     */
    private static RunDefinition probeRules(Map map) {
        return new RunDefinition(map.name(), SQUARE, ENTRANCE, "arrive", new RunDefinition.Limits(2, 120, 45, 15),
                List.of(new RunDefinition.Door(TimedRunGeometryProbe.GATE, false, "item:" + TimedRunGeometryProbe.KEY, true)),
                List.of(new RunDefinition.Stage("terminal", "boss-c", true, "")));
    }

    /**
     * Capture the independent JVM result for a failed assertion.
     * @param log path owned by this test
     * @return combined child output
     */
    private static String readProbeLog(Path log) {
        try {
            return java.nio.file.Files.readString(log);
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    /**
     * Only a confirmed hostile effect against the configured occupant opens the original boss attempt.
     * @throws IOException if a real combat step or account snapshot cannot be booked
     */
    @Test
    @Tag("JADV-235")
    @Tag("JADV-235/C")
    void actualFirstHostileReleaseOpensThePrivateBossAttempt() throws IOException {
        var weapon = new ItemPiece(new ItemTemplate("test-staff", "Test staff", ItemTemplate.Kind.TWO_HANDED, ""));
        var player = new Player("Alva", new Inventory(List.of(weapon)));
        var source = world.visits().enter(player, SQUARE, "start");
        assertEquals(PossessionReceipt.Result.APPLIED, world.possessions().submit(source, new PossessionReceipt.Order(
                UUID.randomUUID(), PossessionReceipt.Action.EQUIP, weapon.pieceId()), NOW).result());
        var entered = enter(source, 0, NOW, java.util.Map.of());
        long clock = 0;
        for (Cell next : List.of(new Cell(1, 0), new Cell(2, 0), new Cell(3, 0))) {
            assertEquals(PlayerVisits.MoveResult.ACCEPTED, world.visits().requestMove(entered, next, Gait.WALK, clock));
            clock += 1_000_000_000L;
            assertEquals(next, world.visits().advance(entered, clock).cell());
        }
        var id = entered.location().areaId();
        var boss = npc((Instance) world.visits().currentArea(entered), "boss");
        world.combat().advance(id, 0, NOW, java.util.Map.of());
        assertEquals(CombatService.Decision.ACCEPTED, world.combat().submit(entered, new CombatService.Order(UUID.randomUUID(),
                CombatActionId.ATTACK, new CombatService.NpcTarget(boss.npcId()))).decision());
        assertTrue(world.runs().status(entered, NOW).attempt().isEmpty());
        world.combat().advance(id, 1, NOW.plusMillis(50), java.util.Map.of());
        world.combat().advance(id, 2, NOW.plusMillis(100), java.util.Map.of());
        assertTrue(boss.health() > 0 && boss.health() < boss.maxHealth());
        assertEquals(boss.npcId(), world.persistence().runBook().run(id).orElseThrow().attempt().orElseThrow().boss());
    }

    /**
     * Check the three authored access and reset modes through one private run with a real confirmed attack.
     * @param reset original selected recovery policy
     * @throws IOException if a confirmed gameplay update or restored snapshot cannot be read
     */
    @ParameterizedTest
    @EnumSource(BossEncounter.Reset.class)
    @Tag("JADV-235/G")
    @Tag("JADV-228/N")
    void configuredBossModesKeepBoundParticipantsAndResetOnlyTheirOwnBodies(BossEncounter.Reset reset) throws IOException {
        var access = switch (reset) {
            case RETURN -> BossEncounter.Access.OPEN;
            case RESET -> BossEncounter.Access.INSTANCE;
            case RECREATE -> BossEncounter.Access.LOCAL;
        };
        configureEncounter(access, reset);
        var weapon = new ItemPiece(new ItemTemplate("test-staff", "Test staff", ItemTemplate.Kind.TWO_HANDED, ""));
        var source = world.visits().enter(new Player("Alva", new Inventory(List.of(weapon))), SQUARE, "start");
        assertEquals(PossessionReceipt.Result.APPLIED, world.possessions().submit(source, new PossessionReceipt.Order(
                UUID.randomUUID(), PossessionReceipt.Action.EQUIP, weapon.pieceId()), NOW).result());
        String group = UUID.randomUUID().toString();
        var outsider = open("Beni");
        var groups = java.util.Map.of(source.playerId(), group, outsider.playerId(), group);
        var entered = enter(source, 0, NOW, groups);
        var id = entered.location().areaId();
        var area = (Instance) world.visits().currentArea(entered);
        world.runs().openDoor(entered, "shared", NOW);
        var original = npc(area, "boss");
        var neighbor = npc(area, "helper");
        long clock = walk(entered, 0, new Cell(1, 0), new Cell(2, 0), new Cell(3, 0));
        assertThrows(IllegalArgumentException.class, () -> world.runs().encounter(entered, Optional.empty(), NOW));
        openByAttack(entered, original, NOW, 0, groups);
        var attempt = world.runs().status(entered, NOW.plusMillis(100)).attempt().orElseThrow();
        assertEquals(access != BossEncounter.Access.LOCAL, area.isGateOpen("shared"));
        assertFalse(area.isGateOpen("personal", entered.playerId()));
        var parent = summon(area, "first");
        assertEquals(attempt, parent.summon().orElseThrow().attempt());
        assertTrue(area.npcs().stream().noneMatch(npc -> npc.summon().filter(value -> value.slot().equals("second")).isPresent()));
        if (access == BossEncounter.Access.INSTANCE) {
            assertThrows(IllegalArgumentException.class, () -> enter(outsider, 3, NOW.plusMillis(150), groups));
        } else {
            assertEquals(id, enter(outsider, 3, NOW.plusMillis(150), groups).location().areaId());
        }
        if (access == BossEncounter.Access.LOCAL) {
            assertThrows(IllegalArgumentException.class, () -> world.runs().openDoor(entered, "shared", NOW.plusMillis(150)));
        }
        world.combat().advance(id, 3, NOW.plusSeconds(2).plusMillis(100), groups);
        var child = summon(area, "second");
        assertEquals(attempt, child.summon().orElseThrow().attempt());
        assertNotEquals(parent.npcId(), child.npcId());
        assertEquals(2, world.persistence().runBook().run(id).orElseThrow().attempt().orElseThrow().encounter()
                .orElseThrow().summons().size());
        world = world();
        var resumed = world.runs().restore(saved("Alva"), NOW.plusSeconds(3)).orElseThrow();
        var again = (Instance) world.visits().currentArea(resumed);
        assertEquals(attempt, world.runs().status(resumed, NOW.plusSeconds(3)).attempt().orElseThrow());
        assertEquals(parent.npcId(), summon(again, "first").npcId());
        assertEquals(child.npcId(), summon(again, "second").npcId());
        assertEquals(neighbor.npcId(), npc(again, "helper").npcId());
        assertEquals(access != BossEncounter.Access.LOCAL, again.isGateOpen("shared"));
        assertTrue(world.visits().leave(resumed));
        if (access != BossEncounter.Access.INSTANCE) {
            var unreachable = world.runs().restore(saved("Beni"), NOW.plusSeconds(3)).orElseThrow();
            assertEquals(id, unreachable.location().areaId());
            assertFalse(world.persistence().runBook().run(id).orElseThrow().attempt().orElseThrow().encounter()
                    .orElseThrow().rule().contains(unreachable.location().cell()));
        }
        world.runs().expireDue(NOW.plusSeconds(4));
        assertEquals(NOW.plusSeconds(6), world.persistence().runBook().run(id).orElseThrow().attempt().orElseThrow()
                .encounter().orElseThrow().quietUntil().orElseThrow());
        world.runs().expireDue(NOW.plusSeconds(6).minusMillis(1));
        assertEquals(original.npcId(), npc(again, "boss").npcId());
        world.runs().expireDue(NOW.plusSeconds(6));
        assertTrue(world.persistence().runBook().run(id).orElseThrow().attempt().isEmpty());
        assertTrue(again.isGateOpen("shared"));
        assertEquals(neighbor.npcId(), npc(again, "helper").npcId());
        var resetBoss = npc(again, "boss");
        assertEquals(original.level(), resetBoss.level());
        assertEquals(original.balance(), resetBoss.balance());
        assertEquals(resetBoss.maxHealth(), resetBoss.health());
        if (reset == BossEncounter.Reset.RECREATE) {
            assertNotEquals(original.npcId(), resetBoss.npcId());
            var active = world.runs().restore(saved("Alva"), NOW.plusSeconds(7)).orElseThrow();
            world.combat().advance(id, 0, NOW.plusSeconds(7), groups);
            for (var retired : List.of(original, parent, child)) {
                assertEquals(CombatService.Decision.TARGET, world.combat().submit(active, new CombatService.Order(UUID.randomUUID(),
                        CombatActionId.ATTACK, new CombatService.NpcTarget(retired.npcId()))).decision());
            }
            world.combat().advance(id, 1, NOW.plusSeconds(12), groups);
            assertTrue(again.npcs().stream().noneMatch(npc -> npc.summon().isPresent()));
        } else {
            assertEquals(original.npcId(), resetBoss.npcId());
        }
        if (reset == BossEncounter.Reset.RESET) {
            var waiting = summon(again, "first");
            assertEquals(parent.npcId(), waiting.npcId());
            assertTrue(waiting.summon().orElseThrow().dormant());
            assertFalse(waiting.vulnerable());
            resumed = world.runs().restore(saved("Alva"), NOW.plusSeconds(7)).orElseThrow();
            walk(resumed, clock, new Cell(1, 0), new Cell(2, 0), new Cell(3, 0));
            openByAttack(resumed, resetBoss, NOW.plusSeconds(7), 0, groups);
            var fresh = world.runs().status(resumed, NOW.plusSeconds(8)).attempt().orElseThrow();
            assertNotEquals(attempt, fresh);
            assertEquals(parent.npcId(), summon(again, "first").npcId());
            assertEquals(fresh, summon(again, "first").summon().orElseThrow().attempt());
        } else {
            assertTrue(again.npcs().stream().noneMatch(npc -> npc.summon().isPresent()));
        }
    }

    /**
     * Reject a summon placed on its own closing gate before it can modify private occupancy.
     * @throws IOException if the authored fixture cannot be prepared
     */
    @Test
    @Tag("JADV-235/G")
    void summonHomeCannotUseTheEncounterGate() throws IOException {
        var gate = new Cell(1, 2);
        var rules = new BossEncounter(BossEncounter.Access.LOCAL, "shared",
                Optional.of(new BossEncounter.Bounds(1, 0, 7, 5)), BossEncounter.Reset.RECREATE, 2,
                List.of(new BossEncounter.Summon("threshold", "npc:trail-helper", gate, "", 0, 0)), 0);
        saveEncounter(rules);
        var original = open("Alva");
        var invalid = assertThrows(IllegalArgumentException.class, () -> enter(original, 0, NOW, java.util.Map.of()));
        assertTrue(invalid.getMessage().contains("encounter.summons.threshold.home"));
        assertTrue(world.persistence().runBook().runs().isEmpty());
        assertEquals(SQUARE, original.location().areaId());
    }

    /**
     * Confirm a local attempt even when an existing drop temporarily keeps its selected gate open.
     * @throws IOException if a confirmed piece or attempt cannot be saved
     */
    @Test
    @Tag("JADV-235/G")
    void localGateClosesAfterTheOriginalLoosePieceLeavesTheCell() throws IOException {
        configureEncounter(BossEncounter.Access.LOCAL, BossEncounter.Reset.RECREATE);
        var weapon = new ItemPiece(new ItemTemplate("test-staff", "Test staff", ItemTemplate.Kind.TWO_HANDED, ""));
        var dropped = new ItemPiece(new ItemTemplate("test-token", "Test token", ItemTemplate.Kind.MATERIAL, ""));
        var source = world.visits().enter(new Player("Alva", new Inventory(List.of(weapon))), SQUARE, "start");
        assertEquals(PossessionReceipt.Result.APPLIED, world.possessions().submit(source, new PossessionReceipt.Order(
                UUID.randomUUID(), PossessionReceipt.Action.EQUIP, weapon.pieceId()), NOW).result());
        var entered = enter(source, 0, NOW, java.util.Map.of());
        var id = entered.location().areaId();
        var area = (Instance) world.visits().currentArea(entered);
        world.runs().openDoor(entered, "shared", NOW);
        area.dropPiece(new Cell(1, 2), dropped);
        walk(entered, 0, new Cell(1, 0), new Cell(2, 0), new Cell(3, 0));
        openByAttack(entered, npc(area, "boss"), NOW, 0, java.util.Map.of());
        var original = world.runs().status(entered, NOW.plusMillis(100)).attempt().orElseThrow();
        assertTrue(area.isGateOpen("shared"));
        assertEquals(dropped.pieceId(), area.drops().getFirst().piece().pieceId());
        area.removePublicDrop(dropped.pieceId());
        world.combat().advance(id, 3, NOW.plusMillis(150), java.util.Map.of());
        assertFalse(area.isGateOpen("shared"));
        assertEquals(original, world.runs().status(entered, NOW.plusMillis(150)).attempt().orElseThrow());
    }

    /**
     * Retry the exact confirmed first hit without requiring another contribution after a rejected write.
     * @throws IOException if a confirmed weapon, visit, or retry cannot be stored
     */
    @Test
    @Tag("JADV-235/G")
    void confirmedFirstHitRetainsItsTimeThroughARejectedStartWrite() throws IOException {
        configureEncounter(BossEncounter.Access.LOCAL, BossEncounter.Reset.RECREATE);
        var weapon = new ItemPiece(new ItemTemplate("test-staff", "Test staff", ItemTemplate.Kind.TWO_HANDED, ""));
        var source = world.visits().enter(new Player("Alva", new Inventory(List.of(weapon))), SQUARE, "start");
        assertEquals(PossessionReceipt.Result.APPLIED, world.possessions().submit(source, new PossessionReceipt.Order(
                UUID.randomUUID(), PossessionReceipt.Action.EQUIP, weapon.pieceId()), NOW).result());
        var entered = enter(source, 0, NOW, java.util.Map.of());
        var id = entered.location().areaId();
        var area = (Instance) world.visits().currentArea(entered);
        world.runs().openDoor(entered, "shared", NOW);
        walk(entered, 0, new Cell(1, 0), new Cell(2, 0), new Cell(3, 0));
        var boss = npc(area, "boss");
        world.combat().advance(id, 0, NOW, java.util.Map.of());
        assertEquals(CombatService.Decision.ACCEPTED, world.combat().submit(entered, new CombatService.Order(UUID.randomUUID(),
                CombatActionId.ATTACK, new CombatService.NpcTarget(boss.npcId()))).decision());
        world.combat().advance(id, 1, NOW.plusMillis(50), java.util.Map.of());
        Instant firstHit = NOW.plusMillis(100);
        store.reject = true;
        assertThrows(IOException.class, () -> world.combat().advance(id, 2, firstHit, java.util.Map.of()));
        assertTrue(world.runs().status(entered, firstHit).attempt().isEmpty());
        assertTrue(area.isGateOpen("shared"));
        assertTrue(boss.health() < boss.maxHealth());
        int healthAfterHit = boss.health();
        var retry = NOW.plusMillis(150);
        world.combat().advance(id, 3, retry, java.util.Map.of());
        var attempt = world.persistence().runBook().run(id).orElseThrow().attempt().orElseThrow();
        assertEquals(firstHit, attempt.started());
        assertEquals(healthAfterHit, boss.health());
        assertEquals(retry, attempt.encounter().orElseThrow().summons().get("first").at());
        assertFalse(area.isGateOpen("shared"));
    }

    /**
     * Keep a battle active only while a defeated participant has a reachable confirmed recovery cell.
     * @throws IOException if a confirmed hit, recall, or reset cannot be stored
     */
    @Test
    @Tag("JADV-235/G")
    void recallInTheBattleFootprintPreventsResetUntilTheCurrentGroupChanges() throws IOException {
        configureEncounter(BossEncounter.Access.OPEN, BossEncounter.Reset.RECREATE);
        var weapon = new ItemPiece(new ItemTemplate("test-staff", "Test staff", ItemTemplate.Kind.TWO_HANDED, ""));
        var warrior = new Player("Alva", new Inventory(List.of(weapon)));
        var priest = new Player("Beni", new Inventory(List.of()));
        var learned = new Career(Profession.PRIEST).advance(4_500).learn("devotion");
        var trained = learned.specialize("devotion", learned.version());
        priest.publishCareer(trained, trained.fullVitals());
        var source = world.visits().enter(warrior, SQUARE, "start");
        assertEquals(PossessionReceipt.Result.APPLIED, world.possessions().submit(source, new PossessionReceipt.Order(
                UUID.randomUUID(), PossessionReceipt.Action.EQUIP, weapon.pieceId()), NOW).result());
        var group = UUID.randomUUID().toString();
        var groups = java.util.Map.of("player:alva", group, "player:beni", group);
        var attacker = enter(source, 0, NOW, groups);
        walk(attacker, 0, new Cell(1, 0), new Cell(2, 0), new Cell(3, 0));
        var healer = enter(world.visits().enter(priest, SQUARE, "start"), 0, NOW, groups);
        walk(healer, 0, new Cell(1, 0));
        var id = attacker.location().areaId();
        var area = (Instance) world.visits().currentArea(attacker);
        assertEquals(id, healer.location().areaId());
        openByAttack(attacker, npc(area, "boss"), NOW, 0, groups);
        var attempt = world.persistence().runBook().run(id).orElseThrow().attempt().orElseThrow();
        assertFalse(attempt.encounter().orElseThrow().rule().contains(area.map().start()));
        assertFalse(attempt.encounter().orElseThrow().rule().contains(healer.location().cell()));

        var vitals = warrior.combatVitals();
        world.visits().publishCombat(attacker, vitals.withValues(0, vitals.energy()), warrior.combatEffects());
        world.combat().advance(id, 3, NOW.plusSeconds(1), groups);
        assertEquals(NOW.plusSeconds(3), world.persistence().runBook().run(id).orElseThrow()
                .attempt().orElseThrow().encounter().orElseThrow().quietUntil().orElseThrow());
        var recall = new CombatService.Order(UUID.randomUUID(), CombatActionId.COMBAT_RECALL,
                new CombatService.PlayerTarget(attacker.playerId(), attacker.token()));
        assertEquals(CombatService.Decision.ACCEPTED, world.combat().submit(healer, recall).decision());
        world.combat().advance(id, 4, NOW.plusSeconds(1).plusMillis(50), groups);
        world.combat().advance(id, 5, NOW.plusSeconds(1).plusMillis(100), groups);
        assertEquals(recall.id(), world.combat().personal(attacker, null, NOW.plusSeconds(2), groups).revival().id());
        world.combat().advance(id, 6, NOW.plusSeconds(4), groups);
        world.runs().expireDue(NOW.plusSeconds(4));
        var retained = world.persistence().runBook().run(id).orElseThrow().attempt().orElseThrow();
        assertEquals(attempt.id(), retained.id());
        assertTrue(retained.encounter().orElseThrow().quietUntil().isEmpty());

        world.combat().advance(id, 7, NOW.plusSeconds(5), java.util.Map.of());
        assertEquals(NOW.plusSeconds(7), world.persistence().runBook().run(id).orElseThrow()
                .attempt().orElseThrow().encounter().orElseThrow().quietUntil().orElseThrow());
        world.runs().expireDue(NOW.plusSeconds(7));
        assertTrue(world.persistence().runBook().run(id).orElseThrow().attempt().isEmpty());
        assertFalse(warrior.combatVitals().alive());
    }

    /**
     * A summon can affect only its original boss's bounded, replayable payout.
     * @throws IOException if the authoritative stage or reward cannot be stored and restored
     */
    @Test
    @Tag("JADV-229/J")
    void summonGrantsNoOwnRewardAndOneOriginalBossBonusSurvivesRestart() throws IOException {
        configureEncounter(BossEncounter.Access.OPEN, BossEncounter.Reset.RECREATE);
        var weapon = new ItemPiece(new ItemTemplate("test-staff", "Test staff", ItemTemplate.Kind.TWO_HANDED, ""));
        var source = world.visits().enter(new Player("Alva", new Inventory(List.of(weapon))), SQUARE, "start");
        assertEquals(PossessionReceipt.Result.APPLIED, world.possessions().submit(source, new PossessionReceipt.Order(
                UUID.randomUUID(), PossessionReceipt.Action.EQUIP, weapon.pieceId()), NOW).result());
        var entered = enter(source, 0, NOW, java.util.Map.of());
        walk(entered, 0, new Cell(1, 0), new Cell(2, 0), new Cell(3, 0));
        var id = entered.location().areaId();
        var area = (Instance) world.visits().currentArea(entered);
        var boss = npc(area, "boss");
        openByAttack(entered, boss, NOW, 0, java.util.Map.of());
        var helper = summon(area, "first");
        helper.setHealth(1);
        world.combat().advance(id, 3, NOW.plusMillis(150), java.util.Map.of());
        world.combat().advance(id, 4, NOW.plusMillis(200), java.util.Map.of());
        var summonAttack = new CombatService.Order(UUID.randomUUID(),
                CombatActionId.ATTACK, new CombatService.NpcTarget(helper.npcId()));
        assertEquals(CombatService.Decision.ACCEPTED, world.combat().submit(entered, summonAttack).decision());
        for (long step = 5; step <= 7; step++) {
            world.combat().advance(id, step, NOW.plusMillis(step * 50), java.util.Map.of());
        }
        assertEquals(0, helper.health());
        assertFalse(entered.player().weaponPractice().contains(summonAttack.id()));
        assertTrue(world.rewards().confirm(entered, helper.npcId(), NOW.plusSeconds(1)).isEmpty());
        assertEquals(0, world.rewards().inbox(entered, NOW.plusSeconds(1)).experience());
        var contribution = new NpcDefeat.Contributor(entered.playerId(), 1, 1, 1);
        boss.setHealth(0);
        area.recordDefeat(new NpcDefeat(boss.npcId(), boss.templateId(), boss.level(), List.of(contribution)));
        var earned = RewardService.experience(boss.level(), 1, contribution) + 7;
        store.lose = true;
        assertThrows(IOException.class, () -> world.rewards().confirm(entered, boss.npcId(), NOW.plusSeconds(1)));
        world = world();
        var restored = world.runs().restore(saved("Alva"), NOW.plusSeconds(2)).orElseThrow();
        var victory = world.rewards().confirm(restored, boss.npcId(), NOW.plusSeconds(2)).orElseThrow();
        assertEquals(earned, victory.experience());
        assertEquals(earned, world.rewards().inbox(restored, NOW.plusSeconds(2)).experience());
        assertEquals(victory.attributes(), world.rewards().confirm(restored, boss.npcId(), NOW.plusSeconds(3)).orElseThrow().attributes());
        assertEquals(List.of("boss-cleared"), world.runs().status(restored, NOW.plusSeconds(3)).stages());
        assertTrue(((Instance) world.visits().currentArea(restored)).npcs().stream().noneMatch(npc -> npc.summon().isPresent()));
    }

    /**
     * Author a single local test encounter while preserving the original private-run map definition.
     * @param access exact gate or admission policy under test
     * @param reset selected recovery mode
     * @throws IOException if the offline test catalogue cannot be replaced
     */
    private void configureEncounter(BossEncounter.Access access, BossEncounter.Reset reset) throws IOException {
        var rules = new BossEncounter(access, access == BossEncounter.Access.LOCAL ? "shared" : "",
                Optional.of(new BossEncounter.Bounds(2, 0, 6, 5)), reset, 2,
                List.of(new BossEncounter.Summon("first", "npc:trail-helper", new Cell(4, 0), "", 0, 7),
                        new BossEncounter.Summon("second", "npc:trail-helper", new Cell(5, 0), "first", 2, 0)), 7);
        saveEncounter(rules);
    }

    /**
     * Store a complete private definition using these exact authored encounter settings.
     * @param rules authored attributes for the boss stage
     * @throws IOException if the offline fixture cannot be replaced
     */
    private void saveEncounter(BossEncounter rules) throws IOException {
        var definition = new RunDefinition(MAP, SQUARE, ENTRANCE, "arrive", new RunDefinition.Limits(2, 120, 45, 15),
                List.of(new RunDefinition.Door("personal", true, "item:trial-key", true),
                        new RunDefinition.Door("shared", false, "", false)),
                List.of(new RunDefinition.Stage("boss-cleared", "boss", true, "victory", Optional.of(rules))));
        world.persistence().save(new RunCatalog(List.of(definition)));
    }

    /**
     * Move along individually checked cells on the original visit.
     * @param visit current authorized actor
     * @param clock starting movement time
     * @param route ordered cells known to the original test map
     * @return latest movement time after confirming all cells
     * @throws IOException if an authorized move cannot be staged
     */
    private long walk(Visit visit, long clock, Cell... route) throws IOException {
        for (var next : route) {
            assertEquals(PlayerVisits.MoveResult.ACCEPTED, world.visits().requestMove(visit, next, Gait.WALK, clock));
            clock += 1_000_000_000L;
            assertEquals(next, world.visits().advance(visit, clock).cell());
        }
        return clock;
    }

    /**
     * Open the attempt through a confirmed hit rather than calling an administrative start.
     * @param actor actual attacking visit
     * @param boss exact active body
     * @param at original world time for the issued attack
     * @param step first ordered simulation step in this test phase
     * @param groups current checked memberships
     * @throws IOException if the normal combat operation cannot be confirmed
     */
    private void openByAttack(Visit actor, de.jadventure.business.world.npc.Npc boss, Instant at, long step,
                              java.util.Map<String, String> groups) throws IOException {
        var area = actor.location().areaId();
        world.combat().advance(area, step, at, groups);
        assertEquals(CombatService.Decision.ACCEPTED, world.combat().submit(actor, new CombatService.Order(UUID.randomUUID(),
                CombatActionId.ATTACK, new CombatService.NpcTarget(boss.npcId()))).decision());
        assertTrue(world.runs().status(actor, at).attempt().isEmpty());
        world.combat().advance(area, step + 1, at.plusMillis(50), groups);
        world.combat().advance(area, step + 2, at.plusMillis(100), groups);
        assertTrue(boss.health() > 0 && boss.health() < boss.maxHealth());
    }

    /**
     * Lookup a dynamic body through its exact authored slot.
     * @param area current confirmed private instance
     * @param slot original accepted summon identity within the attempt
     * @return observed owned summon body
     */
    private static de.jadventure.business.world.npc.Npc summon(Instance area, String slot) {
        return area.npcs().stream().filter(npc -> npc.summon().filter(value -> value.slot().equals(slot)).isPresent())
                .findFirst().orElseThrow();
    }

    /**
     * Lookup one actor by its exact authored placement rather than by display name.
     * @param area current private area
     * @param placement original authored placement
     * @return matching current occupant
     */
    private static de.jadventure.business.world.npc.Npc npc(Instance area, String placement) {
        return area.npcs().stream().filter(npc -> npc.placement().filter(place -> place.id().equals(placement)).isPresent())
                .findFirst().orElseThrow();
    }

    /**
     * Create a character at the public authored entrance.
     * @param name test character identity
     * @return exact active visit
     * @throws IOException if the public zone cannot be opened
     */
    private Visit open(String name) throws IOException {
        return world.visits().enter(new Player(name, new Inventory(List.of())), SQUARE, "start");
    }

    /**
     * Confirm a new authored private entry using the specified group snapshot.
     * @param visit current public actor
     * @param step controlled world step
     * @param now wall time for the test
     * @param groups current authoritative groups
     * @return newly admitted private visit
     * @throws IOException if transfer fails
     */
    private Visit enter(Visit visit, long step, Instant now, java.util.Map<String, String> groups) throws IOException {
        return world.runs().enter(visit, MAP, UUID.randomUUID(), step, now, groups).visit();
    }

    /**
     * Restore only the named actual character snapshot.
     * @param name canonical fixture's display key
     * @return saved player
     * @throws IOException if the target cannot be read
     */
    private Player saved(String name) throws IOException {
        return world.persistence().load("player/" + name.toLowerCase(java.util.Locale.ROOT));
    }

    /** @return freshly constructed application services using the same actual disk store */
    private World world() {
        var persistence = new Persistence(store);
        var objects = new ObjectManagement(persistence);
        var maps = new WorldMaps(objects);
        var visits = new PlayerVisits(objects, maps);
        var possessions = new PossessionService(visits, persistence);
        var rewards = new RewardService(visits, persistence, possessions, () -> 0L);
        var combat = new CombatService(visits, rewards);
        var travel = new TravelService(visits, combat, persistence);
        return new World(persistence, objects, visits, new RunService(visits, maps, combat, persistence, travel, possessions), rewards,
                combat, possessions);
    }

    /**
     * Independently reconstructible authorities used by the exercise.
     * @param persistence actual snapshots
     * @param objects area directory
     * @param visits active admissions
     * @param runs private run lifecycle
     * @param rewards original legitimate payout authority
     * @param combat effective order and simulation authority
     * @param possessions authoritative inventory bookings
     */
    private record World(Persistence persistence, ObjectManagement objects, PlayerVisits visits, RunService runs, RewardService rewards,
                         CombatService combat, PossessionService possessions) { }

    /** Production atomic JSON store that can lose one successful response. */
    private static final class FaultStore implements Store {
        /** Real underlying disk store. */
        private final Store disk;
        /** Reject the next batch before it changes the underlying store. */
        private boolean reject;
        /** Simulate the next successful outcome with a failed acknowledgment. */
        private boolean lose;
        /** The read directly after the next lost acknowledgment also fails. */
        private boolean loseReadback;
        /** Pending simulated read failure after a real commit. */
        private boolean failRead;
        /** Optional observation while one durable batch is about to be written. */
        private Runnable beforeWrite;
        /** Optional next synthetic failure for one exact snapshot address. */
        private String failAddress;

        /**
         * Wrap the real store for a disposable restartable scenario.
         * @param disk actual snapshot writer
         */
        private FaultStore(Store disk) {
            this.disk = disk;
        }

        /** {@inheritDoc} */
        @Override
        public AttributeMap load(String id) throws IOException {
            if (id.equals(failAddress)) {
                failAddress = null;
                throw new IOException("Synthetic unreadable private instance");
            }
            if (failRead) {
                failRead = false;
                throw new IOException("Synthetic unreadable commit readback");
            }
            return disk.load(id);
        }

        /** {@inheritDoc} */
        @Override
        public void save(String id, AttributeMap value) throws IOException {
            disk.save(id, value);
        }

        /** {@inheritDoc} */
        @Override
        public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            if (beforeWrite != null) {
                var observation = beforeWrite;
                beforeWrite = null;
                observation.run();
            }
            if (reject) {
                reject = false;
                throw new IOException("Synthetic rejected private write");
            }
            disk.saveAll(snapshots);
            if (lose) {
                lose = false;
                failRead = loseReadback;
                loseReadback = false;
                throw new IOException("Synthetic lost successful response");
            }
        }
    }
}
