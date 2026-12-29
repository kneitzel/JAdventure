package org.jadv.server.quest;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.Struct;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.WorldDocuments;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.simulation.facade.Party;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.VisitClock;
import org.jadv.server.character.Progress;
import org.jadv.server.content.projection.AuthoredLootH2Test;
import org.jadv.server.reward.Rewards;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs one edited two-objective quest with real authored defeat, pickup, delivery and abandonment. */
@Tag("JADV-178")
@Tag("JADV-191")
@Tag("JADV-200")
final class QuestEditorH2Test {
    /** Original quest offered in both settlements. */
    private static final UUID SOUP=UUID.fromString("a1180000-0000-4000-8000-000000000032");
    /** Existing objective identifier. */
    private static final String EARS="ears";
    /** Additional objective in the disposable test edition. */
    private static final String TEETH="teeth";
    /** Package, editable tree and database stay inside this temporary directory. */
    @TempDir Path temp;

    /** Make the JUnit constructor available. */
    QuestEditorH2Test() {}

    /** Different sources and target keys survive independent pickup, terminal payment and exact-run cleanup.
     * @throws Exception on an unsuccessful authoring, combat, account or storage operation */
    @Test
    void editedTwoGoalSoupKeepsOtherFindsAndHasOneTerminalOutcome() throws Exception {
        var original=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var packagePath=temp.resolve("bundle");
        var documents=WorldDocuments.fromPackage(packagePath,temp.resolve("source"),Map.of());
        var toothId=documents.add(WorldProject.Kind.ITEMS,"Items/Quest/WolfTooth.json",
                (ObjectNode)Game.JSON.readTree("""
                        {"name":{"de":"Wolfszahn","en":"Wolf tooth"},"type":"wolf-tooth",
                         "sellCopper":0,"weight":0,"tradable":false,"stackBy":"RUN"}
                        """));
        var baseline=documents.quest(SOUP).orElseThrow();
        assertTrue(baseline.applicable(),baseline.problems()::toString);
        var human=baseline.contacts().getFirst().dialogue();
        var orc=baseline.contacts().getLast().dialogue();
        var quest=documents.document(SOUP).orElseThrow().data();
        var ear=(ObjectNode)quest.at("/objectives/0");
        ear.put("required",2);
        var tooth=ear.deepCopy().put("key",TEETH).put("source","npc:Settlements/Wolf").put("item","item:Quest/WolfTooth");
        tooth.putObject("name").put("de","Zwei Wolfszähne sammeln").put("en","Collect two wolf teeth");
        tooth.putArray("quantities").addObject().put("chanceBp",10_000).put("count",1);
        quest.withArray("/objectives").add(tooth);
        var humanDialog=documents.document(human).orElseThrow().data();
        humanDialog.withObject("/texts/de").put("offer","Für diesen Versuch brauche ich Ohren und Zähne.");
        var orcDialog=documents.document(orc).orElseThrow().data();
        orcDialog.withObject("/texts/de").put("done","Der Versuch am Orkherd ist fertig.");
        var preview=documents.previewQuest(SOUP,Map.of(SOUP,quest,human,humanDialog,orc,orcDialog));
        assertTrue(preview.applicable(),preview.problems()::toString);
        assertEquals(toothId,preview.objectives().getLast().itemId());
        var wolfSource=preview.objectives().getLast().sourceId();
        var hareSource=preview.objectives().getFirst().sourceId();
        assertNotNull(wolfSource);
        assertNotNull(hareSource);
        assertNotEquals(wolfSource,hareSource);
        assertTrue(documents.applyQuest(preview));
        documents.save();
        ContentPackage.export(documents.root(),temp.resolve("edited"),null,Set.of(),Map.of());
        var edition=ContentPackage.snapshot(temp.resolve("edited"),Map.of());
        assertEquals(1,original.edition().definitions().stream().filter(entry->entry.kind()==WorldProject.Kind.QUESTS).count());
        assertEquals(1,edition.edition().definitions().stream().filter(entry->entry.kind()==WorldProject.Kind.QUESTS).count());
        assertEquals(10,original.edition().definitions().stream().filter(entry->entry.id().equals(SOUP)).findFirst()
                .orElseThrow().data().at("/objectives/0/required").intValue());

        var path=temp.resolve("world");
        var clock=new VisitClock(600000);
        AuthoredLootH2Test.Player finisher;
        AuthoredLootH2Test.Player abandoner;
        UUID completed;
        UUID restarted;
        Progress.State awarded;
        long paid;
        try (var game=new AuthoredLootH2Test.World(AuthoredLootH2Test.database(path,edition),clock)) {
            finisher=game.create("Mara","mage");
            abandoner=game.create("Nia","mage","orc");
            String humanReference=game.service(finisher,"COOK");
            assertTrue(text(cook(game,finisher,humanReference,"menu","",""),"message").contains("Ohren und Zähne"));
            var run=game.acceptSoup(finisher);
            var other=game.acceptSoup(abandoner);
            assertEquals(2,run.definition().authored().objectives().size());
            assertEquals(wolfSource,run.definition().authored().objectives().getLast().source());

            var firstTooth=hunt(game,finisher,"WOLF",wolfSource,TEETH,0);
            pickup(game,finisher,firstTooth);
            var pendingTooth=hunt(game,finisher,"WOLF",wolfSource,TEETH,0);
            var firstEar=hunt(game,finisher,"HARE",hareSource,EARS,7500);
            var pendingEar=hunt(game,finisher,"HARE",hareSource,EARS,7500);

            var foreignTooth=hunt(game,abandoner,"WOLF",wolfSource,TEETH,0);
            var foreignEar=hunt(game,abandoner,"HARE",hareSource,EARS,7500);
            pickup(game,abandoner,foreignEar);

            pickup(game,finisher,firstEar);
            assertEquals(2,game.questUnits(run.id(),EARS));
            assertEquals(0,game.questPending(run.id(),EARS));
            assertFalse(game.questClaimIds(finisher).contains(pendingEar.id()));
            assertEquals(1,game.questUnits(run.id(),TEETH));
            assertEquals(1,game.questPending(run.id(),TEETH));
            assertTrue(game.questClaimIds(finisher).contains(pendingTooth.id()));
            assertEquals(Quests.Status.ACTIVE,game.soup(finisher).status());
            humanReference=game.service(finisher,"COOK");
            var active=cook(game,finisher,humanReference,"menu","","");
            assertEquals("ACTIVE",text(active,"status"));
            assertTrue(active.getFieldsOrThrow("rows").getListValue().getValuesList().isEmpty());

            assertEquals(other.id(),game.abandonQuest(abandoner,other));
            assertEquals(0,game.questUnits(other.id(),EARS));
            assertEquals(0,game.questUnits(other.id(),TEETH));
            assertEquals(0,game.questPending(other.id(),TEETH));
            assertFalse(game.questClaimIds(abandoner).contains(foreignTooth.id()));
            assertTrue(game.questClaimIds(finisher).contains(pendingTooth.id()));
            var renewed=game.acceptSoup(abandoner);
            restarted=renewed.id();
            assertNotEquals(other.id(),restarted);
            assertEquals(0,game.questUnits(restarted,EARS));
            assertEquals(0,game.questUnits(restarted,TEETH));

            pickup(game,finisher,pendingTooth);
            assertEquals(Quests.Status.READY,game.soup(finisher).status());
            game.takePublicRoadToOrcs(finisher);
            var receiver=game.service(finisher,"COOK");
            var ready=cook(game,finisher,receiver,"menu","","");
            assertEquals("READY",text(ready,"status"));
            var delivery=cook(game,finisher,receiver,"preview","deliver",text(ready,"key"));
            var before=progress(game,finisher);
            var copper=coins(game,finisher);
            var receipt=cook(game,finisher,receiver,"confirm","",text(delivery,"key"));
            assertEquals("DONE",text(receipt,"status"));
            assertTrue(text(receipt,"message").contains("Versuch am Orkherd"));
            assertEquals(run.id().toString(),text(receipt,"run"));
            completed=run.id();
            assertEquals(0,game.questUnits(completed,EARS));
            assertEquals(0,game.questUnits(completed,TEETH));
            assertEquals(0,game.questPending(completed,TEETH));
            awarded=progress(game,finisher);
            paid=coins(game,finisher);
            assertEquals(before.advance(75,Progress.DEFAULT),awarded);
            assertEquals(copper+10,paid);
            assertEquals(receipt,cook(game,finisher,"","receipt","",text(delivery,"key")));
            assertEquals(paid,coins(game,finisher));
        }

        try (var reopened=new AuthoredLootH2Test.World(AuthoredLootH2Test.database(path,null),clock)) {
            var finisherAgain=reopened.connect(finisher);
            var abandonerAgain=reopened.connect(abandoner);
            assertEquals(awarded,progress(reopened,finisherAgain));
            assertEquals(paid,coins(reopened,finisherAgain));
            assertNull(reopened.soup(finisherAgain));
            assertEquals(completed,reopened.database.<Quests.Run>transaction(c->
                    Quests.completedRun(c,finisherAgain.hero().id(),SOUP.toString())).id());
            assertEquals(restarted,reopened.soup(abandonerAgain).id());
        }
    }

