package org.jadv.server.content.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.Struct;
import de.jadventure.world.balance.CombatTrial;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.inventory.Gear.Profession;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.simulation.facade.Party;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Progress;
import org.jadv.server.content.projection.AuthoredLootH2Test;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.quest.AuthoredCookH2Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Deterministic production simulation of released H2 content and real release validation. */
@Tag("JADV-198")
final class AuthoredCombatSimulationTest {
    private static final String BALANCE="balancing:Start";
    private static final List<Matchup> REQUIRED=List.of(new Matchup("hare-1-vs-1","HARE",1,1),
            new Matchup("hare-2-vs-1","HARE",2,1),new Matchup("rat-1-vs-1","RAT",1,1),
            new Matchup("wolf-3-vs-3","WOLF",3,3),new Matchup("wolf-4-vs-3","WOLF",4,3),
            new Matchup("alpha-5-vs-5","ALPHA",5,5),new Matchup("alpha-5-vs-1","ALPHA",5,1));
    private static final List<String> DURABLE_TABLES=List.of("hero","location","knowledge","item_location","item_craft","item_action",
            "progress","advancement","victory","reward","claim","quest","world_content_edition","world_content_head","world_release");

    /** Each measurement uses a new projected world loaded from the same authoritative H2 edition. */
    @Test @Tag("JADV-198") @Tag("JADV-193")
    void repeatsTheCompleteCombatMatrixWithoutChangingTheStoredWorld(@TempDir Path temp) throws Exception {
        var bundled=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var database=AuthoredLootH2Test.database(temp.resolve("fight-matrix"),bundled);
        try (var game=new AuthoredLootH2Test.World(database,new VisitClock(800_000))) {
            var mage=game.create("Meral","mage");
            game.sessions.logout(mage.token());
            var before=stored(game,mage.hero().id());
            assertNotNull(before.position());
            assertNotNull(before.progress());
            assertTrue(before.pieces().values().stream().anyMatch(piece->piece.equipped() && "wand".equals(piece.typeId())));
            assertTrue(before.pieces().values().stream().anyMatch(piece->piece.equipped() && "robe".equals(piece.typeId())));

            var first=CombatReports.measure(AuthoredStartup.load(database.transaction(WorldContentStore::load)));
            assertEquals(before,stored(game,mage.hero().id()));
            var repeat=CombatReports.measure(AuthoredStartup.load(database.transaction(WorldContentStore::load)));
            assertEquals(first,repeat);
            assertEquals(before,stored(game,mage.hero().id()));
            assertEquals(bundled.edition().fingerprint(),first.fingerprint());
            assertTrue(first.missing().isEmpty(),first.missing()::toString);
            assertMatrix(first.runs());
            System.out.println("AUTHORED_COMBAT_MATRIX pairings=7 classes=5 runs="+first.runs().size()+" replay=equal h2=unchanged");
        }
    }

