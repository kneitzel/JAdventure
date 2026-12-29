package org.jadv.server.content.projection;

import com.google.protobuf.Struct;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.combat.model.Revival;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear.Profession;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Progress;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.quest.AuthoredCookH2Test;
import org.jadv.server.quest.QuestLoot;
import org.jadv.server.quest.Quests;
import org.jadv.server.reward.Rewards;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.trade.Buyback;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Authored animal victories, private corpse observations and durable collection in a real account world. */
@Tag("JADV-176") @Tag("JADV-193") @Tag("JADV-197")
public final class AuthoredLootH2Test {
    private static final UUID SOUP=UUID.fromString("a1180000-0000-4000-8000-000000000032");
    private static final String EARS="ears";
    /** Approved sample H2 realm and frozen package live only in this test directory. */
    @TempDir Path temp;

    /** Five personal quest ledgers keep their own progress and original receipts through disconnection and restart. */
    @Test @Tag("JADV-192") @Tag("JADV-178")
    void groupQuestKeepsSevenPersonalEarsThroughCompletionAbandonAndReconnect() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var path=temp.resolve("world");
        var clock=new VisitClock(600000);
        List<Player> owners;
        Map<UUID,Quests.Run> runs=new LinkedHashMap<>();
        Participation.Victory victory;
        Rewards.Result original;
        Collect lost;
        UUID abandoned;
        var amounts=List.of(2,1,1,2,1);
        var before=List.of(8,2,4,0,9);
        var after=List.of(10,3,5,2,10);
        var ordinary=new Marks(330000,9999,330000,9999,330000,9999,330000,9999,330000,9999);
        var ears=new Marks(7500,7499,7499,7500,7499);
        try (var game=new World(database(path,snapshot),clock)) {
            var hunter=game.create("Ada","mage");
            var circle=List.of(hunter,game.create("Bela","mage"),game.create("Cora","mage"),
                    game.create("Dara","mage"),game.create("Eli","mage"));
            for (var member:circle.subList(1,circle.size())) game.invite(hunter,member);
            owners=circle.stream().sorted(java.util.Comparator.comparing(owner->owner.hero.id())).toList();
            for (int i=0;i<owners.size();i++) {
                var member=owners.get(i);
                var run=game.acceptSoup(member);
                runs.put(member.hero.id(),run);
                game.seedHeldEars(member,run,before.get(i));
                assertEquals(before.get(i).intValue(),game.questUnits(run.id(),EARS));
                game.huntingPoint(member,i);
            }
            var refusesGear=owners.get(3);
            var preference=game.sessions.belongings(refusesGear.token,data("action","filter","minimum",6));
            assertEquals(6,index(preference,"minimum"));
            var aborting=owners.get(2);
            var abortRun=runs.get(aborting.hero.id());
            var priorFind=game.database.transaction(c->reserveQuestFixture(c,abortRun,EARS,2,clock.millis()));
            assertEquals(2,game.questPending(abortRun.id(),EARS));
            game.draws(ordinary);
            game.accounts.getRewards().questDraws(attempt->ears);
            var seal=game.observeVictory(hunter);
            game.strike(hunter,game.prepareHare(hunter,1));
            victory=seal.get();
            assertNotNull(victory);
            assertEquals(owners.stream().map(owner->owner.hero.id()).collect(Collectors.toSet()),eligible(victory));
            original=game.prior(victory.attempt()).result();
            assertEquals(owners.stream().map(owner->owner.hero.id()).toList(),original.shares().stream().map(Rewards.Share::hero).toList());
            assertEquals(7,original.shares().stream().flatMap(share->share.questFinds().stream()).mapToInt(QuestLoot.Find::units).sum());

            var lostFind=original.shares().get(3).questFinds().getFirst();
            lost=new Collect(lostFind.id().toString(),UUID.randomUUID().toString(),victory.attempt());
            for (int i=0;i<owners.size();i++) {
                var owner=owners.get(i);
                var run=runs.get(owner.hero.id());
                var share=original.shares().get(i);
                assertEquals(i==3?0:1,share.claims().size());
                assertEquals(1,share.questFinds().size());
                var own=share.questFinds().getFirst();
                assertEquals(amounts.get(i).intValue(),own.units());
                assertEquals(run.id(),own.run());
                assertEquals(before.get(i).intValue(),game.questUnits(run.id(),EARS));
                var view=game.victoryLoot(owner,victory.attempt());
                assertEquals(List.of(own.id().toString()),questFinds(view).stream().map(row->text(row,"key")).toList());
                assertEquals(1,rows(view,"history").size());
                assertEquals(1,game.privateRewards(owner).size());
                var foreign=original.shares().get((i+1)%owners.size()).questFinds().getFirst();
                assertFalse(flag(game.collect(owner,foreign.id().toString(),UUID.randomUUID().toString(),victory.attempt()),"confirmed"));
                if (i==3) game.collect(owner,lost.item,lost.request,lost.attempt); // Drop the already committed first reply.
                else assertTrue(flag(game.collect(owner,"all",UUID.randomUUID().toString(),victory.attempt()),"confirmed"));
                assertEquals(after.get(i).intValue(),game.questUnits(run.id(),EARS));
                assertEquals(i==0 || i==4?Quests.Status.READY:Quests.Status.ACTIVE,game.soup(owner).status());
            }
            assertEquals(java.util.Collections.nCopies(10,1_000_000),ordinary.bounds);
            assertEquals(java.util.Collections.nCopies(5,10_000),ears.bounds);
            assertEquals(2,game.questPending(abortRun.id(),EARS));
            abandoned=game.abandonQuest(aborting,abortRun);
            assertEquals(abortRun.id(),abandoned);
            assertFalse(flag(game.collect(aborting,priorFind.id().toString(),UUID.randomUUID().toString(),priorFind.attempt()),"confirmed"));
            game.assertGroupEars(owners,runs,after,abandoned);

            game.await(()->!game.party(refusesGear).retained(refusesGear.hero.id()),250,"The original recipient did not finish their combat recovery");
            game.sessions.logout(refusesGear.token);
            var reattached=game.connect(refusesGear);
            assertNotEquals(refusesGear.token,reattached.token);
            assertTrue(flag(game.checkClaim(reattached,lost.item,lost.request,lost.attempt),"confirmed"));
            assertTrue(flag(game.collect(reattached,lost.item,lost.request,lost.attempt),"confirmed"));
            assertEquals(2,game.questUnits(runs.get(reattached.hero.id()).id(),EARS));
            assertEquals(java.util.Collections.nCopies(5,10_000),ears.bounds);
        }
        try (var game=new World(database(path,null),clock)) {
            var noDraws=new Random() {
                @Override protected int next(int bits) { throw new AssertionError("A stored win must not roll again"); }
            };
            game.accounts.getRewards().authoredDraws(attempt->noDraws);
            game.accounts.getRewards().questDraws(attempt->noDraws);
            var resumed=owners.stream().map(game::connect).toList();
            assertFalse(game.replay(victory).fresh());
            assertEquals(original,game.prior(victory.attempt()).result());
            var retry=resumed.get(3);
            assertTrue(flag(game.checkClaim(retry,lost.item,lost.request,lost.attempt),"confirmed"));
            assertTrue(flag(game.collect(retry,lost.item,lost.request,lost.attempt),"confirmed"));
            assertFalse(flag(game.checkClaim(resumed.get(0),lost.item,lost.request,lost.attempt),"confirmed"));
            game.assertGroupEars(resumed,runs,after,abandoned);
            System.out.println("AUTHORED_GROUP_QUEST quantities=2/1/1/2/1 total=7 ready=2 abandoned=1 decline=quest-kept receipt=reconnect/reopen rerolls=0");
        }
    }

    /** Only actual releases within the hunting ground affect the slot's monotonic 300-to-150-second deadline. */
    @Test @Tag("JADV-189")
    void groupDemandCountsOnceAndAQuestlessHunterShortensOnlyCurrentWaits() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        try (var game=new World(database(temp.resolve("world"),snapshot),new VisitClock(600000))) {
            var lead=game.create("Ada","mage");
            var hunters=List.of(lead,game.create("Bela","mage"),game.create("Cora","mage"),
                    game.create("Dara","mage"),game.create("Eli","mage"));
            var solo=game.create("Fina","mage");
            var idle=game.create("Gero","mage");
            for (var member:hunters.subList(1,hunters.size())) game.invite(lead,member);
            var local=game.party(lead);
            assertNull(game.sessions.getGroups().view(solo.hero.id()));
            assertNull(game.soup(solo));
            assertNull(game.sessions.getGroups().view(idle.hero.id()));
            for (int i=0;i<hunters.size();i++) game.huntingPoint(hunters.get(i),i);
            var practice=game.prepareHare(lead,1,false);
            for (var member:hunters) game.releaseOnce(member,game.liveHare(member,practice.body));
            game.advance(10);
            var active=game.huntingActivity(lead);
            assertTrue(active.keySet().containsAll(hunters.stream().map(member->member.hero.id()).toList()));
            assertFalse(active.containsKey(solo.hero.id()));

            var first=game.finishHare(lead,practice.body);
            var baseline=game.timing(lead,first);
            assertEquals(300_000,baseline.durationMillis());
            game.acceptSoup(idle);
            game.huntingPoint(idle,5);
            assertNotNull(game.soup(idle));
            assertFalse(game.huntingActivity(lead).containsKey(idle.hero.id()));
            assertEquals(baseline,game.timing(lead,first));

            var soloTarget=game.prepareHare(solo,1,false);
            local.intervene("teleport",solo.hero.id().toString(),new Point(56.5,54.5),"",change->{});
            assertTrue(game.onHareGround(solo));
            game.releaseOnce(solo,game.liveHare(solo,soloTarget.body));
            game.advance(10);
            assertNull(game.soup(solo));
            long released=game.huntingActivity(solo).get(solo.hero.id());
            var shortened=game.timing(lead,first);
            assertEquals(baseline.defeatedAt,shortened.defeatedAt);
            assertEquals(150_000,shortened.durationMillis());
            game.crossHuntingBoundary(solo,new Point(58.5,54.5),false);
            assertEquals(shortened,game.timing(lead,first));

            var second=game.finishHare(lead,soloTarget.body);
            assertNotEquals(first.slot(),second.slot());
            var onlyGroup=game.timing(lead,second);
            assertEquals(300_000,onlyGroup.durationMillis());
            game.huntingPoint(lead,0);
            game.advancePopulationTo(lead,shortened.ready-1);
            assertFalse(game.slotResident(lead,first).alive());
            assertEquals(first.incarnation(),game.slotResident(lead,first).incarnation());
            assertEquals(shortened,game.timing(lead,first));
            game.advancePopulationTo(lead,shortened.ready);
            // A temporarily occupied home leaves the original deadline intact while the live area keeps stepping.
            if (!game.slotResident(lead,first).alive()) assertEquals(shortened,game.timing(lead,first));
            assertTrue(local.living(solo.hero.id()));

            game.crossHuntingBoundary(solo,new Point(56,54.5),true);
            assertEquals(released,game.huntingActivity(solo).get(solo.hero.id()).longValue());
            assertEquals(150_000,game.timing(lead,second).durationMillis());
            game.await(()->game.slotResident(lead,first).alive(),300,"The ready first hare did not get a fresh incarnation after home cleared");
            assertNotEquals(first.incarnation(),game.slotResident(lead,first).incarnation());
            long lastExclusive= released+300_000/Party.STEP_MILLIS;
            game.advancePopulationTo(lead,lastExclusive-1);
            assertTrue(game.onHareGround(solo));
            assertEquals(released,game.huntingActivity(solo).get(solo.hero.id()).longValue());
            game.advancePopulationTo(lead,lastExclusive);
            assertTrue(game.onHareGround(solo));
            assertFalse(game.huntingActivity(solo).containsKey(solo.hero.id()));
            var afterWindow=game.waitingHare(lead);
            assertEquals(300_000,game.timing(lead,afterWindow).durationMillis());
            assertFalse(game.huntingActivity(idle).containsKey(idle.hero.id()));
            assertSame(local,game.party(lead));
            System.out.println("AUTHORED_GROUP_DEMAND group=1 base=300s quest-only=0 solo=150s departed=excluded shortened=retained expiry=299.95/300s");
        }
    }

    /** One actual first strike grants five independently rolled, private awards to the sealed circle. */
    @Test @Tag("JADV-192") @Tag("JADV-178")
    void firstStrikeGrantsFivePrivateGroupAwardsAndRejectsLateMembership() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var ordinary=new Marks(329999,9999,330000,9999,329999,10000,330000,10000,329999,9999);
        var ears=new Marks(7499,7500,7499,7500,7500);
        try (var game=new World(database(temp.resolve("world"),snapshot),new VisitClock(600000))) {
            var hunter=game.create("Ada","mage");
            var circle=List.of(hunter,game.create("Bela","mage"),game.create("Cora","mage"),
                    game.create("Dara","mage"),game.create("Eli","mage"));
            var late=game.create("Fina","mage");
            for (var member:circle.subList(1,circle.size())) game.invite(hunter,member);
            var group=game.sessions.getGroups().view(hunter.hero.id()).id();
            assertEquals(5,rows(game.social(hunter),"members").size());
            var enrolled=new ArrayList<>(circle);
            enrolled.add(late);
            var runs=new LinkedHashMap<UUID,Quests.Run>();
            for (int i=0;i<enrolled.size();i++) {
                var member=enrolled.get(i);
                runs.put(member.hero.id(),game.acceptSoup(member));
                game.huntingPoint(member,i);
            }
            assertNull(game.sessions.getGroups().view(late.hero.id()));
            game.draws(ordinary);
            game.accounts.getRewards().questDraws(attempt->ears);
            var capture=game.observeVictory(hunter);
            var target=game.prepareHare(hunter,1);
            game.strike(hunter,target);
            var victory=capture.get();
            assertNotNull(victory);
            assertEquals(target.body,victory.resident().incarnation());
            var recipients=circle.stream().map(player->player.hero.id()).sorted().toList();
            assertEquals(Set.copyOf(recipients),eligible(victory));
            assertEquals(Set.copyOf(recipients),victory.resident().participantLevels().keySet());
            assertTrue(victory.records().get(hunter.hero.id()).first()>=0);
            assertTrue(victory.records().get(hunter.hero.id()).amounts().getOrDefault("damage",0L)>0);
            for (var member:circle.subList(1,circle.size())) {
                var proof=victory.records().get(member.hero.id());
                assertEquals(group,proof.circle());
                assertTrue(proof.proximity());
                assertEquals(-1,proof.first());
                assertTrue(proof.amounts().isEmpty());
            }

            var original=game.prior(victory.attempt()).result();
            assertEquals(recipients,original.shares().stream().map(Rewards.Share::hero).toList());
            var types=List.of(Set.of("hare-fur","robe"),Set.of("robe"),Set.of("hare-fur"),Set.<String>of(),Set.of("hare-fur","robe"));
            var quantities=List.of(1,2,1,2,2);
            var distributed=Set.<UUID>copyOf(original.shares().stream().flatMap(share->share.questFinds().stream())
                    .map(QuestLoot.Find::id).toList());
            assertEquals(5,distributed.size());
            for (int i=0;i<original.shares().size();i++) {
                var share=original.shares().get(i);
                var owner=circle.stream().filter(player->player.hero.id().equals(share.hero())).findFirst().orElseThrow();
                var run=runs.get(share.hero());
                var own=share.questFinds().getFirst();
                assertEquals(1,share.questFinds().size());
                assertEquals(share.hero(),own.hero());
                assertEquals(run.id(),own.run());
                assertEquals(quantities.get(i).intValue(),own.units());
                assertEquals(types.get(i),share.claims().stream().map(claim->claim.piece().typeId()).collect(Collectors.toSet()));
                assertEquals(0,share.copper());
                assertTrue(share.xp()>0);
                assertEquals(1,game.advancements(owner,victory.attempt()));
                assertEquals(0,game.questUnits(run.id(),EARS));
                assertEquals(own.units(),game.questPending(run.id(),EARS));
                var projected=questFinds(game.loot(owner));
                assertEquals(List.of(own.id().toString()),projected.stream().map(row->text(row,"key")).toList());
                assertEquals(own.units(),index(projected.getFirst(),"quantity"));
                assertEquals(1,game.privateRewards(owner).size());
                if (owner.equals(circle.getLast())) continue;
                var request=UUID.randomUUID().toString();
                assertTrue(flag(game.collect(owner,"all",request,victory.attempt()),"confirmed"));
                assertTrue(flag(game.collect(owner,"all",request,victory.attempt()),"confirmed"));
                assertEquals(own.units(),game.questUnits(run.id(),EARS));
                assertEquals(0,game.questPending(run.id(),EARS));
            }
            assertEquals(java.util.Collections.nCopies(10,1_000_000),ordinary.bounds);
            assertEquals(java.util.Collections.nCopies(5,10_000),ears.bounds);
            var leaving=circle.getLast();
            game.await(()->!game.sessions.getGroups().fighting(hunter.hero.id()),250,"The leader's ordinary fight recovery never ended");
            game.leaveCircle(leaving);
            game.invite(hunter,late);
            assertEquals(group,game.sessions.getGroups().view(late.hero.id()).id());
            assertEquals(5,rows(game.social(hunter),"members").size());
            assertEquals(0,game.rewards(late));
            assertTrue(game.privateRewards(late).isEmpty());
            assertTrue(rows(game.loot(late),"items").isEmpty());
            assertTrue(rows(game.loot(late),"history").isEmpty());
            assertEquals(0,game.questPending(runs.get(late.hero.id()).id(),EARS));
            var originalLeaver=original.shares().stream().filter(share->share.hero().equals(leaving.hero.id())).findFirst().orElseThrow();
            var reserved=originalLeaver.questFinds().getFirst();
            assertFalse(flag(game.collect(late,reserved.id().toString(),UUID.randomUUID().toString()),"confirmed"));
            assertTrue(flag(game.collect(leaving,"all",UUID.randomUUID().toString(),victory.attempt()),"confirmed"));
            assertEquals(reserved.units(),game.questUnits(runs.get(leaving.hero.id()).id(),EARS));
            var replay=game.replay(victory);
            assertFalse(replay.fresh());
            assertEquals(original,replay.result());
            assertEquals(0,game.rewards(late));
            System.out.println("AUTHORED_GROUP_FIRST_HIT circles=1 recipients=5 contributors=1 ordinary-rolls=10 quest-rolls=5 ears=8 late-member=denied");
        }
    }

    /** Two hostile circles fit the 20-step window. A late attack and an idle circle acquire no rights. */
    @Test @Tag("JADV-192")
    void twoCirclesWithinTheWindowQualifyOnceAndIdleOrLateActorsDoNot() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        try (var game=new World(database(temp.resolve("world"),snapshot),new VisitClock(600000))) {
            var first=game.create("Ada","mage");
            var firstNear=game.create("Bela","mage");
            var second=game.create("Cora","mage");
            var secondNear=game.create("Dara","mage");
            var changing=game.create("Eli","mage");
            var idle=game.create("Fina","mage");
            var idleNear=game.create("Gero","mage");
            var lateStrike=game.create("Hana","mage");
            game.invite(first,firstNear);
            game.invite(second,secondNear);
            game.invite(second,changing);
            game.invite(idle,idleNear);
            var circleA=game.sessions.getGroups().view(first.hero.id()).id();
            var circleB=game.sessions.getGroups().view(second.hero.id()).id();
            assertNotEquals(circleA,circleB);
            assertNotEquals(circleB,game.sessions.getGroups().view(idle.hero.id()).id());
            var arrivals=List.of(second,firstNear,secondNear,changing,idle,idleNear,lateStrike);
            for (int i=0;i<arrivals.size();i++) game.huntingPoint(arrivals.get(i),i);
            var ordinary=furOnly(5);
            game.draws(ordinary);
            var capture=game.observeVictory(first);
            var target=game.prepareHare(first,1,false);
            var local=game.party(first);
            var original=game.resident(first,target.body);
            game.releaseRepeated(first,target.actor);
            game.releaseRepeated(second,game.liveHare(second,target.body));
            game.await(()->game.resident(first,target.body).life()<original.life(),20,"The opening attacks made no effective contribution");
            game.advance(21);
            assertTrue(game.resident(first,target.body).alive());
            game.leaveCircle(changing);
            game.invite(first,changing);
            assertEquals(circleA,game.sessions.getGroups().view(changing.hero.id()).id());
            assertEquals(3,rows(game.social(first),"members").size());
            assertEquals(2,rows(game.social(second),"members").size());
            game.releaseRepeated(lateStrike,game.liveHare(lateStrike,target.body));
            game.await(()->!game.resident(first,target.body).alive(),440,"The engaged groups did not finish their shared hare");
            assertSame(local,game.party(first));
            var victory=capture.get();
            assertNotNull(victory);
            assertEquals(target.body,victory.resident().incarnation());
            var received=Set.of(first.hero.id(),firstNear.hero.id(),second.hero.id(),secondNear.hero.id(),changing.hero.id());
            assertEquals(received,eligible(victory));
            assertEquals(received,victory.resident().participantLevels().keySet());
            var firstProof=victory.records().get(first.hero.id());
            var secondProof=victory.records().get(second.hero.id());
            assertEquals(circleA,firstProof.circle());
            assertEquals(circleB,secondProof.circle());
            assertTrue(Math.min(firstProof.first(),secondProof.first())>=0);
            assertTrue(Math.abs(firstProof.first()-secondProof.first())<20);
            var expired=victory.records().get(lateStrike.hero.id());
            assertTrue(expired.first()-Math.min(firstProof.first(),secondProof.first())>=20);
            assertTrue(expired.amounts().getOrDefault("damage",0L)>0);
            assertFalse(expired.eligible());
            assertEquals(circleA,victory.records().get(changing.hero.id()).circle());
            assertTrue(victory.records().get(changing.hero.id()).proximity());
            var result=game.prior(victory.attempt()).result();
            assertEquals(received,result.shares().stream().map(Rewards.Share::hero).collect(Collectors.toSet()));
            assertEquals(received.size(),result.shares().size());
            assertEquals(1,game.rewards(changing));
            assertEquals(1,game.advancements(changing,victory.attempt()));
            for (var unrelated:List.of(idle,idleNear,lateStrike)) {
                assertEquals(0,game.rewards(unrelated));
                assertTrue(game.privateRewards(unrelated).isEmpty());
                assertTrue(rows(game.loot(unrelated),"items").isEmpty());
            }
            assertEquals(java.util.Collections.nCopies(10,1_000_000),ordinary.bounds);
            System.out.println("AUTHORED_GROUP_WINDOW admitted=2 eligible=5 idle-circle=denied late-strike=denied switched-member=once");
        }
    }

    /** A fresh public realm keeps the same quest, route and private sale through an ordinary death and H2 restart. */
    @Test @Tag("JADV-174") @Tag("JADV-177") @Tag("JADV-178") @Tag("JADV-185") @Tag("JADV-188") @Tag("JADV-189") @Tag("JADV-191")
    void m1KeepsFiveEarsAndPersonalBuybackThroughTravelDeathAndRestart() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var path=temp.resolve("m1-world");
        var clock=new VisitClock(600000);
        Continuity saved;
        try (var game=new World(database(path,snapshot),clock)) {
            saved=seedContinuity(game);
        }
        try (var reopened=new World(database(path,null),clock)) {
            resumeContinuity(reopened,saved);
        }
        System.out.println("AUTHORED_M1_CONTINUITY start=empty-h2 hares=3 ears=5 road=own-entry death=ordinary-hostile revival=orc buyback=personal npc=renewed restart=retained");
    }

    /** Exercise the same authenticated quest, route, death and sale for both storage profiles.
     * @param game fresh ordinary authored realm
     * @return exact play state and signed receipts to check after restarting
     * @throws Exception on an unsuccessful game operation */
    public static Continuity seedContinuity(World game) throws Exception {
        var hunter=game.create("Lia","mage");
        var run=game.acceptSoup(hunter);
        var runId=run.id();
        var quest=new Marks(7500,7500,7499);
        game.draws(furOnly(3));
        game.accounts.getRewards().questDraws(attempt->quest);
        var initialFurs=new ArrayList<ItemInstance>();
        var receipts=new ArrayList<Collect>();
        for (int pick=0;pick<3;pick++) {
            var won=game.hareCorpse(hunter,game.huntLiveHare(hunter));
            var claim=findFor(won);
            assertEquals(pick==2?1:2,claim.quantity());
            var reward=game.prior(claim.attempt()).result().shares().getFirst();
            assertEquals(hunter.hero.id(),reward.hero());
            var fur=reward.claims().stream().map(Rewards.Claim::piece).filter(piece->piece.typeId().equals("hare-fur"))
                    .findFirst().orElseThrow();
            initialFurs.add(fur);
            var receipt=new Collect("all",UUID.randomUUID().toString(),claim.attempt());
            assertTrue(flag(game.collect(hunter,receipt.item(),receipt.request(),receipt.attempt()),"confirmed"));
            receipts.add(receipt);
            assertEquals(fur,game.accounts.getPossessions().load().pieces().get(fur.id()));
        }
        assertEquals(List.of(10_000,10_000,10_000),quest.bounds);
        assertEquals(3,game.rewards(hunter));
        var originalFur=initialFurs.getFirst();
        var pin=game.sessions.belongings(hunter.token,data("action","journal","mode","pin","page",0,"key",runId.toString(),"pinned",true));
        assertTrue(flag(questChapter(pin,runId),"pinned"));
        game.assertFiveEars(hunter,runId);

        var nativeArea=game.party(hunter).level();
        game.takePublicRoadToOrcs(hunter);
        var area=game.sessions.getWorlds().area(hunter.hero.id()).content();
        var visited=area.key();
        assertNotEquals(nativeArea,visited);
        assertTrue(game.accounts.getJourneys().visited(hunter.hero.id(),visited));
        assertEquals("0",text(game.loot(hunter),"balance"));
        game.assertFiveEars(hunter,runId);

        var stay=game.sessions.getWorlds().stay(hunter.hero.id());
        game.fallToOrcAnimals(hunter);
        assertEquals(stay,game.sessions.getWorlds().stay(hunter.hero.id()));
        assertEquals(visited,game.sessions.getWorlds().location(hunter.hero.id()).level());
        game.reviveAtVisitedPoint(hunter,area.revival());
        assertEquals(new Point(97.5,60.5),area.revival());
        assertEquals(new Party.Location(visited,area.revival()),game.accounts.getPositions().load(hunter.hero.id()));
        assertEquals(stay,game.sessions.getWorlds().stay(hunter.hero.id()));
        game.assertFiveEars(hunter,runId);

        var firstCook=game.serviceBody(hunter,"COOK").incarnation();
        var firstCounter=game.counter(hunter);
        assertTrue(text(marketOffer(game.marketMenu(hunter,firstCounter),originalFur.id()),"label").contains("1 Kupfer"));
        var sale=game.marketPreview(hunter,firstCounter,originalFur.id());
        var key=text(sale,"key");
        assertEquals("paid",text(game.marketAnswer(hunter,"confirm",key),"state"));
        assertEquals("1",text(game.loot(hunter),"balance"));
        assertNull(game.accounts.getPossessions().load().pieces().get(originalFur.id()));
        var originalSale=game.escrow(hunter,firstCounter).stream().filter(entry->entry.piece().id().equals(originalFur.id())).findFirst().orElseThrow();
        assertEquals(originalFur,originalSale.piece());
        assertEquals(1,originalSale.copper());
        assertEquals(UUID.fromString(key),originalSale.saleReceipt());
        assertNotNull(marketOffer(game.marketMenu(hunter,firstCounter),"back/"+originalFur.id()));
        var witness=game.create("Miro","warrior","orc");
        var other=game.counter(witness);
        assertEquals(firstCounter.key(),other.key());
        assertNull(marketOffer(game.marketMenu(witness,other),"back/"+originalFur.id()));
        assertEquals("absent",text(game.marketAnswer(witness,"receipt",key),"state"));
        game.assertFiveEars(hunter,runId);
        game.sessions.logout(hunter.token);
        var location=game.accounts.getPositions().load(hunter.hero.id());
        return new Continuity(hunter,witness,runId,visited,location,originalSale,firstCounter,firstCook,List.copyOf(receipts));
    }

    /** Rejoin both ordinary accounts and buy back the original personal item.
     * @param reopened running authored realm backed by the reopened test database
     * @param saved observed play state before shutdown
     * @return new service body identities for cross-store comparison
     * @throws Exception on a lost receipt or an unsuccessful game operation */
    public static ContinuityBodies resumeContinuity(World reopened,Continuity saved) throws Exception {
        assertEquals(saved.location,reopened.accounts.getPositions().load(saved.hunter.hero.id()));
        var hunter=reopened.connect(saved.hunter);
        assertNotEquals(saved.hunter.token,hunter.token);
        assertEquals(saved.visited,reopened.party(hunter).level());
        assertTrue(reopened.accounts.getJourneys().visited(hunter.hero.id(),saved.visited));
        assertEquals("1",text(reopened.loot(hunter),"balance"));
        reopened.assertFiveEars(hunter,saved.runId);
        for (var receipt:saved.receipts) {
            assertTrue(flag(reopened.checkClaim(hunter,receipt.item(),receipt.request(),receipt.attempt()),"confirmed"));
        }
        var cook=reopened.serviceBody(hunter,"COOK").incarnation();
        assertNotEquals(saved.cook,cook);
        var counter=reopened.counter(hunter);
        assertEquals(saved.counter.key(),counter.key());
        assertNotEquals(saved.counter.body(),counter.body());
        assertEquals(List.of(saved.sale),reopened.escrow(hunter,counter));
        String saleKey=saved.sale.saleReceipt().toString();
        assertEquals("paid",text(reopened.marketAnswer(hunter,"receipt",saleKey),"state"));
        assertEquals("paid",text(reopened.marketAnswer(hunter,"confirm",saleKey),"state"));
        assertEquals("1",text(reopened.loot(hunter),"balance"));
        var other=reopened.connect(saved.witness);
        var witnessCounter=reopened.counter(other);
        String recover="back/"+saved.sale.piece().id();
        assertNull(marketOffer(reopened.marketMenu(other,witnessCounter),recover));
        assertThrows(IllegalArgumentException.class,()->reopened.marketPreview(other,witnessCounter,recover));
        assertEquals("absent",text(reopened.marketAnswer(other,"receipt",saleKey),"state"));

        assertTrue(text(marketOffer(reopened.marketMenu(hunter,counter),recover),"label").contains("1 Kupfer"));
        var buyback=reopened.marketPreview(hunter,counter,recover);
        var buybackKey=text(buyback,"key");
        assertEquals("paid",text(reopened.marketAnswer(hunter,"confirm",buybackKey),"state"));
        assertEquals("paid",text(reopened.marketAnswer(hunter,"confirm",buybackKey),"state"));
        assertEquals("paid",text(reopened.marketAnswer(hunter,"receipt",buybackKey),"state"));
        assertEquals("0",text(reopened.loot(hunter),"balance"));
        assertEquals(saved.sale.piece(),reopened.accounts.getPossessions().load().pieces().get(saved.sale.piece().id()));
        assertTrue(reopened.escrow(hunter,counter).isEmpty());
        assertEquals("0",text(reopened.loot(other),"balance"));
        reopened.assertFiveEars(hunter,saved.runId);
        return new ContinuityBodies(cook,counter.body());
    }

    public record Continuity(Player hunter,Player witness,UUID runId,String visited,Party.Location location,
                      Buyback.Entry sale,Counter counter,UUID cook,List<Collect> receipts) {}

    public record ContinuityBodies(UUID cook,UUID merchant) {}

    /** Real wins use separate quantity and ordinary channels. Only picked-up ears count toward the objective. */
    @Test @Tag("JADV-178") @Tag("JADV-191")
    void exclusiveFindsUseIndependentRollsAndIgnoreOrdinaryCapacity() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var ordinary=furOnly(7);
        var quest=new Marks(7500,7500,7500,7500,7500,7499);
        try (var game=new World(database(temp.resolve("world"),snapshot),new VisitClock(600000))) {
            game.draws(ordinary);
            game.accounts.getRewards().questDraws(attempt->quest);
            var hunter=game.create("Lia","mage");
            var beforeQuest=game.hareLoot(hunter);
            assertEquals(1,rows(beforeQuest,"items").size());
            assertTrue(questFinds(beforeQuest).isEmpty());
            assertTrue(quest.bounds.isEmpty());

            var run=game.acceptSoup(hunter);
            game.fill(hunter);
            String owner=hunter.hero.id().toString();
            var full=game.accounts.getPossessions().load();
            int slots=game.accounts.getPossessions().limits(full,owner).slots();
            assertEquals(slots,Packing.occupied(full,owner));
            UUID first=null;
            for (int pick=1;pick<=4;pick++) {
                var won=game.hareLoot(hunter);
                var found=questFinds(won).getFirst();
                assertEquals(2,index(found,"quantity"));
                assertEquals(2*(pick-1),game.questUnits(run.id(),EARS));
                assertEquals(2,game.questPending(run.id(),EARS));
                UUID attempt=UUID.fromString(text(won,"attempt"));
                if (pick==1) {
                    first=UUID.fromString(text(found,"key"));
                    assertEquals(2,rows(won,"items").size());
                    var request=UUID.randomUUID().toString();
                    assertTrue(flag(game.collect(hunter,"all",request,attempt),"confirmed"));
                    assertTrue(flag(game.checkClaim(hunter,"all",request,attempt),"confirmed"));
                    assertTrue(game.claimKeys(hunter).contains(rows(won,"items").stream()
                            .filter(row->!isQuestFind(row)).map(row->text(row,"key")).findFirst().orElseThrow()));
                    assertEquals(2,game.questUnits(run.id(),EARS));
                    assertTrue(flag(game.collect(hunter,"all",request,attempt),"confirmed"));
                } else {
                    assertTrue(flag(game.collect(hunter,text(found,"key"),UUID.randomUUID().toString(),attempt),"confirmed"));
                }
                assertEquals(pick*2,game.questUnits(run.id(),EARS));
                assertEquals(0,game.questPending(run.id(),EARS));
            }
            var journal=game.journal(hunter);
            var stack=rows(journal,"questItems").getFirst();
            assertEquals(run.id().toString(),text(stack,"run"));
            assertEquals(8,index(stack,"units"));
            assertEquals(10,index(stack,"required"));

            assertEquals(2,index(questFinds(game.hareLoot(hunter)).getFirst(),"quantity"));
            assertEquals(2,game.questPending(run.id(),EARS));
            assertEquals(1,index(questFinds(game.hareLoot(hunter)).getFirst(),"quantity"));
            assertEquals(3,game.questPending(run.id(),EARS));
            assertEquals(8,game.questUnits(run.id(),EARS));
            assertEquals(8,game.soup(hunter).count("GATHER:hare-ear#ears"));
            assertEquals(Quests.Status.ACTIVE,game.soup(hunter).status());
            assertNotNull(first);
            var peer=game.create("Miro","warrior");
            assertTrue(questFinds(game.loot(peer)).isEmpty());
            assertTrue(questItems(game.journal(peer)).isEmpty());
            game.assertExclusiveCannotLeave(hunter,peer,first);
            assertEquals(8,game.questUnits(run.id(),EARS));
            var after=game.accounts.getPossessions().load();
            assertEquals(ownedPieces(full,owner),ownedPieces(after,owner));
            assertEquals(Packing.grams(full,owner),Packing.grams(after,owner));
            assertEquals(slots,Packing.occupied(after,owner));
            assertTrue(after.pieces().values().stream().noneMatch(piece->piece.typeId().equals("hare-ear")));
            assertEquals(java.util.Collections.nCopies(6,10_000),quest.bounds);
            assertEquals(java.util.Collections.nCopies(14,1_000_000),ordinary.bounds);
            System.out.println("AUTHORED_QUEST_EAR roll=7499/7500 held=8 pending=3 full-bag=independent inventory=unchanged");
        }
    }

    /** Competing final pickups preserve unrelated finds and clear the whole matching ledger, beyond the visible page. */
    @Test @Tag("JADV-178") @Tag("JADV-191")
    void competingFinalFindsPurgeOnlyTheirOwnerRunAndObjective() throws Exception {
        var original=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        // The extra goal uses the same item but a rat source, so only the first goal can complete here.
        var snapshot=AuthoredCookH2Test.changed(original,de.jadventure.world.content.WorldProject.Kind.QUESTS,"quest:Kitchen/Soup",fields->{
            var objectives=fields.withArray("objectives");
            var control=(com.fasterxml.jackson.databind.node.ObjectNode)objectives.get(0).deepCopy();
            objectives.add(control.put("key","other").put("source","npc:Settlements/Rat"));
            return fields;
        });
        var clock=new VisitClock(600000);
        var db=database(temp.resolve("world"),snapshot);
        try (var game=new World(db,clock)) {
            game.draws(furOnly(8));
            var quest=new Marks(7500,7500,7500,7500,7499,7500,7500);
            game.accounts.getRewards().questDraws(attempt->quest);
            var hunter=game.create("Lia","mage");
            var peer=game.create("Miro","warrior");
            var run=game.acceptSoup(hunter);
            var foreignRun=game.acceptSoup(peer);
            for (int pick=0;pick<5;pick++) {
                var claim=findFor(game.hareLoot(hunter));
                assertEquals(pick==4?1:2,claim.quantity());
                assertTrue(flag(game.collect(hunter,claim.key(),UUID.randomUUID().toString(),claim.attempt()),"confirmed"));
            }
            assertEquals(9,game.questUnits(run.id(),EARS));
            var first=findFor(game.hareLoot(hunter));
            var second=findFor(game.hareLoot(hunter));
            assertEquals(2,first.quantity());
            assertEquals(2,second.quantity());
            var furs=rows(game.loot(hunter),"items").stream().filter(row->!isQuestFind(row)).map(row->text(row,"key"))
                    .collect(Collectors.toSet());
            assertEquals(7,furs.size());
            var otherRun=game.otherRun(run);
            var seeded=db.transaction(c->{
                var extras=new ArrayList<UUID>();
                for (int i=0;i<105;i++) extras.add(reserveQuestFixture(c,run,EARS,2,clock.millis()).id());
                var otherTarget=reserveQuestFixture(c,run,"other",1,clock.millis());
                var otherInstance=reserveQuestFixture(c,otherRun,EARS,1,clock.millis());
                var otherOwner=reserveQuestFixture(c,foreignRun,EARS,1,clock.millis());
                return new PurgeFixture(extras,otherTarget.id(),otherInstance.id(),otherOwner.id());
            });
            var allBefore=game.questClaimIds(hunter);
            assertTrue(allBefore.containsAll(seeded.sameScope()));
            var visible=questFinds(game.loot(hunter)).stream().map(row->UUID.fromString(text(row,"key"))).collect(Collectors.toSet());
            long hidden=seeded.sameScope().stream().filter(id->!visible.contains(id)).count();
            assertTrue(hidden>0,"The purge must reach beyond the displayed claims");
            assertEquals(214,game.questPending(run.id(),EARS));
            assertFalse(flag(game.collect(peer,first.key(),UUID.randomUUID().toString()),"confirmed"));
            assertEquals(Set.of(seeded.otherOwner()),game.questClaimIds(peer));

            var firstRequest=UUID.randomUUID().toString();
            var secondRequest=UUID.randomUUID().toString();
            try (var calls=Executors.newVirtualThreadPerTaskExecutor()) {
                var together=new CountDownLatch(1);
                var one=calls.submit(()->{ together.await(); return game.collect(hunter,first.key(),firstRequest,first.attempt()); });
                var two=calls.submit(()->{ together.await(); return game.collect(hunter,second.key(),secondRequest,second.attempt()); });
                together.countDown();
                boolean firstWon=flag(one.get(15,TimeUnit.SECONDS),"confirmed");
                assertNotEquals(firstWon,flag(two.get(15,TimeUnit.SECONDS),"confirmed"));
                var winner=firstWon?first:second;
                var loser=firstWon?second:first;
                assertTrue(flag(game.collect(hunter,winner.key(),firstWon?firstRequest:secondRequest,winner.attempt()),"confirmed"));
                assertFalse(flag(game.collect(hunter,loser.key(),UUID.randomUUID().toString(),loser.attempt()),"confirmed"));
            }
            assertEquals(10,game.questUnits(run.id(),EARS));
            assertEquals(10,game.soup(hunter).count("GATHER:hare-ear#ears"));
            assertEquals(Quests.Status.ACTIVE,game.soup(hunter).status());
            assertEquals(0,game.questPending(run.id(),EARS));
            assertEquals(0,game.questUnits(run.id(),"other"));
            assertEquals(1,game.questPending(run.id(),"other"));
            assertEquals(1,game.questPending(otherRun.id(),EARS));
            assertEquals(1,game.questPending(foreignRun.id(),EARS));
            assertEquals(Set.of(seeded.otherTarget(),seeded.otherRun()),game.questClaimIds(hunter));
            assertEquals(Set.of(seeded.otherOwner()),game.questClaimIds(peer));
            assertTrue(game.claimKeys(hunter).containsAll(furs));
            game.defeatHare(hunter);
            assertEquals(Set.of(seeded.otherTarget(),seeded.otherRun()),game.questClaimIds(hunter));
            assertEquals(10,game.questUnits(run.id(),EARS));
            assertEquals(java.util.Collections.nCopies(7,10_000),quest.bounds);
            System.out.printf("AUTHORED_QUEST_PURGE start=9 final=10 seeded=105 hidden=%d target/run/owner=isolated fur=7%n",hidden);

            db.transaction(c->{
                for (int i=0;i<7;i++) reserveQuestFixture(c,otherRun,EARS,1,clock.millis());
                return null;
            });
            var beforeBatch=game.loot(hunter);
            assertEquals(9,questFinds(beforeBatch).size());
            assertEquals(8,rows(beforeBatch,"items").stream().filter(row->!isQuestFind(row)).count());
            assertTrue(flag(game.collect(hunter,"all",UUID.randomUUID().toString()),"confirmed"));
            assertEquals(8,game.questUnits(otherRun.id(),EARS));
            assertEquals(1,game.questUnits(run.id(),"other"));
            assertTrue(game.questClaimIds(hunter).isEmpty());
            assertEquals(Set.of(seeded.otherOwner()),game.questClaimIds(peer));
            assertEquals(7,game.claimKeys(hunter).size());
            System.out.println("AUTHORED_QUEST_BATCH claims=10 quests=9 ordinary=1");
        }
    }

    /** A real level-one hare pays once. Unclaimed items survive a full inventory, the corpse and the connection.
     * @throws Exception if the ordinary account, simulation or persistence path fails */
    @Test
    void privateHareVictoryAndCollectionSurviveLostReplies() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var path=temp.resolve("world");
        var db=database(path,snapshot);
        Player hunter;
        Player witness;
        Collect saved;
        Rewards.Result victory;
        Participation.Victory defeated;
        ItemInstance material;
        ItemInstance gear;
        var clock=new VisitClock(600000);
        var dice=new Marks(329999,9999);
        try (var game=new World(db,clock)) {
            game.draws(dice);
            hunter=game.create("Lia","mage");
            witness=game.create("Miro","warrior");
            assertTrue(game.sessions.getWorlds().area(witness.hero.id()).content().protectedAt(
                    game.party(witness).locations().get(witness.hero.id()).point()));
            var invite=game.sessions.getGroups().propose(hunter.hero.id(),witness.hero.id(),false);
            game.sessions.getGroups().decide(witness.hero.id(),invite.id(),true);
            game.social(hunter);
            game.social(witness);
            game.seedRest(hunter,95);
            var selected=game.prepareHare(hunter,1);
            assertTrue(selected.actor.harmfulTarget());
            assertEquals(1,selected.actor.inspection().level());
            assertEquals("0",text(game.loot(hunter),"balance"));

            var notices=new AtomicInteger();
            var publish=game.sessions.getWorlds().reward();
            game.sessions.getWorlds().onReward((who,summary)->{
                assertEquals(hunter.hero.id(),who);
                if (notices.getAndIncrement()==0) throw new IllegalStateException("Fixture lost the first victory response",
                        new java.sql.SQLException("Fixture response lost after commit","08006"));
                publish.accept(who,summary);
            });
            game.strike(hunter,selected);
            assertEquals(1,notices.get());
            defeated=game.party(hunter).victory();
            assertNotNull(defeated);
            UUID attempt=defeated.attempt();
            var booked=game.prior(attempt);
            assertNotNull(booked);
            assertFalse(booked.fresh());
            victory=booked.result();
            assertEquals(attempt,victory.attempt());
            assertEquals(selected.body,defeated.resident().incarnation());
            var duplicate=game.replay(defeated);
            assertFalse(duplicate.fresh());
            assertEquals(victory,duplicate.result());
            var share=victory.shares().getFirst();
            assertEquals(List.of(hunter.hero.id()),victory.shares().stream().map(Rewards.Share::hero).toList());
            assertEquals(0,share.copper());
            assertEquals(5,share.xp());
            assertEquals(2,share.claims().size());
            material=share.claims().stream().map(Rewards.Claim::piece).filter(item->item.typeId().equals("hare-fur"))
                    .findFirst().orElseThrow();
            gear=share.claims().stream().map(Rewards.Claim::piece).filter(item->item.typeId().equals("robe"))
                    .findFirst().orElseThrow();
            assertEquals(1,material.units());
            assertEquals(Craft.Quality.POOR,gear.craft().quality());
            assertEquals("Robe",gear.craft().name());
            assertTrue(share.claims().stream().allMatch(item->item.until()==clock.millis()+Rewards.WEEK));
            assertEquals(2,game.progress(hunter).level());
            assertEquals(0,game.progress(hunter).rest());
            assertEquals(1,game.progress(witness).level());
            assertEquals(0,game.progress(witness).rest());

            clock.advance(1000);
            game.sessions.tick();
            game.sessions.tick();
            assertNull(game.party(hunter).victory());
            assertEquals(2,notices.get());
            assertEquals(victory,game.prior(attempt).result());
            assertEquals(1,game.rewards(hunter));
            assertEquals(1,game.advancements(hunter,attempt));
            var self=game.frame(hunter,null).actors().stream().filter(a->a.observation()==0).findFirst().orElseThrow();
            assertEquals(2,self.inspection().level());
            var ownMessages=rows(game.social(hunter),"messages");
            assertEquals(1,ownMessages.stream().filter(row->text(row,"body").contains("Belohnung")).count());
            assertTrue(rows(game.social(witness),"messages").stream().noneMatch(row->text(row,"body").contains("Belohnung")));
            assertTrue(rows(game.loot(witness),"history").isEmpty());
            assertTrue(rows(game.loot(witness),"items").isEmpty());

            var corpse=game.corpse(hunter,selected.actor.key());
            assertEquals(0,corpse.reference());
            assertEquals(selected.actor.key(),corpse.key());
            assertEquals(attempt,game.party(hunter).lootCorpse(hunter.hero.id(),corpse.key()).attempt());
            var corpseLoot=game.atCorpse(hunter,corpse.key());
            assertEquals(attempt.toString(),text(corpseLoot,"attempt"));
            assertEquals(game.claimKeys(hunter),itemKeys(corpseLoot));
            game.landNear(witness,new Point(corpse.x(),corpse.y()));
            var foreignCorpse=game.frame(witness,null).actors().stream().filter(a->a.animal()==AnimalAppearance.HARE
                    && a.inspection()!=null && a.inspection().lifePercent()==0 && distance(a,corpse.x(),corpse.y())<0.25)
                    .findFirst().orElseThrow();
            assertEquals("Keine persönliche Beute.",assertThrows(IllegalArgumentException.class,
                    ()->game.atCorpse(witness,foreignCorpse.key())).getMessage());
            assertFalse(game.collect(witness,material.id(),UUID.randomUUID().toString()).getFieldsOrThrow("confirmed").getBoolValue());

            var rings=game.fill(hunter);
            var claims=game.claimKeys(hunter);
            assertEquals(2,claims.size());
            String blocked=UUID.randomUUID().toString();
            assertThrows(IllegalArgumentException.class,()->game.collect(hunter,"all",blocked,attempt));
            assertEquals(claims,game.claimKeys(hunter));
            assertFalse(flag(game.checkClaim(hunter,"all",blocked,attempt),"confirmed"));

            game.expireCorpse(hunter);
            assertNull(game.party(hunter).lootCorpse(hunter.hero.id(),corpse.key()));
            assertTrue(game.frame(hunter,null).actors().stream().noneMatch(actor->actor.key().equals(corpse.key())));
            assertEquals("Körper nicht erreichbar.",assertThrows(IllegalArgumentException.class,
                    ()->game.atCorpse(hunter,corpse.key())).getMessage());
            assertEquals(claims,game.claimKeys(hunter));
            game.free(hunter,rings);
            saved=new Collect(material.id(),UUID.randomUUID().toString(),attempt);
            game.collect(hunter,saved.item,saved.request,saved.attempt); // Discard the first successful response as if it were lost.
            assertEquals(material,game.accounts.getPossessions().load().pieces().get(material.id()));
            assertEquals(List.of(gear.id()),game.claimKeys(hunter));
            assertEquals(2,dice.bounds.size());
        }
        try (var restarted=new World(database(path,null),clock)) {
            var resumed=restarted.connect(hunter);
            var other=restarted.connect(witness);
            assertEquals(victory,restarted.prior(victory.attempt()).result());
            var duplicate=restarted.replay(defeated);
            assertFalse(duplicate.fresh());
            assertEquals(victory,duplicate.result());
            assertEquals(2,restarted.progress(resumed).level());
            assertEquals(0,restarted.progress(resumed).rest());
            assertEquals("0",text(restarted.loot(resumed),"balance"));
            assertEquals(List.of(gear.id()),restarted.claimKeys(resumed));
            assertFalse(flag(restarted.loot(resumed),"automatic"));
            assertEquals("Keine persönliche Beute.",assertThrows(IllegalArgumentException.class,
                    ()->restarted.checkClaim(other,saved.item,saved.request,saved.attempt)).getMessage());
            assertTrue(restarted.checkClaim(resumed,saved.item,saved.request,saved.attempt).getFieldsOrThrow("confirmed").getBoolValue());
            var stockRevision=restarted.accounts.getPossessions().revision(resumed.hero.id());
            assertTrue(restarted.collect(resumed,saved.item,saved.request,saved.attempt).getFieldsOrThrow("confirmed").getBoolValue());
            assertEquals(stockRevision,restarted.accounts.getPossessions().revision(resumed.hero.id()));
            assertEquals("Keine persönliche Beute.",assertThrows(IllegalArgumentException.class,
                    ()->restarted.checkClaim(resumed,saved.item,saved.request,UUID.randomUUID())).getMessage());
            assertFalse(flag(restarted.checkClaim(resumed,"all",saved.request,saved.attempt),"confirmed"));
            assertFalse(flag(restarted.checkClaim(resumed,saved.item,saved.request),"confirmed"));
            assertThrows(IllegalArgumentException.class,()->restarted.collect(resumed,"all",saved.request,saved.attempt));
            assertTrue(flag(restarted.sessions.belongings(resumed.token,data("action","lootPreference","automatic",true)),"automatic"));
            var batch=UUID.randomUUID().toString();
            assertTrue(flag(restarted.collect(resumed,"all",batch),"confirmed"));
            assertTrue(restarted.collect(resumed,"all",batch).getFieldsOrThrow("confirmed").getBoolValue());
            assertTrue(restarted.claimKeys(resumed).isEmpty());
            var inventory=restarted.accounts.getPossessions().load().pieces();
            assertEquals(material,inventory.get(material.id()));
            assertEquals(gear,inventory.get(gear.id()));
            assertEquals(1,restarted.rewards(resumed));
            assertEquals(1,restarted.advancements(resumed,victory.attempt()));
            assertEquals(0,restarted.rewards(other));
            System.out.println("AUTHORED_HARE_LOOT xp=5 level=2 copper=0 private=1 claims=2 replay=once corpse=expired restart=retained");
        }
    }

    /** Four independent channel outcomes include all five class-appropriate ordinary gear variants.
     * @throws Exception if an ordinary account or the authored release cannot be processed */
    @Test
    void allClassesAndBothRollBoundariesReachTheActualClaimLedger() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var db=database(temp.resolve("world"),snapshot);
        var dice=new Marks(329999,9999,330000,9999,329999,9999,330000,9999,329999,9999,329999,10000,330000,10000);
        try (var game=new World(db,new VisitClock(800000))) {
            game.draws(dice);
            List<String> jobs=List.of("mage","priest","warrior","rogue","paladin");
            List<String> categories=List.of("cloth","cloth","mail","leather","plate");
            List<String> variants=List.of("Robe","Robe","Kettenhemd","Lederwams","Brustplatte");
            var participants=new ArrayList<Player>();
            for (int i=0;i<jobs.size();i++) {
                var player=game.create("Ada"+i,jobs.get(i));
                participants.add(player);
                if (i<2) assertTrue(flag(game.sessions.belongings(player.token,data("action","lootPreference","automatic",true)),"automatic"));
                var fillers=i==1?game.fill(player):List.<String>of();
                int hareLevel=i==0?2:1;
                var target=game.prepareHare(player,hareLevel);
                game.strike(player,target);
                var share=game.onlyShare(player);
                assertEquals(player.hero.id(),share.hero());
                assertEquals(i==0?11:5,share.xp());
                assertEquals(0,share.copper());
                var expected=categories.get(i);
                var gear=share.claims().stream().map(Rewards.Claim::piece).filter(piece->piece.craft()!=null)
                        .findFirst().orElseThrow();
                assertEquals(i<2?"robe":"chest",gear.typeId());
                assertEquals(variants.get(i),gear.craft().name());
                assertEquals(Craft.Quality.POOR,gear.craft().quality());
                assertTrue(de.jadventure.world.inventory.Gear.permits(Profession.valueOf(jobs.get(i).toUpperCase(Locale.ROOT)),expected));
                assertEquals(i%2==0?List.of("hare-fur"):List.of(),share.claims().stream().map(Rewards.Claim::piece)
                        .filter(piece->piece.craft()==null).map(ItemInstance::typeId).toList());
                if (i==0) {
                    assertTrue(game.claimKeys(player).isEmpty());
                    var received=game.accounts.getPossessions().load().pieces();
                    for (var claim:share.claims()) assertEquals(claim.piece(),received.get(claim.piece().id()));
                } else if (i==1) {
                    assertEquals(List.of(gear.id()),game.claimKeys(player));
                    assertFalse(game.accounts.getPossessions().load().pieces().containsKey(gear.id()));
                    game.free(player,fillers);
                }
                if (i>0) assertTrue(flag(game.collect(player,gear.id(),UUID.randomUUID().toString()),"confirmed"));
                game.wear(player,gear);
            }
            game.rest(participants.getFirst(),40);
            for (int i=0;i<2;i++) {
                var player=participants.get(i);
                var target=game.prepareHare(player,1);
                game.strike(player,target);
                var claims=game.lastShare(player).claims().stream().map(Rewards.Claim::piece).map(ItemInstance::typeId).toList();
                assertEquals(i==0?List.of("hare-fur"):List.of(),claims);
                assertEquals(2,game.rewards(player));
            }
            assertEquals(14,dice.bounds.size());
            assertTrue(dice.remaining.isEmpty());
            assertTrue(dice.bounds.stream().allMatch(bound->bound==1_000_000));
            System.out.println("AUTHORED_LOOT_ROLLS worn=mage/priest/warrior/rogue/paladin outcomes=both/gear/material/empty xp=5/11 autos=collected/full-retained");
        }
    }

    /** The checked wolf and alpha tables offer at most one grade and observe every published endpoint.
     * @throws Exception if the checked package cannot be read */
    @Test
    void authoredWolfAndAlphaQualityBoundaries() throws Exception {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("bundle"));
        var project=WorldProject.fromDefinitions(snapshot.edition().definitions());
        var released=AuthoredStartup.load(snapshot).loot().tables();
        var wolf=project.resolve(WorldProject.Kind.LOOT_TABLES,"loot:Settlements/Wolf").definition();
        var alpha=project.resolve(WorldProject.Kind.LOOT_TABLES,"loot:Settlements/Alpha").definition();
        var owner=UUID.randomUUID();
        var profile=new GradeProbe(owner,released.get(wolf.id()));
        profile.check(499999,29999,true,Craft.Quality.POOR,1);
        profile.check(500000,30000,false,Craft.Quality.COMMON,1);
        profile.check(500000,34999,false,Craft.Quality.COMMON,1);
        profile.check(500000,35000,false,null,0);
        var leader=new GradeProbe(owner,released.get(alpha.id()));
        leader.check(749999,49999,true,Craft.Quality.POOR,1);
        leader.check(750000,50000,false,Craft.Quality.COMMON,1);
        leader.check(750000,69999,false,Craft.Quality.COMMON,1);
        leader.check(750000,70000,false,Craft.Quality.UNCOMMON,3);
        leader.check(750000,72499,false,Craft.Quality.UNCOMMON,3);
        leader.check(750000,72500,false,null,0);
        System.out.println("AUTHORED_WOLF_GRADES wolf=30000/35000 alpha=50000/70000/72500 greenItemLevel=3");
    }

    /** @param owner checked eligible solo character @param table actual loaded wolf or alpha table */
    private record GradeProbe(UUID owner,AuthoredLoot.Table table) {
        /** @param material independent material mark @param gear independent gear mark @param fur expected material result
         * @param grade expected single equipment grade or null @param level expected released item level */
        void check(int material,int gear,boolean fur,Craft.Quality grade,int level) {
            var marks=new Marks(material,gear);
            var claims=Rewards.draw(table,owner,Profession.MAGE,Map.of(owner,0),marks,1,Rewards.WEEK);
            var pieces=claims.stream().map(Rewards.Claim::piece).toList();
            assertEquals(fur?List.of("wolf-fur"):List.of(),pieces.stream().filter(piece->piece.craft()==null)
                    .map(ItemInstance::typeId).toList());
            var armour=pieces.stream().filter(piece->piece.craft()!=null).toList();
            assertEquals(grade==null?List.of():List.of(grade),armour.stream().map(piece->piece.craft().quality()).toList());
            if (grade!=null) assertEquals(level,armour.getFirst().craft().itemLevel());
            assertTrue(marks.remaining.isEmpty());
        }
    }

    /** @param at disposable path @param snapshot approved sample edition @return initialized database
     * @throws Exception on migration or world validation failure */
    public static Database database(Path at,ContentPackage.Snapshot snapshot) throws Exception {
        var database=new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2","JADV_ACCOUNT_LEVEL","jadventure",
                "JADV_DB_PATH",at.toString()));
        database.migrate();
        if (snapshot!=null) {
            boolean installed=database.transaction(connection->WorldContentStore.initialize(connection,snapshot));
            assertTrue(installed);
        }
        return database;
    }

    /** @param response authorized ordinary window @param key released boolean @return reported value */
    public static boolean flag(Struct response,String key) { return response.getFieldsOrThrow(key).getBoolValue(); }

    private static Set<UUID> eligible(Participation.Victory victory) {
        return victory.records().values().stream().filter(Participation.Record::eligible).map(Participation.Record::actor)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Struct questChapter(Struct book,UUID run) {
        return rows(book,"chapters").stream().filter(row->text(row,"run").equals(run.toString())).findFirst().orElseThrow();
    }

    public static Struct marketOffer(Struct menu,String item) {
        return rows(menu,"offers").stream().filter(row->text(row,"id").equals(item)).findFirst().orElse(null);
    }

    private static Set<ItemInstance> ownedPieces(ItemStock stock,String owner) {
        return stock.pieces().values().stream().filter(piece->owner.equals(piece.owner())).collect(Collectors.toUnmodifiableSet());
    }

    private static boolean isQuestFind(Struct item) { return item.containsFields("quest") && flag(item,"quest"); }

    private static List<Struct> questFinds(Struct loot) { return rows(loot,"items").stream().filter(AuthoredLootH2Test::isQuestFind).toList(); }

    private static List<Struct> questItems(Struct journal) { return journal.containsFields("questItems")?rows(journal,"questItems"):List.of(); }

    public static FindSelection findFor(Struct loot) {
        var finds=questFinds(loot);
        assertEquals(1,finds.size());
        var row=finds.getFirst();
        return new FindSelection(text(row,"key"),UUID.fromString(text(loot,"attempt")),index(row,"quantity"));
    }

    private static Marks furOnly(int victories) {
        var marks=new int[victories*2];
        for (int i=0;i<marks.length;i+=2) {
            marks[i]=329999;
            marks[i+1]=999999;
        }
        return new Marks(marks);
    }

    /** Stage a private reward and bound find for bulk or dialogue fixtures without simulating unrelated victories. */
    public static QuestLoot.Find reserveQuestFixture(Connection c,Quests.Run run,String objective,int units,long now) throws SQLException {
        var authored=run.definition().authored().objectives().stream().filter(goal->goal.key().equals(objective)).findFirst().orElseThrow();
        UUID attempt=UUID.randomUUID();
        var share=new Rewards.Share(run.hero(),0,0,List.of());
        var result=new Rewards.Result(attempt,"quest-fixture",List.of(share));
        try (var victory=c.prepareStatement("INSERT INTO game_world.victory VALUES (?,?,?)")) {
            victory.setObject(1,attempt);
            victory.setLong(2,now);
            victory.setString(3,CatalogStore.encode(result));
            victory.executeUpdate();
        }
        try (var reward=c.prepareStatement("INSERT INTO game_world.reward VALUES (?,?,?,?)")) {
            reward.setObject(1,run.hero());
            reward.setObject(2,attempt);
            reward.setLong(3,now);
            reward.setString(4,CatalogStore.encode(share));
            reward.executeUpdate();
        }
        var found=new QuestLoot.Find(UUID.randomUUID(),run.hero(),attempt,run.id(),objective,authored.item(),units,"Hasenohr");
        QuestLoot.reserve(c,found);
        return found;
    }

    /** @param response authorized ordinary window @return sorted private item ids */
    private static List<String> itemKeys(Struct response) {
        return rows(response,"items").stream().map(item->text(item,"key")).sorted().toList();
    }

    /** @param actor ordinary observation @param x expected position @param y expected position @return distance */
    private static double distance(Actor actor,double x,double y) { return Math.hypot(actor.x()-x,actor.y()-y); }

    /** @param owner runtime class @param name test fixture member @return controlled field
     * @throws ReflectiveOperationException if the fixture changes */
    private static Field field(Class<?> owner,String name) throws ReflectiveOperationException {
        var field=owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    /** @param hero verified ordinary character @param login disposable login @param password disposable password
     * @param token current control permit */
    public record Player(Hero hero,String login,String password,String token) {}

    /** @param body original target's incarnation @param actor personally released reference at attack */
    public record Target(UUID body,Actor actor) {}

    /** @param item original selector @param request original client id @param attempt echoed personal corpse scope */
    private record Collect(String item,String request,UUID attempt) {}

    private record SpawnTiming(long defeatedAt,long ready) {
        long durationMillis() { return (ready-defeatedAt)*Party.STEP_MILLIS; }
    }

    public record Counter(String reference,String key,UUID body) {}

    public record FindSelection(String key,UUID attempt,int quantity) {}

    private record PurgeFixture(List<UUID> sameScope,UUID otherTarget,UUID otherRun,UUID otherOwner) {}

    /** Accepted boundary marks on the two ordinary reward channels, independent of combat dice. */
    public static final class Marks extends Random {
        public final ArrayDeque<Integer> remaining=new ArrayDeque<>();
        public final List<Integer> bounds=new ArrayList<>();

        /** @param marks exact material and equipment rolls in each victory */
        public Marks(int... marks) { for (int mark:marks) remaining.add(mark); }

        @Override public int nextInt(int bound) {
            bounds.add(bound);
            int mark=remaining.removeFirst();
            assertTrue(mark>=0 && mark<bound);
            return mark;
        }

        @Override public long nextLong(long bound) { return 0; }
    }

    /** Disposable game using the normal authenticated, personally projected account interface. */
    public static final class World implements AutoCloseable {
        public final Database database;
        public final Accounts accounts;
        public final Sessions sessions;
        public final VisitClock clock;

        /** @param database caller's isolated authorized store @param clock controlled wall clock */
        public World(Database database,VisitClock clock) {
            this.database=database;
            this.clock=clock;
            database.retain();
            accounts=new Accounts(database);
            sessions=new Sessions(accounts,clock);
            sessions.getWorlds().populationSeed(753173L);
            sessions.getWorlds().restartAuthored();
            sessions.getWorlds().start(null);
        }

        /** @param marks the verified source used only to force boundary cases */
        public void draws(Marks marks) { accounts.getRewards().authoredDraws(attempt->marks); }

        /** @param name displayed character label @param vocation ordinary playable class @return active ordinary visitor */
        public Player create(String name,String vocation) { return create(name,vocation,"human"); }

        public Player create(String name,String vocation,String race) {
            var login="loot-"+name.toLowerCase(Locale.ROOT);
            var password=Passwords.token();
            accounts.create(login,password,false,false,false);
            var token=sessions.login(login,password,false).token();
            var hero=sessions.roster(token,"create",Roster.command(name,race,null).choose(vocation)).heroes().getFirst();
            assertEquals(hero.id(),sessions.roster(token,"enter",Roster.command("","",hero.id())).selected());
            assertFalse(sessions.privileged(token));
            assertTrue(flag(loot(new Player(hero,login,password,token)),"automatic"));
            assertFalse(flag(sessions.belongings(token,data("action","lootPreference","automatic",false)),"automatic"));
            sessions.arrivalReady(token);
            return new Player(hero,login,password,token);
        }

        /** @param saved ordinary account from a released session @return same character after authentication */
        public Player connect(Player saved) {
            var token=sessions.login(saved.login,saved.password,false).token();
            assertEquals(saved.hero.id(),sessions.roster(token,"enter",Roster.command("","",saved.hero.id())).selected());
            return new Player(saved.hero,saved.login,saved.password,token);
        }

        /** @param player authorized visitor @return current authoritative simulation */
        public Party party(Player player) { return sessions.getWorlds().party(player.hero.id()); }

        public void invite(Player leader,Player guest) {
            sessions.social(leader.token,data("action","invite","name",guest.hero.name()));
            var invitation=rows(social(guest),"offers").getFirst();
            sessions.social(guest.token,data("action","accept","key",text(invitation,"key")));
        }

        void leaveCircle(Player player) { sessions.social(player.token,data("action","leave")); }

        List<Struct> privateRewards(Player player) {
            return rows(social(player),"messages").stream().filter(row->text(row,"body").contains("Belohnung")).toList();
        }

        public AtomicReference<Participation.Victory> observeVictory(Player actor) {
            var captured=new AtomicReference<Participation.Victory>();
            var publish=sessions.getWorlds().reward();
            sessions.getWorlds().onReward((owner,message)->{
                captured.compareAndSet(null,party(actor).victory());
                publish.accept(owner,message);
            });
            return captured;
        }

        /** @param player request owner @return their authorized independent claim window */
        public Struct loot(Player player) { return sessions.belongings(player.token,data("action","loot")); }

        public Struct journal(Player player) { return sessions.belongings(player.token,data("action","journal")); }

        Struct victoryLoot(Player player,UUID attempt) {
            return sessions.belongings(player.token,data("action","loot","attempt",attempt.toString()));
        }

        void seedHeldEars(Player owner,Quests.Run run,int units) throws SQLException {
            for (int remaining=units;remaining>0;remaining-=2) {
                int quantity=Math.min(2,remaining);
                var placed=database.transaction(c->reserveQuestFixture(c,run,EARS,quantity,clock.millis()));
                assertTrue(flag(collect(owner,placed.id().toString(),UUID.randomUUID().toString(),placed.attempt()),"confirmed"));
            }
        }

        public UUID abandonQuest(Player owner,Quests.Run run) {
            var proposed=sessions.belongings(owner.token,data("action","quest","mode","preview","run",run.id().toString()));
            assertEquals("preview",text(proposed,"state"));
            var confirmed=sessions.belongings(owner.token,data("action","quest","mode","confirm","run",run.id().toString(),"key",text(proposed,"key")));
            assertEquals("done",text(confirmed,"state"));
            assertEquals("ABANDONED",text(confirmed,"status"));
            return UUID.fromString(text(confirmed,"run"));
        }

        void assertGroupEars(List<Player> members,Map<UUID,Quests.Run> runs,List<Integer> after,UUID abandoned) throws SQLException {
            for (int i=0;i<members.size();i++) {
                var owner=members.get(i);
                var expected=runs.get(owner.hero.id());
                assertEquals(0,questPending(expected.id(),EARS));
                var current=soup(owner);
                if (expected.id().equals(abandoned)) {
                    assertEquals(0,questUnits(expected.id(),EARS));
                    assertNull(current);
                    assertTrue(database.transaction(c->Quests.history(c,owner.hero.id())).stream()
                            .anyMatch(run->run.id().equals(abandoned) && run.status()==Quests.Status.ABANDONED));
                } else {
                    assertEquals(expected.id(),current.id());
                    assertEquals(after.get(i).intValue(),current.count("GATHER:hare-ear#ears"));
                    assertEquals(after.get(i).intValue(),questUnits(expected.id(),EARS));
                    assertEquals(after.get(i)==10?Quests.Status.READY:Quests.Status.ACTIVE,current.status());
                }
            }
        }

        void assertFiveEars(Player player,UUID run) throws SQLException {
            var active=soup(player);
            assertEquals(run,active.id());
            assertEquals(Quests.Status.ACTIVE,active.status());
            assertEquals(5,active.count("GATHER:hare-ear#ears"));
            var book=journal(player);
            var chapter=questChapter(book,run);
            assertTrue(flag(chapter,"pinned"));
            assertTrue(text(chapter,"pinLabel").contains("5/10"));
            var held=rows(book,"questItems").getFirst();
            assertEquals(run.toString(),text(held,"run"));
            assertEquals(5,index(held,"units"));
        }

        public Quests.Run soup(Player player) throws SQLException {
            return database.transaction(c->Quests.open(c,player.hero.id(),SOUP.toString()));
        }

        public Quests.Run acceptSoup(Player player) throws Exception {
            String reference=service(player,"COOK");
            var menu=sessions.belongings(player.token,data("action","cook","mode","menu","reference",reference));
            var preview=sessions.belongings(player.token,data("action","cook","mode","preview","reference",reference,
                    "id","accept","key",text(menu,"key")));
            var confirm=sessions.belongings(player.token,data("action","cook","mode","confirm","reference",reference,"key",text(preview,"key")));
            var accepted=soup(player);
            assertEquals(accepted.id().toString(),text(confirm,"run"));
            return accepted;
        }

        public String service(Player player,String role) throws IOException {
            var npc=party(player).inhabitants().stream().filter(body->body.role().equals(role)).findFirst().orElseThrow();
            landNear(player,npc.position());
            for (int step=0;step<650 && party(player).retained(player.hero.id());step++) rest(player,1);
            sessions.tick();
            var seen=frame(player,null).actors().stream().filter(actor->Actor.ServiceRole.valueOf(role)==actor.serviceRole() && actor.reference()>0
                    && distance(actor,npc.position().x(),npc.position().y())<0.25).findFirst().orElseThrow();
            assertNotNull(party(player).serviceContact(player.hero.id(),seen.reference(),role));
            return Long.toString(seen.reference());
        }

        Party.ServiceContact serviceBody(Player player,String role) throws IOException {
            return party(player).serviceContact(player.hero.id(),Long.parseLong(service(player,role)),role);
        }

        public Counter counter(Player player) throws IOException {
            String reference=service(player,"MERCHANT");
            long actor=Long.parseLong(reference);
            var live=party(player).serviceContact(player.hero.id(),actor,"MERCHANT");
            var market=sessions.getWorlds().merchant(player.hero.id(),sessions.getWorlds().stay(player.hero.id()),actor);
            return new Counter(reference,market.authored().merchant().key(),live.incarnation());
        }

        public Struct marketMenu(Player player,Counter counter) {
            return sessions.belongings(player.token,data("action","market","mode","menu","reference",counter.reference()));
        }

        public Struct marketPreview(Player player,Counter counter,String item) {
            return sessions.belongings(player.token,data("action","market","mode","preview","reference",counter.reference(),
                    "cart",List.of(data("id",item,"count",1))));
        }

        public Struct marketAnswer(Player player,String mode,String key) {
            return sessions.belongings(player.token,data("action","market","mode",mode,"key",key));
        }

        public List<Buyback.Entry> escrow(Player player,Counter counter) throws SQLException {
            return database.transaction(c->List.copyOf(new Buyback(c,player.hero.id(),counter.key(),clock.millis()).getActive()));
        }

        public void takePublicRoadToOrcs(Player player) throws IOException {
            var source=party(player);
            var id=player.hero.id();
            var old=sessions.getWorlds().stay(id);
            source.intervene("teleport",id.toString(),new Point(125.0,63.5),"",change->{});
            frame(player,new Command("move",UUID.randomUUID().toString(),"",126.9,63.5));
            await(()->party(player)!=source,60,"The avatar did not cross the public road trigger");
            assertNotEquals(old,sessions.getWorlds().stay(id));
            assertEquals(party(player).level(),sessions.relocationDetail(player.token).roster().level());
            assertEquals(new Point(3.5,63.5),sessions.getWorlds().location(id).point());
            frame(player,null);
            sessions.arrivalReady(player.token);
        }

        void fallToOrcAnimals(Player player) throws IOException {
            var id=player.hero.id();
            var local=party(player);
            await(()->!local.arrivalQuiet(id),120,"The road's arrival protection did not end");
            var alpha=local.inhabitants().stream().filter(body->body.alive() && body.role().equals("ALPHA")).findFirst().orElseThrow();
            landNear(player,alpha.position());
            assertFalse(sessions.getWorlds().area(id).content().protectedAt(local.point(id)));
            assertTrue(frame(player,null).actors().stream().anyMatch(actor->actor.animal()==AnimalAppearance.ALPHA
                    && actor.inspection()!=null && actor.inspection().lifePercent()>0 && distance(actor,alpha.position().x(),alpha.position().y())<0.25));
            int before=local.abilities(id).amount("Leben");
            assertTrue(before>0);
            await(()->local.abilities(id).amount("Leben")<before,160,"An actual actor at the alpha encounter never damaged the avatar");
            await(()->!local.living(id),600,"The Orc encounter never settled an ordinary death");
            assertEquals(Revival.Phase.DEAD,local.abilities(id).life().phase());
        }

        void reviveAtVisitedPoint(Player player,Point expected) {
            var id=player.hero.id();
            var local=party(player);
            await(()->local.choices(id).stream().anyMatch(choice->choice.route()==Revival.Route.POINT),260,
                    "The settlement's ordinary revival did not become available");
            var point=local.choices(id).stream().filter(choice->choice.route()==Revival.Route.POINT).findFirst().orElseThrow();
            assertEquals(expected,point.point());
            var battle=sessions.belongings(player.token,data("action","battle","reference",""));
            assertTrue(rows(battle,"offers").stream().anyMatch(row->text(row,"key").equals(point.id().toString())));
            var result=sessions.belongings(player.token,data("action","revive","choice",point.id().toString(),"reference",""));
            assertEquals("revived",text(result,"decision"));
            assertTrue(local.living(id));
            assertSame(local,party(player));
            assertEquals(new Party.Location(local.level(),expected),sessions.getWorlds().location(id));
        }

        void await(BooleanSupplier done,int steps,String failure) {
            for (int step=0;step<steps && !done.getAsBoolean();step++) advance(1);
            assertTrue(done.getAsBoolean(),failure);
        }

        void advance(int steps) {
            for (int step=0;step<steps;step++) {
                clock.advance(Party.STEP_MILLIS);
                sessions.tick();
            }
        }

        void advancePopulationTo(Player player,long step) {
            var local=party(player);
            assertTrue(step>=local.step());
            for (long remaining=step-local.step();remaining>0;remaining--) {
                clock.advance(Party.STEP_MILLIS);
                sessions.getWorlds().tick(true);
            }
            assertEquals(step,local.step());
        }

        void crossHuntingBoundary(Player player,Point goal,boolean inside) throws IOException {
            assertNotEquals(inside,onHareGround(player));
            frame(player,new Command("move",UUID.randomUUID().toString(),"",goal.x(),goal.y()));
            for (int step=0;step<150 && onHareGround(player)!=inside;step++) advance(1);
            assertEquals(inside,onHareGround(player),()->"Move "+goal+" ended at "+party(player).point(player.hero.id())+
                    " · "+party(player).view(player.hero.id()).notice());
        }

        boolean onHareGround(Player player) {
            var point=party(player).point(player.hero.id());
            return Math.hypot(point.x()-50.5,point.y()-54.5)<=7;
        }

        Map<UUID,Long> huntingActivity(Player observer) throws ReflectiveOperationException {
            var demand=field(Party.class,"spawnDemand").get(party(observer));
            var grounds=(Map<?,?>)field(demand.getClass(),"activity").get(demand);
            for (var entry:grounds.entrySet()) {
                if (!"HareGround".equals(field(entry.getKey().getClass(),"placement").get(entry.getKey()))) continue;
                var result=new LinkedHashMap<UUID,Long>();
                ((Map<?,?>)entry.getValue()).forEach((id,step)->result.put((UUID)id,(Long)step));
                return Map.copyOf(result);
            }
            return Map.of();
        }

        SpawnTiming timing(Player observer,Population.Resident resident) throws ReflectiveOperationException {
            var slots=(Map<?,?>)field(Party.class,"population").get(party(observer));
            for (var slot:slots.values()) {
                var next=(Population.Slot)field(slot.getClass(),"next").get(slot);
                if (next.placement().equals(resident.placement()) && next.slot()==resident.slot()) {
                    return new SpawnTiming(field(slot.getClass(),"defeatedAt").getLong(slot),field(slot.getClass(),"ready").getLong(slot));
                }
            }
            throw new AssertionError("Missing authored slot "+resident.placement()+"/"+resident.slot());
        }

        Population.Resident slotResident(Player observer,Population.Resident original) {
            return party(observer).inhabitants().stream().filter(npc->npc.placement().equals(original.placement()) && npc.slot()==original.slot())
                    .findFirst().orElseThrow();
        }

        Population.Resident waitingHare(Player player) throws Exception {
            advance(36);
            var target=prepareHare(player,1,true,true);
            strike(player,target);
            return resident(player,target.body);
        }

        Population.Resident finishHare(Player player,UUID exact) throws Exception {
            advance(36);
            var actor=liveHare(player,exact);
            controlHare(party(player),exact,true);
            strike(player,new Target(exact,actor));
            return resident(player,exact);
        }

        public void huntingPoint(Player player,int index) {
            huntingPoint(player,index,new Point(50.5,54.5));
        }

        void huntingPoint(Player player,int index,Point ground) {
            var local=party(player);
            for (int attempt=0;attempt<16;attempt++) {
                double angle=(index*2+attempt)*Math.PI/8;
                double radius=attempt<8?4.5:6;
                var point=new Point(ground.x()+radius*Math.cos(angle),ground.y()+radius*Math.sin(angle));
                try {
                    local.intervene("teleport",player.hero.id().toString(),point,"",change->{});
                    return;
                } catch (IllegalArgumentException blocked) { /* Another checked position may be free. */ }
            }
            throw new AssertionError("No clear group position on the published hare ground");
        }

        Population.Resident resident(Player player,UUID exact) {
            return party(player).inhabitants().stream().filter(npc->npc.incarnation().equals(exact)).findFirst().orElseThrow();
        }

        Actor liveHare(Player observer,UUID exact) throws IOException {
            var npc=resident(observer,exact);
            return frame(observer,null).actors().stream().filter(a->a.animal()==AnimalAppearance.HARE && a.harmfulTarget()
                    && distance(a,npc.position().x(),npc.position().y())<0.05).findFirst().orElseThrow();
        }

        void releaseRepeated(Player player,Actor observed) throws IOException {
            releaseStrike(player,observed,"attack");
        }

        void releaseOnce(Player player,Actor observed) throws IOException { releaseStrike(player,observed,"once"); }

        private void releaseStrike(Player player,Actor observed,String action) throws IOException {
            var started=frame(player,new Command(action,UUID.randomUUID().toString(),Long.toString(observed.reference()),0,0));
            assertNotEquals("Noch nicht bereit",started.notice());
        }

        public Target huntLiveHare(Player player) throws IOException {
            return huntLiveHare(player,new Point(50.5,54.5));
        }

        Target huntLiveHare(Player player,Point centre) throws IOException {
            var id=player.hero.id();
            var local=party(player);
            var life=local.abilities(id);
            await(()->life.amount("Leben")==life.maximum("Leben"),2_400,"The avatar did not recover between hare hunts");
            advance(36);
            var hare=local.inhabitants().stream().filter(npc->npc.role().equals("HARE") && npc.alive() && npc.level()==1)
                    .min(java.util.Comparator.comparingDouble(npc->Math.hypot(npc.position().x()-centre.x(),npc.position().y()-centre.y())))
                    .orElseThrow();
            var selected=hareApproach(player,hare,centre);
            var admitted=frame(player,new Command("attack",UUID.randomUUID().toString(),Long.toString(selected.reference()),0,0));
            assertNotEquals("Noch nicht bereit",admitted.notice());
            int lowest=hare.life();
            for (int step=0;step<960 && local.living(id);step++) {
                advance(1);
                var current=local.inhabitants().stream().filter(npc->npc.incarnation().equals(hare.incarnation())).findFirst().orElseThrow();
                lowest=Math.min(lowest,current.life());
                if (!current.alive()) {
                    sessions.tick();
                    return new Target(hare.incarnation(),selected);
                }
            }
            throw new AssertionError("The identified hare never fell (lowest life "+lowest+", avatar life "+life.amount("Leben")+
                    ", last message "+frame(player,null).notice()+")");
        }

        private Actor hareApproach(Player player,Population.Resident hare,Point ground) throws IOException {
            var local=party(player);
            var original=hare.position();
            for (int i=0;i<16;i++) {
                double angle=i*Math.PI/8;
                var point=new Point(original.x()+1.2*Math.cos(angle),original.y()+1.2*Math.sin(angle));
                if (Math.hypot(point.x()-ground.x(),point.y()-ground.y())>=6.5) continue;
                try { local.intervene("teleport",player.hero.id().toString(),point,"",change->{}); }
                catch (IllegalArgumentException blocked) { continue; }
                var known=frame(player,null).actors().stream().filter(a->a.animal()==AnimalAppearance.HARE && a.harmfulTarget()
                        && a.inspection().level()==1 && a.inspection().lifePercent()==100 && distance(a,original.x(),original.y())<0.05)
                        .findFirst().orElse(null);
                if (known!=null) return known;
            }
            throw new AssertionError("No personally identified level-one hare from a checked standing point in the hunting ground");
        }

        Struct hareLoot(Player player) throws Exception { return hareCorpse(player,defeatHare(player)); }

        public Struct hareCorpse(Player player,Target target) throws IOException {
            var local=party(player);
            var observed=local.lootCorpse(player.hero.id(),target.actor.key());
            if (observed!=null && observed.incarnation().equals(target.body)) return atCorpse(player,target.actor.key());
            var remains=local.inhabitants().stream().filter(npc->npc.incarnation().equals(target.body) && !npc.alive()).findFirst().orElseThrow();
            landNear(player,remains.position());
            var corpse=frame(player,null).actors().stream().filter(Actor::lootCorpse).filter(actor->{
                var match=local.lootCorpse(player.hero.id(),actor.key());
                return match!=null && match.incarnation().equals(target.body);
            }).findFirst().orElseThrow();
            return atCorpse(player,corpse.key());
        }

        public Target defeatHare(Player player) throws Exception {
            rest(player,110);
            sessions.tick();
            var living=party(player).inhabitants().stream().filter(npc->npc.role().equals("HARE") && npc.alive())
                    .findFirst().orElseThrow();
            var target=prepareHare(player,living.level());
            strike(player,target);
            sessions.tick();
            return target;
        }

        public int questUnits(UUID run,String objective) throws SQLException { return database.transaction(c->QuestLoot.units(c,run,objective)); }

        public long questPending(UUID run,String objective) throws SQLException { return database.transaction(c->QuestLoot.pending(c,run,objective)); }

        public Set<UUID> questClaimIds(Player player) throws SQLException {
            return database.transaction(c->{
                try (var query=c.prepareStatement("SELECT id FROM game_world.quest_find WHERE hero_id=?")) {
                    query.setObject(1,player.hero.id());
                    try (var rows=query.executeQuery()) {
                        var ids=new java.util.HashSet<UUID>();
                        while (rows.next()) ids.add(rows.getObject(1,UUID.class));
                        return Set.copyOf(ids);
                    }
                }
            });
        }

        Quests.Run otherRun(Quests.Run run) throws SQLException {
            var original=run.definition().authored();
            var primary=original.objectives().stream().filter(goal->goal.key().equals(EARS)).findFirst().orElseThrow();
            var alternate=original.objectives().stream().filter(goal->goal.key().equals("other")).findFirst().orElseThrow();
            var objective=new AuthoredDialogue.Objective(primary.key(),primary.label(),primary.kind(),primary.evidence(),alternate.source(),
                    primary.item(),primary.itemType(),primary.required(),primary.quantities(),primary.itemName());
            var definition=Quests.definition(new AuthoredDialogue.Quest(UUID.randomUUID(),1,"Kontrollquest","",true,List.of(objective),0,0,List.of(),Map.of()),1);
            return database.transaction(c->{
                Quests.publish(c,definition);
                return Quests.acceptOffered(c,run.hero(),definition,UUID.randomUUID());
            });
        }

        void assertExclusiveCannotLeave(Player hunter,Player peer,UUID collected) throws IOException {
            String id=collected.toString();
            String merchant=service(hunter,"MERCHANT");
            var menu=sessions.belongings(hunter.token,data("action","market","mode","menu","reference",merchant));
            assertTrue(rows(menu,"offers").stream().noneMatch(row->text(row,"id").equals(id)));
            assertEquals("Ware oder Menge ungültig",assertThrows(IllegalArgumentException.class,()->sessions.belongings(hunter.token,
                    data("action","market","mode","preview","reference",merchant,"cart",List.of(data("id",id,"count",1))))).getMessage());
            var location=party(hunter).locations().get(hunter.hero.id()).point();
            landNear(peer,location);
            var deal=sessions.belongings(hunter.token,data("action","exchange","mode","invite","name",peer.hero.name()));
            assertEquals(peer.hero.name(),text(deal,"peer"));
            assertFalse(rows(deal,"items").isEmpty());
            assertTrue(rows(deal,"items").stream().noneMatch(row->text(row,"id").equals(id)));
            assertEquals("Ware nicht verfügbar",assertThrows(IllegalArgumentException.class,()->sessions.belongings(hunter.token,
                    data("action","exchange","mode","edit","key",text(deal,"key"),"revision",index(deal,"revision"),"copper","0",
                            "pieces",List.of(data("id",id,"count",1))))).getMessage());
            sessions.belongings(hunter.token,data("action","exchange","mode","cancel","key",text(deal,"key"),"revision",index(deal,"revision")));
            var inventory=sessions.belongings(hunter.token,data("action","read"));
            for (String action:List.of("drop","store")) {
                String consent=action.equals("drop")?"CONFIRMED":"NONE";
                assertEquals("Stück nicht verfügbar",assertThrows(IllegalArgumentException.class,()->sessions.belongings(hunter.token,
                        data("action",action,"id",id,"request",UUID.randomUUID().toString(),"target","","units",1,"consent",consent,
                                "version",text(inventory,"version")))).getMessage());
            }
            assertFalse(accounts.getPossessions().load().pieces().containsKey(id));
        }

        /** @param player request owner @param key actual living personal observation key for the defeated body
         * @return the scoped personal reward projection */
        Struct atCorpse(Player player,String key) {
            return sessions.belongings(player.token,data("action","loot","reference",key));
        }

        /** @param player request owner @param item exact id or all @param request original client id
         * @param attempt optional echoed corpse scope @return collection or immutable prior receipt */
        public Struct collect(Player player,String item,String request,UUID... attempt) {
            return sessions.belongings(player.token,request("collect",item,request,attempt));
        }

        /** @param player request owner @param item exact id or all @param request original client id
         * @param attempt optional echoed corpse scope @return read-only exact collection receipt */
        Struct checkClaim(Player player,String item,String request,UUID... attempt) {
            return sessions.belongings(player.token,request("claimReceipt",item,request,attempt));
        }

        /** @param action ordinary collection action @param item exact selector @param request original id
         * @param attempt optional echoed scope @return permitted account body */
        private static Struct request(String action,String item,String request,UUID... attempt) {
            return attempt.length==0?data("action",action,"item",item,"request",request)
                    :data("action",action,"item",item,"request",request,"attempt",attempt[0].toString());
        }

        /** @param player observer ordinarily receives only their own permitted messages @return current social response */
        public Struct social(Player player) { return sessions.social(player.token,data("action","read")); }

        /** @param player verified recipient @return the current private item IDs */
        List<String> claimKeys(Player player) { return itemKeys(loot(player)); }

        /** @param player ordinary owner @param command ordinary action, or null for a full read
         * @return wire-delivered personal frame
         * @throws IOException if the account packet cannot be reconstructed */
        public Frame frame(Player player,Command command) throws IOException {
            var request=AccountPacket.command(1,command==null?"frame":"play","","","","")
                    .withPlay(Play.request(command,0));
            var reply=sessions.play(player.token,request,new Updates());
            var frame=new Updates().apply(AccountPacket.decode(request.withPlay(reply).encode(),true).play());
            assertNotNull(frame);
            return frame;
        }

        /** @param player observer @param key original personal observation key @return the visible corpse
         * @throws IOException if wire reconstruction fails */
        Actor corpse(Player player,String key) throws IOException {
            return frame(player,null).actors().stream().filter(a->a.key().equals(key)).findFirst().orElseThrow();
        }

        /** @param player assigned hunter @param level checked drawn NPC level @return original live target and its own reference
         * @throws Exception if the checked terrain or local fixture has changed */
        Target prepareHare(Player player,int level) throws Exception { return prepareHare(player,level,true); }

        Target prepareHare(Player player,int level,boolean lethalFirst) throws Exception { return prepareHare(player,level,lethalFirst,!lethalFirst); }

        private Target prepareHare(Player player,int level,boolean lethalFirst,boolean central) throws Exception {
            var party=party(player);
            var present=party.inhabitants().stream().filter(npc->npc.role().equals("HARE") && npc.alive() && npc.level()==level);
            var ground=new Point(50.5,54.5);
            var resident=(central?present.min(java.util.Comparator.comparingDouble(npc->
                    Math.hypot(npc.position().x()-ground.x(),npc.position().y()-ground.y()))):present.findFirst()).orElseThrow();
            Actor actor;
            if (!central) {
                landNear(player,resident.position());
                actor=liveHare(player,resident.incarnation());
            } else actor=hareApproach(player,resident,ground);
            controlHare(party,resident.incarnation(),lethalFirst);
            return new Target(resident.incarnation(),actor);
        }

        private void controlHare(Party party,UUID identity,boolean lethalFirst) throws ReflectiveOperationException {
            for (Object body:(List<?>)field(Party.class,"residents").get(party)) {
                if (!body.getClass().getName().equals("de.jadventure.world.encounter.ResidentNpc")) continue;
                var method=body.getClass().getDeclaredMethod("snapshot");
                method.setAccessible(true);
                var status=(Population.Resident)method.invoke(body);
                if (!status.incarnation().equals(identity)) continue;
                var book=(Abilities)field(Class.forName("de.jadventure.world.combat.Body"),"book").get(body);
                if (lethalFirst) book.adjust("Leben",1-book.amount("Leben"),clock.millis());
                field(body.getClass(),"wanderAt").setLong(body,party.step()+120);
                field(Party.class,"rolls").set(party,new Random(1) {
                    @Override public int nextInt(int bound) { return bound-1; }
                });
                return;
            }
            throw new AssertionError("Missing body for the selected authored target");
        }

        /** @param player ordinary visitor @param target original positive reference and incarnation
         * @throws IOException if the normal action cannot be sent */
        public void strike(Player player,Target target) throws IOException {
            frame(player,new Command("once",UUID.randomUUID().toString(),Long.toString(target.actor.reference()),0,0));
            for (int step=0;step<24;step++) {
                clock.advance(Party.STEP_MILLIS);
                sessions.tick();
                if (party(player).inhabitants().stream().anyMatch(a->a.incarnation().equals(target.body) && !a.alive())) return;
            }
            fail("Confirmed ordinary attack never defeated the original hare");
        }

        /** @param player genuine visitor @param around stable original animal centre */
        public void landNear(Player player,Point around) {
            var offsets=List.of(new Point(-1.10,0),new Point(0,-1.10),new Point(1.10,0),new Point(0,1.10));
            for (var offset:offsets) {
                var point=new Point(around.x()+offset.x(),around.y()+offset.y());
                try {
                    party(player).intervene("teleport",player.hero.id().toString(),point,"",change->{});
                    return;
                } catch (IllegalArgumentException refused) { /* Another adjacent centre may be clear. */ }
            }
            throw new AssertionError("No checked standing point next to "+around);
        }

        /** Age the real corpse through its ordinary display lifetime without generating unrelated writes.
         * @param observer ordinary visitor in the original activation */
        void expireCorpse(Player observer) { rest(observer,30_000/Party.STEP_MILLIS+1); }

        /** @param observer keeper of the current simulation @param count logical turns without unrelated storage writes */
        public void rest(Player observer,int count) {
            var level=party(observer);
            for (int step=0;step<count;step++) {
                clock.advance(Party.STEP_MILLIS);
                level.tick(false);
            }
        }

        /** @param player ordinary recipient @param gear claimed improvement
         * @throws IOException if the ordinary equip response cannot be reconstructed */
        void wear(Player player,ItemInstance gear) throws IOException {
            rest(player,110);
            sessions.tick();
            var known=frame(player,null);
            assertTrue(known.inventory().contains(gear.id()));
            var result=frame(player,new Command("equip",UUID.randomUUID().toString(),gear.id(),0,0));
            var self=result.actors().stream().filter(a->a.observation()==0).findFirst().orElseThrow();
            assertEquals(gear.id(),self.slots().get("chest"),result.notice());
            assertTrue(accounts.getPossessions().load().pieces().get(gear.id()).equipped());
        }

        /** @param player ordinary owner @param rest XP before the ordinary attack
         * @throws Exception if the disposable progression fixture cannot be stored */
        void seedRest(Player player,long rest) throws Exception {
            database.transaction(connection->{
                var current=Progress.read(connection,player.hero.id());
                var next=new Progress.State(current.job(),current.level(),rest,current.points(),current.free(),current.stats(),current.practice());
                Progress.store(connection,player.hero.id(),next);
                return null;
            });
        }

        /** @param player authentic visitor @return durable progression after booking
         * @throws Exception if the store cannot be read */
        public Progress.State progress(Player player) throws Exception { return database.transaction(c->Progress.read(c,player.hero.id())); }

        /** @param attempt genuine original victory id @return committed result
         * @throws Exception if the store cannot be read */
        public Rewards.Booking prior(UUID attempt) throws Exception { return database.transaction(c->Rewards.prior(c,attempt)); }

        /** @param defeated preserved authoritative event @return the existing idempotent booking */
        Rewards.Booking replay(Participation.Victory defeated) {
            var source=sessions.getWorlds().authoredStartup().loot().tables().get(defeated.resident().lootTable());
            assertNotNull(source);
            return accounts.getRewards().bookAuthored(defeated,clock.millis(),source);
        }

        /** @param player originally eligible visitor @return only recorded share
         * @throws Exception if the durable history cannot be read */
        Rewards.Share onlyShare(Player player) throws Exception {
            assertEquals(1,rewards(player));
            return lastShare(player);
        }

        /** @param player originally eligible visitor @return newest private durable share
         * @throws Exception if the durable history cannot be read */
        public Rewards.Share lastShare(Player player) throws Exception {
            return database.transaction(c->{
                try (var query=c.prepareStatement("SELECT body FROM game_world.reward WHERE hero_id=? ORDER BY at_ms DESC,attempt FETCH FIRST ROW ONLY")) {
                    query.setObject(1,player.hero.id());
                    try (var rows=query.executeQuery()) {
                        assertTrue(rows.next());
                        return CatalogStore.decode(rows.getString(1),Rewards.Share.class);
                    }
                }
            });
        }

        /** @param player personal owner @return number of actually committed reward rows
         * @throws Exception if the history cannot be counted */
        public int rewards(Player player) throws Exception { return count("SELECT COUNT(*) FROM game_world.reward WHERE hero_id=?",player.hero.id()); }

        /** @param player original recipient @param attempt stable cause @return count of durable progress grants
         * @throws Exception if the ledger cannot be counted */
        int advancements(Player player,UUID attempt) throws Exception {
            return count("SELECT COUNT(*) FROM game_world.advancement WHERE hero_id=? AND cause=?",player.hero.id(),attempt);
        }

        /** @param sql fixed known read @param args verified row keys @return exact committed count
         * @throws Exception if the ledger cannot be counted */
        int count(String sql,UUID... args) throws Exception {
            return database.transaction(c->{
                try (var query=c.prepareStatement(sql)) {
                    for (int i=0;i<args.length;i++) query.setObject(i+1,args[i]);
                    try (var rows=query.executeQuery()) {
                        assertTrue(rows.next());
                        return rows.getInt(1);
                    }
                }
            });
        }

        /** @param player ordinary account with a real starter kit @return IDs of harmless fixture filler objects */
        List<String> fill(Player player) {
            var current=accounts.getPossessions().load();
            var owner=player.hero.id().toString();
            int slots=accounts.getPossessions().limits(current,owner).slots();
            int remaining=Math.toIntExact(slots-Packing.occupied(current,owner));
            var pieces=new LinkedHashMap<>(current.pieces());
            var fillers=new ArrayList<String>();
            for (int i=0;i<remaining;i++) {
                String id=UUID.randomUUID().toString();
                pieces.put(id,new ItemInstance(id,"ring",null,null,owner,false));
                fillers.add(id);
            }
            var filled=new ItemStock(current.spawns(),pieces,current.vacant());
            assertEquals(slots,Packing.occupied(filled,owner));
            assertTrue(accounts.getPossessions().commit(filled,null,null));
            return List.copyOf(fillers);
        }

        /** @param player owner of the expected filler items @param fillers known controlled fixture keys */
        void free(Player player,List<String> fillers) {
            var current=accounts.getPossessions().load();
            var pieces=new LinkedHashMap<>(current.pieces());
            for (String id:fillers) assertEquals(player.hero.id().toString(),pieces.remove(id).owner());
            assertTrue(accounts.getPossessions().commit(new ItemStock(current.spawns(),pieces,current.vacant()),null,null));
        }

        @Override public void close() {
            try {
                sessions.stop();
            } finally { database.release(); }
        }
    }
}
