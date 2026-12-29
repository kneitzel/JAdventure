package org.jadv.server.session.facade;

import de.jadventure.world.combat.model.Abilities;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.model.BodyForm;
import org.jadv.server.ProbeTasks;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.LostReply;
import org.jadv.server.adapter.socket.NegotiatedSocket;
import org.jadv.server.adapter.socket.SlowProbe;
import org.jadv.server.character.Skills;
import org.jadv.server.content.Frontier;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.quest.Conversations;
import org.jadv.server.quest.Quests;
import org.jadv.server.quest.TalkProbe;
import org.jadv.server.reward.Rewards;
import org.jadv.server.simulation.LevelLoop;
import org.jadv.server.social.Justice;
import org.jadv.server.trade.ExchangeProbe;
import org.jadv.server.travel.Journeys;
import org.jadv.server.travel.Positions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.data;
import static org.junit.jupiter.api.Assertions.*;

/** Cross-channel authorisation and ownership with no network timing dependency. */
@Tag("JADV-40")
public final class SessionsTest {
    /** Test clock in milliseconds. */
    private long time;
    /** Store for observing independent checkpoints. */
    private Database db;
    /** Repository owner shared with the sessions under test. */
    private Accounts fixture;
    /** Test directory. */
    @TempDir Path temp;

    /** Created by JUnit. */
    SessionsTest() {}

