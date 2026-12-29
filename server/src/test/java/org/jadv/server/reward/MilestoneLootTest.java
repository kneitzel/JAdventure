package org.jadv.server.reward;

import org.jadv.server.reward.model.Loot;

import com.google.protobuf.Struct;
import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.inventory.ItemInstance;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.MilestoneLootCrash;
import org.jadv.server.TestProfiles;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.Frontier;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.social.Groups;
import org.jadv.server.travel.PrivateRuns;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** The personal milestone collection path survives interruptions and charges only the beneficiary's play. */
@Tag("JADV-161")
final class MilestoneLootTest {
    /** Original independent time used for standard rewards. */
    private static final long NOW=10_000_000L;
    /** Race already approved by the existing reference world. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,100,100,"human",true);

    /** Created by JUnit. */
    MilestoneLootTest() {}

    /** @param directory disposable database
     * @throws Exception on failed storage */
    @Test void personalClaims(@TempDir Path directory) throws Exception {
        TestProfiles.run(directory,"JADV_TEST_MILESTONE_PORT",this::run);
    }

    /** @param settings verified disposable store
     * @throws Exception on test or persistence failure */
    private void run(Map<String,String> settings) throws Exception {
        var db=new Database(settings);
        db.initialize();
        var run=UUID.randomUUID();
        UUID hero;
        UUID witness;
        try {
            var accounts=new Accounts(db);
            var user=accounts.create("milestoneplayer","milestone-test-only",false,false,true);
            hero=accounts.getHeroes().create(user.id(),"Mira","human").id();
            witness=accounts.getHeroes().create(user.id(),"Robin","human").id();
        } finally { db.release(); }

        halt(settings,hero,run,"before",31);
        db=new Database(settings);
        db.initialize();
        try {
            var accounts=new Accounts(db);
            assertTrue(claims(accounts,hero,NOW).isEmpty());
            assertEquals(0,db.transaction(c->Rewards.money(c,hero,0)).longValue());
        } finally { db.release(); }

        halt(settings,hero,run,"after",32);
        db=new Database(settings);
        db.initialize();
        try {
            var accounts=new Accounts(db);
            var initial=claims(accounts,hero,NOW);
            assertEquals(1,initial.size());
            var item=initial.getFirst();
            assertTrue(text(item,"name").contains("13 min 0 s Spielzeit"));
            String key=text(item,"key");
            var grade=claimGrade(db,key);
            assertTrue(grade.number()>ItemGrade.COMMON.number());
            assertEquals(3,db.transaction(c->Rewards.money(c,hero,0)).longValue());
            db.transaction(c->{
                PrivateRuns.lock(c);
                MilestoneLoot.earn(c,run,"guard","ore",Map.of(hero,hero,witness,witness),NOW);
                return null;
            });
            assertEquals(initial,claims(accounts,hero,NOW));
            assertTrue(claims(accounts,witness,NOW).isEmpty());
            assertEquals(initial,claims(accounts,hero,NOW+Rewards.WEEK));
            clockInAnotherWorld(accounts,hero,witness,item);
            eligibleAfterDisconnection(accounts,witness);
            System.out.println("MilestoneLootTest passed on "+settings.get("JADV_DB_PROFILE"));
        } finally { db.release(); }
    }