    /** @param game disposable server @param player real visitor @param role wildlife role @param source expected blueprint
     * @param key expected independent target @param mark controlled independent quest quantity draw
     * @return the ordinary victory's persisted private quest find @throws Exception on attack or reward failure */
    private static QuestLoot.Find hunt(AuthoredLootH2Test.World game,AuthoredLootH2Test.Player player,String role,
                                       UUID source,String key,int mark) throws Exception {
        game.rest(player,110);
        game.sessions.tick();
        var npc=game.party(player).inhabitants().stream().filter(body->body.role().equals(role) && body.alive())
                .findFirst().orElseThrow();
        assertEquals(source,npc.blueprint());
        game.landNear(player,npc.position());
        var animal=AnimalAppearance.valueOf(role);
        var seen=game.frame(player,null).actors().stream().filter(actor->actor.animal()==animal && actor.harmfulTarget()
                && Math.hypot(actor.x()-npc.position().x(),actor.y()-npc.position().y())<.05).findFirst().orElseThrow();
        decisiveRelease(game.party(player),npc.incarnation(),game.clock.millis());
        var draw=new AuthoredLootH2Test.Marks(mark);
        game.accounts.getRewards().questDraws(attempt->draw);
        var captured=game.observeVictory(player);
        game.strike(player,new AuthoredLootH2Test.Target(npc.incarnation(),seen));
        var victory=captured.get();
        assertNotNull(victory);
        assertEquals(List.of(10_000),draw.bounds);
        var shares=game.prior(victory.attempt()).result().shares();
        assertEquals(1,shares.size());
        var finds=shares.getFirst().questFinds();
        assertEquals(1,finds.size());
        var found=finds.getFirst();
        assertEquals(key,found.objective());
        assertEquals(player.hero().id(),found.hero());
        assertEquals(victory.attempt(),found.attempt());
        return found;
    }

