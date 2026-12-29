package org.jadv.server.simulation;

import com.google.protobuf.Struct;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.stream.Stream;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.adapter.jdbc.M2DatabaseFixtures;
import org.jadv.server.character.Progress;
import org.jadv.server.reward.Rewards;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.account.AuthoredStartKitTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** Complete starter progression with the published map, live combat, private journal and durable payments. */
@Tag("JADV-171") @Tag("JADV-175") @Tag("JADV-176") @Tag("JADV-177") @Tag("JADV-178")
@Tag("JADV-185") @Tag("JADV-187") @Tag("JADV-191") @Tag("JADV-203")
final class M1ProgressionTest {
    /** Draw enough level-one hares in both settlements without changing their definitions or attributes. */
    private static final long SEED=92;
    /** All five weapon types of the actually issued class kits. */
    private static final List<Vocation> VOCATIONS=List.of(new Vocation("warrior","sword","Kurzschwert"),
            new Vocation("paladin","mace","Streitkolben"),new Vocation("rogue","dagger","Dolch"),
            new Vocation("mage","wand","Zauberstab"),new Vocation("priest","staff","Stab"));

    /** Test cases come from the packaged sample and two ordinary race selectors. */
    M1ProgressionTest() {}

    /** @param directory disposable H2 and packaged world paths @return all ten isolated combinations
     * @throws Exception on source package validation or creation failure */
    @TestFactory Stream<DynamicTest> minimumLootRuns(@TempDir Path directory) throws Exception {
        var snapshot=BundledWorldFixture.snapshot(directory.resolve("bundle"));
        System.out.printf("M1_PROGRESSION_FIXTURE edition=%s populationSeed=%d%n",snapshot.edition().fingerprint(),SEED);
        return Stream.of("human","orc").flatMap(race->VOCATIONS.stream().map(vocation->
                DynamicTest.dynamicTest(race+"/"+vocation.key(),()->compare(directory,snapshot,race,vocation))));
    }

    /** @param key ordinary class choice @param weapon ordinary issued main weapon @param offer part of the weapon's market label */
    private record Vocation(String key,String weapon,String offer) {}

    /** @param reference fresh permission from the ordinary frame @param resident original untouched specimen */
    private record Prey(long reference,Population.Resident resident) {}

    /** @param turns elapsed game ticks @param lostLifePercent share of starting life lost to the real fight */
    private record Fight(int turns,int lostLifePercent) {}

    /** @param reference current personal service selection @param menu original checked conversation */
    private record Conversation(String reference,Struct menu) {}

    /**
     * @param start starting settlement @param destination delivery settlement @param starter issued weapon
     * @param starterLevel level of the unchanged issued weapon @param wins distinct original full-health hares
     * @param ears personally collected pieces @param huntedXp experience before handing over the quest
     * @param level level after the quest @param remainingXp progress towards the following level
     * @param copper actual quest payment @param purchase paid and equipped upgrade
     */
    private record Progression(String start,String destination,String starter,int starterLevel,int wins,int ears,
                               long huntedXp,int level,long remainingXp,long copper,Purchase purchase) {}

    /** @param copper confirmed price @param balance remaining personal balance @param weapon owned upgrade type
     * @param level level of the successfully equipped item */
    private record Purchase(long copper,long balance,String weapon,int level) {}

    /**
     * @param base disposable parent @param sample exact common world @param race selected race @param vocation released class
     * @throws Exception on failed gameplay, persistence or account packet serialization
     */
    private static void compare(Path base,ContentPackage.Snapshot sample,String race,Vocation vocation) throws Exception {
        var directory=Files.createDirectories(base.resolve(race+"-"+vocation.key()));
        Progression embedded;
        try (var game=new StartGame(directory,sample,SEED)) {
            embedded=verify(game,race,vocation);
        }
        if (M2DatabaseFixtures.enabled()) {
            try (var game=new StartGame(M2DatabaseFixtures.prepared(race+"_"+vocation.key(),sample),SEED)) {
                assertEquals(embedded,verify(game,race,vocation));
            }
            System.out.printf("M2_M1_PARITY race=%s class=%s copper=%d remaining=%d equipped=%s itemLevel=%d%n",
                    race,vocation.key(),embedded.purchase().copper(),embedded.purchase().balance(),
                    embedded.purchase().weapon(),embedded.purchase().level());
        }
    }

