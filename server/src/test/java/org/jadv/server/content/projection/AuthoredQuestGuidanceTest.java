package org.jadv.server.content.projection;

import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.level.AuthoredArea;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.QuestGuide;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.LoadSeed;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.WorldSetup;
import org.jadv.server.adapter.jdbc.schema.Migrations;
import org.jadv.server.character.Effects;
import org.jadv.server.quest.AuthoredCookH2Test;
import org.jadv.server.quest.Quests;
import org.jadv.server.travel.Positions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual H2 quest, exploration and ordinary view boundaries for the bundled settlements. */
@Tag("JADV-205")
final class AuthoredQuestGuidanceTest {
    private static final Point HARE_GROUND=new Point(66.5,54.5);
    private static final UUID WOLF=UUID.fromString("c532c3e4-7c0c-5f17-91ca-2d0607994014");
    @TempDir Path temp;

    @Test void personalDiscoveryAndTheLastPickupRemoveOnlyTheExactOwnersHints() throws Exception {
        var clock=new VisitClock(600_000);
        // Preserve the actual authored hare behavior and put its local range beyond birth and cook sight.
        var snapshot=AuthoredCookH2Test.changed(BundledWorldFixture.snapshot(temp.resolve("bundle")),
                WorldProject.Kind.LEVELS,"level:Humans/StartingVillage",level->{
                    for (var area:level.path("areas")) if ("HareGround".equals(area.path("key").asText()))
                        ((com.fasterxml.jackson.databind.node.ObjectNode)area).putArray("center").add(HARE_GROUND.x()).add(HARE_GROUND.y());
                    return level;
                });
        var path=temp.resolve("store");
        AuthoredLootH2Test.Player discoveredPeer;
        try (var game=new AuthoredLootH2Test.World(AuthoredLootH2Test.database(path,snapshot),clock)) {
            var owner=game.create("Ada","mage");
            var peer=game.create("Bela","mage");
            var namesake=game.create("Hase","mage");
            var task=game.acceptSoup(owner);
            var peerTask=game.acceptSoup(peer);
            game.invite(owner,peer);
            assertTrue(view(game,owner).questGuides().isEmpty(),"no cartographic hint before pinning");
            pin(game,owner,task,true);
            pin(game,peer,peerTask,true);
            var before=view(game,peer).questGuides();
            assertCoarse(before);

            var other=secondSearch(game,owner,task);
            pin(game,owner,task,false);
            pin(game,owner,other,true);
            var switched=view(game,owner).questGuides();
            assertCoarse(switched);
            assertNotEquals(before,switched,"pinning another active need switches the map's direction");
            assertEquals(other.id(),game.abandonQuest(owner,other));
            assertTrue(view(game,owner).questGuides().isEmpty());
            pin(game,owner,task,true);

            game.seedHeldEars(owner,task,9);
            game.huntingPoint(owner,0,HARE_GROUND);
            game.huntingPoint(namesake,1,HARE_GROUND);
            var explored=view(game,owner);
            assertTrue(explored.questGuides().stream().anyMatch(guide->guide.explored()!=null));
            var knowledge=game.party(owner).knowledge(owner.hero().id());
            for (var guide:explored.questGuides()) if (guide.explored()!=null)
                assertNotEquals('?',knowledge.known((int)guide.explored().x(),(int)guide.explored().y()));
            assertEquals(before,view(game,peer).questGuides(),"group membership cannot borrow the other's search location");
            assertTrue(view(game,peer).frame().actors().stream().noneMatch(Actor::questSupplier),"hidden animals have no marks");
            verifySharedCartography(game,owner,peer,task,before,clock);
            assertTrue(explored.frame().actors().stream().anyMatch(actor->actor.animal()==null && actor.name().equals("Hase")));
            assertTrue(explored.frame().actors().stream().filter(actor->actor.animal()==null).noneMatch(Actor::questSupplier));

            game.huntingPoint(peer,2,HARE_GROUND);
            var peerPlay=view(game,peer);
            var common=explored.frame().actors().stream().filter(Actor::questSupplier)
                    .filter(actor->peerPlay.frame().actors().stream().anyMatch(row->sameHare(actor,row) && row.questSupplier()))
                    .findFirst().orElseThrow();
            assertTrue(common.harmfulTarget());
            assertTrue(view(game,namesake).frame().actors().stream().anyMatch(row->sameHare(common,row) && !row.questSupplier()));
            assertTrue(peerPlay.questGuides().stream().anyMatch(guide->guide.explored()!=null));

            game.accounts.getRewards().questDraws(attempt->new AuthoredLootH2Test.Marks(0,0));
            var defeated=game.huntLiveHare(owner,HARE_GROUND);
            var find=AuthoredLootH2Test.findFor(game.hareCorpse(owner,defeated));
            assertEquals(1,find.quantity());
            assertEquals(9,game.questUnits(task.id(),"ears"));
            var pending=view(game,owner);
            assertTrue(pending.frame().actors().stream().anyMatch(Actor::questSupplier),"an uncollected find does not meet the need");
            assertTrue(pending.frame().actors().stream().filter(Actor::lootCorpse).noneMatch(Actor::questSupplier));
            assertFalse(pending.questGuides().isEmpty());

            assertTrue(AuthoredLootH2Test.flag(game.collect(owner,find.key(),UUID.randomUUID().toString(),find.attempt()),"confirmed"));
            assertEquals(10,game.questUnits(task.id(),"ears"));
            var fulfilled=view(game,owner);
            assertTrue(fulfilled.frame().actors().stream().noneMatch(Actor::questSupplier));
            assertTrue(fulfilled.questGuides().isEmpty());
            assertTrue(view(game,peer).frame().actors().stream().anyMatch(Actor::questSupplier));
            assertEquals(peerTask.id(),game.abandonQuest(peer,peerTask));
            assertTrue(view(game,peer).frame().actors().stream().noneMatch(Actor::questSupplier));
            assertTrue(view(game,peer).questGuides().isEmpty());
            assertEquals(10,game.questUnits(task.id(),"ears"));
            var freshTask=game.acceptSoup(peer);
            pin(game,peer,freshTask,true);
            assertTrue(view(game,peer).questGuides().stream().anyMatch(guide->guide.explored()!=null));
            discoveredPeer=peer;
        }
        try (var reopened=new AuthoredLootH2Test.World(AuthoredLootH2Test.database(path,null),clock)) {
            var visitor=reopened.connect(discoveredPeer);
            assertTrue(view(reopened,visitor).questGuides().stream().anyMatch(guide->guide.explored()!=null),
                    "the earlier personal discovery survives a real database reopen");
        }
    }

