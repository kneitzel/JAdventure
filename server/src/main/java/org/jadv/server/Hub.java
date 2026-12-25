package org.jadv.server;

import com.fasterxml.jackson.core.JsonProcessingException;
import de.jadventure.world.Zone;
import de.jadventure.world.WorldCatalog;
import de.jadventure.world.LevelDefinition;
import de.jadventure.world.ItemSpawn;
import java.time.Clock;
import java.util.Optional;
import io.quarkus.runtime.Startup;
import io.quarkus.websockets.next.*;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import jakarta.inject.Inject;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import org.jadv.protocol.*;

/**
 * Owns the direct sessions and serializes all local module calls.
 * Network writes are asynchronous. A slow peer skips intermediate snapshots.
 */
@Startup
@Singleton
@WebSocket(path = "/play/{name}")
public class Hub {
    /** Server log, deliberately excluding payloads. */
    private static final Logger LOG = Logger.getLogger(Hub.class);
    /** Test profiles, never inferred from client commands. */
    private static final Set<String> PROFILES = Set.of("Robin", "Mira");
    /** Operations permitted on the public socket. */
    private static final Set<String> OPS = Set.of("move", "walk", "run", "attack", "block", "take", "equip", "unequip");
    /** Active sessions keyed by connection ID. */
    private final Map<String,Peer> peers = new HashMap<>();
    /** Clock owned and stopped by this module. */
    private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor();
    /** Simulation hosted by this process. */
    private Zone zone;
    /** Selected storage profile, independent of the legacy JSON world. */
    @Inject
    Database database;
    /** Initialises accounts only for a configured store. */
    @Inject
    Accounts accounts;
    /** Server-wide session authority. */
    @Inject
    Sessions sessions;
    /** Independent browser listener in database mode. */
    private AccountWeb web;
    /** Directory containing the snapshot and exclusive lock. */
    @ConfigProperty(name="jadv.save", defaultValue="saves")
    String directory;
    /** Reproducible dragon behavior for tests. */
    @ConfigProperty(name="jadv.seed", defaultValue="1937")
    long seed;
    /** Optional local file with spawn definitions for this world. */
    @ConfigProperty(name="jadv.spawns")
    Optional<String> spawns;
    /** Optional local map and level catalog. */
    @ConfigProperty(name="jadv.world")
    Optional<String> world;
    /** Level key in the supplied catalog. */
    @ConfigProperty(name="jadv.level")
    Optional<String> level;
    /** Port advertised for local testing. */
    @ConfigProperty(name="quarkus.http.port")
    int port;

    /** Constructs a hub for Quarkus. */
    public Hub() {}

    /** Loads the world before connections are accepted. */
    @PostConstruct
    void start() {
        if (database.initialize()) {
            database.retain();
            try {
                accounts.start();
                web = new AccountWeb(sessions, System.getenv(),() -> io.quarkus.runtime.Quarkus.asyncExit());
                web.start();
            } catch (RuntimeException | Error failure) {
                database.release();
                throw failure;
            }
            clock.scheduleAtFixedRate(() -> {
                try {
                    sessions.update();
                } catch (RuntimeException failure) {
                    LOG.error("Weltaktualisierung fehlgeschlagen",failure);
                }
            },50,50,TimeUnit.MILLISECONDS);
            return;
        }
        var path = Path.of(directory).toAbsolutePath().normalize();
        if (world.isPresent() != level.isPresent() || (world.isPresent() && spawns.isPresent())) {
            throw new IllegalArgumentException("jadv.world und jadv.level zusammen ohne jadv.spawns angeben");
        }
        LevelDefinition selected = world.isPresent()
                ? WorldCatalog.load(Path.of(world.get())).level(level.orElseThrow())
                : LevelDefinition.meadow(spawns.map(Path::of).map(ItemSpawn::load).orElseGet(ItemSpawn::defaults));
        zone = new Zone(path, seed, Clock.systemUTC(), selected);
        clock.scheduleAtFixedRate(this::step,50,50,TimeUnit.MILLISECONDS);
        LOG.infof("%s · ws://127.0.0.1:%d · Spielstand %s",selected.title(),port,path);
    }

    /** Stops the clock and saves before releasing the file lock. */
    @PreDestroy
    synchronized void stop() {
        clock.shutdownNow();
        if (web != null) {
            try {
                try { web.close(); }
                finally { sessions.save(); }
            } finally {
                database.release();
            }
        }
        peers.clear();
        if (zone != null) zone.close();
    }

