package org.jadv.server.travel;

import de.jadventure.world.simulation.facade.Party.Location;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.ProbeTasks;
import org.jadv.server.TestProfiles;
import org.jadv.server.account.Accounts;
import org.jadv.server.account.Passwords;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.Frontier;
import org.jadv.server.content.release.MapReleases;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.social.Groups;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Private choices, seats and item partitions through the account world's actual travel path. */
@Tag("JADV-157")
final class PrivateRunsTest {
    /** Race already approved by the existing account realm. */
    private static final Race HUMAN=new Race("human","Mensch","",180,43,100,100,"human",true);
    /** Public origin of the normal entrance. */
    private static final Point GATE=new Point(17.5,20);
    /** Independent authorized flag location used for a special teleport. */
    private static final Point FLAG=new Point(21.5,20);
    /** Existing ordinary realm used as the source for travel receipts. */
    private static final String MEADOW="drachenwiese";

    /** Created by JUnit. */
    PrivateRunsTest() {}

    /** Test time shared by the world and the regular transport deadline. */
    private static final class Time extends Clock {
        /** Controllable UTC clock. */
        long now=2_000;

        /** {@inheritDoc} */
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        /** {@inheritDoc} */
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }

        /** {@inheritDoc} */
        @Override public Instant instant() { return Instant.ofEpochMilli(now); }
    }

    /** @param temp disposable database location
     * @throws Exception on test setup or storage failure */
    @Test void admissions(@TempDir Path temp) throws Exception {
        TestProfiles.run(temp,"JADV_TEST_INSTANCE_PORT",this::run);
    }

    /** @param temp isolated H2 state @throws Exception on test or persistence failure */
    @Test @Tag("JADV-190") void normalExitIsOpenDuringAnUnsealedFight(@TempDir Path temp) throws Exception {
        fightAtPrivateExit(temp,false);
    }

    /** @param temp isolated H2 state @throws Exception on test or persistence failure */
    @Test @Tag("JADV-204") void configuredBossOnlySealsTheInstancedExitAfterAReleasedStrike(@TempDir Path temp) throws Exception {
        fightAtPrivateExit(temp,true);
    }

    /** Use the installed private-map authoring and regular journey command against an actual released attack.
     * @param temp disposable H2 location @param locked whether this test configures an encounter lock
     * @throws Exception on fixture creation or gameplay failure */
    private static void fightAtPrivateExit(Path temp,boolean locked) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("flight").toString()));
        db.initialize();
        var accounts=new Accounts(db);
        var editor=accounts.create("flightauthor","flight-author-test",false,false,true);
        var time=new Time();
        var sessions=new Sessions(accounts,time);
        try {
            var document=(com.fasterxml.jackson.databind.node.ObjectNode)Game.JSON.readTree(
                    Files.readString(Path.of("..","docs","examples","muehlenweg.json")));
            document.withObject("/levels").remove("gesperrt");
            document.withObject("/maps/ufer/anchors/horst").put("x",12.1).put("y",12.5);
            var maps=sessions.getWorlds().getMaps();
            var edition=maps.apply(editor,maps.check("private-flight","frei",MEADOW,GATE,document.toString(),-1),time.now);
            var traveller=fighter(accounts,sessions,"roadflight","Nora");
            var friend=fighter(accounts,sessions,"roadfriend","Mira");
            group(sessions.getGroups(),friend.hero(),traveller.hero());

            port(sessions.getWorlds(),traveller.hero(),GATE);
            journey(sessions,traveller,MEADOW,UUID.randomUUID(),false);
            var id=traveller.hero().id();
            var party=sessions.getWorlds().party(id);
            party.boss(locked);
            assertFalse(party.sealed());
            if (locked) {
                journey(sessions,traveller,edition.map(),UUID.randomUUID(),false);
                assertEquals(MEADOW,sessions.getWorlds().location(id).level());
                port(sessions.getWorlds(),traveller.hero(),GATE);
                journey(sessions,traveller,MEADOW,UUID.randomUUID(),false);
                party=sessions.getWorlds().party(id);
                party.boss(true);
            }
            port(sessions.getWorlds(),traveller.hero(),new Point(10.4,12.5));
            var before=sessions.getWorlds().stay(id);
            var dragon=party.view(id).actors().stream().filter(actor->actor.attitude()<0).findFirst().orElseThrow();
            var order=new Command("once",UUID.randomUUID().toString(),Long.toString(dragon.reference()),0,0);
            var packet=AccountPacket.command(1,"play","","","","").withPlay(Play.request(order,0));
            sessions.play(traveller.token(),packet,new Updates());
            for (int step=0;step<40 && party.attempt()==null;step++) {
                time.now+=de.jadventure.world.simulation.facade.Party.STEP_MILLIS;
                sessions.tick();
            }
            assertNotNull(party.attempt(),"A weapon release must have started the encounter: "+party.view(id).notice());
            assertTrue(party.retained(id));
            assertEquals(locked,party.sealed());

            sessions.getGroups().leave(id);
            assertTrue(sessions.getWorlds().returnOffered(id));
            var special=UUID.randomUUID();
            assertThrows(IllegalArgumentException.class,()->journey(sessions,traveller,edition.map(),special,true));
            assertNull(accounts.getJourneys().prior(id,special));
            assertEquals(before,sessions.getWorlds().stay(id));

            var ordinary=UUID.randomUUID();
            if (locked) {
                assertThrows(IllegalArgumentException.class,()->journey(sessions,traveller,edition.map(),ordinary,false));
                assertNull(accounts.getJourneys().prior(id,ordinary));
                assertEquals(before,sessions.getWorlds().stay(id));
            } else {
                journey(sessions,traveller,edition.map(),ordinary,false);
                assertEquals(MEADOW,sessions.getWorlds().location(id).level());
                assertNotNull(accounts.getJourneys().prior(id,ordinary));
                assertNotEquals(before,sessions.getWorlds().stay(id));
                assertTrue(sessions.getWorlds().party(id).retained(id));
            }
        } finally {
            sessions.stop();
            db.release();
        }
    }

    /** @param token authenticated ordinary session @param hero controlling character */
    private record Fighter(String token,Hero hero) {}

    /** @param accounts test account authority @param sessions regular account service
     * @param login unique unprivileged account @param name displayed character name
     * @return ordinary character at the public start */
    private static Fighter fighter(Accounts accounts,Sessions sessions,String login,String name) {
        String secret=Passwords.token();
        accounts.create(login,secret,false,false,false);
        String token=sessions.login(login,secret,false).token();
        var hero=sessions.roster(token,"create",Roster.command(name,"human",null).choose("warrior")).heroes().getFirst();
        sessions.roster(token,"enter",Roster.command("","",hero.id()));
        assertFalse(sessions.privileged(token));
        return new Fighter(token,hero);
    }

    /** @param sessions active account service @param traveller requesting ordinary account
     * @param source observed level @param request durable request UUID
     * @param special request voluntary return after group withdrawal */
    private static void journey(Sessions sessions,Fighter traveller,String source,UUID request,boolean special) {
        var command=Roster.command(request.toString(),source,traveller.hero().id());
        sessions.roster(traveller.token(),"journey",special?command.choose("return"):command);
    }

    /** @param configured disposable database settings
     * @throws Exception on test or persistence failure */
    private void run(Map<String,String> configured) throws Exception {
        var settings=new HashMap<>(configured);
        settings.put("JADV_HERO_LIMIT","12");
        String document=Files.readString(Path.of("..","docs","examples","muehlenweg.json"));
        var db=new Database(settings);
        db.initialize();
        try {
            var accounts=new Accounts(db);
            var user=accounts.create("instanceauthor","instance-test-password",false,false,true);
            var heroes=new ArrayList<Hero>();
            for (String name:List.of("Mira","Anton","Andrea","Carla","Dirk","Emil","Fiona","Greta","Hannes"))
                heroes.add(accounts.getHeroes().create(user.id(),name,"human"));
            var time=new Time();
            var groups=new Groups(time,accounts.getGameplay().group());
            var worlds=new Worlds(accounts,groups,time,accounts.getGameplay().capacity(),2);
            var court=worlds.getMaps().apply(user,worlds.getMaps().check("private-court","frei",MEADOW,GATE,document,-1),time.now);
            var tower=worlds.getMaps().apply(user,worlds.getMaps().check("private-tower","frei",Frontier.ID,new Point(24.5,20),
                    document,1),time.now);
            for (var hero:heroes.subList(0,6)) {
                worlds.enter(hero,HUMAN);
                groups.enter(hero);
            }
            var mira=heroes.get(0);
            var anton=heroes.get(1);
            var andrea=heroes.get(2);
            var carla=heroes.get(3);
            var dirk=heroes.get(4);
            var emil=heroes.get(5);
            group(groups,mira,anton);
            group(groups,andrea,carla);

            port(worlds,mira,GATE);
            var request=UUID.randomUUID();
            var first=worlds.cross(mira,HUMAN,request,MEADOW,0);
            var started=worlds.area(mira.id()).run();
            assertEquals(accounts.getGameplay().group(),started.capacity());
            assertEquals(started.id(),worlds.stay(mira.id()).activation().instance().value());
            assertEquals(first,worlds.cross(mira,HUMAN,request,MEADOW,0));
            assertNull(worlds.getRuns().bound(anton.id(),court.map()));

            port(worlds,anton,FLAG);
            var alternate=UUID.randomUUID();
            var joined=worlds.crossTo(anton,HUMAN,alternate,court.map(),null,0);
            assertEquals(joined,worlds.crossTo(anton,HUMAN,alternate,court.map(),null,0));
            assertEquals(started.id(),worlds.area(anton.id()).run().id());
            assertEquals(new Location(MEADOW,FLAG),worlds.getRuns().bound(anton.id(),court.map()).entry());
            assertEquals(new Location(MEADOW,GATE),worlds.getRuns().bound(mira.id(),court.map()).entry());

            port(worlds,andrea,GATE);
            worlds.cross(andrea,HUMAN,UUID.randomUUID(),MEADOW,0);
            var second=worlds.area(andrea.id()).run();
            assertNotEquals(started.id(),second.id());
            port(worlds,dirk,GATE);
            worlds.cross(dirk,HUMAN,UUID.randomUUID(),MEADOW,0);
            assertNull(worlds.area(dirk.id()).run().group());
            assertNotEquals(second.id(),worlds.area(dirk.id()).run().id());
            var stock=db.transaction(ItemLedger::load).stock();
            assertTrue(stock.spawns().containsKey(MapReleases.runPrefix(started.id())+"beute"));
            assertTrue(stock.spawns().containsKey(MapReleases.runPrefix(second.id())+"beute"));
            assertTrue(worlds.area(mira.id()).party().view(mira.id()).actors().stream()
                    .noneMatch(actor->actor.name().equals(andrea.name())));

            worlds.crossTo(mira,HUMAN,UUID.randomUUID(),MEADOW,FLAG,0);
            groups.leave(mira.id());
            group(groups,carla,mira);
            var next=worlds.getMaps().apply(user,worlds.getMaps().check(court.map(),"frei",MEADOW,GATE,document,1),time.now);
            assertEquals(2,next.revision());
            worlds.crossTo(mira,HUMAN,UUID.randomUUID(),court.map(),null,0);
            assertEquals(started.id(),worlds.area(mira.id()).run().id());
            assertEquals(1,worlds.area(mira.id()).authored().revision());

            group(groups,carla,emil);
            worlds.crossTo(carla,HUMAN,UUID.randomUUID(),tower.map(),null,0);
            var limited=worlds.area(carla.id()).run();
            assertEquals(1,limited.capacity());
            worlds.presence(carla.id(),time.now+PrivateRuns.RECONNECT);
            assertThrows(IllegalArgumentException.class,
                    ()->worlds.crossTo(emil,HUMAN,UUID.randomUUID(),tower.map(),null,0));
            assertNull(worlds.getRuns().bound(emil.id(),tower.map()));
            worlds.presence(carla.id(),Long.MAX_VALUE);
            assertEquals(limited.id(),worlds.area(carla.id()).run().id());
            worlds.presence(carla.id(),time.now+PrivateRuns.RECONNECT);
            time.now+=PrivateRuns.RECONNECT;
            worlds.leave(carla.id());
            worlds.crossTo(emil,HUMAN,UUID.randomUUID(),tower.map(),null,0);
            assertEquals(limited.id(),worlds.area(emil.id()).run().id());
            assertEquals(limited.id(),worlds.getRuns().bound(carla.id(),tower.map()).run().id());
            assertNull(worlds.getRuns().bound(carla.id(),tower.map()).visit());

            var here=worlds.location(mira.id());
            groups.leave(mira.id());
            worlds.crossTo(mira,HUMAN,UUID.randomUUID(),tower.map(),null,0);
            assertEquals(here,worlds.getRuns().bound(mira.id(),tower.map()).entry());
            assertEquals(started.id(),worlds.getRuns().bound(mira.id(),tower.map()).sourceRun());
            assertEquals(started.id(),worlds.getRuns().bound(mira.id(),court.map()).run().id());
            assertNull(worlds.getRuns().bound(mira.id(),court.map()).visit());

            race(accounts,worlds,tower,heroes.subList(6,9),time.now);
            // Recover a still-valid binding through a new world and the latest map publication.
            worlds.leave(anton.id());
            var reopened=new Worlds(accounts,new Groups(time,accounts.getGameplay().group()),time,accounts.getGameplay().capacity(),2);
            reopened.enter(anton,HUMAN);
            assertEquals(started.id(),reopened.area(anton.id()).run().id());
            assertEquals(2,reopened.area(anton.id()).authored().revision());
            for (var hero:List.of(mira,andrea,dirk,emil)) worlds.leave(hero.id());
            reopened.leave(anton.id());
            transport(accounts,time,court.map());
            System.out.println("PrivateRunsTest passed on "+configured.get("JADV_DB_PROFILE"));
        } finally { db.release(); }
    }

    /** @param accounts test account world
     * @param time clock shared with the transport
     * @param map released private destination */
    private static void transport(Accounts accounts,Time time,String map) {
        var sessions=new Sessions(accounts,time);
        var token=sessions.login("instanceauthor","instance-test-password",false).token();
        var hero=sessions.roster(token,"create",Roster.command("Iris","human",null).choose("mage")).heroes().stream()
                .filter(row->row.name().equals("Iris")).findFirst().orElseThrow();
        sessions.roster(token,"enter",Roster.command("","",hero.id()));
        port(sessions.getWorlds(),hero,GATE);
        sessions.roster(token,"journey",Roster.command(UUID.randomUUID().toString(),MEADOW,hero.id()));
        var before=sessions.getWorlds().getRuns().bound(hero.id(),map);
        sessions.lost(token);
        var disconnected=sessions.getWorlds().getRuns().bound(hero.id(),map);
        assertEquals(time.now+PrivateRuns.RECONNECT,disconnected.seatUntil());
        assertEquals(before.visit(),disconnected.visit());
        var resumed=sessions.resume(token);
        var after=sessions.getWorlds().getRuns().bound(hero.id(),map);
        assertEquals(Long.MAX_VALUE,after.seatUntil());
        assertEquals(before.visit(),after.visit());
        sessions.logout(resumed.token());
        assertNull(sessions.getWorlds().getRuns().bound(hero.id(),map).seatUntil());
    }

    /** @param groups authoritative group service
     * @param leader group member inviting
     * @param other ungrouped visitor accepting */
    private static void group(Groups groups,Hero leader,Hero other) {
        var invite=groups.propose(leader.id(),other.id(),false);
        groups.decide(other.id(),invite.id(),true);
    }

    /** @param worlds live account world
     * @param hero verified test visitor
     * @param point checked test position */
    private static void port(Worlds worlds,Hero hero,Point point) {
        worlds.area(hero.id()).party().intervene("teleport",hero.id().toString(),point,"",change->{});
    }

    /** Race independent bookings at the database barrier, including a lost response and a rejected fare.
     * @param accounts actual account services
     * @param worlds actual admission directory
     * @param edition current released private map
     * @param heroes isolated racers and rejected payer
     * @param now UTC confirmation time
     * @throws Exception on process or storage failure */
    private static void race(Accounts accounts,Worlds worlds,MapReleases.Edition edition,List<Hero> heroes,long now) throws Exception {
        UUID group=UUID.randomUUID();
        var source=new Location(MEADOW,GATE);
        var target=new Location(edition.map(),edition.arrival());
        var requests=new ArrayList<UUID>();
        var next=new ArrayList<UUID>();
        var prior=new ArrayList<UUID>();
        var plans=new ArrayList<PrivateRuns.Plan>();
        for (var hero:heroes) {
            requests.add(UUID.randomUUID());
            next.add(UUID.randomUUID());
            accounts.getPositions().save(Map.of(hero.id(),source));
            prior.add(accounts.getPositions().claim(hero.id(),accounts.getPossessions(),now));
            plans.add(worlds.getRuns().plan(hero.id(),edition.map(),group,1,now));
        }
        var signal=new CountDownLatch(1);
        try (var pool=new ProbeTasks()) {
            var a=pool.submit(()->attempt(accounts,signal,heroes.get(0),requests.get(0),source,target,
                    prior.get(0),next.get(0),plans.get(0),edition,now));
            var b=pool.submit(()->attempt(accounts,signal,heroes.get(1),requests.get(1),source,target,
                    prior.get(1),next.get(1),plans.get(1),edition,now));
            signal.countDown();
            boolean first=pool.read(a);
            assertNotEquals(first,pool.read(b));
            int winner=first?0:1;
            int loser=first?1:0;
            var admitted=worlds.getRuns().bound(heroes.get(winner).id(),edition.map());
            assertEquals(plans.get(winner).run().id(),admitted.run().id());
            assertEquals(target,accounts.getJourneys().prior(heroes.get(winner).id(),requests.get(winner)).to());
            assertNull(worlds.getRuns().bound(heroes.get(loser).id(),edition.map()));
            var retry=worlds.getRuns().plan(heroes.get(loser).id(),edition.map(),group,1,now);
            assertEquals(admitted.run().id(),retry.run().id());
            assertThrows(IllegalArgumentException.class,()->attempt(accounts,signal,heroes.get(loser),
                    requests.get(loser),source,target,prior.get(loser),next.get(loser),retry,edition,now));
            assertNull(accounts.getJourneys().prior(heroes.get(loser).id(),requests.get(loser)));
            var poor=heroes.get(2);
            assertThrows(IllegalArgumentException.class,()->accounts.getJourneys().book(poor.id(),requests.get(2),
                    MEADOW,target,1,now,prior.get(2),next.get(2),new Journeys.PrivateTravel(plans.get(2),edition,source,null)));
            assertNull(worlds.getRuns().bound(poor.id(),edition.map()));
        }
    }

    /** @param accounts world transaction
     * @param signal shared start signal
     * @param hero verified racer
     * @param request durable request identity
     * @param source verified original position
     * @param target checked arrival
     * @param prior active source writer
     * @param next future target writer
     * @param plan optimistic destination
     * @param edition current map release
     * @param now UTC confirmation
     * @return whether the original candidate won
     * @throws InterruptedException if this test race is interrupted */
    private static boolean attempt(Accounts accounts,CountDownLatch signal,Hero hero,UUID request,Location source,Location target,
                                   UUID prior,UUID next,PrivateRuns.Plan plan,MapReleases.Edition edition,long now)
            throws InterruptedException {
        signal.await();
        try {
            accounts.getJourneys().book(hero.id(),request,source.level(),target,0,now,prior,next,
                    new Journeys.PrivateTravel(plan,edition,source,null));
            return true;
        } catch (PrivateRuns.Changed rejected) { return false; }
    }
}
