package de.jadventure.application.world;

import de.jadventure.application.world.CombatService.NpcTarget;
import de.jadventure.application.world.CombatService.Order;
import de.jadventure.application.world.CombatService.PlayerTarget;
import de.jadventure.application.world.CombatService.SimulationStep;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.NpcHabitat;
import de.jadventure.business.world.area.NpcHabitat.Respawn;
import de.jadventure.business.world.area.NpcHabitat.RespawnKind;
import de.jadventure.business.world.area.ProtectionZone;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.Npc.Motion;
import de.jadventure.business.world.npc.NpcBalance;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.npc.behavior.NpcHuntTiming;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static de.jadventure.application.world.CombatService.Decision.ACCEPTED;
import static de.jadventure.application.world.CombatService.Decision.TARGET;
import static de.jadventure.business.world.combat.CombatActionId.ATTACK;
import static de.jadventure.business.world.combat.CombatActionId.HEAL;
import static de.jadventure.business.world.combat.CombatActionId.PROVOKE;
import static de.jadventure.business.world.player.GridMovement.Gait.RUN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise authored NPC behavior and replacement through managed areas.
 *
 * <p>Combine controlled wall time and area steps for guard patrols, dragon phases, threat, group effects and timed
 * respawning. Fixtures distinguish the expected behavior of currently loaded NPCs from state restored after a new
 * load.</p>
 */
class NpcWorldTest {
    /** Fixed starting wall time independent of the simulation clock. */
    private static final Instant CLOCK = Instant.parse("2026-02-01T10:00:00Z");
    /** Flat open fixture rows suitable for named admissions. */
    private static final List<String> OPEN = List.of(".........", ".........", ".........", ".........", ".........");
    /** Isolated file store. */
    @TempDir
    Path directory;
    /** JSON store used to author external fixtures and save runtime areas. */
    private JsonAttributeStore store;
    /** Existing gameplay snapshot entry point. */
    private Persistence persistence;
    /** Live managed reference authority. */
    private ObjectManagement objects;
    /** World loader for zones and independent instances. */
    private WorldMaps worlds;
    /** Server's current visit authority. */
    private PlayerVisits visits;
    /** Application-level combat and NPC simulation entry point. */
    private CombatService combat;

    /** Start with fresh process state and retain stored fixtures across calls. */
    @BeforeEach
    void initialize() {
        store = new JsonAttributeStore(directory);
        persistence = new Persistence(store);
        objects = new ObjectManagement(persistence);
        worlds = new WorldMaps(objects);
        visits = new PlayerVisits(objects, worlds);
        combat = new CombatService(visits);
    }

