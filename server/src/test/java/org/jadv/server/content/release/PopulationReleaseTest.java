package org.jadv.server.content.release;

import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.encounter.model.Population;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Game;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies that a real spawning area consumes a blueprint release without rewriting existing animals. */
final class PopulationReleaseTest {
    /** Independent packaged world and account database. */
    @TempDir Path temp;

    /** @throws Exception on invalid authoring data or unavailable storage */
    @Test @Tag("JADV-181") @Tag("JADV-173")
    void activatesTheRevisedBlueprintWhenTheSecondSettlementSpawns() throws Exception {
        var original=BundledWorldFixture.snapshot(temp.resolve("sample"));
        var source=WorldProject.fromDefinitions(original.edition().definitions());
        var database=new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2",
                "JADV_ACCOUNT_LEVEL","jadventure","JADV_DB_PATH",temp.resolve("world").toString()));
        database.migrate();
        database.transaction(connection->WorldContentStore.initialize(connection,original));
        database.retain();
        var accounts=new Accounts(database);
        var sessions=new Sessions(accounts);
        try {
            var wizard=accounts.create("land-author",Passwords.token(),false,false,true);
            sessions.getWorlds().populationSeed(92);
            sessions.getWorlds().restartAuthored();
            sessions.start();
            UUID human=enter(sessions,accounts,"hare-observer","Rika","human");
            var live=sessions.getWorlds().party(human);
            var before=hares(live.inhabitants());
            assertEquals(15,before.size());
            assertTrue(before.stream().allMatch(hare->hare.name().equals("Hase")));

            var definitions=new ArrayList<>(source.definitions());
            var hare=source.resolve(WorldProject.Kind.NPCS,"npc:Settlements/Hare").definition();
            var replacement=hare.data().put("revision",hare.revision()+1);
            replacement.set("name",Game.JSON.createObjectNode().put("de","Feldhase").put("en","Field hare"));
            definitions.removeIf(definition->definition.id().equals(hare.id()));
            definitions.add(new WorldProject.Definition(hare.kind(),hare.id(),hare.revision()+1,hare.path(),replacement));
            var candidate=ContentPackage.compose(WorldProject.fromDefinitions(definitions),original.edition().fingerprint(),original);
            long release=database.transaction(connection->WorldReleases.confirm(connection,wizard.id(),
                    WorldReleases.preview(connection,candidate)));
            assertEquals("WAITING",database.transaction(WorldReleases::status).stream()
                    .filter(row->row.release()==release).findFirst().orElseThrow().status());

            UUID orc=enter(sessions,accounts,"second-settlement","Birk","orc");
            assertEquals("ACTIVE",database.transaction(WorldReleases::status).stream()
                    .filter(row->row.release()==release).findFirst().orElseThrow().status());
            var later=hares(sessions.getWorlds().party(orc).inhabitants());
            assertEquals(15,later.size());
            assertTrue(later.stream().allMatch(animal->animal.blueprint().equals(hare.id()) && animal.name().equals("Feldhase")));
            assertEquals(before.stream().map(Population.Resident::incarnation).toList(),
                    hares(live.inhabitants()).stream().map(Population.Resident::incarnation).toList());
            assertTrue(hares(live.inhabitants()).stream().allMatch(animal->animal.name().equals("Hase")));
        } finally {
            try { sessions.halt(); }
            finally { database.release(); }
        }
    }

    /** @param inhabitants privileged local population observation
     * @return the stably ordered hare incarnations */
    private static List<Population.Resident> hares(List<Population.Resident> inhabitants) {
        return inhabitants.stream().filter(resident->resident.placement().equals("HareGround"))
                .sorted(java.util.Comparator.comparingInt(Population.Resident::slot)).toList();
    }

    /** @param sessions regular account service
     * @param accounts isolated account repository
     * @param login synthetic account name
     * @param name test character
     * @param race playable race identifier
     * @return admitted test character */
    private static UUID enter(Sessions sessions,Accounts accounts,String login,String name,String race) {
        String password=Passwords.token();
        accounts.create(login,password,false,false,false);
        var token=sessions.login(login,password,false).token();
        var hero=sessions.roster(token,"create",Roster.command(name,race,null).choose("warrior")).heroes().getFirst();
        sessions.roster(token,"enter",Roster.command("","",hero.id()));
        return hero.id();
    }
}
