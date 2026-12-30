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
import de.jadventure.business.world.dungeon.RunDefinition;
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