    /**
     * @param game admitted world @param race selected race @param vocation released class
     * @return comparable personal outcome after proving the independent receipts and ownership links
     * @throws Exception on failed gameplay, persistence or account packet serialization
     */
    private static Progression verify(StartGame game,String race,Vocation vocation) throws Exception {
        var player=game.enter(race,vocation.key(),"Alva");
        var id=player.hero().id();
        assertFalse(game.sessions.privileged(player.token()));
        var initial=game.party(player);
        String birthplace=game.sessions.getWorlds().area(id).content().title();
        assertEquals(race.equals("human")?"Erlenbrunn":"Lehmspeer",birthplace);
        var entered=self(game.frame(player,null));
        assertEquals(1,entered.inspection().level());
        assertEquals(0,wallet(game,player));
        var starter=owned(game,player).stream().filter(item->item.id().equals(entered.slots().get("main"))).findFirst().orElseThrow();
        assertEquals(vocation.weapon(),starter.typeId());
        assertEquals(1,starter.craft().itemLevel());
        assertEquals(id,starter.craft().binding().key());
        var initialHares=initial.inhabitants().stream().filter(npc->npc.role().equals("HARE") && npc.level()==1 && npc.alive()).toList();
        assertTrue(initialHares.size()>=10);
        int fullHareLife=initialHares.getFirst().life();
        assertTrue(initialHares.stream().allMatch(npc->npc.life()==fullHareLife));

        game.accounts.getRewards().authoredDraws(attempt->choice(1_000_000,999_999));
        game.accounts.getRewards().questDraws(attempt->choice(10_000,0));
        request(game,player,data("action","lootPreference","automatic",false));
        var menu=cook(game,player,"OFFER");
        var accepted=confirm(game,player,menu,"accept");
        assertEquals("ACTIVE",text(accepted,"status"));
        String run=text(accepted,"run");
        var defeated=new HashSet<UUID>();
        int longestFight=0;
        int greatestLifeLoss=0;
        int gathered=0;
        for (int i=1;i<=10;i++) {
            var target=prey(game,player,defeated,fullHareLife);
            var fight=defeat(game,player,target,i);
            longestFight=Math.max(longestFight,fight.turns());
            greatestLifeLoss=Math.max(greatestLifeLoss,fight.lostLifePercent());
            assertTrue(defeated.add(target.resident().incarnation()));
            gathered=collect(game,player,run,i);
            assertEquals(5L*i,progress(game,player).rest(),"Five XP from every actual level-one hare");
            assertEquals(0,wallet(game,player));
            rest(game,player);
        }
        long huntingXp=progress(game,player).rest();
        assertEquals(50,huntingXp);
        assertEquals(1,self(game.frame(player,null)).inspection().level());
        assertEquals(starter.id(),self(game.frame(player,null)).slots().get("main"));
        assertTrue(owned(game,player).stream().allMatch(item->item.craft()==null || item.craft().itemLevel()==1));

        if (vocation.key().equals("warrior")) cross(game,player,race.equals("human"));
        var ready=cook(game,player,"READY");
        assertEquals(run,text(ready.menu(),"run"));
        var completed=confirm(game,player,ready,"deliver");
        assertEquals("DONE",text(completed,"status"));
        assertEquals(run,text(completed,"run"));
        assertTrue(text(completed,"message").contains("75 EP · 10 Kupfer"));
        assertEquals(completed,request(game,player,data("action","cook","mode","receipt","key",text(completed,"key"))));
        var reward=progress(game,player);
        assertEquals(2,reward.level());
        assertEquals(25,reward.rest());
        assertEquals(2,self(game.frame(player,null)).inspection().level());
        long questCopper=wallet(game,player);
        assertEquals(10,questCopper);
        var journal=request(game,player,data("action","journal","page",0));
        assertFalse(journal.containsFields("questItems"));
        assertEquals("DONE",text(cook(game,player,"DONE").menu(),"status"));
        var purchase=upgrade(game,player,vocation);
        String destination=game.sessions.getWorlds().area(id).content().title();
        assertEquals(vocation.key().equals("warrior"),initial!=game.party(player));
        System.out.printf("M1_PROGRESSION race=%s class=%s %s→%s full-level-one=%d quests=10×1 xp=50+75 level=2 cost=%d upgraded=%s maxFightMillis=%d maxLifeLossPercent=%d store=%s%n",
                race,vocation.key(),birthplace,destination,defeated.size(),purchase.copper(),purchase.weapon(),
                longestFight*Party.STEP_MILLIS,greatestLifeLoss,game.database.getSettings().getValues().get("JADV_DB_PROFILE"));
        return new Progression(birthplace,destination,starter.typeId(),starter.craft().itemLevel(),defeated.size(),gathered,
                huntingXp,reward.level(),reward.rest(),questCopper,purchase);
    }