    /** A well-formed warning-bearing candidate activates together; actual unpriced behaviours never reach confirmation. */
    @Test @Tag("JADV-198") @Tag("JADV-197") @Tag("JADV-199")
    void letsWarningsProceedButBlocksMissingCostsAndInvalidCombinations(@TempDir Path temp) throws Exception {
        var bundled=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var database=AuthoredLootH2Test.database(temp.resolve("simulation-release"),bundled);
        database.retain();
        try {
            var accounts=new Accounts(database);
            var author=accounts.create("simulation-wizard",Passwords.token(),false,false,true);
            String base=bundled.edition().fingerprint();
            var unpriced=AuthoredCookH2Test.changed(bundled,WorldProject.Kind.BALANCING,BALANCE,balancing->{
                ((ObjectNode)balancing.path("npcCombat").path("behaviorCosts")).remove("reachPerMetre");
                return balancing;
            });
            assertInvalid(database,unpriced,"reachPerMetre");
            var tooHigh=AuthoredCookH2Test.changed(bundled,WorldProject.Kind.BALANCING,BALANCE,balancing->{
                ((ObjectNode)balancing.path("npcCombat").path("combinations").path("offence")).put("max",0.66);
                return balancing;
            });
            assertInvalid(database,tooHigh,"offence");
            assertEquals(base,database.transaction(WorldContentStore::load).edition().fingerprint());
            assertTrue(database.transaction(WorldReleases::status).isEmpty());

            var proposed=AuthoredCookH2Test.changed(bundled,WorldProject.Kind.BALANCING,BALANCE,balancing->{
                ((ObjectNode)balancing.path("combat")).put("damageStep",0.051);
                return balancing;
            });
            var preview=database.transaction(c->WorldReleases.preview(c,proposed));
            assertEquals(base,preview.base());
            assertTrue(preview.combatChanged());
            var worker=ReleaseFightCheck.start(preview,false);
            try {
                var report=eventualReport(worker);
                assertEquals("READY",report.state(),report::toString);
                assertReport(report,preview.candidate().edition().fingerprint());
                assertTrue(database.transaction(WorldReleases::status).isEmpty());
                assertEquals(base,database.transaction(WorldContentStore::load).edition().fingerprint());
                long release=database.transaction(c->WorldReleases.confirm(c,author.id(),preview));
                var active=database.transaction(c->WorldReleases.advance(c,WorldActivation.Point.RESTART));
                assertNotEquals(base,active.edition().fingerprint());
                assertTrue(database.transaction(WorldReleases::status).stream().anyMatch(row->row.release()==release
                        && "ACTIVE".equals(row.status())));
                assertEquals(active.edition().fingerprint(),database.transaction(WorldContentStore::load).edition().fingerprint());
                var published=CombatReports.measure(AuthoredStartup.load(database.transaction(WorldContentStore::load)));
                assertEquals(active.edition().fingerprint(),published.fingerprint());
                assertPublishedTrial(report,published);
            } finally {
                worker.close();
            }
        } finally {
            database.release();
        }
        System.out.println("AUTHORED_COMBAT_RELEASE warnings=admitted missing-cost=denied combo=denied active=unchanged-before-confirm");
    }

    private static void assertMatrix(List<CombatReports.Run> runs) {
        assertFalse(runs.isEmpty());
        var reference=runs.stream().filter(run->run.mode()==CombatReports.Mode.REFERENCE).toList();
        var starter=runs.stream().filter(run->run.mode()==CombatReports.Mode.STARTER).toList();
        for (var pair:REQUIRED) {
            assertReferenceCoverage(reference,pair);
        }
        assertEquals(2*Profession.values().length,starter.size());
        var starterHare=assertStarterCoverage(starter,"starter-hare-1","HARE",1);
        assertStarterCoverage(starter,"starter-alpha-5-vs-1","ALPHA",5);
        assertTrue(starterHare.stream().allMatch(run->run.outcome()==CombatReports.Outcome.WIN));
        var starterMage=starterHare.stream().map(run->run.party().getFirst()).filter(life->life.profession()==Profession.MAGE)
                .findFirst().orElseThrow();
        assertEquals(130_000,starterMage.maximum());
        assertPack(runs,"wolf-pack-3",1);
        assertPack(runs,"alpha-pack-5",2);
        var groups=runs.stream().filter(run->run.mode()==CombatReports.Mode.GROUP).toList();
        assertFalse(groups.isEmpty());
        for (var group:groups) {
            assertEquals("group-alpha-5",group.scenario());
            assertEquals(5,group.party().size());
            assertEquals(EnumSet.allOf(Profession.class),jobs(List.of(group)));
        }
        for (var run:runs) {
            assertNotNull(run.outcome());
            assertTrue(run.turns()>0 && run.turns()<=CombatTrial.MAX_TURNS,run::toString);
            assertFalse(run.party().isEmpty());
            assertFalse(run.opponents().isEmpty());
            assertTrue(run.recruited()>=0 && run.recruited()<run.opponents().size(),run::toString);
            for (var life:run.party()) {
                assertTrue(life.maximum()>0,run::toString);
                assertTrue(life.minimum()>=0 && life.minimum()<=life.remaining() && life.remaining()<=life.maximum(),run::toString);
            }
        }
    }