    /**
     * Prove patrol, guarded pursuit, loss of a visit, a closed return path and checked arrival in a shared zone.
     * @throws IOException if a test map, template or area cannot be read or written
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/A")
    void guardsPatrolAndReturnOnlyThroughAvailableCells() throws IOException {
        String guard = template("guard", "patrol-guard", 30);
        var home = new Cell(2, 2);
        var route = new NpcHabitat(List.of(new Cell(3, 2), new Cell(4, 2)), 6, 1, 1, Respawn.NONE);
        List<String> corridor = List.of("#########", "#########", ".........", "#########", "#########");
        Map map = map("guard-line", corridor, home, java.util.Map.of("gate", new Cell(3, 2)),
                java.util.Map.of("enemy", new Cell(6, 2), "stuck", new Cell(5, 2)),
                List.of(new NpcPlacement("guard", home, guard, route)), List.of());
        Area zone = worlds.openZone(map.id());
        Instance other = worlds.createInstance(map.id());
        AreaId id = new AreaId("zone:guard-line");
        Npc resident = zone.npcs().getFirst();
        assertNotEquals(resident.npcId(), other.npcs().getFirst().npcId());
        advance(id, 0);
        assertEquals(home, cell(resident));
        zone.setGateOpen("gate", true);
        advance(id, 1);
        assertEquals(new Cell(3, 2), cell(resident));
        assertEquals(Motion.PATROL, resident.motion());
        Visit target = visits.enter(player("Mark"), id, "enemy");
        advance(id, 2);
        assertEquals(target.playerId(), combat.opponent(target, aim(resident)).orElseThrow());
        assertEquals(Motion.CHASING, resident.motion());
        assertEquals(new Cell(4, 2), cell(resident));
        assertEquals(home, cell(other.npcs().getFirst()));

        resident.setHealth(10);
        zone.setGateOpen("gate", false);
        assertTrue(visits.leave(target));
        advance(id, 3);
        assertEquals(Motion.RETURNING, resident.motion());
        assertEquals(new Cell(4, 2), cell(resident));
        Visit observer = visits.enter(player("Ira"), id, "stuck");
        assertEquals(TARGET, combat.submit(observer, strike(resident)).decision());
        assertTrue(combat.opponent(observer, aim(resident)).isEmpty());
        assertEquals(PlayerVisits.MoveResult.UNREACHABLE, visits.requestMove(observer, cell(resident), RUN, 0));
        zone.setGateOpen("gate", true);
        advance(id, 4);
        assertEquals(new Cell(3, 2), cell(resident));
        advance(id, 5);
        assertEquals(home, cell(resident));
        assertEquals(30, resident.health());
        assertEquals(Motion.RESTING, resident.motion());
    }

    /**
     * Reject concealed and protected targets even when within the guard's proximity range.
     * @throws IOException if a fixture cannot be read or written
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/B")
    void sightAndSettlementRulePreventInitialAggression() throws IOException {
        String guard = template("guard-post", "patrol-guard", 30);
        Map map = map("sight-post", OPEN, new Cell(1, 2), java.util.Map.of("screen", new Cell(3, 2)),
                java.util.Map.of("behind", new Cell(4, 2), "protected", new Cell(2, 1)),
                List.of(new NpcPlacement("guard", new Cell(2, 2), guard)), List.of(new ProtectionZone(2, 1, 1, 1)));
        Area zone = worlds.openZone(map.id());
        AreaId id = new AreaId("zone:sight-post");
        Npc actor = zone.npcs().getFirst();
        Visit hidden = visits.enter(player("Hazel"), id, "behind");
        Visit protectedVisit = visits.enter(player("Finn"), id, "protected");
        advance(id, 0);
        assertTrue(combat.opponent(hidden, aim(actor)).isEmpty());
        assertEquals(Motion.IDLE, actor.motion());
        zone.setGateOpen("screen", true);
        advance(id, 1);
        assertEquals(hidden.playerId(), combat.opponent(protectedVisit, aim(actor)).orElseThrow());
        assertTrue(visits.leave(hidden));
        advance(id, 2);
        assertTrue(combat.opponent(protectedVisit, aim(actor)).isEmpty());
        assertEquals(30, protectedVisit.player().combatVitals().health());
    }

    /**
     * Verify documentable dragon ground, flight, landing and harmless fire phases against real occupancy.
     * @throws IOException if a fixture cannot be read or written
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/C")
    void dragonNeverLandsOnAnOccupiedCell() throws IOException {
        String dragon = template("dragon", "dragon", 65);
        var home = new Cell(1, 1);
        var landing = new Cell(3, 1);
        Map map = map("dragon-hall", OPEN, new Cell(0, 0), java.util.Map.of(), java.util.Map.of("air", landing),
                List.of(new NpcPlacement("dragon", home, dragon,
                        new NpcHabitat(List.of(landing), 8, 1, 1, Respawn.NONE))), List.of());
        Area area = worlds.openZone(map.id());
        AreaId id = new AreaId("zone:dragon-hall");
        Npc npc = area.npcs().getFirst();
        advance(id, 0);
        assertEquals(Motion.FIRE, npc.motion());
        assertTrue(npc.blocksPlayers());
        assertTrue(npc.blocksNpcs());
        advance(id, 1);
        assertEquals(Motion.PATROL, npc.motion());
        advance(id, 2);
        assertEquals(Motion.FLYING, npc.motion());
        assertEquals(landing, cell(npc));
        assertFalse(npc.blocksPlayers());
        assertFalse(npc.blocksNpcs());
        Visit visitor = visits.enter(player("Sol"), id, "air");
        advance(id, 3, 5);
        assertEquals(Motion.FLYING, npc.motion());
        assertEquals(landing, cell(npc));
        assertEquals(30, visitor.player().combatVitals().health());
        assertTrue(visits.leave(visitor));
        advance(id, 6, 11);
        assertEquals(Motion.LANDING, npc.motion());
        assertTrue(npc.blocksPlayers());
        assertTrue(npc.blocksNpcs());
        persistence.save(area);
        Area saved = persistence.load("zone/dragon-hall");
        assertEquals(npc.attributes(), saved.npcs().getFirst().attributes());

        String defaultDragon = template("default-dragon", "dragon", 65, java.util.Map.of());
        Map defaultCadence = map("dragon-default", OPEN, home, java.util.Map.of(), java.util.Map.of(),
                List.of(new NpcPlacement("dragon", home, defaultDragon,
                        new NpcHabitat(List.of(landing), 8, 1, 1, Respawn.NONE))), List.of());
        Area defaultArea = worlds.openZone(defaultCadence.id());
        AreaId defaultId = new AreaId("zone:dragon-default");
        advance(defaultId, 12, 14);
        assertEquals(Motion.FLYING, defaultArea.npcs().getFirst().motion());
        advance(defaultId, 15, 17);
        assertEquals(Motion.LANDING, defaultArea.npcs().getFirst().motion());
    }

    /**
     * Verify one registered dragon's confirmed clip, facing and withdrawal across staggered observations.
     * @throws IOException if a test fixture or personal projection cannot be persisted
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/L")
    void dragonPhasesShareOneClockAcrossPersonalObservations() throws IOException {
        String dragon = template("lookout-dragon", "dragon", 65, java.util.Map.of("interval", 8));
        var home = new Cell(6, 2);
        var flight = new Cell(7, 2);
        var patrol = new Cell(8, 2);
        var solid = "#".repeat(32);
        var rows = List.of(solid, solid, ".".repeat(32), solid, solid);
        Map map = map("dragon-lookout", rows, new Cell(1, 2), java.util.Map.of("screen", new Cell(3, 2)),
                java.util.Map.of("late", new Cell(2, 2), "distant", new Cell(31, 2)),
                List.of(new NpcPlacement("dragon", home, dragon,
                        new NpcHabitat(List.of(flight, patrol, home), 8, 1, 1, Respawn.NONE))), List.of());
        var id = new AreaId("zone:dragon-lookout");
        var area = worlds.openZone(map.id());
        area.setGateOpen("screen", true);
        var views = new PersonalViews(visits, persistence, combat);
        var early = visits.enter(player("Lina"), id, "start");
        var earlyView = views.open(early);
        var farView = views.open(visits.enter(player("Per"), id, "distant"));

        var npc = area.npcs().getFirst();
        npc.confirmMotion(home, Motion.FIRE, npc.waypoint());
        var beforeFirstStep = dragon(views.frame(earlyView, 0, true));
        assertEquals("FIRE", beforeFirstStep.getAnimation());
        assertFalse(beforeFirstStep.hasAnimationStartStep());
        assertFalse(beforeFirstStep.hasAnimationDuration());

        advance(id, 0);
        var fire = dragon(views.frame(earlyView, 0, true));
        assertEquals("FIRE", fire.getAnimation());
        assertTrue(fire.hasAnimationStartStep());
        assertEquals(0, fire.getAnimationStartStep());
        assertEquals(home.x() + .5, fire.getX());
        advance(id, 1, 2);
        var flightFrame = views.frame(earlyView, 0, true);
        var flying = dragon(flightFrame);
        assertEquals("FLYING", flying.getAnimation());
        assertEquals(flight.x() + .5, flying.getX());
        assertEquals(Math.PI / 2, flying.getHeading());
        assertEquals(2, flying.getAnimationStartStep());

        var lateView = views.open(visits.enter(player("Sil"), id, "late"));
        advance(id, 3);
        var unchanged = views.frame(earlyView, flightFrame.getSequence(), false);
        assertTrue(unchanged.getActorsList().stream().noneMatch(VisibleActor::hasAnimal));
        assertEquals(3, unchanged.getTick());
        var later = dragon(views.frame(lateView, 0, true));
        assertEquals(flying.getAnimationStartStep(), later.getAnimationStartStep());
        assertEquals(flying.getHeading(), later.getHeading());
        assertEquals(flying.getX(), later.getX());
        assertEquals(.05, later.getElapsed(), 1e-9);
        assertNotEquals(flying.getReference(), later.getReference());
        var outline = views.frame(farView, 0, true).getActorsList().stream()
                .filter(row -> row.getX() == flying.getX()).findFirst().orElseThrow();
        assertEquals("outline", outline.getForm());
        assertEquals(0, outline.getReference());
        assertTrue(outline.getAnimation().isEmpty());
        assertFalse(outline.hasAnimationStartStep());
        assertFalse(outline.hasGesture());

        advance(id, 4, 6);
        var landing = dragon(views.frame(earlyView, 0, true));
        assertEquals("LANDING", landing.getAnimation());
        assertEquals(5, landing.getAnimationStartStep());
        assertEquals(.05, landing.getElapsed(), 1e-9);
        assertEquals(.2, landing.getAnimationDuration(), 1e-9);
        assertTrue(area.npcs().getFirst().blocksPlayers());
        assertEquals(landing.getElapsed(), dragon(views.frame(lateView, 0, true)).getElapsed());
        advance(id, 7, 9);
        var walkingFrame = views.frame(earlyView, 0, true);
        var walking = dragon(walkingFrame);
        assertEquals("PATROL", walking.getAnimation());
        assertEquals(patrol.x() + .5, walking.getX());
        assertEquals(walking.getAnimation(), dragon(views.frame(lateView, 0, true)).getAnimation());

        area.setGateOpen("screen", false);
        var hidden = views.frame(earlyView, walkingFrame.getSequence(), false);
        assertTrue(hidden.getRemovedList().contains("actor:" + walking.getReference()));
        assertTrue(hidden.getActorsList().stream().noneMatch(VisibleActor::hasAnimal));
        assertTrue(views.combatTarget(earlyView, walking.getReference()).isEmpty());
        assertTrue(views.frame(lateView, 0, true).getActorsList().stream().noneMatch(VisibleActor::hasAnimal));
    }

    /**
     * Verify actual counterattack authority and prove that the older harmless pose has no combat outcomes.
     * @throws IOException if a test fixture or personal projection cannot be persisted
     */
    @Test
    @Tag("JADV-245")
    @Tag("JADV-245/J")
    void confirmedBiteTakesPriorityWithoutMakingHarmlessFireHarmful() throws IOException {
        String dragon = template("bite-dragon", "dragon", 65);
        var home = new Cell(4, 2);
        Map map = map("bite-view", OPEN, new Cell(1, 2), java.util.Map.of(), java.util.Map.of("opponent", new Cell(7, 2)),
                List.of(new NpcPlacement("dragon", home, dragon)), List.of(new ProtectionZone(1, 2, 1, 1)));
        var id = new AreaId("zone:bite-view");
        var area = worlds.openZone(map.id());
        var npc = area.npcs().getFirst();
        var witness = visits.enter(player("Ivi"), id, "start");
        var views = new PersonalViews(visits, persistence, combat);
        var witnessView = views.open(witness);
        var before = combat.personal(witness, null);
        var harmless = advance(id, 0);
        assertEquals("FIRE", dragon(views.frame(witnessView, 0, true)).getAnimation());
        var after = combat.personal(witness, null);
        assertEquals(before.resources(), after.resources());
        assertEquals(before.outcomes(), after.outcomes());
        assertFalse(after.locked());
        assertTrue(harmless.releases().isEmpty());
        assertTrue(harmless.contributions().isEmpty());
        assertTrue(harmless.defeated().isEmpty());

        var opponent = visits.enter(player("Rik"), id, "opponent");
        var opponentView = views.open(opponent);
        advance(id, 1);
        var pursuit = dragon(views.frame(witnessView, 0, true));
        assertEquals("CHASING", pursuit.getAnimation());
        assertEquals(home.x() + 1.5, pursuit.getX());
        assertEquals(30, opponent.player().combatVitals().health());
        long releaseStep = 2;
        while (opponent.player().combatVitals().health() == 30 && releaseStep < 5) {
            advance(id, releaseStep++);
        }
        long confirmedStep = releaseStep - 1;
        assertTrue(opponent.player().combatVitals().health() < 30);
        // A confirmed harmless pose on the same actor cannot mask its active, already lawful release.
        npc.confirmMotion(cell(npc), Motion.FIRE, npc.waypoint(), confirmedStep);
        var bite = dragon(views.frame(witnessView, 0, true));
        assertEquals("BITE", bite.getAnimation());
        assertEquals(confirmedStep, bite.getAnimationStartStep());
        assertEquals(.3, bite.getAnimationDuration(), 1e-9);
        assertFalse(bite.hasTargetX());
        assertFalse(bite.hasTargetY());
        assertEquals(bite.getAnimationStartStep(), dragon(views.frame(opponentView, 0, true)).getAnimationStartStep());
        assertEquals(before.resources(), combat.personal(witness, null).resources());
        advance(id, releaseStep, confirmedStep + CombatService.BITE_STEPS);
        assertNotEquals("BITE", dragon(views.frame(witnessView, 0, true)).getAnimation());
    }