    /** @param settings isolated child profile
     * @param hero verified beneficiary
     * @param run immutable award identity
     * @param phase requested interruption boundary
     * @param expected unique exit code
     * @throws Exception on unexpected boundary */
    private static void halt(Map<String,String> settings,UUID hero,UUID run,String phase,int expected) throws Exception {
        var launch=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                MilestoneLootCrash.class.getName(),phase,hero.toString(),run.toString());
        launch.environment().keySet().removeIf(key->key.startsWith("JADV_"));
        launch.environment().putAll(settings);
        launch.environment().put("JADV_TEST_CRASH","isolated");
        var child=launch.inheritIO().start();
        try {
            assertTrue(child.waitFor(30,TimeUnit.SECONDS));
            assertEquals(expected,child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    /** @param accounts actual reward and world services
     * @param hero returning beneficiary
     * @param witness independent character on the same account
     * @param item original claim row
     * @throws Exception on failed controlled setup */
    private static void clockInAnotherWorld(Accounts accounts,UUID hero,UUID witness,Struct item) throws Exception {
        var clock=Clock.systemUTC();
        var groups=new Groups(clock,accounts.getGameplay().group());
        var worlds=new Worlds(accounts,groups,clock,accounts.getGameplay().capacity(),2);
        var first=new Hero(hero,"Mira","human");
        var second=new Hero(witness,"Robin","human");
        worlds.enter(first,HUMAN);
        groups.enter(first);
        worlds.enter(second,HUMAN);
        groups.enter(second);
        for (int step=0;step<20;step++) worlds.tick(true);
        assertTrue(text(claims(accounts,hero,NOW).getFirst(),"name").contains("12 min 59 s Spielzeit"));
        assertTrue(claims(accounts,witness,NOW).isEmpty());
        groups.lost(hero);
        for (int step=0;step<20;step++) worlds.tick(true);
        assertTrue(text(claims(accounts,hero,NOW).getFirst(),"name").contains("12 min 59 s Spielzeit"));
        groups.resume(hero);
        worlds.area(hero).party().intervene("teleport",hero.toString(),Frontier.ROAD,"",change->{});
        var obsolete=worlds.stay(hero).visit();
        worlds.cross(first,HUMAN,UUID.randomUUID(),"drachenwiese",0);
        assertEquals(Frontier.ID,worlds.location(hero).level());
        accounts.getMilestoneLoot().played(Map.of(hero,obsolete),1000,MilestoneLoot.WINDOW);
        assertTrue(text(claims(accounts,hero,NOW).getFirst(),"name").contains("12 min 59 s Spielzeit"));
        for (int step=0;step<20;step++) worlds.tick(true);
        assertTrue(text(claims(accounts,hero,NOW).getFirst(),"name").contains("12 min 58 s Spielzeit"));
        var visit=worlds.stay(hero).visit();
        long step=worlds.area(hero).party().step()+1;
        accounts.getMilestoneLoot().played(Map.of(hero,visit),step,777_999);
        assertEquals(text(item,"key"),text(claims(accounts,hero,NOW).getFirst(),"key"));
        accounts.getMilestoneLoot().played(Map.of(hero,visit),step,777_999);
        assertEquals(text(item,"key"),text(claims(accounts,hero,NOW).getFirst(),"key"));
        accounts.getMilestoneLoot().played(Map.of(hero,visit),step+1,1);
        assertTrue(claims(accounts,hero,NOW).isEmpty());
        assertFalse(collect(accounts,hero,text(item,"key"),UUID.randomUUID(),NOW));
        worlds.leave(hero);
        worlds.leave(witness);
    }

    /** @param accounts actual reward and instance services
     * @param witness effective character, distinct from the first milestone
     * @throws Exception on failed fixture or storage */
    private static void eligibleAfterDisconnection(Accounts accounts,UUID witness) throws Exception {
        var editor=accounts.create("milestonemap","map-test-only",false,false,true);
        var observer=accounts.getHeroes().create(editor.id(),"Lina","human");
        var actor=new Hero(witness,"Robin","human");
        var doc=Files.readString(Path.of("..","docs","examples","muehlenweg.json"));
        var gate=new Point(17.5,20);
        var clock=Clock.systemUTC();
        var groups=new Groups(clock,accounts.getGameplay().group());
        var worlds=new Worlds(accounts,groups,clock,accounts.getGameplay().capacity(),2);
        var map=worlds.getMaps().apply(editor,worlds.getMaps().check("milestone-probe","frei","drachenwiese",gate,doc,2),NOW);
        worlds.enter(actor,HUMAN);
        worlds.enter(observer,HUMAN);
        groups.enter(actor);
        groups.enter(observer);
        var invite=groups.propose(actor.id(),observer.id(),false);
        groups.decide(observer.id(),invite.id(),true);
        for (var member:Set.of(actor,observer)) {
            worlds.area(member.id()).party().intervene("teleport",member.id().toString(),gate,"",change->{});
            worlds.cross(member,HUMAN,UUID.randomUUID(),"drachenwiese",0);
        }
        var run=worlds.area(witness).run();
        var participation=new Participation(UUID.randomUUID(),false);
        participation.member(10,observer.id(),run.group());
        participation.credit(11,witness,run.group(),"damage",15,true);
        groups.lost(witness);
        worlds.presence(witness,clock.millis()+PrivateRuns.RECONNECT);
        var effective=participation.finish("guard").records().values().stream().filter(Participation.Record::eligible)
                .collect(Collectors.toUnmodifiableMap(Participation.Record::actor,Participation.Record::circle));
        assertEquals(Map.of(witness,run.group()),effective);
        accounts.getDatabase().transaction(c->{
            PrivateRuns.lock(c);
            MilestoneLoot.earn(c,run.id(),"guard","dagger",effective,NOW);
            Rewards.filter(c,witness,Loot.NONE);
            MilestoneLoot.earn(c,run.id(),"rejected","dagger",effective,NOW);
            Rewards.filter(c,witness,0);
            MilestoneLoot.earn(c,run.id(),"wrong-class","sword",effective,NOW);
            var ordinary=new ItemInstance(UUID.randomUUID().toString(),"sword",null,null,witness.toString(),false);
            Rewards.reserve(c,witness,new Rewards.Claim(ordinary,NOW+10));
            return null;
        });
        assertTrue(claims(accounts,observer.id(),NOW).isEmpty());
        assertEquals(2,claims(accounts,witness,NOW).size());
        assertEquals(1,claims(accounts,witness,NOW+10).size());
        worlds.getRuns().finish(run.id(),clock.millis(),true);
        worlds.maintain(true);
        assertTrue(worlds.forceReturn(actor,HUMAN,worlds.getRuns().pending(witness)));
        assertNull(worlds.getRuns().bound(witness,map.map()));
        assertEquals("drachenwiese",worlds.location(witness).level());
        var pending=claims(accounts,witness,NOW+Rewards.WEEK).getFirst();
        assertTrue(text(pending,"name").contains("15 min 0 s Spielzeit"));
        String key=text(pending,"key");
        var grade=claimGrade(accounts.getDatabase(),key);
        assertTrue(grade.number()>ItemGrade.COMMON.number());
        UUID request=UUID.randomUUID();
        assertTrue(collect(accounts,witness,key,request,NOW+Rewards.WEEK));
        assertTrue(collect(accounts,witness,key,request,NOW+Rewards.WEEK));
        var owned=accounts.getPossessions().load().pieces().values().stream().filter(piece->piece.id().equals(key)).toList();
        assertEquals(1,owned.size());
        assertEquals(witness.toString(),owned.getFirst().owner());
        assertEquals(grade,owned.getFirst().grade());
        assertTrue(claims(accounts,witness,NOW+Rewards.WEEK).isEmpty());
    }

    /** @param db world storage
     * @param key confirmed pending claim
     * @return the stored piece's original quality
     * @throws Exception on absent or invalid fixture data */
    private static ItemGrade claimGrade(Database db,String key) throws Exception {
        return db.transaction(c->{
            try (var sql=c.prepareStatement("SELECT body FROM game_world.claim WHERE piece=?")) {
                sql.setObject(1,UUID.fromString(key));
                try (var rows=sql.executeQuery()) {
                    assertTrue(rows.next());
                    return CatalogStore.decode(rows.getString(1),ItemInstance.class).grade();
                }
            }
        });
    }

    /** @param accounts actual reward service
     * @param owner controlling beneficiary
     * @param now UTC request time
     * @return currently collectible rows */
    private static java.util.List<Struct> claims(Accounts accounts,UUID owner,long now) {
        return rows(accounts.getRewards().respond(owner,data("action","loot"),now),"items");
    }

    /** @param accounts actual reward service
     * @param owner controlling beneficiary
     * @param item released claim identity
     * @param request stable collection key
     * @param now UTC request time
     * @return whether the exact collection receipt is confirmed */
    private static boolean collect(Accounts accounts,UUID owner,String item,UUID request,long now) {
        return accounts.getRewards().respond(owner,data("action","collect","item",item,"request",request.toString()),now)
                .getFieldsOrThrow("confirmed").getBoolValue();
    }
}
