package org.jadv.server;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.Message;
import org.jadv.protocol.message.Welcome;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises a packaged Quarkus process solely over its public WebSocket connection. */
final class NetworkIT {
    /** Instance IDs of the five original offers in this individual test world. */
    private String chest, legs, shield, sword, greatsword;

    /** Records the initial IDs so all later assertions check identity across transitions.
     * @param frame fresh default world
     */
    private void identify(Frame frame) {
        var ids = new java.util.HashMap<String,String>();
        frame.types().forEach((id, type) -> assertNull(ids.put(type, id)));
        assertEquals(Set.of("chest","legs","sword","greatsword","shield"), ids.keySet());
        chest = ids.get("chest");
        legs = ids.get("legs");
        shield = ids.get("shield");
        sword = ids.get("sword");
        greatsword = ids.get("greatsword");
    }

    /** One temporary save directory per test, shared only across deliberate restarts. */
    @TempDir Path save;

    /** Created by JUnit. */
    NetworkIT() {}

    /**
     * P1 and P4. A duplicate login cannot disturb either peer. Both claim the same object.
     * @throws Exception on process or network failure
     */
    @Test @Tag("JADV-06") @Tag("JADV-07") @Tag("JADV-14") @Tag("JADV-15") @Tag("JADV-16") @Tag("JADV-20")
    void twoClientsRaceForOneShield() throws Exception {
        try (Host host = new Host(save);
             Peer robin = host.enter("Robin");
             Peer mira = host.enter("Mira")) {
            Frame frame = robin.await(f -> f.actors().size() == 3);
            assertEquals(Set.of("chest","legs","sword","greatsword","shield"), Set.copyOf(frame.types().values()));
            assertEquals(frame.types().keySet(), frame.ground().keySet());
            identify(frame);
            assertEquals(Set.of("Mira","Robin","Drache"), frame.actors().stream()
                    .map(Actor::name).collect(java.util.stream.Collectors.toSet()));
            try (Peer duplicate = new Peer(host,"Robin")) {
                assertTrue(duplicate.read().error().contains("bereits angemeldet"));
            }
            Command claim = command("take",shield);
            robin.send(claim);
            mira.send(claim);
            Frame a = robin.reply(claim);
            Frame b = mira.reply(claim);
            assertNotEquals(a.inventory().contains(shield), b.inventory().contains(shield));
            Peer owner = a.inventory().contains(shield) ? robin : mira;
            Peer other = owner == robin ? mira : robin;
            Frame won = owner == robin ? a : b;
            Frame lost = owner == robin ? b : a;
            assertEquals("Bereits aufgenommen",lost.notice());
            assertEquals(Set.of(shield),won.inventory());
            assertTrue(lost.inventory().isEmpty());
            assertEquals(won.ground(),lost.ground());
            assertEquals(Set.of(sword,greatsword,chest,legs),won.ground().keySet());
            Frame denied = other.apply(command("equip",shield));
            assertEquals("Gegenstand nicht verfügbar",denied.notice());
            Frame held = owner.apply(command("equip",shield));
            assertEquals(Set.of(shield), actor(held,owner.name).equipped());
            Frame replay = owner.apply(claim);
            assertEquals(won.notice(),replay.notice());
            assertTrue(replay.inventory().isEmpty());
            assertEquals(Set.of(shield), actor(replay,owner.name).equipped());
            Frame seen = other.await(f -> f.revision() >= replay.revision());
            assertEquals(Set.of(shield),actor(seen,owner.name).equipped());
            assertTrue(seen.inventory().isEmpty());
        }
    }