    /**
     * Read the single recognizable dragon from one current personal frame.
     * @param frame observer-specific view publication
     * @return the released dragon appearance
     */
    private static VisibleActor dragon(Play frame) {
        return frame.getActorsList().stream().filter(row -> "dragon".equals(row.getAnimal())).findFirst().orElseThrow();
    }

    /**
     * Verify repeated harmless fire gets a fresh start even when a stationary dragon keeps its ground state.
     * @throws IOException if a test fixture or personal projection cannot be persisted
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/L")
    void stationaryDragonReleasesAnotherFirePhaseAfterThePreviousPoseExpires() throws IOException {
        String dragon = template("stationary-dragon", "dragon", 65, java.util.Map.of("interval", 6));
        var home = new Cell(6, 2);
        var map = map("stationary-dragon", OPEN, new Cell(1, 2), java.util.Map.of(), java.util.Map.of(),
                List.of(new NpcPlacement("dragon", home, dragon)), List.of());
        var id = new AreaId("zone:stationary-dragon");
        worlds.openZone(map.id());
        var witness = visits.enter(player("Lin"), id, "start");
        var views = new PersonalViews(visits, persistence, combat);
        var view = views.open(witness);

        advance(id, 0);
        var first = dragon(views.frame(view, 0, true));
        assertEquals("FIRE", first.getAnimation());
        assertEquals(0, first.getAnimationStartStep());

        advance(id, 1, 4);
        assertEquals("IDLE", dragon(views.frame(view, 0, true)).getAnimation());
        advance(id, 5, 6);
        var later = dragon(views.frame(view, 0, true));
        assertEquals("FIRE", later.getAnimation());
        assertEquals(6, later.getAnimationStartStep());
        assertEquals(0, later.getElapsed());
        assertEquals(first.getX(), later.getX());
        assertEquals(30, witness.player().combatVitals().health());
    }

    /**
     * Preserve one fixed real-time deadline and successor through actual combat, storage, and restart.
     * @throws IOException if world or snapshot storage fails
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/D")
    void fixedWaitUsesWallTimeAndOneSavedSuccessorDespiteNewWorldClock() throws IOException {
        String prey = template("fixed-prey", "prey", 5);
        var home = new Cell(4, 2);
        Map map = map("fixed-hunt", OPEN, new Cell(3, 2), java.util.Map.of(), java.util.Map.of("home", home),
                List.of(new NpcPlacement("prey", home, prey,
                        new NpcHabitat(List.of(), 7, 2, 5, new Respawn(RespawnKind.FIXED, 2, 0, "")))), List.of());
        Area area = worlds.openZone(map.id());
        AreaId id = new AreaId("zone:fixed-hunt");
        Npc old = area.npcs().getFirst();
        Visit hunter = visits.enter(player("Ada"), id, "start");
        advance(id, 0);
        assertEquals(ACCEPTED, combat.submit(hunter, strike(old)).decision());
        advance(id, 1);
        SimulationStep death = advance(id, 2);
        assertEquals(List.of(old.npcId()), death.defeated().stream().map(CombatService.NpcSubject::id).toList());
        assertEquals(5, death.contributions().getFirst().amount());
        assertEquals(hunter.playerId(), death.contributions().getFirst().playerId());
        assertEquals(old.level(), death.defeated().getFirst().level());
        var wait = area.npcWait("prey").orElseThrow();
        assertEquals(CLOCK.plusMillis(2_100), wait.dueAt());
        persistence.save(area);

        initialize();
        Area restored = worlds.openZone(map.id());
        Visit blocker = visits.enter(player("Ben"), id, "home");
        combat.advance(id, 0, wait.dueAt().minusMillis(1), java.util.Map.of());
        combat.advance(id, 1, wait.dueAt(), java.util.Map.of());
        assertEquals(old.npcId(), restored.npcs().getFirst().npcId());
        assertTrue(visits.leave(blocker));
        combat.advance(id, 2, wait.dueAt(), java.util.Map.of());
        assertEquals(wait.successor(), restored.npcs().getFirst().npcId());
        assertNotEquals(old.npcId(), restored.npcs().getFirst().npcId());
        assertEquals(home, cell(restored.npcs().getFirst()));
        assertEquals(Motion.RESTING, restored.npcs().getFirst().motion());
        assertTrue(restored.npcWait("prey").isEmpty());
        combat.advance(id, 3, wait.dueAt(), java.util.Map.of());
        assertEquals(1, restored.npcs().size());
        initialize();
        Area sameWaitingSnapshot = worlds.openZone(map.id());
        combat.advance(id, 0, wait.dueAt(), java.util.Map.of());
        assertEquals(wait.successor(), sameWaitingSnapshot.npcs().getFirst().npcId());
        assertEquals(restored.npcs().getFirst().level(), sameWaitingSnapshot.npcs().getFirst().level());
    }

    /**
     * Count only distinct recent hunting units, keep a shortened deadline while idle and discard it after reload.
     * @throws IOException if a fixture or a snapshot cannot be read or written
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/E")
    void huntWaitRecognizesGroupsAndStaysScopedToOneLoadedArea() throws IOException {
        String prey = template("hunted-prey", "prey", 10);
        var home = new Cell(4, 2);
        Map map = map("hunt-area", OPEN, new Cell(3, 2), java.util.Map.of(),
                java.util.Map.of("east", new Cell(5, 2), "spectator", new Cell(5, 3), "home", home),
                List.of(new NpcPlacement("prey", home, prey,
                        new NpcHabitat(List.of(), 7, 1, 1, new Respawn(RespawnKind.HUNT, 4, 1, "field")))), List.of());
        Instance area = worlds.createInstance(map.id());
        Instance otherArea = worlds.createInstance(map.id());
        AreaId id = instanceId(area);
        Npc old = area.npcs().getFirst();
        Visit first = visits.enter(player("Rene"), id, "start");
        Visit second = visits.enter(player("Cai"), id, "east");
        Visit observer = visits.enter(player("Paz"), id, "spectator");
        var team = java.util.Map.of(first.playerId(), "team", second.playerId(), "team");
        combat.advance(id, 0, CLOCK, team);
        assertEquals(ACCEPTED, combat.submit(first, strike(old)).decision());
        assertEquals(ACCEPTED, combat.submit(second, strike(old)).decision());
        combat.advance(id, 1, CLOCK, team);
        var death = combat.advance(id, 2, CLOCK, team);
        assertEquals(10, death.contributions().stream().mapToInt(CombatService.NpcContribution::amount).sum());
        assertTrue(area.npcWait("prey").isEmpty());
        persistence.save(area);
        for (long step = 3; step <= 42; step++) {
            combat.advance(id, step, CLOCK.plusSeconds(60), team);
        }
        assertEquals(old.npcId(), area.npcs().getFirst().npcId());
        Visit blocker = visits.enter(observer.player(), id, "home");
        combat.advance(id, 43, CLOCK, java.util.Map.of());
        assertEquals(old.npcId(), area.npcs().getFirst().npcId());
        assertEquals(10, otherArea.npcs().getFirst().health());
        assertTrue(visits.leave(first));
        assertTrue(visits.leave(second));
        assertTrue(visits.leave(blocker));
        advance(id, 44);
        assertNotEquals(old.npcId(), area.npcs().getFirst().npcId());
        assertEquals(1, area.npcs().size());

        objects.unload(id.value());
        Instance restored = objects.id(id.value(), Instance.class).get();
        assertEquals(old.npcId(), restored.npcs().getFirst().npcId());
        advance(id, 45, 124);
        assertEquals(old.npcId(), restored.npcs().getFirst().npcId());
        advance(id, 125);
        assertNotEquals(old.npcId(), restored.npcs().getFirst().npcId());
    }

    /**
     * Prove passive animals, effective healing threat, switch thresholds and refreshable mandatory provocation.
     * @throws IOException if a fixture cannot be read or written
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/F")
    void threatUsesReleasesAndEffectiveHealingInsteadOfProximityOrRawHealing() throws IOException {
        String prey = template("threat-prey", "prey", 100, java.util.Map.of("interval", 100, "sight", 6));
        var home = new Cell(4, 2);
        Map map = map("threat-area", OPEN, new Cell(3, 2), java.util.Map.of(),
                java.util.Map.of("east", new Cell(5, 2), "heal", new Cell(5, 4)),
                List.of(new NpcPlacement("prey", home, prey)), List.of());
        Area area = worlds.openZone(map.id());
        AreaId id = new AreaId("zone:threat-area");
        Npc npc = area.npcs().getFirst();
        Visit first = visits.enter(player("Ena"), id, "start");
        Visit rival = visits.enter(player("Jan"), id, "east");
        Visit healer = visits.enter(player("Kit"), id, "heal");
        advance(id, 0);
        var canceled = strike(npc);
        assertEquals(ACCEPTED, combat.submit(first, canceled).decision());
        assertTrue(combat.cancel(first, canceled.id()));
        advance(id, 1, 2);
        assertTrue(combat.opponent(first, aim(npc)).isEmpty());
        assertEquals(0, combat.threat(first, aim(npc)));
        assertEquals(ACCEPTED, combat.submit(first, strike(npc)).decision());
        advance(id, 3, 5);
        assertEquals(first.playerId(), combat.opponent(first, aim(npc)).orElseThrow());
        assertEquals(20, first.player().combatVitals().health());
        assertEquals(ACCEPTED, combat.submit(healer, new Order(UUID.randomUUID(), HEAL, new PlayerTarget(first.playerId()))).decision());
        assertEquals(ACCEPTED, combat.submit(first, strike(npc)).decision());
        assertEquals(ACCEPTED, combat.submit(rival, strike(npc)).decision());
        var effective = advance(id, 6);
        assertEquals(8, effective.contributions().stream().filter(c -> c.kind() == CombatService.ContributionKind.HEALING)
                .mapToInt(CombatService.NpcContribution::amount).sum());
        assertEquals(8, combat.threat(healer, aim(npc)));
        assertEquals(healer.playerId(), combat.opponent(first, aim(npc)).orElseThrow());
        advance(id, 7);
        assertEquals(first.playerId(), combat.opponent(first, aim(npc)).orElseThrow());
        assertEquals(ACCEPTED, combat.submit(rival, strike(npc)).decision());
        advance(id, 8, 9);
        assertEquals(first.playerId(), combat.opponent(first, aim(npc)).orElseThrow());
        assertEquals(ACCEPTED, combat.submit(rival, strike(npc)).decision());
        advance(id, 10, 11);
        assertEquals(rival.playerId(), combat.opponent(first, aim(npc)).orElseThrow());
        assertEquals(ACCEPTED, combat.submit(first, new Order(UUID.randomUUID(), PROVOKE, aim(npc))).decision());
        advance(id, 12, 35);
        assertEquals(first.playerId(), combat.opponent(first, aim(npc)).orElseThrow());
        assertEquals(ACCEPTED, combat.submit(first, new Order(UUID.randomUUID(), PROVOKE, aim(npc))).decision());
        advance(id, 36, 52);
        assertEquals(first.playerId(), combat.opponent(first, aim(npc)).orElseThrow());
    }

    /**
     * Recruit one visible pack-mate without chaining the call through it.
     * @throws IOException if a fixture cannot be read or written
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/G")
    void packRecruitmentIsBoundedAndDoesNotCascade() throws IOException {
        String wolf = template("pack-wolf", "pack", 60);
        Map map = map("pack-area", OPEN, new Cell(2, 1), java.util.Map.of(), java.util.Map.of(), List.of(
                new NpcPlacement("leader", new Cell(3, 1), wolf),
                new NpcPlacement("helper", new Cell(4, 3), wolf),
                new NpcPlacement("left-out", new Cell(5, 3), wolf)), List.of());
        Area area = worlds.openZone(map.id());
        AreaId id = new AreaId("zone:pack-area");
        Visit visitor = visits.enter(player("Yuri"), id, "start");
        advance(id, 0);
        assertEquals(visitor.playerId(), combat.opponent(visitor, aim(area.npcs().get(0))).orElseThrow());
        assertEquals(visitor.playerId(), combat.opponent(visitor, aim(area.npcs().get(1))).orElseThrow());
        assertTrue(combat.opponent(visitor, aim(area.npcs().get(2))).isEmpty());
        advance(id, 1, 2);
        assertTrue(combat.opponent(visitor, aim(area.npcs().get(2))).isEmpty());
    }

    /**
     * Run a configured pack through lawful recruitment, loss and safe return on the real server simulation.
     * Reopen the same instance while returning and in rest to distinguish absolute deadlines from a reset clock.
     * @throws IOException if a fixture or the saved exact actor cannot be opened
     */
    @Test
    @Tag("JADV-228/M")
    @Tag("JADV-245/O")
    void configuredPackKeepsItsOwnLevelAndRecoveryAcrossReopen() throws IOException {
        var sequence = new AtomicLong();
        worlds = new WorldMaps(objects, () -> new UUID(0, sequence.getAndIncrement()));
        visits = new PlayerVisits(objects, worlds);
        combat = new CombatService(visits);
        String wolf = balancedHunt("rated-wolf", "alpha", java.util.Map.of("helpers", 1, "callRadius", 3,
                "returnSteps", 15, "restSeconds", 4, "regenSeconds", 2, "regenPercent", 40));
        var home = new Cell(2, 2);
        var habitat = new NpcHabitat(List.of(), 8, 2, 6, Respawn.NONE);
        var map = map("rated-hunt", OPEN, home, java.util.Map.of("screen", new Cell(3, 2), "home", home),
                java.util.Map.of("opponent", new Cell(5, 2), "safe", new Cell(2, 3)),
                List.of(new NpcPlacement("leader", home, wolf, habitat),
                        new NpcPlacement("returning-peer", new Cell(1, 3), wolf, habitat),
                        new NpcPlacement("helper", new Cell(1, 1), wolf, habitat),
                        new NpcPlacement("outside", new Cell(0, 4), wolf, habitat)),
                List.of(new ProtectionZone(2, 3, 1, 1)));
        Instance area = worlds.createInstance(map.id());
        Instance comparison = worlds.createInstance(map.id());
        AreaId id = instanceId(area);
        var leader = area.npcs().getFirst();
        var returningPeer = area.npcs().get(1);
        var helper = area.npcs().get(2);
        var comparisonLeader = comparison.npcs().getFirst();
        assertEquals(2, leader.level());
        assertEquals(6, comparisonLeader.level());
        assertNotEquals(leader.npcId(), comparisonLeader.npcId());
        assertNotEquals(leader.balance(), comparisonLeader.balance());
        NpcTemplate rated = persistence.load("npc/rated-wolf");
        var assessment = rated.assess(leader.level()).orElseThrow();
        assertEquals(9, assessment.behaviorCost());
        assertEquals(assessment.reference(), leader.balance().orElseThrow());
        assertEquals(1, assessment.offense());
        assertEquals(1, assessment.defense());
        assertEquals(1, assessment.reach());
        area.setGateOpen("home", true, CLOCK);
        var opponent = visits.enter(player("Hunter"), id, "opponent");
        var safe = visits.enter(player("Witness"), id, "safe");
        advance(id, 0);
        assertTrue(combat.opponent(safe, aim(leader)).isEmpty());
        assertTrue(combat.opponent(opponent, aim(helper)).isEmpty());

        returningPeer.confirmMotion(new Cell(1, 4), Motion.RETURNING, 0, 0);
        area.setGateOpen("screen", true, CLOCK);
        advance(id, 1);
        assertEquals(opponent.playerId(), combat.opponent(opponent, aim(leader)).orElseThrow());
        assertEquals(Motion.RETURNING, returningPeer.motion());
        assertTrue(combat.opponent(opponent, aim(returningPeer)).isEmpty());
        assertEquals(opponent.playerId(), combat.opponent(opponent, aim(helper)).orElseThrow());
        assertTrue(combat.opponent(opponent, aim(area.npcs().getLast())).isEmpty());
        advance(id, 2, 10);
        assertEquals(new Cell(3, 2), cell(leader));
        leader.setHealth(10);
        area.setGateOpen("home", false, CLOCK.plusSeconds(1));
        assertTrue(visits.leave(opponent));
        var returningAt = CLOCK.plusSeconds(1);
        combat.advance(id, 11, returningAt, java.util.Map.of());
        assertEquals(Motion.RETURNING, leader.motion());
        assertTrue(combat.opponent(safe, aim(leader)).isEmpty());
        var heal = leader.huntTiming().orElseThrow();
        assertEquals(NpcHuntTiming.Kind.REGENERATION, heal.kind());
        assertEquals(returningAt.plusSeconds(2), heal.dueAt());
        assertTrue(comparisonLeader.huntTiming().isEmpty());
        assertEquals(comparisonLeader.maxHealth(), comparisonLeader.health());
        persistence.save(area);

        initialize();
        var reopened = objects.load(id.value(), Instance.class).get();
        var restored = reopened.npcs().getFirst();
        assertEquals(leader.npcId(), restored.npcId());
        assertEquals(leader.level(), restored.level());
        assertEquals(leader.balance(), restored.balance());
        assertEquals(heal, restored.huntTiming().orElseThrow());
        combat.advance(id, 0, heal.dueAt().minusMillis(1), java.util.Map.of());
        assertEquals(10, restored.health());
        combat.advance(id, 1, heal.dueAt(), java.util.Map.of());
        assertEquals(10 + restored.maxHealth() * 40 / 100, restored.health());
        assertEquals(heal.dueAt().plusSeconds(2), restored.huntTiming().orElseThrow().dueAt());
        reopened.setGateOpen("home", true, heal.dueAt());
        for (long step = 2; step < 15; step++) {
            combat.advance(id, step, heal.dueAt(), java.util.Map.of());
        }
        assertEquals(new Cell(3, 2), cell(restored));
        combat.advance(id, 15, heal.dueAt(), java.util.Map.of());
        assertEquals(home, cell(restored));
        assertEquals(restored.maxHealth(), restored.health());
        assertEquals(Motion.RESTING, restored.motion());
        var rest = restored.huntTiming().orElseThrow();
        assertEquals(NpcHuntTiming.Kind.REST, rest.kind());
        assertEquals(heal.dueAt().plusSeconds(4), rest.dueAt());
        persistence.save(reopened);

        initialize();
        var rested = objects.load(id.value(), Instance.class).get().npcs().getFirst();
        assertEquals(leader.npcId(), rested.npcId());
        assertEquals(rest, rested.huntTiming().orElseThrow());
        combat.advance(id, 0, rest.dueAt().minusMillis(1), java.util.Map.of());
        assertEquals(Motion.RESTING, rested.motion());
        combat.advance(id, 1, rest.dueAt(), java.util.Map.of());
        assertEquals(Motion.IDLE, rested.motion());
        assertTrue(rested.huntTiming().isEmpty());
    }