    /** @param bound sole expected roll range @param value predetermined acceptance branch @return the separate loot stream */
    private static RandomGenerator choice(int bound,int value) {
        return new RandomGenerator() {
            @Override public int nextInt(int maximum) { assertEquals(bound,maximum); return value; }
            @Override public long nextLong() { throw new AssertionError("Unexpected loot draw"); }
        };
    }

    /** @param game active authority @param player authenticated visitor @param body wire request @return private reply */
    private static Struct request(StartGame game,Player player,Struct body) { return game.sessions.belongings(player.token(),body); }

    /** @param frame ordinary account projection @return the exact self row */
    private static Actor self(Frame frame) { return frame.actors().stream().filter(row->row.observation()==0).findFirst().orElseThrow(); }

    /** @param game active authority @param player verified owner @return committed progression @throws Exception on storage failure */
    private static Progress.State progress(StartGame game,Player player) throws Exception {
        return game.database.transaction(c->Progress.read(c,player.hero().id()));
    }

    /** @param game active authority @param player verified owner @return personal copper @throws Exception on storage failure */
    private static long wallet(StartGame game,Player player) throws Exception {
        return game.database.transaction(c->Rewards.money(c,player.hero().id(),0));
    }

    /** @param game active authority @param count logical turns processed by the ordinary server */
    private static void tick(StartGame game,int count) {
        for (int i=0;i<count;i++) {
            game.clock.advance(Party.STEP_MILLIS);
            game.sessions.tick();
        }
    }

    /** @param game active authority @param player actual visitor @param status expected personal stage @return fresh Koch contact
     * @throws IOException on an invalid ordinary frame */
    private static Conversation cook(StartGame game,Player player,String status) throws IOException {
        String reference=service(game,player,Actor.ServiceRole.COOK);
        var menu=request(game,player,data("action","cook","mode","menu","reference",reference));
        assertEquals("menu",text(menu,"state"));
        assertEquals(status,text(menu,"status"));
        return new Conversation(reference,menu);
    }

    /** @param game active authority @param player exact visitor @param initial current authenticated menu @param choice admitted row
     * @return the durable action receipt */
    private static Struct confirm(StartGame game,Player player,Conversation initial,String choice) {
        assertTrue(rows(initial.menu(),"rows").stream().anyMatch(row->text(row,"id").equals(choice)));
        var preview=request(game,player,data("action","cook","mode","preview","reference",initial.reference(),
                "key",text(initial.menu(),"key"),"id",choice));
        assertEquals("preview",text(preview,"state"));
        var done=request(game,player,data("action","cook","mode","confirm","reference",initial.reference(),"key",text(preview,"key")));
        assertEquals("done",text(done,"state"));
        return done;
    }

    /** @param game active authority @param player ordinary visitor @param role trusted published service selector
     * @return an authenticated personal service reference @throws IOException on an invalid ordinary frame */
    private static String service(StartGame game,Player player,Actor.ServiceRole role) throws IOException {
        var party=game.party(player);
        var npc=party.inhabitants().stream().filter(actor->actor.alive() && actor.role().equals(role.name())).findFirst().orElseThrow();
        for (var point:approaches(npc.position(),1.4)) {
            if (!approach(party,player,point)) continue;
            for (var actor:game.frame(player,null).actors()) if (actor.reference()>0 && actor.serviceRole()==role
                    && party.serviceContact(player.hero().id(),actor.reference(),role.name())!=null)
                return Long.toString(actor.reference());
        }
        throw new AssertionError("No valid personal "+role+" contact for "+party.view(player.hero().id()).notice());
    }

