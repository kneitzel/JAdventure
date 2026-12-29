package org.jadv.server.content.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.inventory.Gear.Profession;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.quest.AuthoredCookH2Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the authored report directly, independently of release and account operations. */
final class CombatReportsTest {
    /** @param directory checked package workspace @throws Exception on bundle validation or combat harness failure */
    @Test @Tag("JADV-193") @Tag("JADV-197") @Tag("JADV-198")
    void runsValidProfileWithRealContactsAndPackRecruitment(@TempDir Path directory) throws Exception {
        var snapshot=BundledWorldFixture.snapshot(directory.resolve("bundle"));
        var startup=AuthoredStartup.load(snapshot);
        var report=CombatReports.measure(startup);
        assertEquals(snapshot.edition().fingerprint(),report.fingerprint());
        assertEquals(java.util.List.of(),report.missing());
        assertEquals(15,report.runs().stream().filter(run->run.scenario().equals("hare-1-vs-1")).count());
        var starter=report.runs().stream().filter(run->run.scenario().equals("starter-hare-1")).toList();
        assertEquals(5,starter.size());
        assertTrue(starter.stream().allMatch(run->run.outcome()==CombatReports.Outcome.WIN),starter::toString);
        assertTrue(starter.stream().allMatch(run->run.party().getFirst().remaining()>0),starter::toString);
        var adverse=report.runs().stream().filter(run->run.scenario().equals("starter-alpha-5-vs-1")).toList();
        assertEquals(5,adverse.size());
        assertTrue(adverse.stream().allMatch(run->run.mode()==CombatReports.Mode.STARTER
                && run.party().getFirst().level()==1 && run.opponents().equals(java.util.List.of(new CombatReports.Opponent("ALPHA",5)))));
        var wolf=report.runs().stream().filter(run->run.scenario().equals("wolf-pack-3")).toList();
        var alpha=report.runs().stream().filter(run->run.scenario().equals("alpha-pack-5")).toList();
        assertEquals(5,wolf.size());
        assertEquals(5,alpha.size());
        assertTrue(wolf.stream().anyMatch(run->run.recruited()==1),wolf::toString);
        assertTrue(alpha.stream().anyMatch(run->run.recruited()==2),alpha::toString);
        var coverage=report.runs().stream().flatMap(run->run.opponents().stream()).collect(Collectors.toSet());
        assertEquals(Set.of(new CombatReports.Opponent("HARE",1),new CombatReports.Opponent("HARE",2),
                new CombatReports.Opponent("RAT",1),new CombatReports.Opponent("WOLF",3),
                new CombatReports.Opponent("WOLF",4),new CombatReports.Opponent("ALPHA",5)),coverage);
        assertTrue(report.runs().stream().anyMatch(run->run.mode()==CombatReports.Mode.GROUP && run.party().size()==5));
        System.out.println("AUTHORED_COMBAT_MATRIX "+report.runs().size()+" rows · "+report.runs().stream()
                .collect(Collectors.groupingBy(CombatReports.Run::scenario,java.util.TreeMap::new,
                        Collectors.groupingBy(CombatReports.Run::outcome,Collectors.counting()))));
    }

    /** @param directory checked bundle workspace @throws Exception on invalid authored pairings */
    @Test @Tag("JADV-197") @Tag("JADV-198")
    void coversEveryAdditionalRealizableLevelForAllClasses(@TempDir Path directory) throws Exception {
        var snapshot=BundledWorldFixture.snapshot(directory.resolve("bundle"));
        var withLootLimits=AuthoredCookH2Test.changed(snapshot,WorldProject.Kind.BALANCING,"balancing:Start",profile->{
            var levels=(ObjectNode)profile.path("npcLevels");
            levels.set("2",levels.path("3").deepCopy());
            levels.set("4",levels.path("5").deepCopy());
            return profile;
        });
        var candidate=AuthoredCookH2Test.changed(withLootLimits,WorldProject.Kind.LEVELS,"level:Humans/StartingVillage",level->{
            for (var area:level.path("areas")) {
                String key=area.path("key").asText();
                var target=(ObjectNode)area;
                if (key.equals("WolfGround")) target.withArray("levels").add(2);
                if (key.equals("AlphaGround")) target.withArray("levels").add(4);
            }
            return level;
        });
        var report=CombatReports.measure(AuthoredStartup.load(candidate));
        assertEquals(java.util.List.of(),report.missing());
        for (var opponent:Set.of(new CombatReports.Opponent("WOLF",2),new CombatReports.Opponent("ALPHA",4))) {
            var extra=report.runs().stream().filter(run->run.scenario().startsWith("coverage/")
                    && run.opponents().equals(java.util.List.of(opponent))).toList();
            assertEquals(5,extra.size());
            assertEquals(Set.of(Profession.values()),extra.stream().map(run->run.party().getFirst().profession()).collect(Collectors.toSet()));
            assertTrue(extra.stream().allMatch(run->run.party().getFirst().level()==opponent.level()));
        }
    }

    /** @param directory checked bundle workspace @throws Exception on malformed setup */
    @Test @Tag("JADV-198")
    void appliesOneElapsedTimeAllowanceDuringInitialSpawnRest(@TempDir Path directory) throws Exception {
        var startup=AuthoredStartup.load(BundledWorldFixture.snapshot(directory.resolve("bundle")));
        assertTrue(startup.homeRecovery().restSteps()>12);
        var samples=new AtomicInteger();
        var expired=assertThrows(CancellationException.class,()->CombatReports.measure(startup,()->
                samples.getAndIncrement()<12?0L:TimeUnit.SECONDS.toNanos(60)));
        assertEquals("Zeitbudget für Prüfkämpfe erschöpft.",expired.getMessage());
        assertEquals(13,samples.get());
    }

    /** @param directory checked bundle workspace @throws Exception on package loading failure */
    @Test @Tag("JADV-198")
    void propagatesCancellation(@TempDir Path directory) throws Exception {
        var startup=AuthoredStartup.load(BundledWorldFixture.snapshot(directory.resolve("bundle")));
        Thread.currentThread().interrupt();
        try {
            assertThrows(CancellationException.class,()->CombatReports.measure(startup));
        } finally {
            Thread.interrupted();
        }
    }
}