    /**
     * Reject invalid authored capabilities and charge any registered advantage against the same budget as runtime.
     * @throws IOException if the fixture records cannot be written
     */
    @Test
    @Tag("JADV-239/K")
    void rejectsUncostedAndOutOfBoundsHuntSettingsAtTheirField() throws IOException {
        assertInvalidHunt("helper-limit", "pack", java.util.Map.of("helpers", 2), "behavior.parameters.hunt.helpers");
        assertInvalidHunt("quiet-limit", "prey", java.util.Map.of("restSeconds", 31), "behavior.parameters.hunt.restSeconds");
        assertInvalidHunt("return-limit", "prey", java.util.Map.of("returnSteps", -1), "behavior.parameters.hunt.returnSteps");
        assertInvalidHunt("regen-limit", "prey", java.util.Map.of("regenPercent", 51), "behavior.parameters.hunt.regenPercent");
        assertInvalidHunt("flight", "dragon", java.util.Map.of(), "behavior.parameters.hunt");
        assertInvalidHunt("unregistered-power", "prey", java.util.Map.of("teleport", 1), "behavior.parameters.hunt.teleport");
        assertInvalidHunt("cost-limit", "alpha", java.util.Map.of("callRadius", 8, "restSeconds", 1), "balance.behavior");
        var impossible = new AttributeMap(java.util.Map.of("kind", "REST", "startedAt", CLOCK.toString(),
                "dueAt", CLOCK.plusSeconds(31).toString()));
        assertThrows(IllegalArgumentException.class, () -> NpcHuntTiming.read(impossible));
    }