    /** P8. One timed offer and a one-time copy of the same type share the public catalog.
     * @throws Exception on process or network failure
     */
    @Test @Tag("JADV-25") @Tag("JADV-27") @Tag("JADV-07") @Tag("JADV-19")
    void timedOfferHasIndependentIdentity() throws Exception {
        Path config = Path.of("../docs/examples/spawns.json").toAbsolutePath();
        try (Host host = new Host(save, config); Peer robin = host.enter("Robin"); Peer mira = host.enter("Mira")) {
            Frame start = robin.await(f -> f.actors().size() == 3);
            assertEquals(2, start.ground().size());
            assertEquals(Set.of("shield"), Set.copyOf(start.types().values()));
            String first = start.ground().keySet().stream()
                    .filter(id -> start.ground().get(id).x() < 17).findFirst().orElseThrow();
            var claim = command("take", first);
            Frame picked = robin.apply(claim);
            assertEquals(Set.of(first), picked.inventory());
            Frame hidden = mira.await(f -> f.revision() >= picked.revision());
            assertFalse(hidden.types().containsKey(first));
            assertEquals(1,hidden.ground().size());
            Frame refilled = robin.await(f -> f.ground().size() == 2 && !f.ground().containsKey(first));
            String second = refilled.ground().keySet().stream()
                    .filter(id -> !start.ground().containsKey(id)).findFirst().orElseThrow();
            assertEquals(start.ground().get(first), refilled.ground().get(second));
            assertEquals("shield", refilled.types().get(second));
            assertEquals(refilled.ground(), robin.apply(claim).ground());
            assertEquals(Set.of(first,second),robin.apply(command("take",second)).inventory());
            robin.apply(command("equip",first));
            Frame switched = robin.apply(command("equip",second));
            assertEquals(Set.of(first), switched.inventory());
            Frame observer = mira.await(f -> f.revision() >= switched.revision());
            assertEquals(Set.of(second),actor(observer,"Robin").equipped());
            assertFalse(observer.types().containsKey(first));
        }
    }

    /** P9. Two peers share the bridge and instance, while collision stays on the server.
     * @throws Exception on process or network failure
     */
    @Test @Tag("JADV-28") @Tag("JADV-29") @Tag("JADV-30")
    void millRoad() throws Exception {
        Path config = Path.of("../docs/examples/muehlenweg.json").toAbsolutePath();
        try (Host host = new Host(save,config,"gesperrt"); Peer robin = host.enter("Robin");
             Peer mira = host.enter("Mira")) {
            assertEquals("ufer",robin.welcome.mapId());
            assertEquals("gesperrt",robin.welcome.levelId());
            assertEquals(robin.welcome.instanceId(),mira.welcome.instanceId());
            assertEquals('=',robin.welcome.map().cell(17,12));
            assertTrue(robin.welcome.map().obstacles().stream().noneMatch(o -> o.x()==12.5 && o.y()==12.5));
            Frame blocked = robin.apply(new Command("move","barrier",null,12.5,12.5));
            assertEquals("Ziel nicht erreichbar",blocked.notice());
            String shield = blocked.ground().keySet().iterator().next();
            robin.send(command("take",shield));
            Frame obtained = robin.await(frame -> {
                Actor player = actor(frame,"Robin");
                assertTrue(Math.hypot(player.x()-12.5,player.y()-12.5)>=1.15+Game.PLAYER_RADIUS);
                return frame.inventory().contains(shield);
            });
            assertTrue(actor(obtained,"Robin").x()>19);
            assertFalse(mira.await(f -> f.revision()>=obtained.revision()).types().containsKey(shield));
        }
    }

