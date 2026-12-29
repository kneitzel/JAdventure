package org.jadv.server.content.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.content.projection.AuthoredLootH2Test;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.quest.AuthoredCookH2Test;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class AuthoringNpcBudgetReportTest {
    @Test
    void cliRowsMatchEveryCheckedPlacementLevelAndItsRewards() throws Exception {
        Path source=Path.of("../content/JAdventure");
        var expected=AuthoredStartup.check(WorldProject.read(source));
        var view=ReleaseFightCheck.offline(source);
        assertEquals("READY",view.state());
        var report=Game.JSON.readTree(ReleaseFightCheck.json(view));
        var rows=report.path("rows").valueStream().toList();
        var npcRows=rows.stream().filter(row->row.path("kind").asText().equals("npc-budget")).toList();
        assertEquals(12,npcRows.size());
        for (var row:npcRows) {
            var level=expected.huntingLevels().stream().filter(entry->entry.title().equals(row.path("level").asText())).findFirst().orElseThrow();
            var slot=level.population().stream().filter(entry->entry.placement().equals(row.path("placement").asText())).findFirst().orElseThrow();
            int npcLevel=row.path("npcLevel").asInt();
            var assessment=slot.kind().budget().get(npcLevel);
            assertEquals(slot.kind().blueprint(),UUID.fromString(row.path("blueprint").asText()));
            assertEquals(100,row.path("assignedPercent").asInt());
            assertEquals(0,assessment.strength().compareTo(new BigDecimal(row.path("strength").asText())));
            assertEquals(0,assessment.behaviorPoints().compareTo(new BigDecimal(row.path("behaviorPoints").asText())));
            assertEquals(0,assessment.engagement().compareTo(new BigDecimal(row.path("engagement").asText())));
            assertEquals(slot.kind().combat().get(npcLevel),assessment.stats());
            assertEquals(npcLevel*5,row.path("experience").asInt());
            assertEquals(npcLevel==5?3:1,row.path("maxItemLevel").asInt());
            var yields=rows.stream().filter(candidate->candidate.path("kind").asText().equals("yield")
                    && candidate.path("level").equals(row.path("level")) && candidate.path("placement").equals(row.path("placement"))).toList();
            assertEquals(5,yields.size());
            assertTrue(yields.stream().allMatch(candidate->candidate.has("baseCopperPerHour")
                    && candidate.has("minCopperPerHour") && candidate.path("levels").valueStream()
                    .anyMatch(stage->stage.path("level").asInt()==npcLevel)));
        }
        assertTrue(rows.stream().anyMatch(row->row.path("severity").asText().equals("WARN")));
    }

    @Test
    void refusesInvalidNpcDistributionOnRealReleasePreview(@TempDir Path temp) throws Exception {
        var bundled=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var database=AuthoredLootH2Test.database(temp.resolve("invalid-budget"),bundled);
        var invalid=AuthoredCookH2Test.changed(bundled,WorldProject.Kind.NPCS,"npc:Settlements/Hare",hare->{
            ((ObjectNode)hare.path("allocationPercent")).put("health",29);
            return hare;
        });
        database.retain();
        try {
            var failure=assertThrows(SQLException.class,()->database.transaction(c->WorldReleases.preview(c,invalid)));
            assertEquals(WorldContentStore.INVALID,failure.getSQLState());
            assertTrue(failure.getMessage().contains("genau 100 Prozent"),failure::getMessage);
            assertEquals(bundled.edition().fingerprint(),database.transaction(WorldContentStore::load).edition().fingerprint());
            assertTrue(database.transaction(WorldReleases::status).isEmpty());
        } finally {
            database.release();
        }
    }

}