    /**
     * Show the invalid authored budget field before aggregate validation or integer conversion can hide it.
     * @throws IOException if the test snapshot cannot be authored or read
     */
    @Test
    @Tag("JADV-239/K")
    void invalidAllocationNumbersKeepTheirExactOfflineField() throws IOException {
        balancedHunt("invalid-axis", "prey", java.util.Map.of());
        var snapshot = store.load("npc/invalid-axis");
        var source = snapshot.require("balance", AttributeMap.class);
        var attributes = new java.util.LinkedHashMap<>(snapshot.values());
        for (var invalid : List.of(BigInteger.ONE.shiftLeft(80), 90, "20")) {
            var axes = new java.util.LinkedHashMap<>(source.values());
            axes.put("health", invalid);
            attributes.put("balance", new AttributeMap(axes));
            store.save("npc/invalid-axis", new AttributeMap(attributes));
            var failure = assertThrows(IOException.class, () -> persistence.load("npc/invalid-axis"));
            assertTrue(failure.getMessage().contains("balance.health"), failure::getMessage);
        }
        var validAxes = new java.util.LinkedHashMap<>(source.values());
        validAxes.put("health", 21);
        attributes.put("balance", new AttributeMap(validAxes));
        store.save("npc/invalid-axis", new AttributeMap(attributes));
        var failure = assertThrows(IOException.class, () -> persistence.load("npc/invalid-axis"));
        assertTrue(failure.getMessage().contains("balance must allocate exactly 100 points"), failure::getMessage);
    }