    /** @param game live world @param player actual hunter @param defeated excluded defeated specimens
     * @param fullLife exact health of a fresh level-one hare
     * @return fresh personally verified full-health prey @throws IOException when the normal frame cannot be decoded */
    private static Prey prey(StartGame game,Player player,Set<UUID> defeated,int fullLife) throws IOException {
        var party=game.party(player);
        var residents=party.inhabitants();
        for (var npc:residents) {
            if (!npc.alive() || npc.level()!=1 || npc.life()!=fullLife || !npc.role().equals("HARE")
                    || defeated.contains(npc.incarnation())) continue;
            for (var point:approaches(npc.position(),1.2)) {
                if (residents.stream().anyMatch(enemy->enemy.alive() && (enemy.role().equals("WOLF") || enemy.role().equals("ALPHA"))
                        && distance(point,enemy.position())<=10.5) || !approach(party,player,point)) continue;
                var actor=game.frame(player,null).actors().stream().filter(row->row.animal()==AnimalAppearance.HARE && row.harmfulTarget()
                        && row.inspection()!=null && row.inspection().level()==1 && row.inspection().lifePercent()==100
                        && distance(new Point(row.x(),row.y()),npc.position())<.05).findFirst().orElse(null);
                if (actor!=null) return new Prey(actor.reference(),npc);
            }
        }
        throw new AssertionError("No safe full-health level-one hare after "+defeated.size()+" defeats");
    }

    /** @param game active authority @param player ordinary hunter @param target personally named exact prey
     * @param attempt ordinal solo victory being tested @return duration and measured life loss
     * @throws IOException on a broken game command or frame */
    private static Fight defeat(StartGame game,Player player,Prey target,int attempt) throws IOException {
        var party=game.party(player);
        var id=player.hero().id();
        int startingLife=party.abilities(id).amount("Leben");
        assertEquals(party.abilities(id).maximum("Leben"),startingLife,"Natural recovery before the next solo fight");
        var started=game.frame(player,command("attack",Long.toString(target.reference()),0,0));
        assertEquals("attack",self(started).action(),started.notice());
        for (int i=0;i<800;i++) {
            tick(game,1);
            var current=party.inhabitants().stream().filter(npc->npc.incarnation().equals(target.resident().incarnation())).findFirst().orElseThrow();
            assertTrue(party.living(id),()->"Starter fell in solo hare "+attempt+" from "+startingLife+" life; prey now "+current.life()
                    +"; "+party.battle(id,"").events());
            if (!current.alive()) return new Fight(i+1,100*(startingLife-party.abilities(id).amount("Leben"))/startingLife);
        }
        var visible=party.inhabitants().stream().filter(npc->npc.incarnation().equals(target.resident().incarnation())).findFirst().orElse(null);
        throw new AssertionError("Starter could not defeat "+target.resident()+"; final "+visible+"; "+party.view(id).notice());
    }

    /** Recover in the actual protected settlement with no granted health or consumable.
     * @param game current authority @param player hunter between confirmed victories */
    private static void rest(StartGame game,Player player) {
        var party=game.party(player);
        var id=player.hero().id();
        var level=game.sessions.getWorlds().area(id).content();
        assertTrue(level.protectedAt(level.start()));
        assertTrue(approach(party,player,level.start()));
        var resources=party.abilities(id);
        for (int i=0;i<2_200 && (party.retained(id) || resources.amount("Leben")<resources.maximum("Leben"));i++) {
            game.clock.advance(Party.STEP_MILLIS);
            game.sessions.getWorlds().tick(false);
        }
        assertFalse(party.retained(id));
        assertEquals(resources.maximum("Leben"),resources.amount("Leben"));
        tick(game,1);
    }

    /** @param game active authority @param player entitled hunter @param run original quest @param collected expected total held
     * @return confirmed count in the personal quest journal */
    private static int collect(StartGame game,Player player,String run,int collected) {
        var loot=request(game,player,data("action","loot"));
        var found=rows(loot,"items");
        assertEquals(1,found.size(),"No ordinary material, equipment or prior find is available");
        var claim=found.getFirst();
        assertTrue(claim.getFieldsOrThrow("quest").getBoolValue());
        assertEquals(1,index(claim,"quantity"));
        var reply=request(game,player,data("action","collect","item",text(claim,"key"),"request",UUID.randomUUID().toString()));
        assertTrue(reply.getFieldsOrThrow("confirmed").getBoolValue());
        assertTrue(rows(reply,"items").isEmpty());
        var journal=request(game,player,data("action","journal","page",0));
        var held=rows(journal,"questItems").getFirst();
        assertEquals(run,text(held,"run"));
        int units=index(held,"units");
        assertEquals(collected,units);
        return units;
    }

