package org.jadv.server.account;

import com.google.protobuf.ByteString;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.codec.Wire;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Command;
import org.jadv.server.ProbeTasks;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** JADV-137. Two visitors and a wizard on the packaged server, one deliberately unread pickup reply. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class StreamProbe {
    /** Ephemeral synthetic credential. */
    private static final String SECRET="test-stream-only";

    /** Identify the synthetic author for the audit check.
     * @param accounts database for the current exercise
     * @return the only account allowed to generate the additional item */
    public static java.util.UUID creator(Accounts accounts) {
        return accounts.authenticate("Mirala",SECRET).id();
    }

    /** Create isolated identities for the observation and pickup exercise.
     * @param accounts isolated test accounts */
    public static void prepare(Accounts accounts) {
        for (String name:java.util.List.of("Raven","Timor","Mirala")) {
            var owner=accounts.create(name,SECRET,false,false,name.equals("Mirala"));
            accounts.getHeroes().create(owner.id(),name,"human");
        }
    }

    /** Authenticate and subscribe to the first view.
     * @param client fresh automatic transport
     * @param name test account
     * @throws Exception on admission failure */
    private static void enter(AccountConnection client,String name) throws Exception {
        assertEquals("ready",client.send("hello").operation());
        assertEquals("account",client.send("login",name,SECRET,"","").operation());
        var id=client.send("roster").roster().heroes().getFirst().id();
        client.send("enter",Roster.command("","",id).choose("paladin"));
        assertEquals(0,client.send("frame").play().base());
    }

    /** Wait for a passive observation with a bounded deadline.
     * @param condition observation that must arrive without a poll
     * @throws InterruptedException on test cancellation */
    private static void await(BooleanSupplier condition) throws InterruptedException {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime()-end>=0) fail("Update missing");
            Thread.sleep(10);
        }
    }

    /** Verify private updates and lost pickup recovery across three devices.
     * @param address packaged server
     * @throws Exception on transport failure or missed progress */
    public static void run(URI address) throws Exception {
        try (var wizard=new AccountConnection(address,true);var peer=new AccountConnection(address,true)) {
            enter(wizard,"Mirala");
            enter(peer,"Timor");
            assertEquals("error",peer.wizard(data("action","enable")).operation());
            assertEquals("wizard",wizard.wizard(data("action","enable")).operation());
            overlap(wizard);
            var before=peer.statistics();
            var created=wizard.wizard(data("action","createItem","type","sword","x",17.5,"y",15));
            assertEquals("wizard",created.operation(),created.message());
            var item=text(created.special(),"key");
            await(()->peer.latest()!=null && peer.latest().play().frame().ground().containsKey(item));
            assertEquals(before.requests(),peer.statistics().requests());
            assertTrue(peer.statistics().applied()>before.applied());
            String token;
            try (var raw=new Unread(address)) {
                token=raw.take(item);
                await(()->peer.latest()!=null && !peer.latest().play().frame().ground().containsKey(item));
                assertFalse(peer.latest().play().frame().types().containsKey(item));
                assertTrue(peer.latest().play().frame().inventory().isEmpty());
            }
            recover(address,token,item);
            org.jadv.protocol.connection.LateReceipt.travel(address,AccountPacket.command(0,"login","Raven",SECRET,"",""),
                    "lost-stream",item);
            assertTrue(rows(wizard.wizard(data("action","inspect","offset",0)).special(),"rows")
                    .stream().noneMatch(row->item.equals(text(row,"key")) && "item".equals(text(row,"kind"))));
            departure(wizard,peer);
            wizard.send("logout");
            peer.send("logout");
        }
    }

    /** Check a post-departure answer with an independent, pending private message.
     * @param wizard editor retaining its own grant
     * @param peer guest leaving the group
     * @throws Exception on a lost message or stale membership */
    private static void departure(AccountConnection wizard,AccountConnection peer) throws Exception {
        long editor=wizard.editorLosses();
        wizard.social(data("action","invite","name","Timor"));
        var invite=rows(peer.social(data("action","read")).special(),"offers").getFirst();
        assertEquals(2,rows(peer.social(data("action","accept","key",text(invite,"key"))).special(),"members").size());
        var sent=wizard.social(data("action","chat","channel","WHISPER","name","Timor","body","Post"));
        assertEquals("social",sent.operation(),sent.message());
        var left=peer.social(data("action","leave"));
        assertEquals("social",left.operation(),left.message());
        assertTrue(peer.currentGroup(left));
        assertTrue(rows(left.special(),"members").isEmpty());
        assertEquals(1,rows(left.special(),"messages").stream().filter(m->"Post".equals(text(m,"body"))).count());
        await(()->peer.latest()!=null && wizard.latest()!=null);
        assertEquals(editor,wizard.editorLosses());
    }

    /** Release parallel calls on the same connection and check every response by purpose.
     * @param wizard editor with ordinary play access
     * @throws Exception on blocked delivery or incorrect request routing */
    private static void overlap(AccountConnection wizard) throws Exception {
        try (var tasks=new ProbeTasks(wizard)) {
            var barrier=new java.util.concurrent.CyclicBarrier(3);
            var region=tasks.submit(()->{
                barrier.await(3,TimeUnit.SECONDS);
                return wizard.wizard(data("action","region","x",0,"y",0));
            });
            var stop=tasks.submit(()->{
                barrier.await(3,TimeUnit.SECONDS);
                return wizard.play(new Command("cancel","halt","",0,0));
            });
            var inspect=tasks.submit(()->{
                barrier.await(3,TimeUnit.SECONDS);
                return wizard.wizard(data("action","inspect","offset",0));
            });
            var a=tasks.read(region);
            var b=tasks.read(stop);
            var c=tasks.read(inspect);
            assertEquals(3,java.util.Set.of(a.request(),b.request(),c.request()).size());
            assertEquals("region",text(a.special(),"action"));
            assertEquals("frame",b.operation(),b.message());
            assertEquals("halt",b.play().frame().replyId());
            assertEquals("inspect",text(c.special(),"action"));
            assertTrue(wizard.statistics().requests()>=Math.max(a.request(),Math.max(b.request(),c.request())));
        }
    }

    /** Recover the original outcome without repeating the pickup.
     * @param address server address
     * @param token original disconnected credential
     * @param item expected unique piece
     * @throws Exception if the original result cannot be recovered */
    private static void recover(URI address,String token,String item) throws Exception {
        try (var client=new AccountConnection(address,true)) {
            client.send("hello");
            AccountPacket access=null;
            for (int attempt=0;attempt<30;attempt++) {
                access=client.send("resume","","","",token);
                if ("account".equals(access.operation())) break;
                Thread.sleep(30);
            }
            assertEquals("account",access.operation());
            var first=client.receipt("lost-stream").play();
            assertEquals(0,first.base());
            assertEquals(java.util.Set.of(item),first.frame().inventory());
            assertFalse(first.frame().ground().containsKey(item));
            assertEquals(item,first.result().item());
            assertEquals("take",first.result().action());
            assertEquals(first.result(),client.receipt("lost-stream").play().result());
            assertEquals(first.result().revision(),client.latest().play().inventoryRevision());
            client.send("logout");
        }
    }

    /** Stops asking for WebSocket demand before sending the final command. */
    private static final class Unread implements WebSocket.Listener,AutoCloseable {
        /** Private client with bounded lifetime. */
        private final HttpClient http=HttpClient.newHttpClient();
        /** Single binary demand unit. */
        private final ArrayBlockingQueue<byte[]> replies=new ArrayBlockingQueue<>(1);
        /** Accumulator for one message. */
        private final Wire.Fragments body=new Wire.Fragments();
        /** Disposable device. */
        private final WebSocket socket;
        /** Stay and permission from the negotiated stream. */
        private long visit,release;
        /** Highest issued request. */
        private long sequence=1;

        /** Open a socket with explicit receive demand.
         * @param address isolated server
         * @throws Exception on failed connection */
        Unread(URI address) throws Exception {
            socket=http.newWebSocketBuilder().buildAsync(address.resolve("/account"),this).get(5,TimeUnit.SECONDS);
        }

        @Override public void onOpen(WebSocket ws) { /* issue demand in read only */ }

        @Override public CompletionStage<?> onBinary(WebSocket ws,ByteBuffer bytes,boolean last) {
            try {
                var message=body.append(bytes,last);
                if (message==null) ws.request(1);
                else replies.add(message);
            } catch (java.io.IOException overflow) { ws.abort(); }
            return null;
        }

        /** Request exactly one inbound message.
         * @return exactly one complete message
         * @throws Exception on timeout or invalid transport */
        private Wire read() throws Exception {
            socket.request(1);
            var bytes=replies.poll(5,TimeUnit.SECONDS);
            assertNotNull(bytes);
            return Wire.decode(bytes);
        }

        /** Send one envelope with a delivery deadline.
         * @param wire outgoing message
         * @throws Exception on transport timeout */
        private void write(Wire wire) throws Exception {
            socket.sendBinary(ByteBuffer.wrap(wire.encode()),true).get(5,TimeUnit.SECONDS);
        }

        /** Submit a numbered operation in the current visit.
         * @param packet prepared request
         * @throws Exception on write failure */
        private void send(AccountPacket packet) throws Exception {
            write(new Wire(Wire.Kind.REQUEST,visit,release,0,0,ByteString.copyFrom(packet.encode())));
        }

        /** Match a reply and apply any preceding scope change.
         * @param packet one account operation
         * @return matching reply
         * @throws Exception on missing or unexpected response */
        private AccountPacket call(AccountPacket packet) throws Exception {
            send(packet);
            var wire=read();
            if (wire.kind()==Wire.Kind.WITHDRAW) {
                visit=wire.visit();
                release=wire.release();
                wire=read();
            }
            assertEquals(Wire.Kind.RESPONSE,wire.kind());
            var result=AccountPacket.decode(wire.body().toByteArray(),true);
            assertEquals(packet.request(),result.request());
            return result;
        }

        /** Submit a pickup and stop requesting replies.
         * @param item prepared test piece
         * @return credential retained before the unobserved payment result
         * @throws Exception on failed setup */
        String take(String item) throws Exception {
            write(Wire.greeting(false,true,false));
            assertEquals(Wire.Kind.READY,read().kind());
            var token=call(AccountPacket.command(++sequence,"login","Raven",SECRET,"","")).token();
            var id=call(AccountPacket.command(++sequence,"roster","","","","")).roster().heroes().getFirst().id();
            call(AccountPacket.command(++sequence,"enter","","","","")
                    .withRoster(Roster.command("","",id).choose("paladin")));
            var first=call(AccountPacket.command(++sequence,"frame","","","","").withPlay(Play.request(null,0))).play();
            assertTrue(first.frame().ground().containsKey(item));
            write(Wire.control(Wire.Kind.APPLIED,visit,release,first.sequence()));
            send(AccountPacket.command(++sequence,"play","","","","")
                    .withPlay(Play.request(new Command("take","lost-stream",item,0,0),first.sequence())
                            .inventory(first.inventoryRevision(),null,null)));
            return token;
        }

        @Override public void close() {
            socket.abort();
            http.shutdownNow();
        }
    }
}