    /**
     * P2, P3, P5, P6 and P7. Timings are checked using states, never a fixed number of sleeps.
     * @throws Exception on process or network failure
     */
    @Test @Tag("JADV-08") @Tag("JADV-09") @Tag("JADV-10") @Tag("JADV-11") @Tag("JADV-12")
    @Tag("JADV-13") @Tag("JADV-14") @Tag("JADV-15") @Tag("JADV-16") @Tag("JADV-17") @Tag("JADV-19")
    void exploreEquipReconnectAndRestart() throws Exception {
        Actor saved;
        try (Host host = new Host(save); Peer mira = host.enter("Mira")) {
            try (Peer robin = host.enter("Robin")) {
                identify(robin.await(f -> true));
                Frame pond = robin.apply(new Command("move","water",null,22.7,10.3));
                assertEquals("Ziel nicht erreichbar",pond.notice());
                assertNull(actor(pond,"Robin").target());
                Frame moving = robin.apply(new Command("move","detour",null,11,9));
                assertEquals("walk",actor(moving,"Robin").action());
                Frame faster = robin.apply(command("run",null));
                assertEquals("run",faster.gait());
                assertEquals(new Point(11,9),actor(faster,"Robin").target());
                robin.apply(new Command("move","redirect",null,11.2,12.5));
                Frame arrived = robin.await(f -> actor(f,"Robin").target() == null);
                Actor end = actor(arrived,"Robin");
                assertEquals(11.2,end.x(),1e-6);
                assertEquals(12.5,end.y(),1e-6);
                Frame seen = mira.await(f -> f.revision() >= arrived.revision());
                assertEquals(end.x(),actor(seen,"Robin").x());
                assertEquals(end.y(),actor(seen,"Robin").y());
                gestures(robin,mira);
                for (String id : List.of(shield,chest,sword,legs,greatsword)) {
                    Frame obtained = robin.apply(command("take",id));
                    assertTrue(obtained.inventory().contains(id),obtained::toString);
                    Frame observer = mira.await(f -> f.revision() >= obtained.revision());
                    assertFalse(observer.ground().containsKey(id));
                    assertTrue(observer.inventory().isEmpty());
                }
                robin.apply(command("equip",chest));
                robin.apply(command("equip",legs));
                robin.apply(command("equip",sword));
                gestures(robin,mira);
                Frame four = robin.apply(command("equip",shield));
                assertEquals(Set.of(greatsword),four.inventory());
                assertEquals(Set.of(chest,legs,sword,shield),actor(four,"Robin").equipped());
                gestures(robin,mira);
                Frame both = robin.apply(command("equip",greatsword));
                assertEquals(Set.of(sword,shield),both.inventory());
                assertEquals(Set.of(chest,legs,greatsword),actor(both,"Robin").equipped());
                gestures(robin,mira);
                Frame result = robin.apply(command("unequip",greatsword));
                assertEquals(Set.of(chest,legs),actor(result,"Robin").equipped());
                assertEquals(Set.of(sword,shield,greatsword),result.inventory());
                assertTrue(result.ground().isEmpty());
                robin.await(f -> robin.phases.containsAll(Set.of("walk","run","fly","fire")));
            }
            mira.await(f -> f.actors().size() == 2);
            try (Peer again = host.enter("Robin")) {
                Frame restored = again.await(f -> true);
                assertEquals(Set.of(sword,shield,greatsword),restored.inventory());
                assertEquals("idle",actor(restored,"Robin").action());
                assertNull(actor(restored,"Robin").target());
                saved = actor(again.apply(command("equip",shield)),"Robin");
            }
        }
        try (Host restarted = new Host(save); Peer robin = restarted.enter("Robin")) {
            Frame after = robin.await(f -> true);
            assertEquals(Set.of(chest,legs,shield),actor(after,"Robin").equipped());
            assertEquals(Set.of(sword,greatsword),after.inventory());
            assertTrue(after.ground().isEmpty());
            assertEquals(saved.x(),actor(after,"Robin").x());
            assertEquals(saved.y(),actor(after,"Robin").y());
        }
    }

    /**
     * Confirms that another player sees each cosmetic gesture with the right equipment.
     * @param player acting client
     * @param watcher independent observer
     * @throws Exception on network failure
     */
    private static void gestures(Peer player,Peer watcher) throws Exception {
        for (String action : List.of("attack","block")) {
            Frame mine = player.apply(command(action,null));
            Actor self = actor(mine,player.name);
            assertEquals(action,self.action());
            Frame seen = watcher.await(f -> f.revision() >= mine.revision()
                    && action.equals(actor(f,player.name).action()));
            assertEquals(self.equipped(),actor(seen,player.name).equipped());
            assertTrue(seen.inventory().isEmpty());
        }
    }

    /**
     * Looks up one visible actor.
     * @param frame observed view
     * @param name character name
     * @return matching actor
     */
    private static Actor actor(Frame frame,String name) {
        return frame.actors().stream().filter(a -> a.name().equals(name)).findFirst().orElseThrow();
    }