    /** @param game actual authority @param player admitted traveller @param toOrcs eastbound from Erlenbrunn
     * @throws IOException on an unconfirmed game frame or route */
    private static void cross(StartGame game,Player player,boolean toOrcs) throws IOException {
        var source=game.party(player);
        var prior=game.sessions.getWorlds().stay(player.hero().id());
        assertTrue(approach(source,player,new Point(toOrcs?125:2.6,63.5)));
        game.frame(player,command("move","",toOrcs?126.9:.8,63.5));
        for (int i=0;i<30 && game.party(player)==source;i++) tick(game,1);
        assertNotSame(source,game.party(player));
        assertNotEquals(prior,game.sessions.getWorlds().stay(player.hero().id()));
        assertNotNull(game.sessions.relocationDetail(player.token()));
        game.frame(player,null);
        game.sessions.arrivalReady(player.token());
        assertEquals(toOrcs?"Lehmspeer":"Erlenbrunn",game.sessions.getWorlds().area(player.hero().id()).content().title());
    }

    /** @param game active authority @param player buyer with the ten-copper quest reward @param vocation verified class
     * @return confirmed price, balance and actual equipped upgrade @throws Exception on trade or frame failure */
    private static Purchase upgrade(StartGame game,Player player,Vocation vocation) throws Exception {
        String reference=service(game,player,Actor.ServiceRole.MERCHANT);
        var market=request(game,player,data("action","market","mode","menu","reference",reference));
        assertEquals("menu",text(market,"state"));
        var offer=rows(market,"offers").stream().filter(row->row.containsFields("itemLevel") && index(row,"itemLevel")==2
                && text(row,"label").startsWith("Kauf · "+vocation.offer()+" · ")
                && row.getFieldsOrThrow("usable").getBoolValue() && index(row,"improvement")==1).findFirst().orElseThrow();
        assertEquals(2,index(offer,"minimumLevel"));
        var quote=request(game,player,data("action","market","mode","preview","reference",reference,
                "cart",List.of(data("id",text(offer,"id"),"count",1))));
        assertEquals("preview",text(quote,"state"));
        String key=text(quote,"key");
        var paid=request(game,player,data("action","market","mode","confirm","key",key));
        assertEquals("paid",text(paid,"state"));
        assertEquals("paid",text(request(game,player,data("action","market","mode","receipt","key",key)),"state"));
        long balance=wallet(game,player);
        long price=10-balance;
        assertTrue(price>0 && price<=10);
        List<ItemInstance> improvements=owned(game,player).stream().filter(item->item.craft()!=null && item.craft().itemLevel()==2).toList();
        assertEquals(1,improvements.size());
        var upgraded=improvements.getFirst();
        assertEquals(vocation.weapon(),upgraded.typeId());
        var equipped=game.frame(player,command("equip",upgraded.id(),0,0));
        assertTrue(self(equipped).slots().containsValue(upgraded.id()),equipped.notice());
        assertTrue(owned(game,player).stream().anyMatch(item->item.id().equals(upgraded.id()) && item.equipped()));
        return new Purchase(price,balance,upgraded.typeId(),upgraded.craft().itemLevel());
    }

    /** @param party currently active simulation @param player controlled test visitor @param point fixture approach only
     * @return whether the ordinary geometry accepts this placement */
    private static boolean approach(Party party,Player player,Point point) {
        try {
            party.intervene("teleport",player.hero().id().toString(),point,"",change->{});
            return true;
        } catch (IllegalArgumentException blocked) { return false; }
    }

    /** @param target actual target centre @param distance known legal contact range @return candidate unobstructed approaches */
    private static List<Point> approaches(Point target,double distance) {
        return java.util.stream.IntStream.range(0,16).mapToObj(index->{
            double angle=index*Math.PI/8;
            return new Point(target.x()+distance*Math.cos(angle),target.y()+distance*Math.sin(angle));
        }).toList();
    }

    /** @param first actual centre @param second actual centre @return straight-line distance in metres */
    private static double distance(Point first,Point second) { return Math.hypot(first.x()-second.x(),first.y()-second.y()); }

    /** @param operation ordinary action @param item exact target or inventory piece @param x requested destination x
     * @param y requested destination y @return new account command */
    private static Command command(String operation,String item,double x,double y) {
        return new Command(operation,UUID.randomUUID().toString(),item,x,y);
    }
}
