package org.jadv.server.adapter.socket;

import com.fasterxml.jackson.core.JsonProcessingException;
import de.jadventure.world.adapter.file.WorldCatalog;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.level.model.LevelDefinition;
import de.jadventure.world.simulation.facade.Zone;
import io.quarkus.runtime.Startup;
import io.quarkus.websockets.next.*;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.Message;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.TestStore;
import org.jadv.server.adapter.web.AccountWeb;
import org.jadv.server.cluster.ClusterNode;
import org.jadv.server.cluster.adapter.PeerKeys;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.content.release.WorldContentImport;
import org.jadv.server.session.facade.Sessions;
import org.jboss.logging.Logger;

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
    private static final Set<String> OPS = Set.of("move", "walk", "run", "attack", "block", "take", "equip", "unequip", "gather", "open-door");
    /** Independent of the simulation clocks and their execution locks. */
    private final ScheduledExecutorService dispatch=Executors.newSingleThreadScheduledExecutor();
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
    /** Fixed or competing assignment, absent in local operation. */
    private ClusterNode cluster;
    /** A standby binds the game endpoint but has no game workers or account service yet. */
    private volatile boolean active;
    /** Port advertised for local testing. */
    @ConfigProperty(name="quarkus.http.port")
    int port;

    /** Constructs a hub for Quarkus. */
    public Hub() {}

    /** Load the assigned world before admission or bind a waiting listener for an approved candidate. */
    @PostConstruct
    void start() {
        if (database.configured()) {
            boolean local=database.getSettings().isLocal();
            if (local) database.migrate();
            else database.verify(true);
            TestStore.verifyMode(database);
            WorldContentImport.runtime(database);
            database.retain();
            try {
                database.allowStart();
                if (local) accounts.start();
                sessions.getWorlds().restartAuthored();
                if (database.getSettings().getMode()==ServerSettings.Mode.CLUSTER) {
                    cluster=new ClusterNode(database,sessions,PeerKeys::new);
                    if (cluster.standby()) {
                        dispatch.scheduleWithFixedDelay(this::compete,1,5,TimeUnit.SECONDS);
                        return;
                    }
                    cluster.load();
                }
                activate();
            } catch (RuntimeException | Error failure) {
                if (cluster!=null) cluster.close();
                if (web!=null) web.close();
                database.release();
                throw failure;
            }
            return;
        }
        var settings=database.getSettings().getValues();
        var path=Path.of(settings.get("JADV_SAVE")).toAbsolutePath().normalize();
        long seed=Long.parseLong(settings.get("JADV_SEED"));
        LevelDefinition selected=settings.containsKey("JADV_WORLD")
                ? WorldCatalog.load(Path.of(settings.get("JADV_WORLD"))).level(settings.get("JADV_LEVEL"))
                : LevelDefinition.meadow(Optional.ofNullable(settings.get("JADV_SPAWNS"))
                        .map(Path::of).map(ItemSpawn::load).orElseGet(ItemSpawn::defaults));
        zone = new Zone(path,seed,Clock.systemUTC(),selected,settings.getOrDefault("JADV_QUEST_PREVIEW",""));
        clock.scheduleAtFixedRate(this::step,50,50,TimeUnit.MILLISECONDS);
        LOG.infof("%s · ws://127.0.0.1:%d · Spielstand %s",selected.title(),port,path);
    }

    /** Poll from the independent service executor. The public socket refuses admission until publication.
     * @throws RuntimeException after requesting shutdown if a claimed startup fails */
    private void compete() {
        if (active || dispatch.isShutdown()) return;
        try {
            if (cluster.excluded(database.barrier())) {
                io.quarkus.runtime.Quarkus.asyncExit();
                return;
            }
            if (cluster.compete() && !dispatch.isShutdown()) activate();
        } catch (RuntimeException failure) {
            LOG.error("Zonenübernahme nicht bestätigt.");
            io.quarkus.runtime.Quarkus.asyncExit(1);
            throw failure;
        }
    }

    /** Start application services once the mandatory targets have been fenced.
     * @throws IllegalStateException on failed publication */
    private void activate() {
        if (database.getSettings().getRoles().contains(ServerSettings.Role.PLAYERS)) {
            web = new AccountWeb(sessions, database.getSettings().getValues(),() -> io.quarkus.runtime.Quarkus.asyncExit());
            web.start();
        }
        try {
            sessions.start();
            clock.scheduleAtFixedRate(this::pulse,5,5,TimeUnit.MILLISECONDS);
            if (cluster!=null) cluster.publish();
            dispatch.scheduleWithFixedDelay(accounts.getMarket().getDeliveries()::poll,0,1,TimeUnit.SECONDS);
            dispatch.scheduleWithFixedDelay(this::service,0,1,TimeUnit.SECONDS);
            active=true;
        } catch (RuntimeException | Error failure) {
            clock.shutdownNow();
            clock.close();
            dispatch.shutdown();
            try { sessions.halt(); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    /** Observe the database barrier on a service thread independent of game progression.
     * Retry failed maintenance checks or saves with the ownership heartbeat active.
     * Request process termination if the PostgreSQL standalone lock was lost. */
    private void service() {
        if (!active || dispatch.isShutdown()) return;
        try {
            if (!database.checkService()) {
                LOG.error("Dienstsperre verloren. Server wird angehalten.");
                io.quarkus.runtime.Quarkus.asyncExit(1);
                return;
            }
            var barrier=database.barrier();
            long now=System.currentTimeMillis();
            boolean stopped=cluster==null?sessions.service(barrier,now):cluster.service(barrier,now);
            if (stopped) {
                LOG.infof("Wartung %s · Spielstand gesichert. Server wird beendet.",barrier.plan());
                io.quarkus.runtime.Quarkus.asyncExit();
            }
        } catch (RuntimeException pending) {
            LOG.warn("Wartungsprüfung oder Sicherung fehlgeschlagen. Stopp nicht bestätigt. Prüfung wird wiederholt.");
        }
    }

    /** Dispatch a tick without terminating the timer on a rejected turn. */
    private void pulse() {
        try {
            if (cluster==null) sessions.pulse();
            else cluster.pulse();
        } catch (RuntimeException failure) {
            LOG.error("Weltaktualisierung fehlgeschlagen",failure);
        }
    }

    /** Stops the clock and saves before releasing the file lock. */
    @PreDestroy
    synchronized void stop() {
        clock.shutdownNow();
        dispatch.shutdown();
        dispatch.close();
        if (web!=null || cluster!=null) {
            try {
                if (active) {
                    if (cluster!=null) cluster.drain();
                    sessions.stop();
                    if (cluster!=null) cluster.release();
                }
            } finally {
                if (web!=null) web.close();
                if (cluster!=null) cluster.close();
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
        if (payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>4096) {
            decline(connection,"Spielnachricht zu groß.");
            return;
        }
        try {
            var cmd = Game.JSON.readValue(payload,Command.class);
            if (cmd == null || cmd.op()==null || !OPS.contains(cmd.op())
                    || cmd.requestId()==null || !cmd.requestId().matches("[A-Za-z0-9_-]{1,120}")
                    || !Double.isFinite(cmd.x()) || !Double.isFinite(cmd.y())
                    || (Set.of("take","equip","unequip","gather").contains(cmd.op())
                        && (cmd.item()==null || !cmd.item().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")))
                    || "open-door".equals(cmd.op()) && (cmd.item()==null || !cmd.item().matches("[a-z0-9-]{1,48}"))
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
