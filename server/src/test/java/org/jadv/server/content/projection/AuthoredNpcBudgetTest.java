package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.encounter.model.NpcBudget;
import de.jadventure.world.inventory.Gear;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.account.AuthoredStartKitTest;
import org.jadv.server.character.Progress;
import org.jadv.server.quest.AuthoredCookH2Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Full authored projection and ordinary H2 spawn proof for the NPC strength profile. */
@Tag("JADV-197")
final class AuthoredNpcBudgetTest {
    /** @param temp isolated source package and database location @throws Exception on malformed content or admission failure */
    @Test
    void originalStarterStrengthAndPaidVariationReachTheLiveIncarnation(@TempDir Path temp) throws Exception {
        var bundled=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var original=AuthoredStartup.load(bundled);
        var reference=bundled.edition().definitions().stream().filter(entry->entry.path().equals("Balancing/Start.json"))
                .findFirst().orElseThrow().data().path("npcCombat").path("reference");
        double averageLife=Arrays.stream(Gear.Profession.values()).map(Progress::initial)
                .mapToInt(hero->50+10*hero.stats().get(2)).average().orElseThrow();
        assertEquals(averageLife,reference.path("health").asDouble());
        var observed=new HashSet<Integer>();
        for (String race:Set.of("human","orc")) {
            for (var slot:original.start(race).population()) {
                if (slot.kind().protectedBody()) {
                    assertTrue(slot.kind().combat().isEmpty());
                    continue;
                }
                assertFalse(slot.kind().combat().isEmpty());
                assertSchedule(slot);
                for (var candidate:slot.levels()) {
                    observed.add(candidate.level());
                    assertEquals(NpcBudget.Stats.legacy(slot.kind().attackRange()),slot.kind().combat().get(candidate.level()),
                            slot.kind().role()+" level "+candidate.level());
                }
            }
        }
        assertEquals(Set.of(1,2,3,4,5),observed);
        var changed=AuthoredCookH2Test.changed(bundled,WorldProject.Kind.NPCS,"npc:Settlements/Hare",fields->{
            ((ObjectNode)fields.path("allocationPercent")).put("health",25).put("movement",20);
            return fields;
        });
        try (var game=new AuthoredStartKitTest.StartGame(temp.resolve("world"),changed,92L)) {
            var hunter=game.enter("warrior","Milva");
            var all=game.party(hunter).inhabitants();
            assertEquals(15,all.stream().filter(body->body.role().equals("HARE") && body.life()==130_000).count());
            assertEquals(6,all.stream().filter(body->body.role().equals("RAT") && body.life()==150_000).count());
            assertTrue(all.stream().filter(body->body.role().equals("HARE")).map(body->body.level()).distinct().count()>1);
        }
    }

    /** @param slot actual released placement and its independent replacement schedule */
    private static void assertSchedule(de.jadventure.world.encounter.model.Population.Slot slot) {
        switch (slot.kind().role()) {
            case "HARE" -> {
                assertTrue(slot.dynamicRespawn());
                assertEquals(300_000,slot.respawnMillis());
                assertEquals(60_000,slot.minRespawnMillis());
            }
            case "RAT" -> {
                assertTrue(slot.dynamicRespawn());
                assertEquals(180_000,slot.respawnMillis());
                assertEquals(60_000,slot.minRespawnMillis());
            }
            case "WOLF", "ALPHA" -> {
                long interval=slot.kind().role().equals("WOLF")?300_000:600_000;
                assertFalse(slot.dynamicRespawn());
                assertEquals(interval,slot.respawnMillis());
                assertEquals(interval,slot.minRespawnMillis());
            }
            default -> throw new AssertionError(slot.kind().role());
        }
    }

    /** @param temp isolated source package @throws Exception if the ordinary publication path cannot be read */
    @Test
    void anUnpaidFasterBreedAndAnAbsoluteLifeOverrideAreRejected(@TempDir Path temp) throws Exception {
        var bundled=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var faster=AuthoredCookH2Test.changed(bundled,WorldProject.Kind.NPCS,"npc:Settlements/Hare",fields->{
            ((ObjectNode)fields.path("allocationPercent")).put("movement",20);
            return fields;
        });
        assertTrue(assertThrows(IOException.class,()->AuthoredStartup.load(faster)).getMessage().contains("100 Prozent"));
        assertThrows(IOException.class,()->AuthoredCookH2Test.changed(bundled,WorldProject.Kind.NPCS,"npc:Settlements/Hare",
                fields->fields.put("health",900)));
    }
}