    private static Set<Profession> jobs(List<CombatReports.Run> runs) {
        return runs.stream().flatMap(run->run.party().stream()).map(CombatReports.Life::profession).collect(Collectors.toSet());
    }

    private static void assertReferenceCoverage(List<CombatReports.Run> reference,Matchup pair) {
        var matching=reference.stream().filter(run->run.scenario().equals(pair.scenario())
                && run.party().size()==1 && run.opponents().size()==1
                && run.party().getFirst().level()==pair.hero() && run.opponents().getFirst().role().equals(pair.role())
                && run.opponents().getFirst().level()==pair.npc()).toList();
        assertEquals(EnumSet.allOf(Profession.class),jobs(matching),pair::toString);
        var seeds=matching.stream().collect(Collectors.groupingBy(run->run.party().getFirst().profession(),
                Collectors.mapping(CombatReports.Run::seed,Collectors.toSet())));
        assertEquals(1,seeds.values().stream().distinct().count(),pair::toString);
        assertEquals(Set.of(92L,271L,753173L),seeds.values().iterator().next(),pair::toString);
    }

    private static List<CombatReports.Run> assertStarterCoverage(List<CombatReports.Run> starter,String scene,String role,int level) {
        var matching=starter.stream().filter(run->scene.equals(run.scenario())).toList();
        assertEquals(EnumSet.allOf(Profession.class),jobs(matching),scene);
        assertTrue(matching.stream().allMatch(run->run.party().size()==1 && run.party().getFirst().level()==1 && run.seed()==92
                && run.opponents().equals(List.of(new CombatReports.Opponent(role,level)))),scene);
        return matching;
    }

    private static void assertPack(List<CombatReports.Run> runs,String scenario,int maximum) {
        var pack=runs.stream().filter(run->run.mode()==CombatReports.Mode.PACK && scenario.equals(run.scenario())).toList();
        assertEquals(EnumSet.allOf(Profession.class),jobs(pack),scenario);
        assertTrue(pack.stream().allMatch(run->run.opponents().size()==maximum+2 && run.recruited()<=maximum),scenario);
        assertTrue(pack.stream().anyMatch(run->run.recruited()==maximum),scenario);
    }

    private static void assertReport(ReleaseFightCheck.View report,String fingerprint) {
        var rows=report.rows();
        var summary=rows.getFirst();
        assertEquals("summary",text(summary,"kind"));
        assertEquals(fingerprint,text(summary,"fingerprint"));
        assertEquals(Party.STEP_MILLIS,index(summary,"stepMillis"));
        long warnings=rows.stream().filter(row->"finding".equals(text(row,"kind"))
                && "WARN".equals(text(row,"severity"))).count();
        assertTrue(warnings>0,summary::toString);
        assertEquals(warnings,index(summary,"warnings"));
        assertTrue(rows.stream().anyMatch(row->"finding".equals(text(row,"kind"))
                && text(row,"message").contains("Unterschiede zwischen Klassen")));
        var combat=rows.stream().filter(row->"case".equals(text(row,"kind"))).toList();
        assertEquals(index(summary,"runs"),combat.stream().mapToInt(row->index(row,"runs")).sum());
        for (var row:combat) {
            assertEquals(index(row,"runs"),index(row,"wins")+index(row,"losses")+index(row,"timeouts"));
            assertEquals(index(row,"runs"),text(row,"seeds").split(", ").length);
            assertEquals(100.0*index(row,"wins")/index(row,"runs"),numberText(row,"winPercent").doubleValue(),0.005);
            checkRange(row,"minSeconds","medianSeconds","maxSeconds");
            var minLoss=numberText(row,"minLifeLossPercent");
            var maxLoss=numberText(row,"maxLifeLossPercent");
            assertTrue(minLoss.signum()>=0 && minLoss.compareTo(maxLoss)<=0 && maxLoss.compareTo(BigDecimal.valueOf(100))<=0,
                    row::toString);
        }
        var hare=rows.stream().filter(row->"yield".equals(text(row,"kind")) && "HareGround".equals(text(row,"placement"))
                && "MAGE".equals(text(row,"class"))).findFirst().orElseThrow();
        assertEquals("0.36",text(hare,"expected"));
        assertEquals("4.32",text(hare,"baseCopperPerHour"));
        assertEquals("21.6",text(hare,"minCopperPerHour"));
    }

