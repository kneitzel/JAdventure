package org.jadv.server.quest;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.Struct;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Progress;
import org.jadv.server.content.projection.AuthoredLootH2Test;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.content.release.WorldReleases;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Authenticated conversations with both bundled cooks, quest receipts and released dialogue editions. */
@Tag("JADV-178") @Tag("JADV-191")
public final class AuthoredCookH2Test {
    /** Active authored definition used by both protected service roles. */
    private static final String SOUP="quest:Kitchen/Soup";
    /** Checked human cook dialogue selected by the bundled release. */
    private static final String HUMAN_DIALOG="dialog:Humans/Cook";
    /** The ordinary public routes have their trigger aligned with the traversable road. */
    private static final Point HUMAN_APPROACH=new Point(125.0,63.5), HUMAN_GATE=new Point(126.9,63.5);
    /** The returned position before a trip back to the human village. */
    private static final Point ORC_APPROACH=new Point(2.6,63.5), ORC_GATE=new Point(.8,63.5);

    /** Isolates actual account data, content packages and their archive history. */
    @TempDir Path temp;

    /** Both cooks and two distinct level activations share one private run and recover its original receipt.
     * @throws Exception on an unavailable local service, game action or receipt */
    @Test
    void bothCooksShareOneRunAcrossTransfersAndRejectTheOldContact() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var path=temp.resolve("world");
        var installed=database(path,snapshot);
        Visitor saved;
        String receipt;
        Struct deliveryReceipt;
        UUID originalRun;
        try (var game=new GameFixture(installed,snapshot)) {
            var hunter=game.create("Lia","human");
            var scout=game.create("Miro","human");
            var humanLevel=game.level(hunter);
            var original=game.sessions.getWorlds().area(hunter.hero.id());
            var initial=game.menu(hunter);
            assertEquals("OFFER",text(initial.reply,"status"));
            assertNotNull(choice(initial.reply,"decline"));
            String quest=text(initial.reply,"quest");
            assertEquals(game.story,quest);
            String humanGreeting=text(initial.reply,"greeting");
            var declined=game.preview(hunter,initial,"decline");
            var declineReply=game.confirm(hunter,declined);
            assertFalse(text(declineReply,"message").isBlank());
            assertTrue(text(declineReply,"run").isEmpty());
            assertTrue(game.runs(hunter).isEmpty());
            var offeredAgain=game.menu(hunter);
            assertEquals("OFFER",text(offeredAgain.reply,"status"));
            assertEquals(quest,text(offeredAgain.reply,"quest"));
            var accepted=game.preview(hunter,offeredAgain,"accept");

            var unstarted=game.menu(scout);
            var oldOffer=game.preview(scout,unstarted,"accept");
            assertNotEquals(key(accepted.reply),key(oldOffer.reply));
            try (var calls=Executors.newVirtualThreadPerTaskExecutor()) {
                var together=new CountDownLatch(1);
                var first=calls.submit(()->{ together.await(); return game.confirm(hunter,accepted); });
                var duplicate=calls.submit(()->{ together.await(); return game.confirm(hunter,accepted); });
                together.countDown();
                first.get(10,TimeUnit.SECONDS); // The caller loses the first confirmation response.
                assertFalse(text(duplicate.get(10,TimeUnit.SECONDS),"run").isBlank());
            }
            var run=game.run(hunter);
            saved=hunter;
            receipt=key(accepted.reply);
            originalRun=run.id();
            assertEquals(1,game.runs(hunter).size());
            assertEquals(quest,run.definition().id());
            assertEquals(Quests.Status.ACTIVE,run.status());
            assertEquals(run.id().toString(),text(game.receipt(hunter,key(accepted.reply)),"run"));
            assertEquals("absent",text(game.receipt(scout,key(accepted.reply)),"state"));
            assertEquals(Quests.Status.ACTIVE,game.run(hunter).status());
            var activeHuman=game.assertStage(hunter,"ACTIVE",run.id());

            var oldStay=game.sessions.getWorlds().stay(scout.hero.id());
            game.cross(scout,false);
            var orcLevel=game.level(scout);
            assertNotEquals(humanLevel,orcLevel);
            assertNotEquals(oldStay,game.sessions.getWorlds().stay(scout.hero.id()));
            assertThrows(IllegalArgumentException.class,()->game.confirm(scout,oldOffer));
            var orcOffer=game.menu(scout);
            assertEquals("OFFER",text(orcOffer.reply,"status"));
            assertTrue(text(orcOffer.reply,"run").isEmpty());
            assertEquals(quest,text(orcOffer.reply,"quest"));
            assertNotEquals(humanGreeting,text(orcOffer.reply,"greeting"));
            assertTrue(game.runs(scout).isEmpty());

            game.cross(hunter,false);
            assertEquals(orcLevel,game.level(hunter));
            assertNotEquals(activeHuman,game.assertStage(hunter,"ACTIVE",run.id()));
            assertEquals(run.id().toString(),text(game.receipt(hunter,key(accepted.reply)),"run"));
            game.clock.advance(60_000);
            game.sessions.tick();
            assertFalse(game.sessions.getWorlds().owns(original));

            var itemState=game.inventory(hunter);
            game.objective(hunter,UUID.randomUUID(),Objectives.Kind.GATHER,"hare-ear",10);
            assertEquals(0,game.run(hunter).count("GATHER:hare-ear#ears"));
            // Fixture reservations isolate the dialogue stages while pickup uses the ordinary account endpoint.
            for (int pick=0;pick<4;pick++) game.pickupEars(hunter,run);
            var openFind=game.reserveEars(run,2);
            var activeBook=game.journal(hunter);
            var active=chapter(activeBook,run.id());
            assertTrue(text(active,"label").contains("8/10 · 2 offen"));
            assertTrue(text(active,"label").contains("75 EP · 10 Kupfer"));
            assertTrue(text(active,"label").contains("Koch in Erlenbrunn"));
            assertTrue(text(active,"label").contains("Koch in Lehmspeer"));
            assertEquals(8,index(rows(activeBook,"questItems").getFirst(),"units"));
            assertFalse(pinned(active));
            assertTrue(text(active,"pinLabel").contains("8/10"));
            assertEquals(8,game.held(run));
            assertEquals(2,game.pending(run));
            game.assertStage(hunter,"ACTIVE",run.id());

            var firstPin=chapter(game.pin(hunter,run.id(),true),run.id());
            assertTrue(pinned(firstPin));
            assertEquals(firstPin,chapter(game.pin(hunter,run.id(),true),run.id()));
            assertFalse(pinned(chapter(game.pin(hunter,run.id(),false),run.id())));
            assertEquals(firstPin,chapter(game.pin(hunter,run.id(),true),run.id()));
            assertEquals(text(active,"revision"),text(firstPin,"revision"));
            assertTrue(text(firstPin,"label").contains("8/10 · 2 offen"));
            assertTrue(game.storedPin(hunter,run.id()));

            var sibling=game.changeCharacter(hunter,"Nia","orc");
            assertNotEquals(hunter.hero.id(),sibling.hero.id());
            var siblingBook=game.journal(sibling);
            assertTrue(rows(siblingBook,"chapters").stream().noneMatch(row->text(row,"run").equals(run.id().toString())));
            assertFalse(siblingBook.containsFields("questItems"));
            assertFalse(rows(siblingBook,"chapters").stream().anyMatch(row->row.containsFields("pinned") && pinned(row)));
            var siblingOffer=game.menu(sibling);
            assertEquals("OFFER",text(siblingOffer.reply,"status"));
            assertTrue(text(siblingOffer.reply,"run").isEmpty());
            assertEquals("absent",text(game.receipt(sibling,receipt),"state"));
            assertEquals("Durchlauf nicht anheftbar.",assertThrows(IllegalArgumentException.class,
                    ()->game.pin(sibling,run.id(),true)).getMessage());

            game.sessions.logout(sibling.token);
            var resumed=game.connect(hunter);
            assertNotEquals(hunter.token,resumed.token);
            assertEquals(orcLevel,game.level(resumed));
            assertEquals(firstPin,game.chapter(resumed,run.id()));
            assertEquals(8,game.held(run));
            assertEquals(2,game.pending(run));
            assertTrue(game.collect(resumed,openFind,UUID.randomUUID().toString(),"collect"));
            game.clock.advance(501);
            assertEquals(Quests.Status.READY,game.run(resumed).status());
            var journal=game.journal(resumed);
            var held=rows(journal,"questItems").getFirst();
            assertEquals(run.id().toString(),text(held,"run"));
            assertEquals(10,index(held,"units"));
            var ready=chapter(journal,run.id());
            assertTrue(pinned(ready));
            assertTrue(text(ready,"label").contains("10/10"));
            assertTrue(text(ready,"pinLabel").contains("10/10"));
            assertTrue(text(ready,"label").contains("Bei einem Koch zurückmelden."));
            assertEquals(0,game.pending(run));
            assertEquals(itemState,game.inventory(resumed));
            var readyOrc=game.assertStage(resumed,"READY",run.id());

            game.cross(scout,true);
            assertEquals(humanLevel,game.level(scout));
            assertThrows(IllegalArgumentException.class,()->game.confirm(scout,oldOffer));
            var newOffer=game.menu(scout);
            assertNotEquals(oldOffer.incarnation,newOffer.incarnation);
            assertNotEquals(oldStay,game.sessions.getWorlds().stay(scout.hero.id()));
            assertTrue(game.runs(scout).isEmpty());

            game.cross(resumed,true);
            assertNotEquals(readyOrc,game.assertStage(resumed,"READY",run.id()));
            game.cross(resumed,false);
            assertEquals(orcLevel,game.level(resumed));
            var before=game.payment(resumed);
            var handover=game.preview(resumed,game.menu(resumed),"deliver");
            game.confirm(resumed,handover); // Only the persisted receipt survives the lost answer.
            deliveryReceipt=game.receipt(resumed,key(handover.reply));
            assertTerminal(deliveryReceipt,run.id(),"DONE");
            assertEquals(deliveryReceipt,game.confirm(resumed,handover));
            assertEquals(new Payment(before.level,before.xp+75,before.copper+10),game.payment(resumed));
            assertEquals(1,game.advancements(resumed));
            assertEquals(0,game.held(run));
            assertEquals(0,game.pending(run));
            assertEquals(itemState,game.inventory(resumed));
            assertEquals("absent",text(game.receipt(scout,key(handover.reply)),"state"));
            assertNoPin(game.chapter(resumed,run.id()));
            assertFalse(game.storedPin(resumed,run.id()));
            assertEquals("Durchlauf nicht anheftbar.",assertThrows(IllegalArgumentException.class,
                    ()->game.pin(resumed,run.id(),true)).getMessage());
            var doneOrc=game.assertStage(resumed,"DONE",run.id());
            game.cross(resumed,true);
            assertNotEquals(doneOrc,game.assertStage(resumed,"DONE",run.id()));
            assertEquals(new Payment(1,75,10),game.payment(resumed));
            assertNull(game.run(resumed));
            assertEquals(List.of(run.id()),game.runs(resumed).stream().map(Quests.Run::id).toList());
            assertTrue(game.runs(scout).isEmpty());
            System.out.println("AUTHORED_QUEST_JOURNAL held=8 pending=2 ready=10 return=cook pin=replayed/relogin sibling=offer-only done=clear");
        }
        try (var reopened=new GameFixture(database(path,null),snapshot)) {
            var owner=reopened.connect(saved);
            assertEquals(originalRun.toString(),text(reopened.receipt(owner,receipt),"run"));
            assertEquals(deliveryReceipt,reopened.receipt(owner,key(deliveryReceipt)));
            assertEquals(List.of(originalRun),reopened.runs(owner).stream().map(Quests.Run::id).toList());
            assertEquals(new Payment(1,75,10),reopened.payment(owner));
            assertEquals(1,reopened.advancements(owner));
            assertNoPin(reopened.chapter(owner,originalRun));
            reopened.assertStage(owner,"DONE",originalRun);
            // Model a later ledger write that the current live body has yet to observe.
            assertEquals(1,reopened.levelInFrame(owner));
            reopened.database.transaction(c->Progress.award(c,owner.hero.id(),UUID.randomUUID(),new Progress.Grant(25,Progress.DEFAULT,"",0)));
            assertEquals(new Payment(2,0,10),reopened.payment(owner));
            assertEquals(1,reopened.levelInFrame(owner));
            assertEquals(deliveryReceipt,reopened.receipt(owner,key(deliveryReceipt)));
            assertEquals(2,reopened.levelInFrame(owner));
            assertEquals(2,reopened.advancements(owner));
            System.out.println("AUTHORED_COOK_RUN offer/decline/active/ready/done cooks=both delivered=orc xp=75 copper=10 receipt=restored live-level=2");
        }
    }

    /** Abandon from the journal in either active state and make the next accepted run independent. */
    @Test
    void abandonAtFiveAndTenClearsOnlyThatRunAndAllowsAZeroStart() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var path=temp.resolve("world");
        Visitor saved;
        Struct abortFive;
        Struct abortTen;
        UUID restarted;
        try (var game=new GameFixture(database(path,snapshot),snapshot)) {
            var hunter=game.create("Lia","human");
            var scout=game.create("Miro","human");
            saved=hunter;
            var inventory=game.inventory(hunter);
            var before=game.payment(hunter);
            var original=game.accept(hunter);
            var unrelated=game.accept(scout);
            game.pickupEars(scout,unrelated,1);
            game.reserveEars(unrelated,2);
            game.pickupEars(hunter,original);
            game.pickupEars(hunter,original);
            var firstPickup=game.pickupEars(hunter,original,1);
            var oldHuman=game.reserveEars(original,2);
            game.cross(hunter,false);
            var oldOrc=game.reserveEars(original,1);
            assertEquals(5,game.held(original));
            assertEquals(3,game.pending(original));
            assertTrue(game.chapter(hunter,original.id()).getFieldsOrThrow("abandon").getBoolValue());
            assertTrue(pinned(chapter(game.pin(hunter,original.id(),true),original.id())));
            var expected=game.abandon(hunter,original.id(),"preview",null);
            assertEquals("ACTIVE",text(expected,"status"));
            assertEquals("preview",text(expected,"state"));
            assertEquals(Quests.Status.ACTIVE,game.run(hunter).status());
            assertEquals(5,game.held(original));
            assertEquals(3,game.pending(original));
            assertTrue(pinned(game.chapter(hunter,original.id())));
            game.abandon(hunter,original.id(),"confirm",key(expected));
            abortFive=game.abandon(hunter,original.id(),"receipt",key(expected));
            assertTerminal(abortFive,original.id(),"ABANDONED");
            assertEquals("absent",text(game.abandon(scout,original.id(),"receipt",key(expected)),"state"));
            assertEquals(0,game.held(original));
            assertEquals(0,game.pending(original));
            assertFalse(game.chapter(hunter,original.id()).containsFields("abandon"));
            assertNoPin(game.chapter(hunter,original.id()));
            assertFalse(game.storedPin(hunter,original.id()));

            var fresh=game.accept(hunter);
            assertNotEquals(original.id(),fresh.id());
            assertEquals(0,fresh.count("GATHER:hare-ear#ears"));
            assertEquals(0,game.held(fresh));
            assertFalse(pinned(game.chapter(hunter,fresh.id())));
            assertFalse(game.collect(hunter,oldHuman,UUID.randomUUID().toString(),"collect"));
            assertFalse(game.collect(hunter,oldOrc,UUID.randomUUID().toString(),"collect"));
            assertTrue(game.collect(hunter,firstPickup.find,firstPickup.request,"claimReceipt"));
            assertTrue(game.collect(hunter,firstPickup.find,firstPickup.request,"collect"));
            assertEquals(0,game.held(fresh));
            assertEquals(0,game.run(hunter).count("GATHER:hare-ear#ears"));
            assertEquals(abortFive,game.abandon(hunter,original.id(),"confirm",key(expected)));

            for (int pick=0;pick<5;pick++) game.pickupEars(hunter,fresh);
            assertEquals(Quests.Status.READY,game.run(hunter).status());
            assertEquals(10,game.held(fresh));
            // A delayed persisted find for a READY run reaches the same exhaustive cleanup.
            var delayed=game.reserveEars(fresh,2);
            assertEquals(2,game.pending(fresh));
            assertTrue(game.chapter(hunter,fresh.id()).getFieldsOrThrow("abandon").getBoolValue());
            var readyCancel=game.abandon(hunter,fresh.id(),"preview",null);
            assertEquals("READY",text(readyCancel,"status"));
            game.abandon(hunter,fresh.id(),"confirm",key(readyCancel));
            abortTen=game.abandon(hunter,fresh.id(),"receipt",key(readyCancel));
            assertTerminal(abortTen,fresh.id(),"ABANDONED");
            assertEquals(0,game.held(fresh));
            assertEquals(0,game.pending(fresh));
            assertFalse(game.collect(hunter,delayed,UUID.randomUUID().toString(),"collect"));
            assertEquals(1,game.held(unrelated));
            assertEquals(2,game.pending(unrelated));
            assertEquals(before,game.payment(hunter));
            assertEquals(0,game.advancements(hunter));
            assertEquals(inventory,game.inventory(hunter));

            game.cross(hunter,true);
            var again=game.accept(hunter);
            restarted=again.id();
            assertNotEquals(fresh.id(),restarted);
            assertEquals(0,again.count("GATHER:hare-ear#ears"));
            assertEquals(0,game.held(again));
            assertFalse(game.journal(hunter).containsFields("questItems"));
        }
        try (var reopened=new GameFixture(database(path,null),snapshot)) {
            var owner=reopened.connect(saved);
            for (var aborted:List.of(abortFive,abortTen)) {
                UUID run=UUID.fromString(text(aborted,"run"));
                assertEquals(aborted,reopened.abandon(owner,run,"receipt",key(aborted)));
                assertTrue(reopened.runs(owner).stream().anyMatch(row->row.id().equals(run) && row.status()==Quests.Status.ABANDONED));
            }
            assertEquals(restarted,reopened.run(owner).id());
            assertEquals(0,reopened.held(reopened.run(owner)));
            assertEquals(new Payment(1,0,0),reopened.payment(owner));
            System.out.println("AUTHORED_QUEST_ABANDON active=5 ready=10 old-find=refused old-receipt=idempotent restart=0 scope=private");
        }
    }

    /** Two valid choices contend for one persistent run, and the original winner is recoverable after a restart. */
    @Test
    void competingAbandonAndDeliverySettleExactlyOneTerminalReceipt() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var path=temp.resolve("world");
        Visitor saved;
        UUID runId;
        String abandonKey;
        String deliveryKey;
        Struct winner;
        Payment paid;
        try (var game=new GameFixture(database(path,snapshot),snapshot)) {
            var hunter=game.create("Lia","human");
            saved=hunter;
            var run=game.accept(hunter);
            runId=run.id();
            for (int pick=0;pick<5;pick++) game.pickupEars(hunter,run);
            var inventory=game.inventory(hunter);
            var before=game.payment(hunter);
            var handover=game.preview(hunter,game.menu(hunter),"deliver");
            deliveryKey=key(handover.reply);
            abandonKey=key(game.abandon(hunter,run.id(),"preview",null));
            assertEquals(Quests.Status.READY,game.run(hunter).status());
            assertEquals(10,game.held(run));
            assertEquals(before,game.payment(hunter));
            try (var calls=Executors.newVirtualThreadPerTaskExecutor()) {
                var start=new CountDownLatch(1);
                var deliver=calls.submit(()->{ start.await(); return tryTerminal(()->game.confirm(hunter,handover)); });
                var abandon=calls.submit(()->{ start.await(); return tryTerminal(()->game.abandon(hunter,run.id(),"confirm",abandonKey)); });
                start.countDown();
                String deliveryError=deliver.get(15,TimeUnit.SECONDS);
                String abandonError=abandon.get(15,TimeUnit.SECONDS);
                assertNotEquals(deliveryError.isEmpty(),abandonError.isEmpty());
                assertEquals("Durchlauf geändert.",deliveryError+abandonError);
            }
            // Both initial answers are discarded. Only one of the prepared request keys can have a durable receipt.
            var delivered=game.receipt(hunter,deliveryKey);
            var cancelled=game.abandon(hunter,run.id(),"receipt",abandonKey);
            boolean done=text(delivered,"state").equals("done");
            assertEquals(done?"absent":"done",text(cancelled,"state"));
            assertEquals(done?"done":"absent",text(delivered,"state"));
            winner=done?delivered:cancelled;
            assertTerminal(winner,run.id(),done?"DONE":"ABANDONED");
            assertEquals(done?delivered:cancelled,done?game.confirm(hunter,handover)
                    :game.abandon(hunter,run.id(),"confirm",abandonKey));
            assertEquals("Durchlauf geändert.",assertThrows(IllegalArgumentException.class,()->{
                if (done) game.abandon(hunter,run.id(),"confirm",abandonKey);
                else game.confirm(hunter,handover);
            }).getMessage());
            paid=done?new Payment(before.level,before.xp+75,before.copper+10):before;
            assertEquals(paid,game.payment(hunter));
            assertEquals(done?1:0,game.advancements(hunter));
            assertEquals(0,game.held(run));
            assertEquals(0,game.pending(run));
            assertEquals(inventory,game.inventory(hunter));
            assertNull(game.run(hunter));
            var finalized=game.runs(hunter).getFirst();
            assertEquals(text(winner,"status"),finalized.status().name());
            assertEquals(text(winner,"runRevision"),Long.toString(finalized.revision()));
        }
        try (var reopened=new GameFixture(database(path,null),snapshot)) {
            var owner=reopened.connect(saved);
            boolean done=text(winner,"status").equals("DONE");
            assertEquals(winner,done?reopened.receipt(owner,deliveryKey):reopened.abandon(owner,runId,"receipt",abandonKey));
            var previousLoser=done?reopened.abandon(owner,runId,"receipt",abandonKey):reopened.receipt(owner,deliveryKey);
            assertEquals("absent",text(previousLoser,"state"));
            assertEquals(paid,reopened.payment(owner));
            assertEquals(done?1:0,reopened.advancements(owner));
            System.out.printf("AUTHORED_QUEST_TERMINAL winner=%s receipts=1 xp=%d copper=%d restart=retained%n",
                    text(winner,"status"),paid.xp,paid.copper);
        }
    }

    private static String tryTerminal(Runnable confirm) {
        try { confirm.run(); return ""; }
        catch (IllegalArgumentException refused) { return refused.getMessage(); }
    }

    private static void assertTerminal(Struct response,UUID run,String status) {
        assertEquals("done",text(response,"state"));
        assertEquals(run.toString(),text(response,"run"));
        assertEquals(status,text(response,"status"));
        assertFalse(text(response,"message").isBlank());
    }

    private static Struct chapter(Struct book,UUID run) {
        return rows(book,"chapters").stream().filter(row->text(row,"run").equals(run.toString())).findFirst().orElseThrow();
    }

    private static boolean pinned(Struct row) { return row.getFieldsOrThrow("pinned").getBoolValue(); }

    private static void assertNoPin(Struct row) {
        assertFalse(row.containsFields("pinned"));
        assertFalse(row.containsFields("pinLabel"));
    }

    /** Activate a new local dialogue on its first new menu while a previously prepared visit keeps its original release.
     * @throws Exception if the checked release or its ordinary dialogue cannot be processed */
    @Test
    void newDialogueReleaseLeavesAnExistingConversationAndRunPinned() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var db=database(temp.resolve("world"),snapshot);
        try (var game=new GameFixture(db,snapshot)) {
            var oldVisitor=game.create("Ada","human");
            var newVisitor=game.create("Tia","human");
            var old=game.menu(oldVisitor);
            var earlier=game.preview(oldVisitor,old,"accept");
            String earlierDialogue=text(earlier.reply,"dialogueRevision");
            assertEquals(text(old.reply,"dialogueRevision"),earlierDialogue);
            var version=Long.parseLong(earlierDialogue)+1;
            var marker="Neue geprüfte Begrüßung dieser Küche";
            var candidate=changed(snapshot,WorldProject.Kind.DIALOGS,HUMAN_DIALOG,data->newGreeting(data,marker));
            long release=game.confirmRelease(candidate);
            assertEquals("WAITING",game.releaseStatus(release));
            assertEquals(snapshot.edition().fingerprint(),game.activeFingerprint());

            var later=game.menu(newVisitor);
            assertEquals("ACTIVE",game.releaseStatus(release));
            assertNotEquals(snapshot.edition().fingerprint(),game.activeFingerprint());
            assertEquals(version,game.activeDialogue(HUMAN_DIALOG).revision());
            assertEquals(Long.toString(version),text(later.reply,"dialogueRevision"));
            assertEquals(marker,text(later.reply,"greeting"));
            assertNotEquals(marker,text(old.reply,"greeting"));
            var settled=game.confirm(oldVisitor,earlier);
            assertEquals(earlierDialogue,text(settled,"dialogueRevision"));
            var older=game.run(oldVisitor);
            assertEquals(game.story,older.definition().id());
            assertEquals(text(earlier.reply,"questRevision"),Long.toString(older.definition().authored().revision()));
            assertEquals(older.id().toString(),text(game.receipt(oldVisitor,key(earlier.reply)),"run"));

            var freshContact=game.preview(newVisitor,later,"accept");
            var newer=game.confirm(newVisitor,freshContact);
            assertEquals(Long.toString(version),text(newer,"dialogueRevision"));
            assertEquals(game.story,text(newer,"quest"));
            var newRun=game.run(newVisitor);
            assertNotEquals(older.id(),newRun.id());
            assertNotEquals(older.definition().edition(),newRun.definition().edition());
            assertEquals(List.of(older.id()),game.runs(oldVisitor).stream().map(Quests.Run::id).toList());
            assertEquals(1,game.runs(newVisitor).size());
            var activeOld=game.menu(oldVisitor);
            assertEquals("ACTIVE",text(activeOld.reply,"status"));
            assertEquals(earlierDialogue,text(activeOld.reply,"dialogueRevision"));
            assertEquals(text(old.reply,"greeting"),text(activeOld.reply,"greeting"));
            var activeNew=game.menu(newVisitor);
            assertEquals("ACTIVE",text(activeNew.reply,"status"));
            assertEquals(Long.toString(version),text(activeNew.reply,"dialogueRevision"));
            System.out.println("AUTHORED_COOK_RELEASE status=waiting/active fresh="+version+" held="+earlierDialogue+" runs=one-per-owner");
        }
    }

    /** A release and a newly confirmed rollback leave each live quest on its accepted text, goals and rewards. */
    @Test @Tag("JADV-181") @Tag("JADV-200")
    void acceptedQuestSurvivesContentReleaseAndFreshRollback() throws Exception {
        var original=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        long firstRevision=original.edition().definitions().getFirst().revision();
        var db=database(temp.resolve("world"),original);
        try (var game=new GameFixture(db,original)) {
            var owner=game.create("Ada","human");
            var before=game.menu(owner);
            game.confirm(owner,game.preview(owner,before,"accept"));
            var oldRun=game.run(owner);
            var originalQuest=oldRun.definition().authored();
            assertEquals(10,originalQuest.objectives().getFirst().required());
            assertEquals(75,originalQuest.xp());
            assertEquals(10,originalQuest.copper());

            var changedGoal=changed(original,WorldProject.Kind.QUESTS,SOUP,fields->{
                ((ObjectNode)fields.path("name")).put("de","Ein neues Rezept");
                ((ObjectNode)fields.path("objectives").get(0)).put("required",7);
                ((ObjectNode)fields.path("reward")).put("xp",91).put("copper",14);
                return fields;
            });
            var withGreeting=changed(changedGoal,WorldProject.Kind.DIALOGS,HUMAN_DIALOG,
                    fields->newGreeting(fields,"Ein anderes Rezept ist bereit."));
            var candidate=ContentPackage.compose(WorldProject.fromDefinitions(withGreeting.edition().definitions()),
                    original.edition().fingerprint(),original,withGreeting);
            var publisher=game.accounts.create("editor-rollback",Passwords.token(),false,false,true);
            long offered=db.transaction(c->WorldReleases.confirm(c,publisher.id(),WorldReleases.preview(c,candidate)));
            assertTrue(db.transaction(WorldReleases::status).stream().anyMatch(row->row.release()==offered && row.status().equals("WAITING")));

            var newer=game.create("Tia","human");
            var changedMenu=game.menu(newer);
            assertEquals("Ein anderes Rezept ist bereit.",text(changedMenu.reply,"greeting"));
            game.confirm(newer,game.preview(newer,changedMenu,"accept"));
            var newRun=game.run(newer);
            var changedQuest=newRun.definition().authored();
            assertEquals("Ein neues Rezept",changedQuest.title());
            assertEquals(7,changedQuest.objectives().getFirst().required());
            assertEquals(91,changedQuest.xp());
            assertEquals(14,changedQuest.copper());
            assertEquals(originalQuest,game.run(owner).definition().authored());
            assertEquals(text(before.reply,"greeting"),text(game.menu(owner).reply,"greeting"));
            var current=db.transaction(WorldContentStore::load);
            long changedRevision=current.edition().definitions().getFirst().revision();

            var rollback=db.transaction(c->WorldReleases.rollback(c,firstRevision));
            assertEquals(current.edition().fingerprint(),game.activeFingerprint());
            long restored=db.transaction(c->WorldReleases.confirm(c,publisher.id(),rollback));
            assertNotEquals(offered,restored);
            var fresh=game.create("Ivi","human");
            var restoredMenu=game.menu(fresh);
            assertEquals(text(before.reply,"greeting"),text(restoredMenu.reply,"greeting"));
            var restoredHead=db.transaction(WorldContentStore::load);
            assertTrue(restoredHead.edition().definitions().getFirst().revision()>changedRevision);
            assertEquals(originalQuest,game.run(owner).definition().authored());
            assertEquals(changedQuest,game.run(newer).definition().authored());
            assertEquals("Ein anderes Rezept ist bereit.",text(game.menu(newer).reply,"greeting"));

            for (int i=0;i<5;i++) game.pickupEars(owner,oldRun,2);
            var payment=game.payment(owner);
            var handover=game.preview(owner,game.menu(owner),"deliver");
            var delivered=game.confirm(owner,handover);
            assertEquals("DONE",text(delivered,"status"));
            assertEquals(new Payment(payment.level,payment.xp+75,payment.copper+10),game.payment(owner));
            assertEquals(1,game.advancements(owner));
            assertEquals(delivered,game.confirm(owner,handover));
            System.out.println("AUTHORING_PINNED_QUEST text=original goals=10/7 reward=75+10 rollback=new-revision receipt=once");
        }
    }

    /** A checked ordinary action objective reaches READY through sealed event evidence with unchanged personal inventory.
     * @throws Exception if an ordinary account or its checked authored copy fails */
    @Test
    void authoredActionObjectiveUsesNoInventorySpace() throws Exception {
        var original=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var fixture=changed(original,WorldProject.Kind.QUESTS,SOUP,fields->{
            var objective=Game.JSON.createObjectNode().put("key","stir").put("kind","ACTION").put("required",1);
            objective.set("name",Game.JSON.createObjectNode().put("de","In der Küche helfen").put("en","Help the kitchen"));
            fields.putArray("objectives").add(objective);
            return fields;
        });
        var db=database(temp.resolve("world"),fixture);
        try (var game=new GameFixture(db,fixture)) {
            var visitor=game.create("Nia","orc");
            var menu=game.menu(visitor);
            game.confirm(visitor,game.preview(visitor,menu,"accept"));
            var run=game.run(visitor);
            assertEquals(Quests.Status.ACTIVE,run.status());
            var before=game.inventory(visitor);
            int slots=game.frame(visitor).inventory().size();
            var cause=UUID.randomUUID();
            game.objective(visitor,cause,Objectives.Kind.ACTION,"stir",1);
            game.objective(visitor,cause,Objectives.Kind.ACTION,"stir",1);
            var ready=game.run(visitor);
            assertEquals(Quests.Status.READY,ready.status());
            assertEquals(1,ready.count("ACTION:stir#stir"));
            assertEquals(before,game.inventory(visitor));
            assertEquals(slots,game.frame(visitor).inventory().size());
            game.assertStage(visitor,"READY",run.id());
            System.out.println("AUTHORED_COOK_PROGRESS action=stir count=1 slots=unchanged stage=ready");
        }
    }

    /** @param fields released local dialogue @param marker distinct localized greeting @return reauthored fields */
    private static ObjectNode newGreeting(ObjectNode fields,String marker) {
        var lines=(ObjectNode)fields.path("texts").path("de");
        lines.put("greeting",marker);
        return fields;
    }

    /** @param base current approved package @param kind authored category @param reference resolved definition reference
     * @param edit exact permitted local changes @return checked packaged successor
     * @throws IOException if the published contract is invalid */
    public static ContentPackage.Snapshot changed(ContentPackage.Snapshot base,WorldProject.Kind kind,String reference,
                                                   UnaryOperator<ObjectNode> edit) throws IOException {
        var project=WorldProject.fromDefinitions(base.edition().definitions());
        var previous=project.resolve(kind,reference).definition();
        var definitions=new ArrayList<>(project.definitions());
        long revision=previous.revision()+1;
        var data=edit.apply(previous.data().deepCopy()).put("revision",revision);
        definitions.removeIf(definition->definition.id().equals(previous.id()));
        definitions.add(new WorldProject.Definition(kind,previous.id(),revision,previous.path(),data));
        return ContentPackage.compose(WorldProject.fromDefinitions(definitions),base.edition().fingerprint(),base);
    }

    /** @param path disposable H2 path @param snapshot checked authored world @return initialized database
     * @throws Exception on schema, world or storage failure */
    private static Database database(Path path,ContentPackage.Snapshot snapshot) throws Exception {
        var db=new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2","JADV_ACCOUNT_LEVEL","jadventure",
                "JADV_IDLE_SECONDS","60","JADV_DB_PATH",path.toString()));
        db.migrate();
        if (snapshot!=null) {
            boolean initial=db.transaction(c->WorldContentStore.initialize(c,snapshot));
            assertTrue(initial);
        }
        return db;
    }

    /** @param reply personal offer or preview @return opaque original key */
    private static String key(Struct reply) { return text(reply,"key"); }

    /** @param reply scoped decision @param id known action @return advertised row, if present */
    private static Struct choice(Struct reply,String id) {
        return rows(reply,"rows").stream().filter(row->text(row,"id").equals(id)).findFirst().orElse(null);
    }

    /** @param hero verified ordinary character @param login disposable login @param password disposable password
     * @param token authenticated ordinary session key */
    private record Visitor(Hero hero,String login,String password,String token) {}

    /** @param incarnation actual local speaker @param reference personally identified actor reference @param reply observed menu */
    private record Contact(UUID incarnation,String reference,Struct reply) {}

    private record Payment(int level,long xp,long copper) {}

    private record Pickup(QuestLoot.Find find,String request) {}

    /** Ordinary authenticated account boundary with manually controlled real server turns. */
    private static final class GameFixture implements AutoCloseable {
        final Database database;
        final Accounts accounts;
        final Sessions sessions;
        final VisitClock clock=new VisitClock(600000);
        final String story;

        /** @param database disposable H2 store @param snapshot approved initial edition
         * @throws IOException if the packaged quest reference is not available */
        GameFixture(Database database,ContentPackage.Snapshot snapshot) throws IOException {
            this.database=database;
            var project=WorldProject.fromDefinitions(snapshot.edition().definitions());
            story=project.resolve(WorldProject.Kind.QUESTS,SOUP).definition().id().toString();
            database.retain();
            accounts=new Accounts(database);
            sessions=new Sessions(accounts,clock);
            sessions.getWorlds().populationSeed(753173L);
            sessions.getWorlds().restartAuthored();
            sessions.getWorlds().start(null);
        }

        /** @param name displayed character @param race playable race @return verified ordinary visitor */
        Visitor create(String name,String race) {
            var login="cooks-"+name.toLowerCase(Locale.ROOT);
            var password=Passwords.token();
            accounts.create(login,password,false,false,false);
            var token=sessions.login(login,password,false).token();
            var hero=sessions.roster(token,"create",Roster.command(name,race,null).choose("mage")).heroes().getFirst();
            assertEquals(hero.id(),sessions.roster(token,"enter",Roster.command("","",hero.id())).selected());
            assertFalse(sessions.privileged(token));
            return new Visitor(hero,login,password,token);
        }

        /** @param saved account from a stopped service @return same ordinary character under a new session */
        Visitor connect(Visitor saved) {
            var token=sessions.login(saved.login,saved.password,false).token();
            assertEquals(saved.hero.id(),sessions.roster(token,"enter",Roster.command("","",saved.hero.id())).selected());
            return new Visitor(saved.hero,saved.login,saved.password,token);
        }

        Visitor changeCharacter(Visitor owner,String name,String race) {
            sessions.roster(owner.token,"leave",Roster.command("","",owner.hero.id()));
            var roster=sessions.roster(owner.token,"create",Roster.command(name,race,null).choose("mage"));
            assertTrue(roster.heroes().stream().anyMatch(hero->hero.id().equals(owner.hero.id())));
            var hero=roster.heroes().stream().filter(row->row.name().equals(name)).findFirst().orElseThrow();
            assertEquals(hero.id(),sessions.roster(owner.token,"enter",Roster.command("","",hero.id())).selected());
            return new Visitor(hero,owner.login,owner.password,owner.token);
        }

        /** @param visitor ordinary visitor @return same server's current public area */
        Party party(Visitor visitor) { return sessions.getWorlds().party(visitor.hero.id()); }

        /** @param visitor ordinary visitor @return ordinary current public route */
        String level(Visitor visitor) { return sessions.getWorlds().location(visitor.hero.id()).level(); }

        /** @param visitor ordinary visitor @return wire-delivered current owned frame
         * @throws IOException if the ordinary frame cannot be decoded */
        Frame frame(Visitor visitor) throws IOException { return frame(visitor,null); }

        int levelInFrame(Visitor owner) throws IOException {
            return frame(owner).actors().stream().filter(actor->actor.observation()==0).findFirst().orElseThrow().inspection().level();
        }

        /** @param visitor ordinary visitor @param order ordinary gameplay intent, absent for just a frame
         * @return personally authorized packet view @throws IOException on invalid wire data */
        Frame frame(Visitor visitor,Command order) throws IOException {
            var packet=AccountPacket.command(1,order==null?"frame":"play","","","","")
                    .withPlay(Play.request(order,0));
            var response=sessions.play(visitor.token,packet,new Updates());
            var view=new Updates().apply(AccountPacket.decode(packet.withPlay(response).encode(),true).play());
            assertNotNull(view);
            return view;
        }

        /** @param visitor active ordinary viewer @return the actual local authored cook */
        Population.Resident cook(Visitor visitor) {
            return party(visitor).inhabitants().stream().filter(npc->npc.role().equals("COOK")).findFirst().orElseThrow();
        }

        /** @param visitor ordinary character @param npc actual fixed placement @return identified ordinary contact
         * @throws IOException on an unavailable account packet */
        Actor observedCook(Visitor visitor,Population.Resident npc) throws IOException {
            return frame(visitor).actors().stream().filter(row->row.serviceRole()==Actor.ServiceRole.COOK && row.reference()>0
                    && Math.hypot(npc.position().x()-row.x(),npc.position().y()-row.y())<.2).findFirst().orElseThrow();
        }

        /** @param visitor ordinary character @return fresh local conversation and exact authenticated contact
         * @throws IOException if the normal account frame cannot be read */
        Contact menu(Visitor visitor) throws IOException {
            var npc=cook(visitor);
            var home=npc.position();
            var offsets=List.of(new Point(-1.1,0),new Point(0,-1.1),new Point(1.1,0),new Point(0,1.1));
            for (var offset:offsets) {
                try {
                    teleport(visitor,new Point(home.x()+offset.x(),home.y()+offset.y()));
                } catch (IllegalArgumentException refused) { continue; }
                var actor=observedCook(visitor,npc);
                var reference=Long.toString(actor.reference());
                var reply=request(visitor,data("action","cook","mode","menu","reference",reference));
                assertFalse(text(reply,"greeting").isBlank());
                var expected=switch (text(reply,"status")) {
                    case "OFFER" -> Actor.QuestHint.OFFER;
                    case "ACTIVE" -> Actor.QuestHint.ACTIVE;
                    case "READY" -> Actor.QuestHint.READY;
                    case "DONE" -> null;
                    default -> throw new AssertionError("Unknown local quest state");
                };
                assertEquals(expected,actor.questHint());
                return new Contact(npc.incarnation(),reference,reply);
            }
            throw new AssertionError("No valid standing point next to the authored cook");
        }

        /** @param visitor ordinary menu owner @param menu exact offer @param id verified option @return prepared decision */
        Contact preview(Visitor visitor,Contact menu,String id) {
            assertNotNull(choice(menu.reply,id));
            var response=request(visitor,data("action","cook","mode","preview","reference",menu.reference,"key",key(menu.reply),"id",id));
            return new Contact(menu.incarnation,menu.reference,response);
        }

        /** @param visitor ordinary decision owner @param preview exact prepared order @return confirmed response */
        Struct confirm(Visitor visitor,Contact preview) {
            return request(visitor,data("action","cook","mode","confirm","reference",preview.reference,"key",key(preview.reply)));
        }

        /** @param visitor ordinary decision owner @param key exact original order @return durable response */
        Struct receipt(Visitor visitor,String key) { return request(visitor,data("action","cook","mode","receipt","key",key)); }

        Struct abandon(Visitor owner,UUID run,String mode,String key) {
            var input=data("action","quest","mode",mode,"run",run.toString());
            if (key!=null) input=input.toBuilder().putAllFields(data("key",key).getFieldsMap()).build();
            return request(owner,input);
        }

        Struct journal(Visitor owner) { return request(owner,data("action","journal")); }

        boolean storedPin(Visitor owner,UUID run) throws Exception {
            return database.transaction(c->{
                try (var query=c.prepareStatement("SELECT pinned FROM game_world.quest WHERE id=? AND hero_id=?")) {
                    query.setObject(1,run);
                    query.setObject(2,owner.hero.id());
                    try (var rows=query.executeQuery()) {
                        assertTrue(rows.next());
                        return rows.getBoolean(1);
                    }
                }
            });
        }

        Struct pin(Visitor owner,UUID run,boolean value) {
            return request(owner,data("action","journal","mode","pin","page",0,"key",run.toString(),"pinned",value));
        }

        Struct chapter(Visitor owner,UUID run) { return AuthoredCookH2Test.chapter(journal(owner),run); }

        /** @param visitor ordinary user @param input accepted personal tool command @return server choice reply */
        private Struct request(Visitor visitor,Struct input) { return sessions.belongings(visitor.token,input); }

        /** @param visitor original character @param state expected same-run stage @param run original accepted identity
         * @return the local text at this stage @throws IOException if the local cook cannot be observed */
        String assertStage(Visitor visitor,String state,UUID run) throws IOException {
            var contact=menu(visitor);
            assertEquals(state,text(contact.reply,"status"));
            assertEquals(story,text(contact.reply,"quest"));
            if (!state.equals("DONE") || !text(contact.reply,"run").isEmpty())
                assertEquals(run.toString(),text(contact.reply,"run"));
            var local=text(contact.reply,"message");
            assertFalse(local.isBlank());
            assertNull(choice(contact.reply,"accept"));
            if (state.equals("READY")) assertEquals(List.of("deliver"),rows(contact.reply,"rows").stream().map(row->text(row,"id")).toList());
            else assertNull(choice(contact.reply,"deliver"));
            if (state.equals("DONE")) assertThrows(IllegalArgumentException.class,()->request(visitor,
                    data("action","cook","mode","preview","reference",contact.reference,"key",key(contact.reply),"id","deliver")));
            return local;
        }

        /** @param visitor actual traveller @param toHuman travel west if true, east otherwise
         * @throws IOException if ordinary movement or transfer cannot be published */
        void cross(Visitor visitor,boolean toHuman) throws IOException {
            var origin=sessions.getWorlds().stay(visitor.hero.id());
            var before=level(visitor);
            teleport(visitor,toHuman?ORC_APPROACH:HUMAN_APPROACH);
            var gate=toHuman?ORC_GATE:HUMAN_GATE;
            frame(visitor,new Command("move",UUID.randomUUID().toString(),"",gate.x(),gate.y()));
            for (int step=0;step<30 && before.equals(level(visitor));step++) {
                clock.advance(Party.STEP_MILLIS);
                sessions.tick();
            }
            assertNotEquals(before,level(visitor),"The ordinary account must have crossed the actual road threshold");
            assertNotEquals(origin,sessions.getWorlds().stay(visitor.hero.id()));
            var arrived=sessions.relocationDetail(visitor.token);
            assertEquals(level(visitor),arrived.roster().level());
            frame(visitor);
            sessions.arrivalReady(visitor.token);
        }

        /** @param visitor current account @param point fixture position admitted using the actual terrain and body */
        void teleport(Visitor visitor,Point point) {
            party(visitor).intervene("teleport",visitor.hero.id().toString(),point,"",change->{});
        }

        /** @param owner verified character @return current confirmed personal run or null
         * @throws Exception on an unavailable ledger */
        Quests.Run run(Visitor owner) throws Exception { return database.transaction(c->Quests.open(c,owner.hero.id(),story)); }

        Quests.Run accept(Visitor owner) throws Exception {
            var answer=confirm(owner,preview(owner,menu(owner),"accept"));
            var run=run(owner);
            assertEquals(run.id().toString(),text(answer,"run"));
            return run;
        }

        Payment payment(Visitor owner) throws Exception {
            return database.transaction(c->{
                var hero=owner.hero.id();
                var progress=Progress.read(c,hero);
                return new Payment(progress.level(),progress.rest(),Rewards.money(c,hero,0));
            });
        }

        int advancements(Visitor owner) throws Exception {
            return database.transaction(c->{
                try (var query=c.prepareStatement("SELECT COUNT(*) FROM game_world.advancement WHERE hero_id=?")) {
                    query.setObject(1,owner.hero.id());
                    try (var rows=query.executeQuery()) {
                        assertTrue(rows.next());
                        return rows.getInt(1);
                    }
                }
            });
        }

        /** @param owner verified character @return history scoped to the shared authored quest
         * @throws Exception on an unavailable ledger */
        List<Quests.Run> runs(Visitor owner) throws Exception {
            return database.transaction(c->Quests.history(c,owner.hero.id())).stream()
                    .filter(run->run.definition().id().equals(story)).toList();
        }

        /** @param owner trusted fixture participant @param cause exact confirmed event @param kind valid event type
         * @param target original objective key @param amount actual fixture progress
         * @throws Exception on unavailable durable objectives */
        void objective(Visitor owner,UUID cause,Objectives.Kind kind,String target,int amount) throws Exception {
            database.transaction(c->{
                Objectives.apply(c,Set.of(owner.hero.id()),new Objectives.Event(cause,kind,target,amount,clock.millis()));
                return null;
            });
            clock.advance(501);
        }

        void pickupEars(Visitor owner,Quests.Run run) throws Exception { pickupEars(owner,run,2); }

        Pickup pickupEars(Visitor owner,Quests.Run run,int units) throws Exception {
            var find=reserveEars(run,units);
            var request=UUID.randomUUID().toString();
            assertTrue(collect(owner,find,request,"collect"));
            clock.advance(501);
            return new Pickup(find,request);
        }

        QuestLoot.Find reserveEars(Quests.Run run,int units) throws Exception {
            return database.transaction(c->AuthoredLootH2Test.reserveQuestFixture(c,run,"ears",units,clock.millis()));
        }

        boolean collect(Visitor owner,QuestLoot.Find find,String key,String action) {
            return request(owner,data("action",action,"item",find.id().toString(),"request",key,"attempt",find.attempt().toString()))
                    .getFieldsOrThrow("confirmed").getBoolValue();
        }

        long pending(Quests.Run run) throws Exception { return database.transaction(c->QuestLoot.pending(c,run.id(),"ears")); }

        int held(Quests.Run run) throws Exception { return database.transaction(c->QuestLoot.units(c,run.id(),"ears")); }

        /** @param owner verified character @return exact ordinary pieces, independent of the client cache */
        Map<String,ItemInstance> inventory(Visitor owner) {
            return accounts.getPossessions().load().pieces().entrySet().stream()
                    .filter(item->item.getValue().owner()!=null && item.getValue().owner().equals(owner.hero.id().toString()))
                    .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,Map.Entry::getValue));
        }

        /** @param candidate checked updated package @return confirmed release ordinal
         * @throws Exception on a staging or authorization failure */
        long confirmRelease(ContentPackage.Snapshot candidate) throws Exception {
            var publisher=accounts.create("quest-author",Passwords.token(),false,false,true);
            return database.transaction(c->WorldReleases.confirm(c,publisher.id(),WorldReleases.preview(c,candidate)));
        }

        /** @param release confirmed release ordinal @return active or waiting state
         * @throws Exception on a stale activation ledger */
        String releaseStatus(long release) throws Exception {
            return database.transaction(WorldReleases::status).stream().filter(row->row.release()==release)
                    .findFirst().orElseThrow().status();
        }

        /** @return fingerprint the actual session package now uses @throws Exception on an unavailable store */
        String activeFingerprint() throws Exception {
            return database.transaction(WorldContentStore::load).edition().fingerprint();
        }

        /** @param reference activated dialogue definition @return exact active persisted revision
         * @throws Exception on an unavailable store or malformed package */
        WorldProject.Definition activeDialogue(String reference) throws Exception {
            var snapshot=database.transaction(WorldContentStore::load);
            return WorldProject.fromDefinitions(snapshot.edition().definitions()).resolve(WorldProject.Kind.DIALOGS,reference).definition();
        }

        @Override public void close() {
            try {
                sessions.stop();
            } finally { database.release(); }
        }
    }
}
