package org.jadv.server.travel;

import de.jadventure.world.simulation.facade.Party.Location;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.TestProfiles;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.release.MapReleases;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.social.Groups;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Whole-run deadlines use the same persistent visits and travel decisions as ordinary admission. */
@Tag("JADV-158")
final class RunLifetimeTest {
    /** Common public source. */
    private static final String MEADOW="drachenwiese";
    /** Authored source and two individual entry places. */
    private static final Point GATE=new Point(17.5,20);
    /** Source of the alternative teleport. */
    private static final Point FLAG=new Point(21.5,20);
    /** Playable test body. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,100,100,"human",true);

    /** Created by JUnit. */
    RunLifetimeTest() {}

    /** Control UTC independently of the elapsed simulation steps. */
    private static final class Time extends Clock {
        /** UTC millisecond value. */
        long now=60_000;

        /** {@inheritDoc} */
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        /** {@inheritDoc} */
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }

        /** {@inheritDoc} */
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
    }

    /** @param temp disposable database location
     * @throws Exception on failed storage or test setup */
    @Test void lifecycle(@TempDir Path temp) throws Exception {
        TestProfiles.run(temp,"JADV_TEST_LIFETIME_PORT",this::run);
    }

    /** @param settings one verified storage profile
     * @throws Exception on failed storage */
    private void run(Map<String,String> settings) throws Exception {
        var db=new Database(settings);
        db.initialize();
        try {
            var accounts=new Accounts(db);
            var editor=accounts.create("lifetimeeditor","lifetime-test-password",false,false,true);
            var visitor=accounts.create("lifetimeguest","guest-lifetime-password",false,false,false);
            var time=new Time();
            var publicPoint=new Location(MEADOW,GATE);
            String doc=Files.readString(Path.of("..","docs","examples","muehlenweg.json"));
            var map=publish(accounts,editor,time,doc,RunLifetime.Policy.DEFAULT);
            var sessions=new Sessions(accounts,time);
            var mira=accounts.getHeroes().create(editor.id(),"Mira","human","mage");
            var anton=accounts.getHeroes().create(visitor.id(),"Anton","human","mage");
            var fiona=accounts.getHeroes().create(editor.id(),"Fiona","human","mage");
            var alice=sessions.login("lifetimeeditor","lifetime-test-password",false).token();
            var bob=sessions.login("lifetimeguest","guest-lifetime-password",false).token();
            sessions.roster(alice,"enter",Roster.command("","",mira.id()));
            sessions.roster(bob,"enter",Roster.command("","",anton.id()));
            join(sessions.getGroups(),mira,anton);
            sessions.getGroups().enter(fiona);
            join(sessions.getGroups(),mira,fiona);
            place(sessions.getWorlds(),mira,GATE);
            sessions.roster(alice,"journey",Roster.command(UUID.randomUUID().toString(),MEADOW,mira.id()));
            place(sessions.getWorlds(),anton,FLAG);
            sessions.getWorlds().crossTo(anton,HUMAN,UUID.randomUUID(),map,null,0);
            var run=sessions.getWorlds().area(mira.id()).run();
            sessions.getGroups().leave(anton.id());
            assertFalse(sessions.getWorlds().returnOffered(mira.id()));
            assertTrue(sessions.getWorlds().returnOffered(anton.id()));
            assertEquals(map,sessions.getWorlds().location(anton.id()).level());
            sessions.roster(bob,"journey",Roster.command(UUID.randomUUID().toString(),map,anton.id()).choose("return"));
            assertEquals(new Location(MEADOW,FLAG),sessions.getWorlds().location(anton.id()));
            place(sessions.getWorlds(),anton,GATE);
            sessions.getWorlds().crossTo(anton,HUMAN,UUID.randomUUID(),map,null,0);
            assertEquals(run.id(),sessions.getWorlds().area(anton.id()).run().id());
            assertEquals(publicPoint,sessions.getWorlds().getRuns().bound(anton.id(),map).entry());

            sessions.getWorlds().crossTo(anton,HUMAN,UUID.randomUUID(),MEADOW,FLAG,0);
            long success=time.now;
            sessions.getWorlds().getRuns().finish(run.id(),success,false);
            sessions.getWorlds().getRuns().finish(run.id(),success+10,false);
            sessions.getWorlds().enter(fiona,HUMAN);
            assertThrows(IllegalArgumentException.class,
                    ()->sessions.getWorlds().crossTo(fiona,HUMAN,UUID.randomUUID(),map,null,0));
            assertNull(sessions.getWorlds().getRuns().bound(fiona.id(),map));
            sessions.getWorlds().crossTo(anton,HUMAN,UUID.randomUUID(),map,null,0);
            assertEquals(run.id(),sessions.getWorlds().area(anton.id()).run().id());
            sessions.getWorlds().leave(fiona.id());

            time.now=success+RunLifetime.EXIT-1;
            sessions.tick();
            assertEquals(map,sessions.getWorlds().location(mira.id()).level());
            time.now++;
            sessions.tick();
            assertEquals(publicPoint,sessions.getWorlds().location(mira.id()));
            assertEquals(new Location(MEADOW,FLAG),sessions.getWorlds().location(anton.id()));
            assertEquals(MEADOW,sessions.relocation(alice).level());
            assertEquals(MEADOW,sessions.relocation(bob).level());
            assertEquals(Roster.EMPTY,sessions.relocation(alice));
            assertNull(sessions.getWorlds().getRuns().bound(anton.id(),map));

            sessions.getWorlds().crossTo(mira,HUMAN,UUID.randomUUID(),map,null,0);
            var idle=sessions.getWorlds().area(mira.id()).run();
            assertNotEquals(run.id(),idle.id());
            sessions.getWorlds().crossTo(mira,HUMAN,UUID.randomUUID(),MEADOW,GATE,0);
            long empty=time.now;
            time.now=empty+RunLifetime.IDLE-1;
            sessions.getWorlds().getRuns().advance(time.now);
            assertNotNull(sessions.getWorlds().getRuns().bound(mira.id(),map));
            time.now++;
            sessions.getWorlds().getRuns().recoverReturn(mira.id(),time.now);
            assertNull(sessions.getWorlds().getRuns().bound(mira.id(),map));

            publish(accounts,editor,time,doc,new RunLifetime.Policy(5_000,8_000,0));
            sessions.getWorlds().crossTo(anton,HUMAN,UUID.randomUUID(),map,null,0);
            UUID lost=sessions.getWorlds().area(anton.id()).run().id();
            long disconnect=time.now;
            sessions.lost(bob);
            time.now=disconnect+PrivateRuns.RECONNECT+4_999;
            sessions.getWorlds().getRuns().advance(time.now);
            assertEquals(lost,sessions.getWorlds().getRuns().bound(anton.id(),map).run().id());
            time.now++;
            sessions.tick();
            var freshAccounts=new Accounts(db);
            var restarted=new Worlds(freshAccounts,new Groups(time,accounts.getGameplay().group()),time,accounts.getGameplay().capacity(),2);
            // The old process left the persisted private location intact; login resolves the exact return.
            restarted.enter(anton,HUMAN);
            assertEquals(new Location(MEADOW,FLAG),restarted.location(anton.id()));
            assertNull(restarted.getRuns().bound(anton.id(),map));
            restarted.leave(anton.id());
            sessions.getWorlds().leave(mira.id());

            crashAndLimit(new Accounts(db),editor,anton,time,doc,map);
            System.out.println("RunLifetimeTest passed on "+settings.get("JADV_DB_PROFILE"));
        } finally { db.release(); }
    }

    /** @param accounts test account realm
     * @param editor authorized map publisher
     * @param anton isolated visitor
     * @param time real-time fixture
     * @param doc offline map data
     * @param map stable private destination */
    private static void crashAndLimit(Accounts accounts,Accounts.User editor,Hero anton,Time time,String doc,String map) {
        var before=new Worlds(accounts,new Groups(time,accounts.getGameplay().group()),time,accounts.getGameplay().capacity(),2);
        before.enter(anton,HUMAN);
        place(before,anton,FLAG);
        before.crossTo(anton,HUMAN,UUID.randomUUID(),map,null,0);
        assertFalse(before.returnOffered(anton.id()));
        long down=time.now;
        time.now=down+PrivateRuns.RECONNECT+5_000;
        var after=new Worlds(new Accounts(accounts.getDatabase()),new Groups(time,accounts.getGameplay().group()),time,accounts.getGameplay().capacity(),2);
        after.enter(anton,HUMAN);
        assertEquals(new Location(MEADOW,FLAG),after.location(anton.id()));
        assertNull(after.getRuns().bound(anton.id(),map));

        publish(accounts,editor,time,doc,new RunLifetime.Policy(5_000,8_000,4_000));
        after.crossTo(anton,HUMAN,UUID.randomUUID(),map,null,0);
        time.now+=4_000;
        after.maintain(true);
        assertTrue(after.forceReturn(anton,HUMAN,after.getRuns().pending(anton.id())));
        assertEquals(new Location(MEADOW,FLAG),after.location(anton.id()));
        assertNull(after.getRuns().bound(anton.id(),map));

        after.crossTo(anton,HUMAN,UUID.randomUUID(),map,null,0);
        var failed=after.area(anton.id()).run();
        after.getRuns().finish(failed.id(),time.now,true);
        after.maintain(true);
        assertTrue(after.forceReturn(anton,HUMAN,after.getRuns().pending(anton.id())));
        assertEquals(new Location(MEADOW,FLAG),after.location(anton.id()));

        after.crossTo(anton,HUMAN,UUID.randomUUID(),map,null,0);
        var finished=after.area(anton.id()).run();
        after.getRuns().finish(finished.id(),time.now,false);
        after.crossTo(anton,HUMAN,UUID.randomUUID(),MEADOW,FLAG,0);
        assertNull(after.getRuns().bound(anton.id(),map));
    }

    /** @param accounts authoritative world
     * @param editor wizard publishing this map
     * @param time real-time fixture
     * @param doc approved fixture
     * @param policy release settings
     * @return stable private map key */
    private static String publish(Accounts accounts,Accounts.User editor,Time time,String doc,RunLifetime.Policy policy) {
        var maps=new MapReleases(accounts.getDatabase());
        return maps.apply(editor,maps.check("lifetest","frei",MEADOW,GATE,doc,-1,policy),time.now).map();
    }

    /** @param groups group controller
     * @param leader inviter
     * @param visitor accepting character */
    private static void join(Groups groups,Hero leader,Hero visitor) {
        var offer=groups.propose(leader.id(),visitor.id(),false);
        groups.decide(visitor.id(),offer.id(),true);
    }

    /** @param worlds current world
     * @param hero visitor
     * @param point fixture point */
    private static void place(Worlds worlds,Hero hero,Point point) {
        worlds.area(hero.id()).party().intervene("teleport",hero.id().toString(),point,"",change->{});
    }
}