    /** Admits a local desktop connection once per profile.
     * @param connection actual peer supplied by Quarkus
     */
    @OnOpen
    public synchronized void enter(WebSocketConnection connection) {
        String name = connection.pathParam("name");
        if (zone == null) {
            decline(connection, "Kein lokales Spiel im Datenbankbetrieb.");
            return;
        }
        if (!PROFILES.contains(name) || connection.handshakeRequest().header("Origin") != null) {
            decline(connection,"Nur die Testprofile Robin und Mira sind zugelassen.");
            return;
        }
        if (peers.values().stream().anyMatch(p -> p.name.equals(name))) {
            decline(connection,name + " ist bereits angemeldet.");
            return;
        }
        zone.join(name);
        var peer = new Peer(name,connection);
        peers.put(connection.id(),peer);
        peer.send(new Message(zone.welcome(name),null,null));
        LOG.infof("%s betritt das Level.",name);
    }

    /** Rejects a connection without allocating a player.
     * @param connection rejected socket
     * @param text safe explanation
     */
    private static void decline(WebSocketConnection connection, String text) {
        connection.sendText(encode(new Message(null,null,text)))
                .chain(() -> connection.close(new CloseReason(1008,text)))
                .subscribe().with(ignored -> {}, failure -> closeIfOpen(connection));
    }

    /** Releases a broken TCP session even if no close frame could be delivered.
     * @param connection affected peer
     * @param failure network error, for diagnosis
     */
    @OnError
    public void disconnected(WebSocketConnection connection,java.io.IOException failure) {
        LOG.debug("Verbindung abgebrochen",failure);
        exit(connection);
        closeIfOpen(connection);
    }

    /** Avoids requesting another close after the peer already disconnected.
     * @param connection peer affected by a failed asynchronous operation
     */
    private static void closeIfOpen(WebSocketConnection connection) {
        if (connection.isOpen()) connection.close().subscribe().asCompletionStage();
    }

    /** Removes the exact session that disconnected.
     * @param connection closing connection
     */
    @OnClose
    public synchronized void exit(WebSocketConnection connection) {
        var peer = peers.remove(connection.id());
        if (peer != null) {
            zone.leave(peer.name);
            LOG.infof("%s verlässt das Level.",peer.name);
        }
    }

    /** Checks untrusted wire data before the direct local call.
     * @param connection bound session
     * @param payload JSON command with an operation ID
     */
    @OnTextMessage
    public synchronized void receive(WebSocketConnection connection,String payload) {
        Peer peer = peers.get(connection.id());
        if (peer == null) return;
        try {
            var cmd = Game.JSON.readValue(payload,Command.class);
            if (cmd == null || cmd.op()==null || !OPS.contains(cmd.op())
                    || cmd.requestId()==null || !cmd.requestId().matches("[A-Za-z0-9_-]{1,120}")
                    || !Double.isFinite(cmd.x()) || !Double.isFinite(cmd.y())
                    || (Set.of("take","equip","unequip").contains(cmd.op())
                        && (cmd.item()==null || !cmd.item().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")))
                    || !peer.allow()) {
                decline(connection,"Ungültige oder zu viele Eingaben.");
                return;
            }
            zone.command(peer.name,cmd);
        } catch (JsonProcessingException e) {
            decline(connection,"Ungültige Spielnachricht.");
        }
    }

    /** Advances the simulation at twenty steps per second while players are present. */
    private synchronized void step() {
        if (peers.isEmpty()) return;
        try {
            zone.tick();
            for (var peer : peers.values()) {
                if (peer.socket.isOpen() && !peer.sending.get()) peer.send(new Message(null,zone.view(peer.name),null));
            }
        } catch (RuntimeException failure) {
            LOG.error("Simulationsschritt fehlgeschlagen",failure);
            for (var peer : peers.values()) peer.socket.close(CloseReason.INTERNAL_SERVER_ERROR).subscribe().asCompletionStage();
        }
    }

    /** Serializes at the network edge only.
     * @param message known protocol envelope
     * @return text for one WebSocket frame
     */
    private static String encode(Message message) {
        try {
            return Game.JSON.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Per-connection flow control. */
    private static final class Peer {
        /** Assigned profile. */
        final String name;
        /** Peer handle, independent of the current request context. */
        final WebSocketConnection socket;
        /** In-flight write, including the initial catalog. */
        final AtomicBoolean sending = new AtomicBoolean();
        /** Start of the current rate window. */
        long window = System.nanoTime();
        /** Commands in the current window. */
        int count;

        /** Binds a profile.
         * @param name test character
         * @param socket direct connection
         */
        Peer(String name,WebSocketConnection socket) {
            this.name = name;
            this.socket = socket;
        }

        /** Counts only client commands.
         * @return whether the one-second allowance is still available
         */
        boolean allow() {
            long now = System.nanoTime();
            if (now-window >= 1_000_000_000L) {
                window = now;
                count = 0;
            }
            return ++count <= 40;
        }

        /** Writes a complete recipient-specific message.
         * @param message initial or replacement state
         */
        void send(Message message) {
            sending.set(true);
            socket.sendText(encode(message)).subscribe().with(ignored -> sending.set(false),
                    failure -> closeIfOpen(socket));
        }
    }
}
