package org.jadv.server.adapter.socket;

import com.google.protobuf.ByteString;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.codec.Wire;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.codec.Wire.Kind.*;
import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercise the real session worker with a controlled binary handoff, without a network timing assumption. */
@Tag("JADV-137") @Tag("JADV-59")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class PeerTest {
    /** Messages observed before the next permission check. */
    private final ArrayBlockingQueue<Wire> arrived=new ArrayBlockingQueue<>(64);
    /** Hold only the first wizard block. */
    private final CountDownLatch resume=new CountDownLatch(1);
    /** Optional second block barrier for a personal rebuild. */
    private final CountDownLatch rebuild=new CountDownLatch(1);
    /** Bounded test handoff time. */
    private volatile long blocked;
    /** Test subject with synthetic connection. */
    private Peer peer;
    /** Scope echoed by the guest. */
    private long visit,release;
    /** Last request number on this connection. */
    private long id=1;

    /** Collect output and pause at the first data block.
     * @param message one outgoing binary message
     * @throws UncheckedIOException on malformed output */
    private void write(byte[] message) {
        try {
            var wire=Wire.decode(message);
            arrived.add(wire);
            if (wire.kind()==BLOCK && wire.number()==1 && !rebuild.await(5,TimeUnit.SECONDS))
                throw new IllegalStateException("Missing rebuild");
            if (wire.kind()==BLOCK && wire.number()==0) {
                long start=System.nanoTime();
                if (!resume.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("Writer blocked");
                blocked=System.nanoTime()-start;
            }
        } catch (IOException malformed) { throw new UncheckedIOException(malformed); }
        catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(stopped);
        }
    }

    /** Check the next message and advance the expected scope on withdrawal.
     * @param kind required wire type
     * @return captured message
     * @throws InterruptedException on cancelled assertion */
    private Wire read(Wire.Kind kind) throws InterruptedException {
        var wire=arrived.poll(5,TimeUnit.SECONDS);
        assertNotNull(wire,kind.name());
        assertEquals(kind,wire.kind());
        if (kind==WITHDRAW) {
            visit=wire.visit();
            release=wire.release();
        }
        assertEquals(visit,wire.visit());
        assertEquals(release,wire.release());
        return wire;
    }

    /** Submit a command in the last observed scope.
     * @param command already numbered request */
    private void submit(AccountPacket command) {
        peer.receive(new Wire(REQUEST,visit,release,0,0,ByteString.copyFrom(command.encode())).encode());
    }

    /** Allocate a request in client send order.
     * @param op request operation
     * @return numbered command */
    private AccountPacket request(String op) { return AccountPacket.command(++id,op,"","","",""); }

    /** Verify purpose and correlation of an immediate response.
     * @param operation expected outcome
     * @return correlated account response
     * @throws Exception on out-of-order delivery */
    private AccountPacket reply(String operation) throws Exception {
        var packet=AccountPacket.decode(read(RESPONSE).body().toByteArray(),true);
        assertEquals(operation,packet.operation(),packet.message());
        assertEquals(id,packet.request());
        return packet;
    }

    /** Pick which traffic to hold at the controlled socket. */
    private enum Scenario {
        /** Editor access is withdrawn during a region. */ REVOKE,
        /** Cancel an ordinary walking route between region parts. */ STOP,
        /** Cancel an initial personal projection. */ INTERRUPT,
        /** Prepare four independent responses before a large replacement view. */ SATURATE
    }

    /** Extend selected synthetic replies without changing the domain cursor. */
    @lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
    private static final class LargeView extends AccountSocket.State {
        /** Whether to expand the replacement and group answers. */
        private final boolean replacement;
        /** Expand exactly one personal response. */
        private boolean first=true;

        @Override AccountPacket handle(AccountPacket request,Sessions sessions) {
            var answer=super.handle(request,sessions);
            if (replacement && answer.operation().equals("social"))
                return answer.special(answer.special().toBuilder().putAllFields(data("messages",
                        java.util.List.of(data("channel","WHISPER","body","s".repeat(Wire.PART)),
                                data("channel","GROUP","body","Post")),
                        "members",java.util.List.of(data("x",17,"y",15))).getFieldsMap()).build());
            if (!first || answer.play()==null || replacement && (request.request()!=0 || answer.play().base()!=0)) return answer;
            first=false;
            var play=answer.play();
            var view=play.frame();
            var large=new org.jadv.protocol.message.Frame(view.revision(),view.actors(),view.ground(),view.types(),
                    view.inventory(),view.gait(),"a".repeat(Wire.PART),view.replyId(),view.amounts());
            return answer.withPlay(new Play(null,large,play.sequence(),play.base(),play.removed(),play.items(),
                    play.bag(),play.tick(),null,play.patch(),play.inventoryRevision(),null,null,play.terrain(),null,play.retired()));
        }
    }

    /** Test command progress between parts, then cancel a pending view without losing a sequence.
     * @throws Exception on interleaving, recovery or acknowledgement failure */
    private void interrupted() throws Exception {
        submit(request("frame").withPlay(Play.request(null,0)));
        long initial=id;
        assertTrue(read(START).number()>Wire.PART);
        assertEquals(0,read(BLOCK).number());
        submit(request("play").withPlay(Play.request(new org.jadv.protocol.message.Command("cancel","halt","",0,0),0)));
        resume.countDown();
        reply("outcome");
        assertEquals(1,read(BLOCK).number());
        peer.receive(Wire.control(REBUILD,visit,release,0).encode());
        rebuild.countDown();
        read(WITHDRAW);
        var rejected=AccountPacket.decode(read(RESPONSE).body().toByteArray(),true);
        assertEquals(initial,rejected.request());
        assertEquals("error",rejected.operation());
        var first=AccountPacket.decode(read(UPDATE).body().toByteArray(),true).play();
        assertEquals(0,first.base());
        assertEquals(1,first.sequence());
        assertEquals("halt",first.frame().replyId());
        peer.receive(Wire.control(APPLIED,visit,release,1).encode());
        submit(request("frame").withPlay(Play.request(null,0)));
        var next=reply("frame").play();
        assertEquals(1,next.base());
        assertEquals(2,next.sequence());
    }

    /** The existing connection receives a new visit before its automatic return roster.
     * @param temp disposable database location
     * @throws Exception on failed storage or wire delivery */
    @Test @Tag("JADV-158") void automaticReturn(@TempDir Path temp) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("return").toString()));
        db.initialize();
        try {
            var accounts=new Accounts(db);
            var editor=accounts.create("returneditor","return-test-password",false,false,true);
            var hero=accounts.getHeroes().create(editor.id(),"Mira","human","mage");
            var gate=new org.jadv.protocol.terrain.Point(17.5,20);
            var doc=java.nio.file.Files.readString(Path.of("..","docs","examples","muehlenweg.json"));
            var sessions=new Sessions(accounts);
            sessions.getWorlds().getMaps().apply(editor,sessions.getWorlds().getMaps().check("returntest","frei","drachenwiese",gate,doc,-1),1000);
            var token=sessions.login("returneditor","return-test-password",false).token();
            sessions.roster(token,"enter",Roster.command("","",hero.id()));
            sessions.getWorlds().area(hero.id()).party().intervene("teleport",hero.id().toString(),gate,"",change->{});
            sessions.roster(token,"journey",Roster.command(java.util.UUID.randomUUID().toString(),"drachenwiese",hero.id()));
            var state=new AccountSocket.State();
            state.token=token;
            peer=new Peer(this::write,reason->{},sessions,state);
            peer.start();
            peer.receive(Wire.greeting(false,true,false).encode());
            read(READY);
            submit(request("frame").withPlay(Play.request(null,0)));
            var first=reply("frame").play();
            long priorVisit=visit;
            peer.receive(Wire.control(APPLIED,visit,release,first.sequence()).encode());
            sessions.getWorlds().getRuns().finish(sessions.getWorlds().area(hero.id()).run().id(),System.currentTimeMillis(),true);
            sessions.tick();
            assertEquals(Wire.Loss.RELOCATION.getCode(),read(WITHDRAW).value());
            assertEquals(priorVisit+1,visit);
            var arrival=AccountPacket.decode(read(UPDATE).body().toByteArray(),true);
            assertEquals("relocated",arrival.operation());
            assertEquals("drachenwiese",arrival.roster().level());
            assertEquals(hero.id(),arrival.roster().selected());
            submit(request("frame").withPlay(Play.request(null,0)));
            assertEquals(0,reply("frame").play().base());
        } finally {
            if (peer!=null) peer.close();
            db.release();
        }
    }

    /** Hold the greeting while the normal queue fills. The next control must pass all requests.
     * @param temp disposable local database
     * @throws Exception on lost correlation, premature closure or missing rejection */
    @Test void pressure(@TempDir Path temp) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("pressure").toString()));
        db.initialize();
        db.retain();
        try {
            var service=new Sessions(new Accounts(db));
            peer=new Peer(bytes->{
                write(bytes);
                try {
                    if (!resume.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("Writer blocked");
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(stopped);
                }
            },reason->{},service,new AccountSocket.State());
            peer.start();
            peer.receive(Wire.greeting(false,true,false).encode());
            read(READY);
            for (int i=0;i<48;i++) submit(request("roster"));
            peer.receive(Wire.control(PING,0,0,71).encode());
            resume.countDown();
            assertEquals(71,read(PONG).value());
            for (int number=2;number<=id;number++) {
                var result=AccountPacket.decode(read(RESPONSE).body().toByteArray(),true);
                assertEquals(number,result.request());
                assertEquals(number==id,result.message().contains("ausgelastet"));
            }
            peer.receive(Wire.control(PING,0,0,72).encode());
            assertEquals(72,read(PONG).value());
        } finally {
            resume.countDown();
            if (peer!=null) peer.close();
            db.release();
        }
    }

    /** Revoke editor access during transfer with all view credits in use.
     * @param temp disposable local database
     * @throws Exception on failed admission, unexpected part or late release */
    @Test void withdraw(@TempDir Path temp) throws Exception { exercise(temp,Scenario.REVOKE); }

    /** Rebuild a large interrupted personal view on the original connection.
     * @param temp disposable local database
     * @throws Exception if the replacement cannot be acknowledged */
    @Test void rebuild(@TempDir Path temp) throws Exception { exercise(temp,Scenario.INTERRUPT); }

    /** A stop is applied before the next editor part even under concurrent region load.
     * @param temp disposable local database
     * @throws Exception on wrong ordering or an active destination */
    @Test void stop(@TempDir Path temp) throws Exception { exercise(temp,Scenario.STOP); }

    /** A view-only rebuild preserves all four independently authorised replies.
     * @param temp disposable local database
     * @throws Exception on lost data or premature transfer admission */
    @Test void fullRebuild(@TempDir Path temp) throws Exception { exercise(temp,Scenario.SATURATE); }

    /** Request a large baseline with three regions and one group response in flight.
     * @param region first region request
     * @throws Exception on a missing message, early fifth transfer or terminal loss */
    private void saturated(long region) throws Exception {
        submit(request("social").special(data("action","read")));
        resume.countDown();
        assertEquals(1,read(BLOCK).number());
        peer.receive(Wire.control(REBUILD,visit,release,0).encode());
        rebuild.countDown();
        assertEquals(Wire.Loss.VIEW.getCode(),read(WITHDRAW).value());
        var open=new java.util.HashSet<Long>();
        var complete=new java.util.HashSet<Long>();
        var chat=new java.io.ByteArrayOutputStream();
        while (complete.size()<5) {
            var next=arrived.poll(5,TimeUnit.SECONDS);
            assertNotNull(next);
            assertEquals(visit,next.visit());
            assertEquals(release,next.release());
            switch (next.kind()) {
                case START -> {
                    assertTrue(open.add(next.value()));
                    assertTrue(open.size()<=4);
                }
                case BLOCK -> {
                    assertTrue(open.contains(next.value()));
                    if (next.value()==region+3) next.body().writeTo(chat);
                }
                case FINISH -> {
                    assertTrue(open.remove(next.value()));
                    assertTrue(complete.add(next.value()));
                }
                default -> fail(next.toString());
            }
        }
        assertEquals(java.util.Set.of(region,region+1,region+2,region+3,0L),complete);
        var answer=AccountPacket.decode(chat.toByteArray(),true).special();
        assertTrue(org.jadv.protocol.extension.Wizard.rows(answer,"members").isEmpty());
        var messages=org.jadv.protocol.extension.Wizard.rows(answer,"messages");
        assertEquals(2,messages.size());
        assertEquals("WHISPER",org.jadv.protocol.extension.Wizard.text(messages.getFirst(),"channel"));
        assertEquals("GROUP",org.jadv.protocol.extension.Wizard.text(messages.getLast(),"channel"));
        peer.receive(Wire.control(APPLIED,visit,release,5).encode());
        peer.receive(Wire.control(PING,visit,release,77).encode());
        assertEquals(77,read(PONG).value());
    }

    /** Run against an isolated account world.
     * @param temp disposable local database
     * @param scenario data to hold and expected recovery
     * @throws Exception if an unexpected message reaches the device */
    private void exercise(Path temp,Scenario scenario) throws Exception {
        var db=new Database(Map.of("JADV_DB_PROFILE","h2","JADV_DB_PATH",temp.resolve("test").toString(),
                "JADV_ACCOUNT_LEVEL","grenzland"));
        db.initialize();
        db.retain();
        try {
            var accounts=new Accounts(db);
            String secret="peer-test-only";
            accounts.create("Manager",secret,false,true,false);
            var editor=accounts.create("Wizard",secret,false,false,true);
            var hero=accounts.getHeroes().create(editor.id(),"Winta","human");
            var service=new Sessions(accounts);
            String web=service.login("Manager",secret,true).token();
            var state=switch (scenario) {
                case REVOKE,STOP -> new AccountSocket.State();
                case INTERRUPT,SATURATE -> new LargeView(scenario==Scenario.SATURATE);
            };
            peer=new Peer(this::write,reason->{},service,state);
            peer.start();
            peer.receive(Wire.greeting(false,true,false).encode());
            assertTrue(read(READY).agree().push());
            submit(AccountPacket.command(++id,"login","Wizard",secret,"",""));
            reply("account");
            submit(request("enter").withRoster(Roster.command("","",hero.id()).choose("mage")));
            read(WITHDRAW);
            reply("roster");
            if (scenario==Scenario.INTERRUPT) { interrupted(); return; }
            submit(request("wizard").special(data("action","enable")));
            reply("wizard");
            for (int i=0;i<4;i++) {
                if (i==0 && scenario==Scenario.STOP) submit(request("play").withPlay(Play.request(
                        new org.jadv.protocol.message.Command("move","begin","",16,15),0)));
                else submit(request("frame").withPlay(Play.request(null,0)));
                var update=reply("frame").play();
                if (i==0 && scenario==Scenario.STOP) assertNotNull(update.frame().actors().stream().filter(a->a.name().equals("Winta"))
                        .findFirst().orElseThrow().target());
                assertEquals(i,update.base());
                assertEquals(i+1,update.sequence());
            }
            submit(request("frame").withPlay(Play.request(null,0)));
            assertTrue(reply("error").message().contains("Ansichtsfenster"));
            submit(request("play").withPlay(Play.request(new org.jadv.protocol.message.Command("cancel","halt","",0,0),0)));
            reply("outcome");
            // No view acknowledged. A large editor answer has already started.
            submit(request("wizard").special(data("action","region","x",0,"y",0)));
            var first=read(START);
            assertTrue(first.number()>Wire.PART);
            assertEquals(id,first.value());
            var block=read(BLOCK);
            assertEquals(0,block.number());
            assertEquals(Wire.PART,block.body().size());
            long region=id;
            submit(request("wizard").special(data("action","region","x",128,"y",0)));
            submit(request("wizard").special(data("action","region","x",256,"y",0)));
            if (scenario==Scenario.SATURATE) { saturated(region); return; }
            if (scenario==Scenario.STOP) {
                peer.receive(Wire.control(APPLIED,visit,release,4).encode());
                submit(request("play").withPlay(Play.request(new org.jadv.protocol.message.Command("stop","halt-again","",0,0),0)));
                resume.countDown();
                var stopped=reply("frame").play().frame();
                assertEquals("halt-again",stopped.replyId());
                assertNull(stopped.actors().stream().filter(a->a.name().equals("Winta")).findFirst().orElseThrow().target());
                assertEquals(1,read(BLOCK).number());
                return;
            }
            submit(request("play").withPlay(Play.request(new org.jadv.protocol.message.Command("cancel","halt-again","",0,0),0)));
            resume.countDown();
            reply("outcome");
            assertEquals(1,read(BLOCK).number());
            service.flags(web,editor.id(),true,false,false);
            long previous=release;
            rebuild.countDown();
            read(WITHDRAW);
            assertEquals(previous+1,release);
            var rejected=new java.util.HashSet<Long>();
            for (int i=0;i<3;i++) {
                var response=AccountPacket.decode(read(RESPONSE).body().toByteArray(),true);
                assertEquals("error",response.operation());
                assertTrue(rejected.add(response.request()));
            }
            assertEquals(java.util.Set.of(region,region+1,region+2),rejected);
            var fresh=AccountPacket.decode(read(UPDATE).body().toByteArray(),true);
            assertFalse(fresh.wizard());
            assertEquals("halt-again",fresh.play().frame().replyId());
            assertNull(fresh.play().frame().actors().stream().filter(a->a.name().equals("Winta"))
                    .findFirst().orElseThrow().target());
            assertEquals(0,fresh.play().base());
            assertEquals(5,fresh.play().sequence());
            assertTrue(blocked>0);
            // Both inputs left the client before it observed the editor withdrawal.
            var start=request("play").withPlay(Play.request(new org.jadv.protocol.message.Command("move","delayed-start","",16,15),0));
            peer.receive(new Wire(REQUEST,visit,previous,0,0,ByteString.copyFrom(start.encode())).encode());
            assertNotNull(reply("frame").play().frame().actors().stream()
                    .filter(a->a.name().equals("Winta")).findFirst().orElseThrow().target());
            var stop=request("play").withPlay(Play.request(new org.jadv.protocol.message.Command("stop","delayed","",0,0),0));
            peer.receive(new Wire(REQUEST,visit,previous,0,0,ByteString.copyFrom(stop.encode())).encode());
            var stopped=reply("frame").play().frame();
            assertEquals("delayed",stopped.replyId());
            assertNull(stopped.actors().stream().filter(a->a.name().equals("Winta")).findFirst().orElseThrow().target());
            service.flags(web,editor.id(),true,false,true);
            var grant=AccountPacket.decode(read(UPDATE).body().toByteArray(),true);
            assertTrue(grant.wizard());
            submit(request("wizard").special(data("action","inspect","offset",0)));
            reply("error");
            // Another member or the editor can lose access just as the client asks to leave.
            assertTrue(previous>0 && previous<release);
            var stale=request("leave").withRoster(Roster.EMPTY);
            peer.receive(new Wire(REQUEST,visit-1,previous,0,0,ByteString.copyFrom(stale.encode())).encode());
            assertTrue(reply("error").message().contains("Aufenthalt"));
            var leave=request("leave").withRoster(Roster.EMPTY);
            peer.receive(new Wire(REQUEST,visit,previous,0,0,ByteString.copyFrom(leave.encode())).encode());
            read(WITHDRAW);
            reply("roster");
            submit(request("logout"));
            read(WITHDRAW);
            reply("signedOut");
        } finally {
            resume.countDown();
            rebuild.countDown();
            if (peer!=null) peer.close();
            db.release();
        }
    }
}