    /** @param party actual game area @param identity selected approved NPC incarnation @param now ledger time
     * @throws Exception if the deterministic fixture cannot set decisive life and rolls */
    private static void decisiveRelease(Party party,UUID identity,long now) throws Exception {
        for (Object body:(List<?>)field(Party.class,"residents").get(party)) {
            var method=body.getClass().getDeclaredMethod("snapshot");
            method.setAccessible(true);
            var status=(Population.Resident)method.invoke(body);
            if (!status.incarnation().equals(identity)) continue;
            var book=(Abilities)field(Class.forName("de.jadventure.world.combat.Body"),"book").get(body);
            book.adjust("Leben",1-book.amount("Leben"),now);
            field(body.getClass(),"wanderAt").setLong(body,party.step()+120);
            field(Party.class,"rolls").set(party,new Random(1) {
                @Override public int nextInt(int bound) { return bound-1; }
            });
            return;
        }
        throw new AssertionError("Selected authored resident disappeared.");
    }

    /** @param owner test fixture class @param name state used solely to control fixture combat @return accessible field
     * @throws ReflectiveOperationException if the fixture no longer applies */
    private static Field field(Class<?> owner,String name) throws ReflectiveOperationException {
        var property=owner.getDeclaredField(name);
        property.setAccessible(true);
        return property;
    }

    /** @param game ordinary session @param player permitted owner @param claim persisted private find */
    private static void pickup(AuthoredLootH2Test.World game,AuthoredLootH2Test.Player player,QuestLoot.Find claim) {
        var result=game.collect(player,claim.id().toString(),UUID.randomUUID().toString(),claim.attempt());
        assertTrue(result.getFieldsOrThrow("confirmed").getBoolValue());
    }

    /** @param game isolated server @param player authorized visitor @param reference fresh local observation
     * @param mode conversation stage @param id selected option @param key original ticket @return private response */
    private static Struct cook(AuthoredLootH2Test.World game,AuthoredLootH2Test.Player player,String reference,
                               String mode,String id,String key) {
        return game.sessions.belongings(player.token(),data("action","cook","mode",mode,"reference",reference,"id",id,"key",key));
    }

    /** @param game isolated ledger @param player owning character @return checked progress
     * @throws Exception on unavailable state */
    private static Progress.State progress(AuthoredLootH2Test.World game,AuthoredLootH2Test.Player player) throws Exception {
        return game.database.transaction(c->Progress.read(c,player.hero().id()));
    }

    /** @param game isolated ledger @param player owning character @return confirmed coin balance
     * @throws Exception on unavailable state */
    private static long coins(AuthoredLootH2Test.World game,AuthoredLootH2Test.Player player) throws Exception {
        return game.database.transaction(c->Rewards.money(c,player.hero().id(),0));
    }
}
