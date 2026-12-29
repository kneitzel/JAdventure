package org.jadv.server.travel;

import de.jadventure.world.adapter.file.WorldCatalog;
import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.TestProfiles;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Progress;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.content.release.MapReleases;
import org.jadv.server.quest.Quests;
import org.jadv.server.reward.MilestoneLoot;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises latest-version reconstruction through the existing account, travel and object commands. */
@Tag("JADV-159") @Tag("JADV-160")
final class MilestonesTest {
    /** Stable private map identity. */
    private static final String MAP="etappenhof";
    /** Authored source entrance on the meadow. */
    private static final Point ENTRANCE=new Point(17.5,20);
    /** Goal across the consumed-key door. */
    private static final Point FINISH=new Point(3.5,2.4);
    /** Real wall clock shared by these transitions. */
    private static final Clock TIME=Clock.fixed(Instant.ofEpochMilli(1_000_000),ZoneOffset.UTC);

    /** Created by JUnit. */
    MilestonesTest() {}

    /** @param temp disposable database location
     * @throws Exception on test or persistence failure */
    @Test void rebuildsFromLatestVersion(@TempDir Path temp) throws Exception {
        TestProfiles.run(temp,"JADV_TEST_MILESTONE_PORT",this::run);
    }

    /** A personal door can be a stage trigger without becoming part of its shared effects. */
    @Test void personalDoorCanTriggerButCannotBeOpenedBySharedProgress() {
        var personal=world("entry","").replace("\"scope\":\"DEFAULT\"","\"scope\":\"PERSONAL\"");
        assertThrows(IllegalArgumentException.class,()->WorldCatalog.parse(personal).resolve().level("innen"));
        var sharedEffect=personal.replace("\"opens\":[\"west\"]","\"opens\":[\"east\"]");
        var gate=WorldCatalog.parse(sharedEffect).resolve().level("innen").milestones().get("gate");
        assertEquals("west",gate.target());
        assertEquals(Set.of("east"),gate.opens());
    }

    /** A stage cannot select a door and a separate object under the same interaction key. */
    @Test void refusesAmbiguousUseTarget() {
        var ambiguous=world("entry","").replace("\"objects\":{","""
                "objects":{"west":{"at":"mira","kind":"marker","radius":0.12,"visible":true,"blocksMovement":false},
                """);
        var failure=assertThrows(IllegalArgumentException.class,()->WorldCatalog.parse(ambiguous).resolve().level("innen"));
        assertTrue(failure.getMessage().contains("Mehrdeutige Bedienreferenz"));
    }

    /** A permanently open leaf cannot supply a confirmed door-use action. */
    @Test void refusesPermanentlyOpenDoorTrigger() {
        var open=world("entry","").replace(
                "\"id\":\"west\",\"x\":3,\"y\":3,\"turns\":0,\"piece\":\"door\",\"blocksMovement\":true,\"blocksSight\":true",
                "\"id\":\"west\",\"x\":3,\"y\":3,\"turns\":0,\"piece\":\"door\",\"blocksMovement\":false,\"blocksSight\":false")
                .replace("\"west\":{\"scope\":\"DEFAULT\",\"key\":\"ornate-key\",\"consumes\":true},","")
                .replace(",\"opens\":[\"west\"]","");
        var failure=assertThrows(IllegalArgumentException.class,()->WorldCatalog.parse(open).resolve().level("innen"));
        assertTrue(failure.getMessage().contains("Ungültige Referenz in Etappe gate"));
    }

    /** @param first stable local entry-stage spelling in this edition
     * @param renamed previous spelling, absent in the first edition
     * @return data-only offline authoring source */
    private static String world(String first,String renamed) {
        String alias=renamed.isEmpty()?"":",\"aliases\":{\""+renamed+"\":\""+first+"\"}";
        return DoorServiceTest.WORLD.replace("\"spawns\":{},\"objects\":{}",("""
                "spawns":{},"objects":{"marker":{"at":"mira","kind":"marker","radius":0.12,"visible":true,"blocksMovement":false},
                           "late":{"at":"mira","kind":"marker","radius":0.12,"visible":true,"blocksMovement":false}},
                "milestones":{
                  "%s":{"title":"Ankunft","trigger":"ARRIVE","point":{"x":3.5,"y":3.55},"required":true},
                  "gate":{"title":"Tür","trigger":"USE","target":"west","required":true,"opens":["west"]},
                  "marker":{"title":"Zeichen","trigger":"USE","target":"marker","required":false},
                  "late":{"title":"Später Versuch","trigger":"USE","target":"late","required":false,"reward":"shield"},
                  "dragon":{"title":"Drache","trigger":"VICTORY","target":"dragon","required":false,"reward":"ore"},
                  "finish":{"title":"Ziel","trigger":"ARRIVE","point":{"x":3.5,"y":2.4},"required":true}
                }%s
                """).formatted(first,alias));
    }