    /**
     * @return sessions with a disposable operator and player
     */
    private Sessions setup() {
        db = new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("test").toString()));
        db.initialize();
        var accounts = new Accounts(db);
        fixture=accounts;
        accounts.create("root","root-test-password",false,true,false);
        accounts.create("player","user-test-password",false,false,true);
        return new Sessions(accounts,new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
            @Override public Instant instant() { return Instant.ofEpochMilli(time); }
        });
    }

    /**
     * Disconnect with a queued command, resume and verify suspension of active gameplay.
     * @throws Exception on unbounded waiting or unexpected delivery
     */
    @Test @Tag("JADV-135") void suspension() throws Exception {
        setup();
        var now=new java.util.concurrent.atomic.AtomicLong();
        var s=new Sessions(fixture,Clock.systemUTC(),fixture.getPossessions()::receipt,now::get);
        var old=s.login("player","user-test-password",false).token();
        var hero=s.roster(old,"create",org.jadv.protocol.codec.Roster.command("Karla","human",null).choose("paladin")).heroes().getFirst();
        s.roster(old,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()).choose("paladin"));
        s.start();
        try (var tasks=new ProbeTasks()) {
            var move=org.jadv.protocol.codec.AccountPacket.command(1,"play","","","","")
                    .withPlay(org.jadv.protocol.codec.Play.request(new org.jadv.protocol.message.Command("move","old","",18.5,15),0));
            var request=tasks.submit(()->assertThrows(IllegalStateException.class,
                    ()->s.play(old,move,new org.jadv.protocol.sync.Updates())));
            var loop=s.getWorlds().area(hero.id()).loop();
            long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
            while (!loop.report().contains("Eingang 1 ") && until-System.nanoTime()>0) Thread.sleep(1);
            assertTrue(loop.report().contains("Eingang 1 "));
            s.lost(old);
            assertNotNull(tasks.read(request));
            assertTrue(loop.report().contains("Eingang 0 "));
            var token=s.resume(old).token();
            now.set(10*LevelLoop.PERIOD);
            s.pulse();
            assertTrue(loop.paused());
            assertThrows(IllegalStateException.class,()->s.play(token,move,new org.jadv.protocol.sync.Updates()));
            assertThrows(IllegalStateException.class,()->s.social(token,org.jadv.protocol.extension.Wizard.data("action","follow")));
            assertThrows(IllegalStateException.class,()->s.belongings(token,org.jadv.protocol.extension.Wizard.data("action","cast")));
            assertThrows(IllegalStateException.class,()->s.dialogue(token,org.jadv.protocol.extension.Wizard.data("action","open")));
            var poll=org.jadv.protocol.codec.AccountPacket.command(1,"frame","","","","");
            assertEquals("Simulation pausiert.",s.play(token,poll,new org.jadv.protocol.sync.Updates()).frame().notice());
        } finally { s.stop(); }
    }

    /** Failed admission must leave legacy characters free to choose a different class. */
    @Test @Tag("JADV-103") void rejectedLegacyEntry() {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var owner=s.current(token,false).id();
        var accounts=new Accounts(db);
        var hero=accounts.getHeroes().create(owner,"Legacy","human");
        var enter=org.jadv.protocol.codec.Roster.command("","",hero.id());
        s.getWorlds().lock(accounts.level(),true);
        assertThrows(IllegalArgumentException.class,()->s.roster(token,"enter",enter.choose("mage")));
        assertNull(accounts.getClasses().read(hero.id()));
        s.getWorlds().lock(accounts.level(),false);
        assertThrows(IllegalStateException.class,()->accounts.getHeroes().adopt(owner,hero,"mage",(state,path)->{
            throw new IllegalStateException("Training failed");
        }));
        assertNull(accounts.getClasses().read(hero.id()));
        var admitted=s.roster(token,"enter",enter.choose("paladin"));
        assertEquals("paladin",admitted.heroes().getFirst().vocation());
        assertEquals("paladin",accounts.getHeroes().require(owner,hero.id()).vocation());
    }

    /** Bound the slow reader across fragments, including an exact full reply.
     * @throws Exception on unhandled transport failure */
    @Test @Tag("JADV-132") void fragments() throws Exception {
        var aborted=new java.util.concurrent.atomic.AtomicBoolean();
        var socket=(java.net.http.WebSocket)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{java.net.http.WebSocket.class},(proxy,method,args)->{
                    if (method.getName().equals("abort")) aborted.set(true);
                    else assertEquals("request",method.getName());
                    return null;
                });
        var complete=new SlowProbe();
        complete.onBinary(socket,java.nio.ByteBuffer.allocate(262143),false);
        complete.onBinary(socket,java.nio.ByteBuffer.allocate(1),true);
        assertEquals(262144,complete.first.get(1,java.util.concurrent.TimeUnit.SECONDS).length);
        assertFalse(aborted.get());
        var oversized=new SlowProbe();
        oversized.onBinary(socket,java.nio.ByteBuffer.allocate(262144),false);
        oversized.onBinary(socket,java.nio.ByteBuffer.allocate(1),true);
        assertTrue(aborted.get());
        assertTrue(oversized.first.isCompletedExceptionally());
    }

    /** Creation validates the class before reserving the name. */
    @Test @Tag("JADV-103") void classChoice() {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var blank=org.jadv.protocol.codec.Roster.command("Magda","human",null);
        assertThrows(IllegalArgumentException.class,()->s.roster(token,"create",blank));
        assertThrows(IllegalArgumentException.class,()->s.roster(token,"create",blank.choose("wizard")));
        var created=s.roster(token,"create",blank.choose("mage"));
        assertEquals(1,created.heroes().size());
        assertEquals("mage",created.heroes().getFirst().vocation());
    }

    /** Persist every cosmetic selection before acknowledging it and reject attempts to change it later. */
    @Test @Tag("JADV-166") void forms() {
        var sessions=setup();
        String token=sessions.login("player","user-test-password",false).token();
        var bad=Roster.command("Unpassend","human",null).choose("paladin").withForm(BodyForm.ORC_MALE);
        assertThrows(IllegalArgumentException.class,()->sessions.roster(token,"create",bad));
        for (var form:BodyForm.values()) {
            String name="Form"+form.ordinal();
            var request=Roster.command(name,form.race(),null).choose("paladin").withForm(form);
            var created=sessions.roster(token,"create",request).heroes().stream()
                    .filter(hero->name.equals(hero.name())).findFirst().orElseThrow();
            assertSame(form,created.form());
        }
        var before=sessions.roster(token,"roster",Roster.EMPTY);
        sessions.logout(token);
        var fresh=sessions.login("player","user-test-password",false).token();
        var after=sessions.roster(fresh,"roster",Roster.EMPTY);
        assertEquals(before.heroes(),after.heroes());
        var chosen=after.heroes().stream().filter(hero->hero.form()==BodyForm.ORC_FEMALE).findFirst().orElseThrow();
        var selected=Roster.command("","",chosen.id());
        assertThrows(IllegalArgumentException.class,()->sessions.roster(fresh,"enter",selected.withForm(BodyForm.ORC_MALE)));
        assertEquals(chosen.id(),sessions.roster(fresh,"select",selected).selected());
        sessions.roster(fresh,"enter",selected);
        assertSame(BodyForm.ORC_FEMALE,sessions.getWorlds().party(chosen.id()).view(chosen.id()).actors().getFirst().form());
        sessions.logout(fresh);
    }

    /** Identified viewers see two distinct dagger handles with the actual grip slots. */
    @Test @Tag("JADV-168") void gearAppearance() {
        var sessions=setup();
        fixture.create("guest","gear-test-guest-pass",false,false,false);
        var first=sessions.login("player","user-test-password",false).token();
        var second=sessions.login("guest","gear-test-guest-pass",false).token();
        var rogue=sessions.roster(first,"create",Roster.command("Falk","human",null).choose("rogue")).heroes().getFirst();
        var observer=sessions.roster(second,"create",Roster.command("Lia","human",null).choose("mage")).heroes().getFirst();
        sessions.roster(first,"enter",Roster.command("","",rogue.id()));
        sessions.roster(second,"enter",Roster.command("","",observer.id()));
        var party=sessions.getWorlds().party(rogue.id());
        var own=party.view(rogue.id());
        var self=own.actors().stream().filter(a->a.observation()==0).findFirst().orElseThrow();
        var witnessed=party.view(observer.id());
        var guest=witnessed.actors().stream().filter(a->a.name().equals(rogue.name())).findFirst().orElseThrow();
        assertNotEquals(self.slots().get("main"),self.slots().get("off"));
        assertNotEquals(guest.slots().get("main"),guest.slots().get("off"));
        for (String hand:List.of("main","off")) {
            assertEquals("dagger",own.types().get(self.slots().get(hand)));
            assertEquals("dagger",witnessed.types().get(guest.slots().get(hand)));
            assertFalse(guest.equipped().contains(self.slots().get(hand)));
        }
        assertEquals("boots",witnessed.types().get(guest.slots().get("feet")));
        sessions.logout(first);
        sessions.logout(second);
    }

    /** A technique receipt confirms admission during preparation, never a new cast or another hero's action. */
    @Test @Tag("JADV-90") void skillReceipt() {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var hero=s.roster(token,"create",Roster.command("Hella","human",null).choose("priest")).heroes().getFirst();
        String key=UUID.randomUUID().toString();
        String selection="Technik/Grundheilung 1";
        var query=data("action","skillReceipt","request",key,"selection",selection);
        var unknown=data("request",key,"selection",selection,"result","unknown");
        assertThrows(IllegalStateException.class,()->s.belongings(token,query));
        s.roster(token,"enter",Roster.command("","",hero.id()));
        assertThrows(IllegalArgumentException.class,()->s.belongings(token,
                data("action","skillReceipt","request","1-1-1-1-1","selection",selection)));
        assertThrows(IllegalArgumentException.class,()->s.belongings(token,
                data("action","skillReceipt","request",key,"selection","")));
        assertEquals(unknown,s.belongings(token,query));
        var book=s.getWorlds().party(hero.id()).abilities(hero.id());
        assertNull(book.pending());
        s.belongings(token,data("action","cast","request",key,"selection",selection,"target","0","ally",hero.name()));
        var cast=book.pending();
        assertNotNull(cast);
        var expected=data("request",key,"selection",selection,"result","confirmed");
        assertEquals(expected,s.belongings(token,query));
        assertEquals(expected,s.belongings(token,query));
        String wrong="Technik/Grundheilung 2";
        assertEquals(data("request",key,"selection",wrong,"result","unknown"),
                s.belongings(token,data("action","skillReceipt","request",key,"selection",wrong)));
        String internal=cast.grant().key();
        assertEquals(data("request",key,"selection",internal,"result","unknown"),
                s.belongings(token,data("action","skillReceipt","request",key,"selection",internal)));
        assertSame(cast,book.pending());
        assertEquals(123000,book.available("Mana"));
        var guest=s.login("root","root-test-password",false).token();
        var other=s.roster(guest,"create",Roster.command("Helga","human",null).choose("priest")).heroes().getFirst();
        s.roster(guest,"enter",Roster.command("","",other.id()));
        assertEquals(unknown,s.belongings(guest,query));
        assertEquals(138000,s.getWorlds().party(other.id()).abilities(other.id()).available("Mana"));
    }

    /** A receipt read leaves a borrowed reservation intact until the source itself is withdrawn. */
    @Test @Tag("JADV-90") void borrowedReceipt() {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var hero=s.roster(token,"create",Roster.command("Lutz","human",null).choose("mage")).heroes().getFirst();
        s.roster(token,"enter",Roster.command("","",hero.id()));
        var book=s.getWorlds().party(hero.id()).abilities(hero.id());
        var rank=new Abilities.Grant(UUID.randomUUID().toString(),"Atemholen",2,false,
                Map.of("Mana",20000),"Atemholen",5000,false);
        book.borrow(List.of(rank));
        var request=UUID.randomUUID();
        book.prepare(request,rank.key(),time,8);
        var query=data("action","skillReceipt","request",request.toString(),"selection",rank.key());
        assertEquals(data("request",request.toString(),"selection",rank.key(),"result","pending"),
                s.belongings(token,query));
        assertEquals(152000,book.available("Mana"));
        book.borrow(List.of());
        assertEquals(data("request",request.toString(),"selection",rank.key(),"result","unknown"),
                s.belongings(token,query));
        assertNull(book.pending());
        assertEquals(172000,book.available("Mana"));
    }

    /** A travelling account cannot bypass the lock. A lost session retains its attempt. */
    @Test @Tag("JADV-96") void boss() { encounter(false); }

    /** The next authority check must stop a retained visitor even when a different node disabled it. */
    @Test @Tag("JADV-155") void revokedInCombat() { encounter(true); }

    /** Enter the boss fight before choosing an interruption.
     * @param s live game
     * @param id active visitor
     * @return unfinished encounter */
    public static java.util.UUID seal(Sessions s,java.util.UUID id) {
        var world=s.getWorlds().party(id);
        world.boss(true);
        world.intervene("relocate","dragon",new org.jadv.protocol.terrain.Point(21,15),"",change->{});
        world.intervene("teleport",id.toString(),new org.jadv.protocol.terrain.Point(19.5,15),"",change->{});
        var target=world.view(id).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        world.command(id,new org.jadv.protocol.message.Command("once","start",Long.toString(target.reference()),0,0));
        assertFalse(world.sealed());
        for (int i=0;i<8;i++) s.tick();
        var attempt=world.attempt();
        assertNotNull(attempt);
        assertTrue(world.sealed());
        return attempt;
    }

    /** Test two different outcomes from the same sealed encounter.
     * @param revoked revoke directly in the store instead of simulating a lost connection */
    private void encounter(boolean revoked) {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var hero=s.roster(token,"create",org.jadv.protocol.codec.Roster.command("Karla","human",null).choose("paladin")).heroes().getFirst();
        s.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()).choose("paladin"));
        var world=s.getWorlds().party(hero.id());
        var attempt=seal(s,hero.id());
        if (revoked) {
            var owner=s.current(token,false);
            var stops=new AtomicInteger();
            s.attach(token,()->{ stops.incrementAndGet(); s.getWorlds().stop(hero.id()); },()->fail("Encounter released"));
            fixture.flags(owner.id(),false,false,false);
            assertThrows(SecurityException.class,()->s.current(token,false));
            assertEquals(1,stops.get());
            assertFalse(s.getGroups().connected(hero.id()));
            assertTrue(world.present(hero.id()));
            assertEquals(attempt,world.attempt());
            return;
        }
        assertThrows(IllegalArgumentException.class,()->s.roster(token,"leave",org.jadv.protocol.codec.Roster.EMPTY));
        var other=s.login("root","root-test-password",false).token();
        var guest=s.roster(other,"create",org.jadv.protocol.codec.Roster.command("Miro","human",null).choose("paladin")).heroes().getFirst();
        var entry=org.jadv.protocol.codec.Roster.command("","",guest.id()).choose("paladin");
        assertThrows(IllegalArgumentException.class,()->s.roster(other,"enter",entry));
        s.lost(token);
        var resumed=s.resume(token).token();
        assertEquals(attempt,s.getWorlds().party(hero.id()).attempt());
        s.lost(resumed);
        time+=331000;
        s.expire();
        assertThrows(SecurityException.class,()->s.resume(resumed));
        var stale=s.login("player","user-test-password",false).token();
        var takeover=s.take(s.login("player","user-test-password",false).token()).token();
        assertThrows(SecurityException.class,()->s.take(stale));
        assertEquals(hero.id(),s.active(takeover).selected());
        assertTrue(s.getGroups().connected(hero.id()));
        assertEquals(hero.id(),s.getGroups().require(hero.id()).id());
        assertNotNull(s.social(takeover,org.jadv.protocol.extension.Wizard.data("action","read")));
        assertEquals(attempt,world.attempt());
        assertThrows(SecurityException.class,()->s.abort(takeover,world.level(),attempt));
        var admin=s.login("root","root-test-password",true).token();
        assertThrows(IllegalArgumentException.class,()->s.abort(admin,world.level(),java.util.UUID.randomUUID()));
        var offer=s.login("player","user-test-password",false).token();
        var user=s.current(takeover,false).id();
        var session=s.list(admin).stream().filter(v->v.user().equals(user) && !v.web()).findFirst().orElseThrow();
        s.lost(takeover);
        s.end(admin,session.id());
        assertThrows(SecurityException.class,()->s.resume(takeover));
        assertThrows(SecurityException.class,()->s.take(offer));
        assertThrows(SecurityException.class,()->s.login("player","user-test-password",false));
        assertTrue(world.present(hero.id()));
        s.abort(admin,world.level(),attempt);
        assertFalse(world.sealed());
        s.roster(other,"enter",entry);
        assertTrue(world.present(guest.id()));
    }

    /**
     * One winner for two simultaneous offers. Disconnect stops, resume rotates, expiry removes.
     * @throws Exception for unexpected worker errors
     */
    @Test
    void control() throws Exception {
        var service = setup();
        var original = service.login("player","user-test-password",false).token();
        var web = service.login("player","user-test-password",true).token();
        assertThrows(SecurityException.class, () -> service.users(web));
        assertThrows(SecurityException.class, () -> service.overview(web));
        var cancel = service.login("player","user-test-password",false);
        assertTrue(cancel.offer());
        service.logout(cancel.token());
        assertThrows(SecurityException.class, () -> service.take(cancel.token()));
        var stops = new AtomicInteger();
        var removals = new AtomicInteger();
        service.attach(original,stops::incrementAndGet,removals::incrementAndGet);
        var a = service.login("player","user-test-password",false);
        var b = service.login("player","user-test-password",false);
        var extras=new java.util.ArrayList<Sessions.Access>();
        for (int i=0;i<9;i++) {
            var extra=service.login("player","user-test-password",false);
            assertTrue(extra.offer());
            extras.add(extra);
        }
        assertThrows(IllegalStateException.class,()->service.login("player","user-test-password",false));
        extras.forEach(extra->service.logout(extra.token()));
        var winner = new AtomicReference<String>();
        try (var pool = new ProbeTasks()) {
            var results = java.util.stream.Stream.of(a,b).map(offer -> pool.submit(() -> {
                try {
                    winner.set(service.take(offer.token()).token());
                    return 1;
                } catch (SecurityException stale) { return 0; }
            })).toList();
            assertEquals(1,pool.read(results.getFirst())+pool.read(results.getLast()));
        }
        assertThrows(SecurityException.class, () -> service.user(original,false));
        service.lost(original);
        service.lost(winner.get());
        assertEquals(2,stops.get());
        time = 29_999;
        String next = service.resume(winner.get()).token();
        assertThrows(SecurityException.class, () -> service.resume(winner.get()));
        assertEquals(service.user(web,true),service.user(next,false));
        assertEquals(0,removals.get());
        service.lost(next);
        time += 30_000;
        service.expire();
        assertThrows(SecurityException.class, () -> service.resume(next));
        assertEquals(1,removals.get());
        String last = service.login("player","user-test-password",false).token();
        service.attach(last,stops::incrementAndGet,removals::incrementAndGet);
        service.logout(last);
        assertEquals(2,removals.get());
    }

    /** Password changes, registration switch, account disabling and revocation cross channels. */
    @Test @Tag("JADV-37") @Tag("JADV-38") @Tag("JADV-39")
    void administration() {
        var s = setup();
        String root = s.login("root","root-test-password",true).token();
        s.registrations(root,false);
        assertThrows(IllegalArgumentException.class, () -> s.register("new","password-test"));
        String secret = s.create(root,"new");
        String token = s.login("new",secret,false).token();
        assertThrows(SecurityException.class, () -> s.user(token,false));
        assertThrows(SecurityException.class, () -> s.roster(token,"roster",org.jadv.protocol.codec.Roster.EMPTY));
        s.password(token,false,secret,"password-test");
        var id = s.user(token,false).id();
        var session = s.list(root).stream().filter(v -> v.user().equals(id)).findFirst().orElseThrow();
        s.end(root,session.id());
        assertThrows(SecurityException.class, () -> s.user(token,false));
        String game = s.login("new","password-test",false).token();
        String reset = s.reset(root,id);
        assertThrows(SecurityException.class, () -> s.user(game,false));
        String web = s.login("new",reset,true).token();
        assertThrows(SecurityException.class, () -> s.user(web,true));
        s.password(web,true,reset,"changed-test-password");
        s.flags(root,id,false,false,false);
        assertThrows(SecurityException.class, () -> s.user(web,true));
        s.registrations(root,true);
        s.register("second","password-test");
    }

    /** JADV-84 · A dropped session and an explicit world exit have different effects. */
    @Test @Tag("JADV-84")
    void membership() {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var hero=s.roster(token,"create",org.jadv.protocol.codec.Roster.command("Karla","human",null).choose("paladin")).heroes().getFirst();
        var enter=org.jadv.protocol.codec.Roster.command("","",hero.id()).choose("paladin");
        s.roster(token,"enter",enter);
        var other=s.login("root","root-test-password",false).token();
        var guest=s.roster(other,"create",org.jadv.protocol.codec.Roster.command("Miro","human",null).choose("paladin")).heroes().getFirst();
        s.roster(other,"enter",org.jadv.protocol.codec.Roster.command("","",guest.id()).choose("paladin"));
        var invite=s.getGroups().propose(hero.id(),guest.id(),false);
        s.getGroups().decide(guest.id(),invite.id(),true);
        var id=s.getGroups().view(hero.id()).id();
        token=s.take(s.login("player","user-test-password",false).token()).token();
        assertEquals(id,s.getGroups().view(hero.id()).id());
        s.lost(token);
        time=12_000;
        token=s.resume(token).token();
        assertEquals(id,s.getGroups().view(hero.id()).id());
        s.lost(token);
        time+=30_000;
        s.expire();
        assertEquals(guest.id(),s.getGroups().view(guest.id()).leader());
        token=s.login("player","user-test-password",false).token();
        s.roster(token,"enter",enter);
        assertEquals(id,s.getGroups().view(hero.id()).id());
        s.roster(token,"leave",org.jadv.protocol.codec.Roster.EMPTY);
        assertNull(s.getGroups().view(guest.id()));
    }

    /** Audit access requires the web administrator.
     * @throws Exception if the audit store cannot be read */
    @Test @Tag("JADV-86")
    void privateChat() throws Exception {
        var service=setup();
        var web=service.login("player","user-test-password",true).token();
        var admin=service.login("root","root-test-password",true).token();
        assertThrows(SecurityException.class,()->service.chatRecords(web,"Test",0,1));
        assertTrue(service.chatRecords(admin,"Test",0,1).isEmpty());
    }

    /** Local travel isolates proximity, preserves the group and rejects a locked return.
     * @throws Exception if a blocked consumer prevents progress */
    @Test @Tag("JADV-87") @Tag("JADV-132")
    void gate() throws Exception {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var hero=s.roster(token,"create",org.jadv.protocol.codec.Roster.command("Karla","human",null).choose("paladin")).heroes().getFirst();
        s.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()).choose("paladin"));
        var other=s.login("root","root-test-password",false).token();
        var guest=s.roster(other,"create",org.jadv.protocol.codec.Roster.command("Miro","human",null).choose("paladin")).heroes().getFirst();
        s.roster(other,"enter",org.jadv.protocol.codec.Roster.command("","",guest.id()).choose("paladin"));
        SlowProbe.blocked(s,token,other);
        var invite=s.getGroups().propose(hero.id(),guest.id(),false);
        s.getGroups().decide(guest.id(),invite.id(),true);
        var shared=s.permission(other);
        assertEquals(2,shared.sources().size());
        var command=org.jadv.protocol.codec.Roster.command(java.util.UUID.randomUUID().toString(),"drachenwiese",hero.id());
        assertEquals(Frontier.ID,s.roster(token,"journey",command).level());
        s.tick();
        var read=org.jadv.protocol.extension.Wizard.data("action","read");
        assertEquals(1,s.permission(other).sources().size());
        assertEquals(org.jadv.protocol.codec.Wire.Loss.VIEW,shared.loss(s.permission(other)));
        var distant=org.jadv.protocol.extension.Wizard.rows(s.social(other,read),"members").stream()
                .filter(row->org.jadv.protocol.extension.Wizard.text(row,"name").equals("Karla")).findFirst().orElseThrow();
        assertEquals("Grenzland",org.jadv.protocol.extension.Wizard.text(distant,"area"));
        assertFalse(distant.containsFields("x"));
        assertEquals(3,org.jadv.protocol.extension.Wizard.rows(distant,"vitals").size());
        for (String channel:java.util.List.of("SAY","GROUP")) {
            s.social(token,org.jadv.protocol.extension.Wizard.data("action","chat","channel",channel,"name","","body","Hallo"));
            var messages=org.jadv.protocol.extension.Wizard.rows(s.social(other,read),"messages");
            assertEquals(channel.equals("SAY")?0:1,messages.size());
        }
        s.social(other,org.jadv.protocol.extension.Wizard.data("action","leave"));
        assertEquals(org.jadv.protocol.codec.Wire.Loss.GROUP,shared.loss(s.permission(other)));
        s.getWorlds().lock("drachenwiese",true);
        assertThrows(IllegalArgumentException.class,()->s.roster(token,"journey",
                org.jadv.protocol.codec.Roster.command(java.util.UUID.randomUUID().toString(),Frontier.ID,hero.id())));
        s.save();
        assertEquals(Frontier.ID,new Positions(db).load(hero.id()).level());
        s.logout(token);
        s.logout(other);
    }

    /** Walking out of reach invalidates the previously valid introduction. */
    @Test @Tag("JADV-76")
    void leaveSmith() {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var query=org.jadv.protocol.extension.Wizard.data("action","menu");
        assertThrows(IllegalStateException.class,()->s.dialogue(token,query));
        var hero=s.roster(token,"create",org.jadv.protocol.codec.Roster.command("Reisende","human",null).choose("paladin")).heroes().getFirst();
        s.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()).choose("paladin"));
        var offers=s.dialogue(token,query);
        var move=org.jadv.protocol.codec.AccountPacket.command(1,"play","","","","")
                .withPlay(org.jadv.protocol.codec.Play.request(new org.jadv.protocol.message.Command("move","go","",19,15),0));
        s.play(token,move,new org.jadv.protocol.sync.Updates());
        for (int i=0;i<20;i++) s.tick();
        var action=org.jadv.protocol.extension.Wizard.data("action","talk","ticket",org.jadv.protocol.extension.Wizard.text(offers,"ticket"));
        assertThrows(IllegalArgumentException.class,()->s.dialogue(token,action));
        assertThrows(IllegalArgumentException.class,()->s.dialogue(token,query));
    }

    /** A disconnect cancels travel. Resume does not duplicate or restart it. */
    @Test @Tag("JADV-43") @Tag("JADV-48")
    void checkpoint() {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var hero=s.roster(token,"create",org.jadv.protocol.codec.Roster.command("Bauer","human",null).choose("paladin")).heroes().getFirst();
        s.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()).choose("paladin"));
        var move=org.jadv.protocol.codec.AccountPacket.command(1,"play","","","","")
                .withPlay(org.jadv.protocol.codec.Play.request(new org.jadv.protocol.message.Command("move","go","",19,15),0));
        var mixed=move.withPlay(move.play().inventory(null,"unrelated",null));
        assertThrows(IllegalArgumentException.class,()->s.play(token,mixed,new org.jadv.protocol.sync.Updates()));
        assertNull(s.getWorlds().party(hero.id()).view(hero.id()).actors().getFirst().target());
        s.play(token,move,new org.jadv.protocol.sync.Updates());
        var store=new Positions(db);
        time=9999;
        s.tick();
        assertNull(store.load(hero.id()));
        assertTrue(store.memory(hero.id(),"drachenwiese").isEmpty());
        time=10000;
        s.tick();
        var checkpoint=store.load(hero.id());
        assertTrue(checkpoint.point().x()>17.5);
        assertFalse(store.memory(hero.id(),"drachenwiese").isEmpty());
        s.tick();
        s.lost(token);
        for (int i=0;i<20;i++) s.tick();
        var next=s.resume(token).token();
        var snapshot=s.play(next,org.jadv.protocol.codec.AccountPacket.command(2,"frame","","","",""),new org.jadv.protocol.sync.Updates()).frame();
        assertEquals(java.util.List.of(org.jadv.protocol.message.Game.FARMER,org.jadv.protocol.message.Game.ACCOUNT_DRAGON,org.jadv.protocol.message.Game.SMITH,hero.name()).stream().sorted().toList(),
                snapshot.actors().stream().map(a->a.name()).sorted().toList());
        assertEquals(org.jadv.protocol.message.Game.ACCOUNT_DRAGON,snapshot.actors().getLast().name());
        var sender=new org.jadv.protocol.sync.Updates();
        var receiver=new org.jadv.protocol.sync.Updates();
        assertNotNull(receiver.apply(sender.send(snapshot,1,0)));
        assertNotNull(receiver.apply(sender.send(snapshot,2,receiver.sequence())));
        var actual=snapshot.actors().getFirst();
        assertNull(actual.target());
        assertEquals(checkpoint.point().x()+.125,actual.x());
        s.logout(next);
        assertEquals(actual.x(),store.load(hero.id()).point().x());
    }

    /** Stale confirmations are discarded even if the same name is still shown. */
    @Test @Tag("JADV-46")
    void staleDelete() {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var hero=s.roster(token,"create",org.jadv.protocol.codec.Roster.command("Dora","human",null).choose("paladin")).heroes().getFirst();
        var request=org.jadv.protocol.codec.Roster.command(hero.name(),"",hero.id());
        s.roster(token,"prepareDelete",request);
        time=60000;
        assertThrows(IllegalArgumentException.class, () -> s.roster(token,"delete",request));
        assertEquals(hero,s.roster(token,"roster",request).heroes().getFirst());
    }

    /**
     * Deny a periodic save while the account table is readable. Quiesce immediately and retry through the queue.
     * @throws Exception on missing failure, leaked access or unsuccessful recovery
     */
    @Test @Tag("JADV-136") void asynchronousOutage() throws Exception {
        var sessions=setup();
        db.retain();
        var admin=sessions.login("root","root-test-password",true).token();
        var token=sessions.login("player","user-test-password",false).token();
        var hero=sessions.roster(token,"create",org.jadv.protocol.codec.Roster.command("Liesa","human",null).choose("paladin")).heroes().getFirst();
        sessions.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()));
        sessions.housekeeping();
        db.transaction(c->{
            try (var sql=c.createStatement()) {
                sql.execute("ALTER TABLE game_world.location ADD CONSTRAINT delayed_save CHECK (x<0)");
            }
            return null;
        });
        time=4000;
        awaitPause(sessions,true);
        time=4750;
        assertTrue(sessions.report(admin).contains("Speicherrückstand ms 750 Pause true"));
        assertThrows(IllegalStateException.class,()->sessions.login("player","user-test-password",false));
        assertNull(fixture.getPositions().load(hero.id()));
        db.transaction(c->{
            try (var sql=c.createStatement()) { sql.execute("ALTER TABLE game_world.location DROP CONSTRAINT delayed_save"); }
            return null;
        });
        time=5000;
        awaitPause(sessions,false);
        assertEquals(sessions.getWorlds().location(hero.id()),fixture.getPositions().load(hero.id()));
        assertTrue(sessions.report(admin).contains("Speicherrückstand ms 0 Pause false"));
        sessions.stop();
    }

    /**
     * Drive the production coordinator against a fixed clock until a worker response arrives.
     * @param sessions tested owner
     * @param expected interruption state
     * @throws InterruptedException on cancelled coordination
     */
    private static void awaitPause(Sessions sessions,boolean expected) throws InterruptedException {
        long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
        do {
            sessions.housekeeping();
            if (sessions.paused()==expected) return;
            Thread.sleep(2);
        } while (System.nanoTime()-end<0);
        fail("Missing checkpoint status");
    }

    /** @throws Exception on unbounded delay, lost checkpoint or continued transfer during an outage */
    @Test @Tag("JADV-72")
    void outageBudget() throws Exception {
        var s = setup();
        var admin = s.login("root", "root-test-password", true).token();
        var token = s.login("player", "user-test-password", false).token();
        var hero = s.roster(token, "create", org.jadv.protocol.codec.Roster.command("Reisende","human",null).choose("paladin")).heroes().getFirst();
        s.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()).choose("paladin"));
        var poll = org.jadv.protocol.codec.AccountPacket.command(1, "frame", "", "", "", "");
        var command = org.jadv.protocol.codec.AccountPacket.command(2,"play","","","","")
                .withPlay(org.jadv.protocol.codec.Play.request(new org.jadv.protocol.message.Command("take", "id", "item", 0, 0), 0));
        db.transaction(c -> {
            try (var sql = c.createStatement()) {
                sql.execute("ALTER TABLE game_world.location ADD CONSTRAINT stop_save CHECK (x<0)");
            }
            return null;
        });
        var saved=new Skills(db).load(hero.id(),time).amount("Mana");
        s.getWorlds().party(hero.id()).abilities(hero.id()).adjust("Mana",-20000,time);
        time = 10_000;
        s.tick();
        assertNull(new Positions(db).load(hero.id()));
        assertEquals(saved,new Skills(db).load(hero.id(),time).amount("Mana"));
        assertThrows(IllegalStateException.class, () -> s.play(token, command, new org.jadv.protocol.sync.Updates()));
        assertThrows(IllegalStateException.class, () -> s.login("player", "user-test-password", false));
        time = 39_999;
        s.tick();
        assertEquals("Speicherung unterbrochen.", s.play(token,poll,new org.jadv.protocol.sync.Updates()).frame().notice());
        time = 40_000;
        s.tick();
        assertTrue(s.report(admin).contains("Speicherrückstand ms 30000 Pause true"));
        var frozen = s.play(token,poll,new org.jadv.protocol.sync.Updates());
        assertEquals("Simulation pausiert.", frozen.frame().notice());
        time = 40_998;
        s.tick();
        assertEquals(frozen.tick(), s.play(token,poll,new org.jadv.protocol.sync.Updates()).tick());
        db.transaction(c -> {
            try (var sql = c.createStatement()) {
                sql.execute("ALTER TABLE game_world.location DROP CONSTRAINT stop_save");
            }
            return null;
        });
        time = 40_999;
        s.tick();
        assertNotNull(new Positions(db).load(hero.id()));
        assertTrue(s.play(token,poll,new org.jadv.protocol.sync.Updates()).tick() > frozen.tick());
        assertTrue(s.report(admin).contains("Speicherrückstand ms 0 Pause false"));
    }

    /** @throws Exception on missing admission limit or leaked capacity */
    @Test @Tag("JADV-72")
    void boundedTransfers() throws Exception {
        var s = setup();
        var command = org.jadv.protocol.codec.AccountPacket.command(1,"play","","","","")
                .withPlay(org.jadv.protocol.codec.Play.request(new org.jadv.protocol.message.Command("equip","a","b",0,0),0));
        try (var workers = new ProbeTasks()) {
            var pending = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            synchronized (s) {
                for (int i=0; i<32; i++) pending.add(workers.submit(() -> {
                    assertThrows(SecurityException.class, () -> s.play("invalid", command, new org.jadv.protocol.sync.Updates()));
                    return null;
                }));
                long until = System.nanoTime() + 5_000_000_000L;
                while (s.pendingTransfers() < 32 && System.nanoTime() < until) Thread.sleep(5);
                assertEquals(32, s.pendingTransfers());
                assertThrows(IllegalStateException.class, () -> s.play("invalid", command, new org.jadv.protocol.sync.Updates()));
            }
            for (var task : pending) workers.read(task);
        }
        assertEquals(0, s.pendingTransfers());
    }

    /** Close each pool even if the scenario failed before logout. */
    @org.junit.jupiter.api.AfterEach
    void closeDatabase() { if (db!=null) db.release(); }

    /** A confirmed transaction survives close failure. Only an executed insert can lose its reply.
     * @throws Exception on fixture failure */
    @Test void confirmedWrite() throws Exception {
        setup();
        var fault=new LostReply(db,"sample",0);
        fault.failClose=true;
        String sql="INSERT INTO game_world.sample VALUES (1)";
        String result=db.transaction(c->{
            try (var create=c.createStatement()) { create.execute("CREATE TABLE game_world.sample(n INTEGER)"); }
            try (var put=c.prepareStatement("INSERT INTO game_world.sample(n) VALUES (2)")) {
                assertEquals(1,put.executeUpdate());
            }
            return "confirmed";
        });
        assertEquals("confirmed",result);
        assertFalse(fault.failClose,"The confirmed write must consume the injected close failure");
        db.transaction(c->{
            try (var query=c.createStatement();var rows=query.executeQuery("SELECT n FROM game_world.sample")) {
                assertTrue(rows.next());
                assertEquals(2,rows.getInt(1));
                assertFalse(rows.next());
            }
            return null;
        });
        try (var c=fault.getConnection(); var put=c.prepareStatement(sql)) {
            put.executeUpdate();
            c.rollback();
            c.commit();
            var before=c.setSavepoint();
            put.executeUpdate();
            c.rollback(before);
            c.commit();
            put.executeUpdate();
            var after=c.setSavepoint();
            c.rollback(after);
            assertThrows(java.sql.SQLException.class,c::commit);
        }
        int count=db.transaction(c->{
            try (var select=c.createStatement();var rows=select.executeQuery("SELECT COUNT(*) FROM game_world.sample")) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        });
        assertEquals(2,count);
    }

    /** A confirmed change must survive failure to checkpoint another session. */
    @Test void changeWithPendingRelease() {
        var s=setup();
        var game=s.login("player","user-test-password",false).token();
        var web=s.login("player","user-test-password",true).token();
        var tries=new AtomicInteger();
        s.attach(game,()->{},()->{
            if (tries.incrementAndGet()==1) throw new IllegalStateException(new java.sql.SQLException());
        });
        var changed=s.password(web,true,"user-test-password","new-player-password");
        assertFalse(changed.change());
        assertEquals(1,tries.get());
        assertEquals(changed.id(),fixture.authenticate("player","new-player-password").id());
        assertThrows(SecurityException.class,()->s.current(game,false));
        s.update();
        assertEquals(2,tries.get());
        assertEquals(changed.id(),s.current(web,true).id());
    }

    /** A failed release cannot preserve either credential or reset the retry budget. */
    @Test void revokeAll() {
        var s=setup();
        var admin=s.login("root","root-test-password",true).token();
        var token=s.login("player","user-test-password",false).token();
        var web=s.login("player","user-test-password",true).token();
        var id=s.current(token,false).id();
        var tries=new AtomicInteger();
        s.attach(token,()->{},()->{
            if (tries.incrementAndGet()<4) throw new IllegalStateException(new java.sql.SQLException());
        });
        String reset=s.reset(admin,id);
        assertEquals(id,fixture.authenticate("player",reset).id());
        assertThrows(IllegalArgumentException.class,()->fixture.authenticate("player","user-test-password"));
        assertThrows(SecurityException.class,()->s.current(token,false));
        assertThrows(SecurityException.class,()->s.current(web,true));
        assertEquals(1,tries.get());
        s.update();
        assertEquals(2,tries.get());
        time=999;
        s.update();
        assertEquals(2,tries.get());
        time=1000;
        s.update();
        assertEquals(3,tries.get());
        time=2000;
        s.update();
        assertEquals(4,tries.get());
        assertThrows(SecurityException.class,()->s.current(token,false));
        assertThrows(SecurityException.class,()->s.current(web,true));
    }

    /** A competing writer advances the ledger even when the stock has equal contents. */
    @Test void refreshLedger() {
        setup();
        var first=new Possessions(db);
        var second=new Possessions(db);
        var stale=first.load();
        assertTrue(second.commit(second.load(),null,null));
        assertThrows(IllegalStateException.class,()->first.commit(stale,null,null));
        assertTrue(first.commit(first.reconcile(stale),null,null));
    }

    /** Require a new approval after a story update.
     * @throws Exception if a changed definition can be accepted with a stale approval */
    @Test @Tag("JADV-119") void changedOffer() throws Exception {
        setup();
        var a=new Accounts(db);
        var owner=a.create("visitor","visitor-test-password",false,false,false);
        var hero=a.getHeroes().create(owner.id(),"Miriam","human","mage").id();
        var npc=java.util.UUID.randomUUID();
        var approval=TalkProbe.preview(a.getTalks(),hero,npc,"accept");
        var old=Conversations.farm();
        var next=new Quests.Definition(old.id(),old.edition()+1,old.title(),old.first(),old.stages(),82,false);
        db.transaction(c->{ Quests.publish(c,next); return null; });
        assertThrows(IllegalArgumentException.class,()->a.getTalks().respond(hero,npc,approval,130));
        assertNull(db.transaction(c->Quests.open(c,hero,old.id())));
        var fresh=TalkProbe.preview(a.getTalks(),hero,npc,"accept");
        var accepted=a.getTalks().respond(hero,npc,fresh,135);
        assertEquals(accepted,a.getTalks().respond(hero,null,fresh,140));
        assertEquals(next,db.transaction(c->Quests.open(c,hero,old.id())).definition());
    }

    /** Reconcile travel before resuming the session or saving another position.
     * @throws Exception if an unconfirmed transition loses its durable destination */
    @Test @Tag("JADV-87") void lostJourney() throws Exception {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var hero=s.roster(token,"create",org.jadv.protocol.codec.Roster.command("Karla","human",null).choose("paladin")).heroes().getFirst();
        s.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()).choose("paladin"));
        var trip=org.jadv.protocol.codec.Roster.command(java.util.UUID.randomUUID().toString(),"drachenwiese",hero.id());
        var guestToken=s.login("root","root-test-password",false).token();
        var guest=s.roster(guestToken,"create",org.jadv.protocol.codec.Roster.command("Lisa","human",null).choose("mage")).heroes().getFirst();
        s.roster(guestToken,"enter",org.jadv.protocol.codec.Roster.command("","",guest.id()).choose("mage"));
        var origin=s.getWorlds().party(guest.id());

        origin.command(guest.id(),new org.jadv.protocol.message.Command("move","approach","",16,15));
        var state=new NegotiatedSocket(token,false);
        var frame=org.jadv.protocol.codec.AccountPacket.command(1,"frame","","","","");
        state.apply(frame,s);
        var request=org.jadv.protocol.codec.AccountPacket.command(2,"journey","","","","").withRoster(trip);
        var other=new NegotiatedSocket(guestToken,false);
        var takeover=s.login("player","user-test-password",false).token();
        new LostReply(db,"journey",2);
        assertEquals("resync",org.jadv.protocol.codec.AccountPacket.decode(state.apply(request,s)).operation());
        assertEquals("resync",org.jadv.protocol.codec.AccountPacket.decode(state.apply(frame,s)).operation());
        assertEquals("waiting",org.jadv.protocol.codec.AccountPacket.decode(other.apply(frame,s)).operation());
        var replacing=new NegotiatedSocket(takeover,true);
        var take=org.jadv.protocol.codec.AccountPacket.command(4,"take","","","","");
        assertEquals("waiting",org.jadv.protocol.codec.AccountPacket.decode(replacing.apply(take,s)).operation());
        assertTrue(replacing.offered());
        assertEquals(takeover,replacing.token());
        s.lost(guestToken);
        s.lost(token);
        var candidate=new NegotiatedSocket("",false);
        var resume=org.jadv.protocol.codec.AccountPacket.command(3,"resume","","","",token);
        assertEquals("resync",org.jadv.protocol.codec.AccountPacket.decode(candidate.apply(resume,s)).operation());
        assertTrue(candidate.token().isEmpty());
        assertThrows(IllegalStateException.class,s::save);
        assertThrows(Journeys.Unconfirmed.class,()->s.logout(guestToken));
        s.update();
        time=999;
        s.tick();
        time=1000;
        s.tick();
        assertThrows(IllegalStateException.class,s::save);
        time=2000;
        s.tick();
        s.save();
        assertFalse(origin.present(guest.id()));
        var resumed=org.jadv.protocol.codec.AccountPacket.decode(candidate.apply(resume,s));
        assertEquals("account",resumed.operation());
        token=resumed.token();
        assertEquals(Frontier.ID,resumed.roster().level());
        assertEquals(Frontier.ID,s.active(token).level());
        assertEquals(Frontier.ID,new Positions(db).load(hero.id()).level());
        assertEquals(Frontier.ID,s.roster(token,"journey",trip).level());
        assertFalse(s.getWorlds().load("drachenwiese").party().present(hero.id()));
        var back=org.jadv.protocol.codec.Roster.command(java.util.UUID.randomUUID().toString(),Frontier.ID,hero.id());
        assertEquals("drachenwiese",s.roster(token,"journey",back).level());
        assertEquals("drachenwiese",s.roster(token,"journey",trip).level());
        assertEquals("account",org.jadv.protocol.codec.AccountPacket.decode(replacing.apply(take,s)).operation());
        assertFalse(replacing.offered());
        s.logout(replacing.token());
        assertEquals("drachenwiese",new Positions(db).load(hero.id()).level());
    }

    /** @throws Exception if a notification failure loses or duplicates a committed victory */
    @Test @Tag("JADV-102") void deliverAgain() throws Exception {
        var s=setup();
        var token=s.login("player","user-test-password",false).token();
        var hero=s.roster(token,"create",org.jadv.protocol.codec.Roster.command("Jona","human",null).choose("warrior")).heroes().getFirst();
        s.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()).choose("warrior"));
        var world=s.getWorlds().party(hero.id());
        world.intervene("teleport",hero.id().toString(),new org.jadv.protocol.terrain.Point(16.2,15),"",change->{});
        var smith=world.view(hero.id()).actors().stream().filter(a->a.name().equals(org.jadv.protocol.message.Game.SMITH)).findFirst().orElseThrow();
        world.command(hero.id(),new org.jadv.protocol.message.Command("attack","start",Long.toString(smith.reference()),0,0));
        for (int step=0;step<1200 && world.victory()==null;step++) {
            world.abilities(hero.id()).adjust("Leben",100000,time);
            world.tick();
        }
        var victory=world.victory();
        assertNotNull(victory);
        var notices=new AtomicInteger();
        s.getWorlds().onReward((id,text)->{
            assertEquals(hero.id(),id);
            if (notices.incrementAndGet()==1) throw new IllegalStateException("test notification");
        });
        new LostReply(db,"victory",0);
        assertThrows(IllegalStateException.class,s.getWorlds()::finish);
        assertEquals(victory,world.victory());
        assertEquals(0,notices.get());
        retryDelivery(s,hero,world,victory,notices);
    }

    /** Retry notifications without paying twice.
     * @param s service
     * @param hero owner
     * @param world pending queue
     * @param victory sealed event
     * @param notices attempted deliveries
     * @throws Exception on database failure */
    private void retryDelivery(Sessions s,org.jadv.protocol.model.Hero hero,de.jadventure.world.simulation.facade.Party world,
                               de.jadventure.world.combat.model.Participation.Victory victory,AtomicInteger notices) throws Exception {
        var failure=assertThrows(IllegalStateException.class,()->s.getWorlds().tick(true));
        assertEquals("test notification",failure.getMessage());
        assertEquals(victory,world.victory());
        assertEquals(101L,(long)db.transaction(c->Rewards.money(c,hero.id(),0)));
        s.getWorlds().tick(true);
        assertNull(world.victory());
        s.getWorlds().tick(true);
        assertEquals(2,notices.get());
        assertEquals(101L,(long)db.transaction(c->Rewards.money(c,hero.id(),0)));
    }

    /** A failed write is retried, but deletion cannot block later incidents.
     * @throws Exception if the simulated storage fault cannot be installed */
    @Test @Tag("JADV-122") void deletedOffender() throws Exception {
        var sessions=setup();
        var token=sessions.login("player","user-test-password",false).token();
        var owner=sessions.current(token,false).id();
        var world=sessions.getWorlds().load("drachenwiese").party();
        var race=fixture.getHeroes().races().stream().filter(r->r.id().equals("human")).findFirst().orElseThrow();
        for (var label:java.util.List.of("Robin","Mira")) {
            var hero=fixture.getHeroes().create(owner,label,"human","warrior");
            var id=hero.id();
            world.enter(hero,race,new de.jadventure.world.simulation.facade.Party.Location("drachenwiese",new org.jadv.protocol.terrain.Point(16.2,15)));
            world.train(id,"WARRIOR",50,"",java.util.List.of(12,7,13,7,11,10));
            var book=new de.jadventure.world.combat.model.Abilities(13,7,11,12);
            book.physical(true);
            world.abilities(id,book);
            var smith=world.view(id).actors().stream().filter(a->a.name().equals(org.jadv.protocol.message.Game.SMITH)).findFirst().orElseThrow();
            world.technique(id,java.util.UUID.randomUUID(),"Provokation",Long.toString(smith.reference()),"",false);
            world.detach(id);
            if (label.equals("Robin")) {
                LostReply.rejectRead(db,"SELECT id FROM game_world.hero WHERE id=? FOR UPDATE");
                assertThrows(IllegalStateException.class,sessions.getWorlds()::finish);
                assertEquals(id,world.offence().actor());
                sessions.getWorlds().delete(owner,id);
                // The smith is already at home. Finish the protected return before the next incident.
                world.tick();
                assertTrue(fixture.getPossessions().load().pieces().values().stream()
                        .noneMatch(item->id.toString().equals(item.owner())));
            } else {
                sessions.getWorlds().finish();
                assertNull(world.offence());
                assertEquals(1,(int)db.transaction(c->Justice.active(c,id,time).size()));
            }
        }
    }

    /** Failed career loading must leave no actor in either world index.
     * @throws Exception if the simulated failure cannot be installed */
    @Test @Tag("JADV-48") @Tag("JADV-103") void admissionFailure() throws Exception {
        var sessions=setup();
        var token=sessions.login("player","user-test-password",false).token();
        var hero=sessions.roster(token,"create",org.jadv.protocol.codec.Roster.command("Karla","human",null).choose("mage")).heroes().getFirst();
        var enter=org.jadv.protocol.codec.Roster.command("","",hero.id());
        var party=sessions.getWorlds().load("drachenwiese").party();
        LostReply.rejectRead(db,"SELECT learned FROM game_world.career");
        assertThrows(IllegalStateException.class,()->sessions.roster(token,"enter",enter));
        assertFalse(party.present(hero.id()));
        assertFalse(fixture.getPossessions().hasStrength(hero.id()));
        assertFalse(sessions.getWorlds().locations().containsKey(hero.id()));
        assertEquals(hero.id(),sessions.roster(token,"enter",enter).selected());
        assertEquals(1,party.population());
    }

    /** Exercise both handoffs through the socket before and after the roster becomes readable.
     * @throws Exception if the test database or protocol fails */
    @Test @Tag("JADV-42") void handoffFailure() throws Exception {
        var sessions=setup();
        var token=sessions.login("player","user-test-password",false).token();
        var hero=sessions.roster(token,"create",org.jadv.protocol.codec.Roster.command("Karla","human",null).choose("mage")).heroes().getFirst();
        sessions.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()));
        for (boolean takeover:new boolean[]{false,true}) {
            if (!takeover) sessions.lost(token);
            var socket=new NegotiatedSocket(takeover?sessions.login("player","user-test-password",false).token():"",takeover);
            var previous=socket.token();
            var op=takeover?"take":"resume";
            LostReply.rejectRead(db,"SELECT h.id,h.name,h.race_id");
            var first=org.jadv.protocol.codec.AccountPacket.command(1,op,"","","",takeover?"":token);
            assertEquals(takeover?"waiting":"resync",org.jadv.protocol.codec.AccountPacket.decode(socket.apply(first,sessions)).operation());
            assertEquals(previous,socket.token());
            assertEquals(takeover,socket.offered());
            if (takeover) assertEquals(hero.id(),sessions.active(token).selected());
            var retry=org.jadv.protocol.codec.AccountPacket.command(2,op,"","","",takeover?"":token);
            var reply=org.jadv.protocol.codec.AccountPacket.decode(socket.apply(retry,sessions));
            assertEquals("account",reply.operation());
            assertEquals(hero.id(),reply.roster().selected());
            assertNotEquals(token,reply.token());
            token=reply.token();
        }
    }

    /** A storage pause permits only reconciliation of previously submitted work.
     * @throws Exception if the simulated storage pause cannot be installed */
    @Test void pausedReceipts() throws Exception {
        var sessions=setup();
        var token=sessions.login("player","user-test-password",false).token();
        var hero=sessions.roster(token,"create",org.jadv.protocol.codec.Roster.command("Karla","human",null).choose("mage")).heroes().getFirst();
        sessions.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()));
        var failure=Sessions.class.getDeclaredField("failedSince");
        failure.setAccessible(true);
        failure.setLong(sessions,0);
        time=31000;
        for (String action:java.util.List.of("market","workshop","occupation")) {
            var query=org.jadv.protocol.extension.Wizard.data("action",action,"mode","receipt","key",java.util.UUID.randomUUID().toString(),"unit",1);
            assertEquals("absent",org.jadv.protocol.extension.Wizard.text(sessions.belongings(token,query),"state"));
            var menu=org.jadv.protocol.extension.Wizard.data("action",action,"mode","menu");
            assertThrows(IllegalStateException.class,()->sessions.belongings(token,menu));
        }
    }

    /** Reconnection before a sweep cannot restore consent from the previous transport.
     * @throws Exception on failure to seed or read the disposable ledger
     */
    @Test @Tag("JADV-113") void exchangeAfterImmediateResume() throws Exception {
        var sessions=setup();
        fixture.create("other","other-test-password",false,false,false);
        var first=sessions.login("player","user-test-password",false).token();
        var second=sessions.login("other","other-test-password",false).token();
        var from=sessions.roster(first,"create",Roster.command("Karla","human",null).choose("mage")).heroes().getFirst();
        var to=sessions.roster(second,"create",Roster.command("Luna","human",null).choose("mage")).heroes().getFirst();
        sessions.roster(first,"enter",Roster.command("","",from.id()));
        sessions.roster(second,"enter",Roster.command("","",to.id()));
        db.transaction(c->{ Rewards.money(c,from.id(),100); return null; });
        var exchange=fixture.getExchange();
        var offer=ExchangeProbe.send(exchange,from.id(),to.id(),"invite",null,0,null,0);
        var edited=ExchangeProbe.send(exchange,from.id(),null,"edit",offer,12,null,0);
        var signed=ExchangeProbe.send(exchange,from.id(),null,"sign",edited,0,null,0);
        assertTrue(signed.getFieldsOrThrow("signed").getBoolValue());
        sessions.lost(first);
        assertEquals(from.id(),sessions.resume(first).roster().selected());
        var result=ExchangeProbe.send(exchange,to.id(),null,"sign",edited,0,null,0);
        assertEquals("absent",org.jadv.protocol.extension.Wizard.text(result,"result"));
        db.transaction(c->{
            assertEquals(100,Rewards.money(c,from.id(),0));
            assertEquals(0,Rewards.money(c,to.id(),0));
            return null;
        });
    }

    /** Failed reads in the last second cannot extend either deadline.
     * @throws Exception if the simulated failure cannot be installed */
    @Test @Tag("JADV-42") void handoffDeadline() throws Exception {
        var sessions=setup();
        var token=sessions.login("player","user-test-password",false).token();
        var hero=sessions.roster(token,"create",org.jadv.protocol.codec.Roster.command("Karla","human",null).choose("mage")).heroes().getFirst();
        sessions.roster(token,"enter",org.jadv.protocol.codec.Roster.command("","",hero.id()));
        var offer=sessions.login("player","user-test-password",false).token();
        time=29000;
        LostReply.rejectRead(db,"SELECT h.id,h.name,h.race_id");
        assertThrows(IllegalStateException.class,()->sessions.take(offer));
        time=30000;
        assertThrows(SecurityException.class,()->sessions.take(offer));
        assertEquals(hero.id(),sessions.active(token).selected());
        sessions.lost(token);
        time=59000;
        LostReply.rejectRead(db,"SELECT h.id,h.name,h.race_id");
        assertThrows(IllegalStateException.class,()->sessions.resume(token));
        time=60000;
        assertThrows(SecurityException.class,()->sessions.resume(token));
    }

    /** Takeover retains the mandatory change screen without exposing wizard commands.
     * @throws Exception on malformed response */
    @Test @Tag("JADV-42") void mandatoryTakeover() throws Exception {
        var sessions=setup();
        new Accounts(db).create("temporary","temporary-test-password",true,false,true);
        sessions.login("temporary","temporary-test-password",false);
        var socket=new NegotiatedSocket(sessions.login("temporary","temporary-test-password",false).token(),true);
        var packet=org.jadv.protocol.codec.AccountPacket.command(1,"take","","","","");
        var reply=org.jadv.protocol.codec.AccountPacket.decode(socket.apply(packet,sessions));
        assertTrue(reply.change());
        assertFalse(reply.wizard());
        assertTrue(reply.roster().heroes().isEmpty());
        assertThrows(SecurityException.class,()->sessions.user(reply.token(),false));
    }
}