    /**
     * Store a template through the real typed boundary so a validation failure includes its authoring path.
     * @param key exact synthetic template key
     * @param rule registered field rule selected by the author
     * @param settings original authored settings under the hunt profile
     * @param field expected diagnostic field
     * @throws IOException if the synthetic template file cannot be saved
     */
    private void assertInvalidHunt(String key, String rule, java.util.Map<String, ?> settings, String field) throws IOException {
        balancedHunt(key, rule, settings);
        var failure = assertThrows(IOException.class, () -> persistence.load("npc/" + key));
        assertTrue(failure.getMessage().contains(field), failure::getMessage);
    }

    /**
     * Save an original rated template with the standard allocation and explicit registered profile.
     * @param key stable synthetic template key
     * @param rule registered behavior name
     * @param settings original authored fields for the hunt profile
     * @return canonical template address
     * @throws IOException if the template could not be saved
     */
    private String balancedHunt(String key, String rule, java.util.Map<String, ?> settings) throws IOException {
        var reference = new AttributeMap(java.util.Map.of("id", "npc-behavior:" + rule,
                "parameters", new AttributeMap(java.util.Map.of("sight", 6,
                        "hunt", new AttributeMap(new java.util.LinkedHashMap<>(settings))))));
        var balance = new NpcBalance(NpcBalance.REFERENCE);
        store.save("npc/" + key, AttributeMap.of(NpcTemplate.class, java.util.Map.of("name", key, "key", key,
                "balance", balance.attributes(), "behavior", reference)));
        return "npc:" + key;
    }