    /** @param settings one verified storage profile
     * @throws Exception on unexpected in-game or storage behaviour */
    private void run(Map<String,String> settings) throws Exception {
        var db=new Database(settings);
        db.initialize();
        try {
            var accounts=new Accounts(db);
            var author=accounts.create("builder","stage-builder-fixture",false,false,true);
            var maps=new MapReleases(db);
            publish(maps,author,MAP,ENTRANCE,world("entry",""));
            var sessions=new Sessions(accounts,TIME);
            var hero=accounts.getHeroes().create(author.id(),"Mira","human","mage");
            var token=enterRun(sessions,hero.id(),ENTRANCE);
            var worlds=sessions.getWorlds();
            var area=worlds.area(hero.id());
            var run=area.run().id();
            worlds.completeSteps(true);
            assertTrue(stage(sessions,token,"entry"));
            assertFalse(stage(sessions,token,"gate"));
            assertThrows(IllegalArgumentException.class,()->publish(maps,author,MAP,ENTRANCE,world("arrival","")));
            assertEquals(1,maps.latest(MAP).revision());
            String blocked=world("arrival","entry").replace("\"west\"","\"west-next\"")
                    .replace(",\"opens\":[\"west-next\"]","");
            var refusal=assertThrows(IllegalArgumentException.class,()->publish(maps,author,MAP,ENTRANCE,blocked));
            assertTrue(refusal.getMessage().contains("notwendige Tür"));
            assertEquals(1,maps.latest(MAP).revision());
            publish(maps,author,MAP,ENTRANCE,world("arrival","entry"));
            publish(maps,author,MAP,ENTRANCE,world("hall","arrival"));
            assertEquals(1,area.authored().revision());
            assertEquals(3,maps.latest(MAP).revision());

            var order=data("action","journal","page",0,"mode","stage-use","key","marker");
            sessions.belongings(token,order);
            assertTrue(stage(sessions,token,"marker"));
            var input=new Command("open-door",UUID.randomUUID().toString(),"west",0,0);
            give(accounts,hero.id());
            sessions.play(token,AccountPacket.command(1,"play","","","","").withPlay(Play.request(input,0)),new Updates());
            assertTrue(stage(sessions,token,"gate"));
            assertFalse(stage(sessions,token,"finish"));
            assertTrue(area.party().portalReachable(hero.id(),FINISH,Game.REACH));
            db.transaction(c->{
                var goal=new Quests.Phase("Sieg prüfen",Map.of("VICTORY:dragon",1),1,Map.of());
                Quests.publish(c,new Quests.Definition("hof-sieg",1,"Etappenprobe","sieg",Map.of("sieg",goal),0,false));
                return Quests.accept(c,hero.id(),"hof-sieg",UUID.randomUUID(),Conditions.Status.PASSED,0);
            });
            var evidence=new Participation(UUID.randomUUID(),true);
            evidence.credit(1,hero.id(),null,"damage",1,true);
            var fight=evidence.finish("dragon");
            var before=db.transaction(c->Progress.read(c,hero.id()));
            var interrupted=new Milestones(db,(c,runId,stage,type,circles,now)->{
                MilestoneLoot.earn(c,runId,stage,type,circles,now);
                throw new java.sql.SQLException("Gezielter Abbruch nach der Gegenstandsreservierung");
            },PrivateRuns::complete);
            assertThrows(IllegalStateException.class,()->interrupted.victory(area.stages(),area.party(),fight,TIME.millis()));
            assertFalse(stage(sessions,token,"dragon"));
            assertNull(db.transaction(c->Rewards.prior(c,fight.attempt())));
            assertEquals(0L,db.transaction(c->Rewards.money(c,hero.id(),0)).longValue());
            assertEquals(before,db.transaction(c->Progress.read(c,hero.id())));
            assertEquals(0,db.transaction(c->Quests.open(c,hero.id(),"hof-sieg")).count("VICTORY:dragon"));
            assertTrue(rows(sessions.belongings(token,data("action","loot")),"items").isEmpty());
            var victory=worlds.getMilestones().victory(area.stages(),area.party(),fight,TIME.millis());
            assertTrue(victory.fresh());
            var share=victory.result().shares().getFirst();
            assertEquals(101,share.copper());
            assertTrue(share.xp()>0);
            assertTrue(share.claims().isEmpty());
            var paid=db.transaction(c->Progress.read(c,hero.id()));
            assertEquals(victory.result(),worlds.getMilestones().victory(area.stages(),area.party(),fight,TIME.millis()).result());
            assertEquals(paid,db.transaction(c->Progress.read(c,hero.id())));
            assertEquals(101L,db.transaction(c->Rewards.money(c,hero.id(),0)).longValue());
            var claims=rows(sessions.belongings(token,data("action","loot")),"items");
            assertEquals(1,claims.size());
            String claim=text(claims.getFirst(),"key");
            assertEquals(1,db.transaction(c->Quests.open(c,hero.id(),"hof-sieg")).count("VICTORY:dragon"));
            assertTrue(stage(sessions,token,"dragon"));

            // Recreate the world owners without writing a world or individual object snapshot.
            var reopened=new Sessions(new Accounts(db),TIME);
            var next=enter(reopened,hero.id());
            var room=reopened.getWorlds().area(hero.id());
            assertEquals(run,room.run().id());
            assertEquals(3,room.authored().revision());
            assertTrue(stage(reopened,next,"hall"));
            assertTrue(stage(reopened,next,"marker"));
            assertTrue(stage(reopened,next,"gate"));
            assertTrue(stage(reopened,next,"dragon"));
            assertTrue(room.party().portalReachable(hero.id(),FINISH,Game.REACH));
            room.party().intervene("teleport",hero.id().toString(),FINISH,"",change->{});
            reopened.getWorlds().completeSteps(true);
            assertTrue(stage(reopened,next,"finish"));
            var state=db.transaction(c->RunLifetime.state(c,run,TIME.millis()));
            assertTrue(state.complete());
            assertEquals(TIME.millis()+RunLifetime.Policy.DEFAULT.exit(),state.deadline());
            reopened.getWorlds().completeSteps(true);
            assertEquals(state,db.transaction(c->RunLifetime.state(c,run,TIME.millis())));
            room.party().intervene("teleport",hero.id().toString(),new Point(4.5,3.55),"",ignored->{});
            reopened.getWorlds().getMilestones().use(room.stages(),room.party(),hero.id(),"late",state.deadline());
            assertFalse(stage(reopened,next,"late"));
            var remaining=rows(reopened.belongings(next,data("action","loot")),"items");
            assertEquals(1,remaining.size());
            assertEquals(claim,text(remaining.getFirst(),"key"));
            completesResidentRun(db,accounts,author,maps);
            completesRestoredRun(db,accounts,author,maps);
        } finally {
            db.release();
        }
    }