    @Test void upgradesExistingTerrainWithoutCertifyingItsProvenance() throws Exception {
        var database=new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2","JADV_ACCOUNT_LEVEL","jadventure",
                "JADV_DB_PATH",temp.resolve("older").toString()));
        database.retain();
        try { upgradesExistingTerrain(database); }
        finally { database.release(); }
    }

    /** Run against an explicitly supplied, empty, identity-checked local PostgreSQL catalog. */
    @Test void upgradesExistingTerrainOnLocalPostgres() throws Exception {
        assumeTrue("yes".equals(System.getenv("JADV_TEST_QUEST_GUIDANCE_PG")));
        int port=Integer.parseInt(System.getenv("JADV_TEST_PG_PORT"));
        var settings=Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","postgresql","JADV_ACCOUNT_LEVEL","jadventure",
                "JADV_DB_URL","jdbc:postgresql://127.0.0.1:"+port+"/jadv_quest_guidance",
                "JADV_DB_USER","jadv","JADV_DB_PASSWORD",System.getenv("JADV_TEST_PG_PASSWORD"));
        var checked=new java.util.HashMap<>(settings);
        checked.put("JADV_TEST_PG_CLUSTER",System.getenv("JADV_TEST_PG_CLUSTER"));
        LoadSeed.disposable(checked,true);
        var database=new Database(settings);
        database.retain();
        try { upgradesExistingTerrain(database); }
        finally { database.release(); }
    }

    /** Test exactly the older-to-current schema transition with an existing page and no previous sight proof. */
    static void upgradesExistingTerrain(Database database) throws Exception {
        var account=UUID.randomUUID();
        var hero=UUID.randomUUID();
        String known="g".repeat(32*32);
        database.transaction(c->{
            assertEquals(Migrations.current()-1,WorldSetup.install(c,Migrations.current()-1));
            try (var putAccount=c.prepareStatement("INSERT INTO accounts.account(id,login,password_hash) VALUES(?,?,?)");
                 var putHero=c.prepareStatement("INSERT INTO game_world.hero(id,owner_id,name,name_key,race_id) VALUES(?,?,?,?,?)");
                 var putPage=c.prepareStatement("INSERT INTO game_world.knowledge(hero_id,level_id,page_id,cells) VALUES(?,?,?,?)")) {
                putAccount.setObject(1,account);
                putAccount.setString(2,"fixture-old-exploration");
                putAccount.setString(3,Passwords.hash(Passwords.token()));
                putAccount.executeUpdate();
                putHero.setObject(1,hero);
                putHero.setObject(2,account);
                putHero.setString(3,"Altstand");
                putHero.setString(4,"altstand");
                putHero.setString(5,"human");
                putHero.executeUpdate();
                putPage.setObject(1,hero);
                putPage.setString(2,"fixture-level");
                putPage.setInt(3,0);
                putPage.setString(4,known);
                putPage.executeUpdate();
            }
            return null;
        });
        database.migrate();
        database.verify(false);
        var memory=new Positions(database).authoredExploration(hero,"fixture-level",List.of());
        assertEquals('g',memory.known(16,16));
        assertNull(memory.knownIn(new AuthoredArea.Circle(new Point(16.5,16.5),4)));
    }

    /** Exercise the unchanged explicit group cartography path and an actual durable checkpoint. */
    private static void verifySharedCartography(AuthoredLootH2Test.World game,AuthoredLootH2Test.Player scout,
            AuthoredLootH2Test.Player peer,Quests.Run task,List<QuestGuide> before,VisitClock clock) throws IOException {
        var area=game.sessions.getWorlds().route(peer.hero().id());
        var source=task.definition().authored().objectives().getFirst().source();
        var ground=area.content().questGrounds().stream().filter(entry->entry.source().equals(source)).findFirst().orElseThrow().area();
        var effects=game.accounts.getPossessions().effects(peer.hero().id(),clock.millis());
        for (String grant:List.of("group.sight","group.map")) effects.apply(new Effects.Rule(grant,1,grant,grant,
                Effects.Basis.PLAY,5000,0,1,Effects.Repeat.IGNORE,Effects.Scope.GLOBAL,1,true,true,true),
                peer.hero().id(),scout.hero().id());
        assertEquals(before,view(game,peer).questGuides());
        var privateMemory=game.party(peer).memory(peer.hero().id());
        int x=(int)HARE_GROUND.x(),y=(int)HARE_GROUND.y();
        assertFalse(privateMemory.current(x,y));
        assertNotEquals('?',privateMemory.known(x,y),"authorized cartography still records and shares terrain");
        assertNull(privateMemory.knownIn(ground));
        var worlds=game.sessions.getWorlds();
        game.accounts.getPositions().flush(List.of(worlds.capture(peer.hero().id(),0,1,clock.millis())));
        var saved=game.accounts.getPositions().authoredExploration(peer.hero().id(),area.namespace(),area.party().terrain().palette());
        assertNotEquals('?',saved.known(x,y));
        assertNull(saved.knownIn(ground),"durable shared terrain still has no direct-sight evidence");
        effects.lost(scout.hero().id());
    }

    private static Play view(AuthoredLootH2Test.World game,AuthoredLootH2Test.Player player) throws IOException {
        var request=AccountPacket.command(1,"frame","","","","").withPlay(Play.request(null,0));
        var reply=game.sessions.play(player.token(),request,new Updates());
        var released=AccountPacket.decode(request.withPlay(reply).encode(),true).play();
        assertNotNull(new Updates().apply(released));
        return released;
    }

    private static void assertCoarse(List<QuestGuide> guides) {
        assertFalse(guides.isEmpty());
        assertTrue(guides.stream().allMatch(guide->guide.direction()!=null && guide.explored()==null),guides.toString());
    }

    private static boolean sameHare(Actor left,Actor right) {
        return right.animal()==AnimalAppearance.HARE && right.inspection()!=null
                && Math.hypot(left.x()-right.x(),left.y()-right.y())<.05;
    }

    private static void pin(AuthoredLootH2Test.World game,AuthoredLootH2Test.Player player,Quests.Run run,boolean enabled) {
        var book=game.sessions.belongings(player.token(),data("action","journal","mode","pin","page",0,
                "key",run.id().toString(),"pinned",enabled));
        var chapter=rows(book,"chapters").stream().filter(row->text(row,"run").equals(run.id().toString())).findFirst().orElseThrow();
        assertEquals(enabled,AuthoredLootH2Test.flag(chapter,"pinned"));
    }

    /** Add a different stable NPC source to this marked fixture's own ledger. The ordinary pin and read paths are used. */
    private static Quests.Run secondSearch(AuthoredLootH2Test.World game,AuthoredLootH2Test.Player owner,Quests.Run original)
            throws Exception {
        var item=original.definition().authored().objectives().getFirst();
        var objective=new AuthoredDialogue.Objective("fur","Wolfsbeute",item.kind(),"GATHER:hare-ear#fur",WOLF,
                item.item(),item.itemType(),1,item.quantities(),item.itemName());
        var other=new AuthoredDialogue.Quest(UUID.randomUUID(),1,"Wolfsuche","",true,List.of(objective),0,0,List.of(),Map.of());
        var definition=Quests.definition(other,1);
        return game.database.transaction(c->{
            Quests.publish(c,definition);
            return Quests.acceptOffered(c,owner.hero().id(),definition,UUID.randomUUID());
        });
    }
}