    private static void assertPublishedTrial(ReleaseFightCheck.View preview,CombatReports.Result active) {
        assertTrue(active.missing().isEmpty(),active.missing()::toString);
        assertEquals(index(preview.rows().getFirst(),"runs"),active.runs().size());
        var approved=preview.rows().stream().filter(row->"case".equals(text(row,"kind"))
                && "starter-hare-1".equals(text(row,"scenario")) && "MAGE 1".equals(text(row,"classes"))).findFirst().orElseThrow();
        var trial=active.runs().stream().filter(run->run.scenario().equals("starter-hare-1")
                && run.party().getFirst().profession()==Profession.MAGE).findFirst().orElseThrow();
        assertEquals(1,index(approved,"runs"));
        assertEquals(Long.toString(trial.seed()),text(approved,"seeds"));
        var seconds=BigDecimal.valueOf((long)trial.turns()*Party.STEP_MILLIS,3);
        assertEquals(0,seconds.compareTo(numberText(approved,"medianSeconds")));
        var life=BigDecimal.valueOf(trial.party().getFirst().remaining(),3).stripTrailingZeros().toPlainString();
        assertEquals(life+"–"+life,text(approved,"remainingLife"));
        assertEquals(trial.outcome()==CombatReports.Outcome.WIN?1:0,index(approved,"wins"));
        assertEquals(trial.outcome()==CombatReports.Outcome.LOSS?1:0,index(approved,"losses"));
    }

    private static void checkRange(Struct row,String min,String median,String max) {
        assertTrue(numberText(row,min).compareTo(numberText(row,median))<=0
                && numberText(row,median).compareTo(numberText(row,max))<=0,row::toString);
    }

    private static BigDecimal numberText(Struct row,String key) { return new BigDecimal(text(row,key)); }

    private static Saved stored(AuthoredLootH2Test.World game,UUID hero) throws SQLException {
        var position=game.accounts.getPositions().load(hero);
        return game.database.transaction(c->new Saved(WorldContentStore.load(c).edition().fingerprint(),
                ItemLedger.load(c).stock().pieces(),Progress.read(c,hero),position,counts(c)));
    }

    private static Map<String,Long> counts(Connection connection) throws SQLException {
        var counts=new HashMap<String,Long>();
        try (var statement=connection.createStatement()) {
            for (var table:DURABLE_TABLES) {
                try (var rows=statement.executeQuery("SELECT COUNT(*) FROM game_world."+table)) {
                    assertTrue(rows.next());
                    counts.put(table,rows.getLong(1));
                }
            }
        }
        return Map.copyOf(counts);
    }

    private static void assertInvalid(Database database,ContentPackage.Snapshot candidate,String diagnostic) {
        var rejected=assertThrows(SQLException.class,()->database.transaction(c->WorldReleases.preview(c,candidate)));
        assertEquals(WorldContentStore.INVALID,rejected.getSQLState());
        assertTrue(rejected.getMessage().contains(diagnostic),rejected.getMessage());
    }

    private static ReleaseFightCheck.View eventualReport(ReleaseFightCheck worker) throws InterruptedException {
        long until=System.nanoTime()+TimeUnit.MINUTES.toNanos(2);
        var view=worker.view();
        while ("PENDING".equals(view.state()) && System.nanoTime()<until) {
            Thread.sleep(25);
            view=worker.view();
        }
        return view;
    }

    private record Matchup(String scenario,String role,int npc,int hero) {}

    private record Saved(String fingerprint,Map<String,ItemInstance> pieces,Progress.State progress,Party.Location position,
                         Map<String,Long> counts) {}
}