    /**
     * Distinguishes intentional repetitions from duplicate requests.
     * @param op operation
     * @param item optional item
     * @return fresh command
     */
    private static Command command(String op,String item) {
        return new Command(op,UUID.randomUUID().toString(),item,0,0);
    }

    /** Launches the application produced by the package phase on an ephemeral loopback port. */
    private static final class Host implements AutoCloseable {
        /** Process for the current lifetime of the server. */
        final Process process;
        /** Port used only by this host. */
        final int port;
        /** Shared HTTP client with independent WebSocket sessions. */
        final HttpClient http = HttpClient.newHttpClient();

        /**
         * Starts a server using a dedicated game directory.
         * @param save persistent directory across server lifetimes
         * @throws Exception on startup failure
         */
        Host(Path save) throws Exception {
            this(save, null);
        }

        /** Launches with optional local spawn definitions.
         * @param save disposable world
         * @param config alternative offers or null
         * @throws Exception on startup failure
         */
        Host(Path save, Path config) throws Exception {
            this(save,config,null);
        }

        /** Launches one isolated instance.
         * @param save storage
         * @param config optional sites or world file
         * @param level named level, or null for the meadow
         * @throws Exception on startup failure
         */
        Host(Path save, Path config, String level) throws Exception {
            try (var socket = new ServerSocket()) {
                socket.bind(new InetSocketAddress("127.0.0.1",0));
                port = socket.getLocalPort();
            }
            Path log = save.resolve("server-" + port + ".log");
            var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                    "-Djadv.save=" + save,"-Dquarkus.http.port=" + port,
                    "-jar","target/quarkus-app/quarkus-run.jar")
                    .redirectErrorStream(true).redirectOutput(log.toFile());
            if (level != null) builder.command().addAll(1,List.of("-Djadv.world=" + config, "-Djadv.level=" + level));
            else if (config != null) builder.command().add(1, "-Djadv.spawns=" + config);
            builder.environment().keySet().removeIf(key -> key.startsWith("JADV_"));
            process = builder.start();
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
            try {
                while (process.isAlive() && System.nanoTime() < until) {
                    try (var probe = new Socket()) {
                        probe.connect(new InetSocketAddress("127.0.0.1",port),500);
                        return;
                    } catch (IOException notReady) {
                        process.waitFor(100,TimeUnit.MILLISECONDS);
                    }
                }
                fail("Server failed to start: " + Files.readString(log));
            } catch (Throwable failure) {
                close();
                throw failure;
            }
        }

        /**
         * Checks the server-selected identity and complete initial map.
         * @param name requested profile
         * @return active peer
         * @throws Exception on network failure
         */
        Peer enter(String name) throws Exception {
            var peer = new Peer(this,name);
            try {
                peer.welcome = peer.read().welcome();
                assertEquals(Game.VERSION,peer.welcome.version());
                assertEquals(Game.CONTENT,peer.welcome.content());
                assertEquals(name,peer.welcome.player());
                assertNotNull(peer.welcome.instanceId());
                assertEquals(Game.ITEM_TYPES,peer.welcome.itemTypes());
                if (peer.welcome.levelId().equals("drachenwiese")) assertEquals(Game.meadow(),peer.welcome.map());
                return peer;
            } catch (Throwable failure) {
                peer.close();
                throw failure;
            }
        }