    /**
     * Credit an effective heal during a fight with the existing stationary gate-watch orc.
     * @throws IOException if a test area or template cannot be opened
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/H")
    void effectiveHealingReportIncludesTheLegacyGateWatchEncounter() throws IOException {
        var orcHome = new Cell(4, 2);
        Map map = map("gate-support", OPEN, new Cell(3, 2), java.util.Map.of(), java.util.Map.of("heal", new Cell(3, 3)),
                List.of(new NpcPlacement("orc", orcHome, "npc:ork-soldat")), List.of());
        Area area = worlds.openZone(map.id());
        AreaId id = new AreaId("zone:gate-support");
        Npc orc = area.npcs().getFirst();
        Visit target = visits.enter(player("Ann"), id, "start");
        Visit healer = visits.enter(player("Cal"), id, "heal");
        advance(id, 0);
        assertEquals(ACCEPTED, combat.submit(target, strike(orc)).decision());
        advance(id, 1, 2);
        assertEquals(ACCEPTED, combat.submit(healer, new Order(UUID.randomUUID(), HEAL, new PlayerTarget(target.playerId()))).decision());
        var accounting = advance(id, 3);
        assertEquals(28, target.player().combatVitals().health());
        assertEquals(1, accounting.contributions().size());
        var contribution = accounting.contributions().getFirst();
        assertEquals(CombatService.ContributionKind.HEALING, contribution.kind());
        assertEquals(8, contribution.amount());
        assertEquals(orc.npcId(), contribution.npc().id());
        assertEquals(healer.playerId(), contribution.playerId());
    }

    /**
     * Leave newly placed actors in a nonblocking state until a previously closed home becomes physically free.
     * @throws IOException if a test world or its saved waiting state cannot be opened
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/I")
    void initialActivationWaitsForGateAndCurrentOccupants() throws IOException {
        var home = new Cell(4, 2);
        Map map = map("occupied-home", OPEN, new Cell(3, 2), java.util.Map.of("gate", home), java.util.Map.of("home", home),
                List.of(new NpcPlacement("first", home, "npc:ork-soldat"), new NpcPlacement("second", home, "npc:ork-soldat")),
                List.of());
        Area area = worlds.openZone(map.id());
        AreaId id = new AreaId("zone:occupied-home");
        var identities = area.npcs().stream().map(Npc::npcId).toList();
        assertTrue(area.npcs().stream().noneMatch(Npc::blocksPlayers));
        assertTrue(area.npcs().stream().noneMatch(Npc::vulnerable));
        persistence.save(area);
        initialize();
        Area restored = worlds.openZone(map.id());
        assertEquals(identities, restored.npcs().stream().map(Npc::npcId).toList());
        assertTrue(restored.npcs().stream().allMatch(npc -> npc.motion() == Motion.WAITING));
        advance(id, 0);
        restored.setGateOpen("gate", true);
        Visit guard = visits.enter(player("Kin"), id, "home");
        advance(id, 1);
        assertTrue(restored.npcs().stream().noneMatch(Npc::blocksNpcs));
        assertTrue(visits.leave(guard));
        advance(id, 2);
        assertEquals(Motion.IDLE, restored.npcs().getFirst().motion());
        assertEquals(Motion.WAITING, restored.npcs().getLast().motion());
        assertEquals(identities, restored.npcs().stream().map(Npc::npcId).toList());
        restored.setGateOpen("gate", false);
        Area copy = persistence.copyArea(restored);
        assertEquals(restored.npcs().stream().map(Npc::attributes).toList(), copy.npcs().stream().map(Npc::attributes).toList());
    }

    /**
     * Store a synthetic template through the real attribute loader.
     * @param key stable template key
     * @param behavior registered world role
     * @param health starting and maximum health
     * @return canonical template address
     * @throws IOException if the fixture cannot be written
     */
    private String template(String key, String behavior, int health) throws IOException {
        return template(key, behavior, health, java.util.Map.of("interval", 1, "sight", 6));
    }