    /** @param db world storage
     * @param accounts player and economy fixture
     * @param author verified wizard fixture
     * @param maps authoritative authoring workflow
     * @throws Exception on unexpected progress or storage behaviour */
    private void completesResidentRun(Database db,Accounts accounts,Accounts.User author,MapReleases maps) throws Exception {
        String map="etappen-aktiv";
        var entrance=new Point(24.5,15);
        publish(maps,author,map,entrance,world("entry",""));
        var sessions=new Sessions(accounts,TIME);
        var hero=accounts.getHeroes().create(author.id(),"Robin","human","mage");
        var token=enterRun(sessions,hero.id(),entrance);
        var worlds=sessions.getWorlds();
        var area=worlds.area(hero.id());
        worlds.completeSteps(true);
        assertTrue(stage(sessions,token,"entry"));
        var expanded=world("entry","").replace("\"milestones\":{","""
                "milestones":{
                  "courtyard":{"title":"Innenhof","trigger":"ARRIVE","point":{"x":6,"y":6},"required":true},
                """);
        publish(maps,author,map,entrance,expanded);
        assertEquals(1,area.authored().revision());
        assertEquals(2,maps.latest(map).revision());
        var input=new Command("open-door",UUID.randomUUID().toString(),"west",0,0);
        give(accounts,hero.id());
        sessions.play(token,AccountPacket.command(1,"play","","","","").withPlay(Play.request(input,0)),new Updates());
        assertTrue(stage(sessions,token,"gate"));
        area.party().intervene("teleport",hero.id().toString(),FINISH,"",change->{});
        worlds.completeSteps(true);
        assertTrue(stage(sessions,token,"finish"));
        assertTrue(db.transaction(c->RunLifetime.state(c,area.run().id(),TIME.millis())).complete());
    }