        /** Stops this host and waits for shutdown hooks to finish. */
        @Override public void close() {
            process.destroy();
            try {
                if (!process.waitFor(15,TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    fail("Server did not stop gracefully");
                }
            } catch (InterruptedException interrupted) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            } finally {
                http.shutdownNow();
            }
        }
    }

    /** One client using only published protocol records. */
    private static final class Peer implements WebSocket.Listener, AutoCloseable {
        /** Admission data for this server. */
        Welcome welcome;
        /** Active test character. */
        final String name;
        /** Independent network connection. */
        final WebSocket socket;
        /** Frame fragments owned by the listener thread. */
        final StringBuilder data = new StringBuilder();
        /** Incoming messages in server order. */
        final LinkedBlockingQueue<Message> messages = new LinkedBlockingQueue<>();
        /** Dragon activity actually observed on this connection. */
        final Set<String> phases = new HashSet<>();
        /** Most recent frame accepted by this test peer. */
        Frame last;

        /**
         * Opens a desktop-style direct connection.
         * @param server target host
         * @param name profile
         */
        Peer(Host server,String name) {
            this.name = name;
            socket = server.http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(8))
                    .buildAsync(URI.create("ws://127.0.0.1:" + server.port + "/play/" + name),this).join();
        }

        /** {@inheritDoc} */
        @Override public CompletionStage<?> onText(WebSocket ws,CharSequence part,boolean end) {
            data.append(part);
            if (end) {
                try {
                    messages.add(Game.JSON.readValue(data.toString(),Message.class));
                } catch (IOException e) {
                    onError(ws,e);
                }
                data.setLength(0);
            }
            ws.request(1);
            return null;
        }

        /** {@inheritDoc} */
        @Override public void onError(WebSocket ws,Throwable error) {
            messages.add(new Message(null,null,error.toString()));
        }

        /**
         * Receives one full message.
         * @return server envelope
         * @throws InterruptedException if cancelled
         */
        Message read() throws InterruptedException {
            Message next = messages.poll(8,TimeUnit.SECONDS);
            assertNotNull(next,() -> "No message after " + last);
            return next;
        }

        /**
         * Sends a request without waiting for the next tick.
         * @param request command
         * @throws IOException on invalid test data
         */
        void send(Command request) throws IOException {
            socket.sendText(Game.JSON.writeValueAsString(request),true).orTimeout(5,TimeUnit.SECONDS).join();
        }

        /**
         * Waits for the reply associated with one request.
         * @param request command already sent
         * @return first acknowledged frame
         * @throws InterruptedException if cancelled
         */
        Frame reply(Command request) throws InterruptedException {
            return await(f -> request.requestId().equals(f.replyId()));
        }

        /**
         * Sends and waits for a command result.
         * @param request command
         * @return acknowledged frame
         * @throws Exception on network failure
         */
        Frame apply(Command request) throws Exception {
            send(request);
            return reply(request);
        }

        /**
         * Checks every intervening frame for revisions and spatial invariants.
         * @param condition stop at the first matching frame
         * @return matching frame
         * @throws InterruptedException if cancelled
         */
        Frame await(Predicate<Frame> condition) throws InterruptedException {
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
            do {
                Message packet = read();
                assertNull(packet.error(),packet::error);
                Frame frame = packet.frame();
                assertNotNull(frame);
                assertTrue(last == null || frame.revision() > last.revision());
                last = frame;
                phases.add(actor(frame,"Drache").action());
                for (Actor a : frame.actors()) {
                    double ra = radius(a);
                    for (Obstacle o : welcome.map().obstacles()) {
                        assertTrue(Math.hypot(a.x()-o.x(),a.y()-o.y()) >= ra+o.radius()-1e-8,frame::toString);
                    }
                    for (Actor b : frame.actors()) {
                        if (a == b) continue;
                        assertTrue(Math.hypot(a.x()-b.x(),a.y()-b.y()) >= ra+radius(b)-1e-8,frame::toString);
                    }
                }
                if (condition.test(frame)) return frame;
            } while (System.nanoTime() < until);
            throw new AssertionError("Expected state not reached. Last frame: " + last);
        }

        /**
         * Uses the dragon's full footprint during every action, including flight.
         * @param a observed actor
         * @return collision radius
         */
        private static double radius(Actor a) {
            return a.name().equals("Drache") ? Game.DRAGON_RADIUS : Game.PLAYER_RADIUS;
        }

        /** Ends an active connection without waiting forever for a dead peer. */
        @Override public void close() {
            if (!socket.isOutputClosed()) socket.sendClose(WebSocket.NORMAL_CLOSURE,"bye")
                    .orTimeout(3,TimeUnit.SECONDS).exceptionally(failure -> null).join();
        }
    }
}
