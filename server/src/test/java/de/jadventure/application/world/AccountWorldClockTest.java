package de.jadventure.application.world;

import de.jadventure.application.account.AccountWorld;
import de.jadventure.application.account.LocalAccounts;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.area.Map.Transition;
import de.jadventure.business.world.area.Terrain;
import de.jadventure.business.world.area.Terrain.Chunk;
import de.jadventure.business.world.area.Terrain.ChunkPosition;
import de.jadventure.business.world.area.NpcHabitat;
import de.jadventure.business.world.area.NpcHabitat.Respawn;
import de.jadventure.business.world.area.NpcHabitat.RespawnKind;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.model.world.AttributeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verify that an unavailable area cannot stop the account simulation in another loaded area.
 *
 * <p>Drive both areas with controlled clock inputs and inject an I/O failure in one area. Verify that only its ordered
 * phase is retried and the healthy area's visits keep progressing.</p>
 */
@Tag("JADV-245")
@Tag("JADV-245/F")
class AccountWorldClockTest {
    /** Temporary storage shared by the independent areas in this clock test. */
    @TempDir Path directory;

    /** Stall one exact area on a real missing-timed-NPC-template read while another continues walking. */
    @Test
    void retriesAnUnavailableAreaWithoutPausingUnrelatedVisits() throws IOException {
        var store = new FaultStore(new JsonAttributeStore(directory));
        var persistence = new Persistence(store);
        var objects = new ObjectManagement(persistence);
        var worlds = new WorldMaps(objects);
        var visits = new PlayerVisits(objects, worlds);
        var combat = new CombatService(visits);
        var possessions = new PossessionService(visits, persistence, combat);
        var views = new PersonalViews(visits, persistence, combat);
        var rewards = new RewardService(visits, persistence, possessions);
        var travel = new TravelService(visits, combat, persistence);
        var account = new AccountWorld(worlds, visits, possessions, persistence, views,
                travel, new SocialService(visits, combat, persistence),
                new CareerService(visits, combat, possessions, rewards, persistence),
                new QuestService(views, rewards, combat, persistence), combat, null,
                new RunService(visits, worlds, combat, persistence, travel, possessions), rewards,
                new TownTrade(views, new TradeService(visits, combat, persistence)));
        var home = new Cell(0, 1);
        var away = new AreaId("zone:clock-away");
        var template = new NpcTemplate("clock-npc", "Test opponent", 20);
        persistence.save(template);
        var terrain = new Terrain(5, 3,
                List.of(new Chunk(new ChunkPosition(0, 0), List.of(".....", ".....", "....."))));
        var habitat = new NpcHabitat(List.of(), 3, 1, 1, new Respawn(RespawnKind.FIXED, 2, 0, ""));
        persistence.save(new Map("fundwiese", terrain, home, java.util.Map.of(),
                List.of(new NpcPlacement("practice", new Cell(3, 2), template.id(), habitat)), java.util.Map.of(),
                List.of(), List.of(), List.of(new Transition("across", home, away, "start"))));
        persistence.save(new Map("clock-away", 5, 3, home, java.util.Map.of()));
        var first = account.enter(new LocalAccounts.Hero(UUID.randomUUID(), "First", "human", ""));
        var walking = account.enter(new LocalAccounts.Hero(UUID.randomUUID(), "Walking", "human", ""));
        var departure = account.travel(walking, Play.newBuilder().setAction("travel").setItem("zone:fundwiese/across")
                .setActionId(UUID.randomUUID().toString()).build(), 1);
        var traveler = departure.visit();
        assertEquals(away, traveler.location().areaId());
        assertEquals("ACCEPTED", account.play(traveler, Play.newBuilder().setAction("move").setX(3).setY(1).build(), 2).getMessage());
        account.advance(System.nanoTime());
        long firstAreaClock = combat.completedStep(first);

        var firstArea = visits.currentArea(first);
        var defeated = firstArea.npcs().getFirst();
        defeated.setHealth(0);
        firstArea.markFixedNpcWait(defeated, Instant.now());
        objects.unload(template.id());
        store.stalled = true;

        long later = System.nanoTime() + Duration.ofSeconds(1).toNanos();
        account.advance(later);
        account.advance(later);
        assertEquals(firstAreaClock, combat.completedStep(first));
        assertTrue(combat.completedStep(traveler) > firstAreaClock);
        assertTrue(traveler.location().cell().x() > home.x());

        store.stalled = false;
        account.advance(later);
        account.advance(later);
        assertEquals(combat.completedStep(traveler), combat.completedStep(first));
    }

    /** Controlled read failure over an otherwise genuine versioned store. */
    private static final class FaultStore implements Store {
        /** Real snapshot adapter used by every operation outside the simulated outage. */
        private final Store target;
        /** Whether the selected area's NPC template is temporarily unavailable. */
        private boolean stalled;

        /**
         * Wrap the real store for a controlled single-area outage.
         * @param target storage used by both areas
         */
        private FaultStore(Store target) {
            this.target = target;
        }

        /** {@inheritDoc} */
        @Override public void save(String id, AttributeMap attributes) throws IOException {
            target.save(id, attributes);
        }

        /** {@inheritDoc} Keep durable writes available during the controlled read outage. */
        @Override public void saveAll(java.util.Map<String, AttributeMap> snapshots) throws IOException {
            target.saveAll(snapshots);
        }

        /** {@inheritDoc} Fail only the selected NPC template read while stalled. */
        @Override public AttributeMap load(String id) throws IOException {
            if (stalled && "npc/clock-npc".equals(id)) {
                throw new IOException("Controlled template read failure after a confirmed defeat");
            }
            return target.load(id);
        }
    }
}