    /** @param db world storage
     * @param accounts player and economy fixture
     * @param author verified wizard fixture
     * @param maps authoritative authoring workflow
     * @throws Exception on unexpected progress or storage behaviour */
    private void completesRestoredRun(Database db,Accounts accounts,Accounts.User author,MapReleases maps) throws Exception {
        String map="etappen-neu";
        var entrance=new Point(12.5,20);
        publish(maps,author,map,entrance,world("entry",""));
        var sessions=new Sessions(accounts,TIME);
        var hero=accounts.getHeroes().create(author.id(),"Enja","human","mage");
        var token=enterRun(sessions,hero.id(),entrance);
        var run=sessions.getWorlds().area(hero.id()).run().id();
        sessions.getWorlds().completeSteps(true);
        assertTrue(stage(sessions,token,"entry"));
        assertFalse(stage(sessions,token,"gate"));
        assertFalse(stage(sessions,token,"finish"));
        var skipsDoorAndFinish=world("arrival","entry")
                .replace("\"required\":true,\"opens\":[\"west\"]","\"required\":false,\"opens\":[\"west\"]")
                .replace("\"y\":2.4},\"required\":true","\"y\":2.4},\"required\":false");
        publish(maps,author,map,entrance,skipsDoorAndFinish);
        assertFalse(db.transaction(c->RunLifetime.state(c,run,TIME.millis())).complete());

        var reopened=new Sessions(new Accounts(db),TIME);
        var next=enter(reopened,hero.id());
        assertEquals(2,reopened.getWorlds().area(hero.id()).authored().revision());
        assertTrue(stage(reopened,next,"arrival"));
        assertFalse(db.transaction(c->RunLifetime.state(c,run,TIME.millis())).complete());
        reopened.getWorlds().tick(true);
        var completed=db.transaction(c->RunLifetime.state(c,run,TIME.millis()));
        assertTrue(completed.complete());
        assertEquals(TIME.millis()+RunLifetime.Policy.DEFAULT.exit(),completed.deadline());
    }

    /** @param maps authoritative authoring workflow
     * @param author verified wizard
     * @param map stable private map key
     * @param entrance authorised approach in the meadow
     * @param source editor document
     * @return the published edition */
    private static MapReleases.Edition publish(MapReleases maps,Accounts.User author,String map,Point entrance,String source) {
        return maps.apply(author,maps.check(map,"innen","drachenwiese",entrance,source,-1),TIME.millis());
    }

    /** @param sessions controlling service
     * @param hero permitted character
     * @param entrance authorised entrance for the private map
     * @return controlling session after confirmed portal travel */
    private static String enterRun(Sessions sessions,UUID hero,Point entrance) {
        var token=enter(sessions,hero);
        sessions.getWorlds().party(hero).intervene("teleport",hero.toString(),entrance,"",change->{});
        sessions.roster(token,"journey",Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero));
        return token;
    }

    /** @param sessions controlling service
     * @param hero permitted character
     * @return logged-in controlling session */
    private static String enter(Sessions sessions,UUID hero) {
        String token=sessions.login("builder","stage-builder-fixture",false).token();
        sessions.roster(token,"enter",Roster.command("","",hero));
        return token;
    }

    /** @param sessions active world service
     * @param token verified occupant
     * @param stage local stage name in this release
     * @return shared confirmed state in the real journal projection */
    private static boolean stage(Sessions sessions,String token,String stage) {
        var book=sessions.belongings(token,data("action","journal","page",0));
        return rows(book,"milestones").stream().filter(row->stage.equals(text(row,"id"))).findFirst().orElseThrow()
                .getFieldsOrThrow("done").getBoolValue();
    }

    /** @param accounts test economy
     * @param hero authenticated holder */
    private static void give(Accounts accounts,UUID hero) {
        var stock=accounts.getPossessions().load();
        var carried=new HashMap<>(stock.pieces());
        String id=UUID.randomUUID().toString();
        carried.put(id,new ItemInstance(id,"ornate-key",null,null,hero.toString(),false));
        assertTrue(accounts.getPossessions().commit(new ItemStock(stock.spawns(),carried,stock.vacant()),null,null));
    }
}