    /**
     * Save a synthetic template with a specific validated behavior parameter map.
     * @param key stable template key
     * @param behavior registered world role
     * @param health starting and maximum health
     * @param parameters registered rule configuration
     * @return canonical template address
     * @throws IOException if the fixture cannot be written
     */
    private String template(String key, String behavior, int health, java.util.Map<String, ?> parameters) throws IOException {
        var reference = new AttributeMap(java.util.Map.of("id", "npc-behavior:" + behavior,
                "parameters", new AttributeMap(new java.util.LinkedHashMap<>(parameters))));
        store.save("npc/" + key, AttributeMap.of(NpcTemplate.class, java.util.Map.of("name", key, "key", key,
                "maxHealth", health, "behavior", reference)));
        return "npc:" + key;
    }

    /**
     * Save an authored map with controlled rows and entries through the normal persistence path.
     * @param key stable map key
     * @param rows authored terrain rows
     * @param start default admission cell
     * @param gates named gate cells
     * @param entries additional entry cells
     * @param placements authored NPC habitats
     * @param protection protected areas
     * @return saved map definition
     * @throws IOException if the fixture cannot be written
     */
    private Map map(String key, List<String> rows, Cell start, java.util.Map<String, Cell> gates,
                    java.util.Map<String, Cell> entries, List<NpcPlacement> placements, List<ProtectionZone> protection) throws IOException {
        var terrain = new Terrain(rows.getFirst().length(), rows.size(), List.of(new Chunk(new ChunkPosition(0, 0), rows)));
        var map = new Map(key, terrain, start, gates, placements, entries, protection);
        persistence.save(map);
        return map;
    }

    /**
     * Advance one full area step with a derived real-time reading from the controlled clock.
     * @param id area address
     * @param step current logical step
     * @return immutable result
     * @throws IOException if an area or template cannot be opened
     */
    private SimulationStep advance(AreaId id, long step) throws IOException {
        return combat.advance(id, step, CLOCK.plusNanos(step * CombatService.STEP_NANOS), java.util.Map.of());
    }

    /**
     * Advance a range of steps without bypassing the application world boundary.
     * @param id area address
     * @param first starting step inclusive
     * @param last ending step inclusive
     * @throws IOException if an area or template cannot be opened
     */
    private void advance(AreaId id, long first, long last) throws IOException {
        for (long step = first; step <= last; step++) {
            advance(id, step);
        }
    }

    /**
     * Approach an opponent through a legal ranged strike cell when all contact cells are unavailable.
     * @throws IOException if a test definition cannot be saved or loaded
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/J")
    void pursuesToReachableStrikeCellWhenTheAdjacentCellIsOccupied() throws IOException {
        String guard = template("ranged-guard", "patrol-guard", 30);
        List<String> corridor = List.of("#########", "#########", ".......##", "#########", "#########");
        var home = new Cell(2, 2);
        var route = new NpcHabitat(List.of(), 6, 1, 1, Respawn.NONE);
        Map map = map("strike-range", corridor, home, java.util.Map.of(), java.util.Map.of("opponent", new Cell(5, 2)),
                List.of(new NpcPlacement("guard", home, guard, route),
                        new NpcPlacement("stationary", new Cell(4, 2), "npc:ork-soldat")), List.of());
        Area zone = worlds.openZone(map.id());
        var id = new AreaId("zone:strike-range");
        Visit target = visits.enter(player("Mark"), id, "opponent");
        Npc resident = zone.npcs().getFirst();
        advance(id, 0);
        assertEquals(new Cell(3, 2), cell(resident));
        assertEquals(target.playerId(), combat.opponent(target, aim(resident)).orElseThrow());
        advance(id, 1);
        assertEquals(20, target.player().combatVitals().health());
    }

    /**
     * Resume an already saved patrol without resolving an obsolete creation template.
     * @throws IOException if the fixture or its restart cannot be read or written
     */
    @Test
    @Tag("JADV-228")
    @Tag("JADV-228/K")
    void simulatesSavedNpcsThatNeedNoReplacementTemplate() throws IOException {
        String guard = template("obsolete-guard", "patrol-guard", 30);
        var home = new Cell(2, 2);
        var waypoint = new Cell(3, 2);
        var route = new NpcHabitat(List.of(waypoint), 6, 1, 1, Respawn.NONE);
        Map map = map("saved-patrol", OPEN, home, java.util.Map.of(), java.util.Map.of(),
                List.of(new NpcPlacement("guard", home, guard, route)), List.of());
        Area zone = worlds.openZone(map.id());
        var npc = zone.npcs().getFirst().npcId();
        persistence.save(zone);
        Files.delete(directory.resolve("npc~obsolete-guard.json"));
        initialize();

        Area restored = worlds.openZone(map.id());
        advance(new AreaId("zone:saved-patrol"), 0);
        assertEquals(npc, restored.npcs().getFirst().npcId());
        assertEquals(waypoint, cell(restored.npcs().getFirst()));
    }

    /**
     * Create a fixture character with an empty inventory.
     * @param name display name
     * @return admitted-capable player
     */
    private Player player(String name) {
        return new Player(name, new Inventory(List.of()));
    }

    /**
     * Build a new lawful normal attack target selection.
     * @param npc exact placed actor
     * @return new action UUID and selected target
     */
    private Order strike(Npc npc) {
        return new Order(UUID.randomUUID(), ATTACK, aim(npc));
    }

    /**
     * Read the exact combat identity rather than a template or placement key.
     * @param npc placed actor
     * @return target identifier
     */
    private NpcTarget aim(Npc npc) {
        return new NpcTarget(npc.npcId());
    }

    /**
     * Read the current confirmed position.
     * @param npc placed actor
     * @return cell after the last NPC phase
     */
    private Cell cell(Npc npc) {
        return npc.placement().orElseThrow().position();
    }

    /**
     * Address one exact independent run.
     * @param area selected instance
     * @return canonical area address
     */
    private AreaId instanceId(Instance area) {
        return new AreaId("instance:" + area.instanceId());
    }
}
