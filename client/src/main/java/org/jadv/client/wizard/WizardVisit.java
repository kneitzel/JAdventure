package org.jadv.client.wizard;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.jadv.client.wizard.authoring.StudioWorkbench;
import org.jadv.client.wizard.authoring.TerrainPalette;
import org.jadv.client.wizard.authoring.TerrainWorkbench;
import org.jadv.client.wizard.authoring.WizardWorldSession;
import org.jadv.client.wizard.authoring.WizardWorldStudio;
import org.jadv.client.wizard.model.WizardIntervention;
import org.jadv.client.wizard.model.WizardMap;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.text;

/** One inspection tied to a single visit and its authority release. Consumed on the game thread. */
public final class WizardVisit {
    /** Minimum spacing between automatic page and region requests. */
    private static final long INTERVAL = 40_000_000L;

    /** The requested delivery workflow. */
    public enum Mode {
        /** Entities over the available terrain overview. */ OVERVIEW,
        /** Fetch the region around the current centre. */ DETAIL,
        /** Explicitly fetch every region of the current terrain version. */ COMPLETE
    }

    /** One request, applied only in its original release.
     * @param action expected server operation
     * @param tile requested terrain rectangle, or null for a non-terrain read
     * @param full true for a component of the complete map
     * @param offset requested entity page
     * @param correctionsOffset requested aggregate page, or -1 when no page is needed
     * @param intervention explicit write proposal, or null for a read
     * @param reply asynchronous response from the existing transport
     */
    private record Request(String action,WizardMap.Tile tile,boolean full,int offset,int correctionsOffset,
                           WizardIntervention intervention,CompletableFuture<AccountPacket> reply) {}

    /** Identity of the already playing connection. */
    private final AccountConnection connection;
    /** Original visit identifier. */
    private final long stay;
    /** Exact editor release on that connection at opening. */
    private final long editor;
    /** Per-character file for local camera and position. */
    final Path file;
    /** Confirmed current player position used only as a camera default. */
    final Point start;
    /** Model is null until a privileged enable reply authorises a window. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private WizardMap map;
    /** Optional online terrain editor, with its own local draft and request generation. */
    private TerrainWorkbench terrain;
    /** Personal content draft on the same wizard release. */
    private StudioWorkbench studio;
    private WizardWorldStudio worldStudio;
    /** Current transport request, at most one before orderly release. */
    private Request pending;
    /** One explicitly confirmed intervention waiting for the current read to settle. */
    private WizardIntervention queued;
    /** Latest submission feedback visible only in this inspection. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private String feedback = "";
    /** Disable response pending after the window has already been cleared. */
    private CompletableFuture<AccountPacket> release;
    /** Next safe time to send a read or retry release. */
    private long due;
    /** Close requested by user or local lifecycle. */
    private boolean closing;
    /** Whether no further requests may be sent for this instance. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private boolean finished;
    /** Entities to enumerate next, or -1 after the final page. */
    private int offset;
    /** Correction aggregate offset to enumerate next, or -1 after the final page. */
    private int correctionsOffset;
    /** The terrain around this position is required in detail mode. */
    private Point centre;
    /** Display mode selected in the window. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private Mode mode = Mode.OVERVIEW;
    /** Changes to accepted content for window invalidation. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private long stamp;

    /** Capture the current visit without opening another game connection.
     * @param connection already authenticated game stream
     * @param character confirmed playing character
     * @param profile local account profile directory
     * @param position confirmed personal position
     */
    public WizardVisit(AccountConnection connection, UUID character, Path profile, Point position) {
        this.connection = connection;
        stay = connection.visit();
        editor = connection.editorLosses();
        file = profile.resolve("jme").resolve("wizard-" + character + ".txt");
        start = position;
        centre = position;
    }

    /** Confirm transport identity, visit and editor permission before use.
     * @param current active account connection in the playing screen
     * @return whether this inspection can still receive and expose data
     */
    public boolean current(AccountConnection current) {
        return connection == current && current() && !closing;
    }

    /** Check the transport's independently changing scope.
     * @return whether the original release is current
     */
    boolean current() {
        return connection.inspectionCurrent(stay, editor);
    }

    /** Request a view or move the centre in an already selected mode.
     * @param mode requested delivery workflow
     * @param centre camera centre for any detailed read
     */
    public void choose(Mode mode, Point centre) {
        this.mode = mode;
        this.centre = centre;
        stamp++;
    }

    /** Request a fresh enumeration, letting any in-flight list settle first. */
    void refresh() {
        if (pending==null || !pending.action.equals("inspect")) {
            offset=0;
            correctionsOffset=0;
        }
    }

    /** Accept one deliberately confirmed proposal for this inspection.
     * @param proposal validated target and proposed arguments
     * @return true if the command entered the local queue exactly once
     */
    public boolean intervene(WizardIntervention proposal) {
        if (map == null || !current() || writePending() || !proposal.valid(map)) return false;
        queued = proposal;
        feedback = "Auf Bestätigung des Servers warten …";
        stamp++;
        return true;
    }

    /** Check whether another write would duplicate a pending user operation.
     * @return whether a write is queued locally or awaits the server
     */
    public boolean writePending() {
        return queued != null || pending != null && pending.intervention != null;
    }

    /** Open the workbench on the existing privileged transport.
     * @return ready local workbench, or null until an active intervention has settled
     */
    public TerrainWorkbench openTerrain() {
        if (map == null || !current() || writePending()) return null;
        if (terrain == null) {
            TerrainWorkbench.Wire wire = body -> connection.terrain(body, stay, editor);
            terrain = new TerrainWorkbench(wire, () -> new TerrainPalette(wire,
                    symbol -> connection.wizardTexture(symbol, stay, editor), this::current));
        }
        stamp++;
        return terrain;
    }

    /** Retire the online draft and refresh the inspection when leaving the workbench. */
    void leaveTerrain() {
        if (terrain != null) {
            terrain.close();
            terrain = null;
        }
        offset = 0;
        correctionsOffset=0;
        stamp++;
    }

    /** Open the content workbench on the authorised transport.
     * @return ready workbench, or null during another intervention
     */
    StudioWorkbench openStudio() {
        if (map == null || !current() || closing || writePending()) return null;
        if (studio == null) {
            studio = new StudioWorkbench(body -> connection.studio(body, stay, editor), this::current,
                    file.resolveSibling("spielinhalt.json"));
            studio.send(data("mode", "reload"));
            stamp++;
        }
        return studio;
    }

    /** Retire the draft before refreshing the map. */
    void leaveStudio() {
        if (studio != null) {
            studio.close();
            studio = null;
            try {
                connection.studio(data("action", "studio", "mode", "discard"), stay, editor);
            } catch (IOException unavailable) {
                // A new workbench always requests a fresh draft, and closing the visit erases the old one.
            }
        }
        refresh();
        stamp++;
    }

    /** Open the authored-world workbench on the original authenticated visit and editor epoch. */
    WizardWorldStudio openWorldStudio(long window) {
        if (map==null || !current() || closing || writePending()) return null;
        if (worldStudio==null) {
            var session=new WizardWorldSession(body->connection.worldRelease(body,stay,editor),this::current);
            worldStudio=new WizardWorldStudio(session,window);
            session.open();
            stamp++;
        }
        return worldStudio;
    }

    /** Withdraw the local presentation before discarding the server-side exchange. */
    void leaveWorldStudio() {
        if (worldStudio!=null) {
            worldStudio.dispose();
            worldStudio=null;
            if (current()) try {
                connection.worldRelease(data("action","world-release","mode","discard"),stay,editor);
            } catch (IOException unavailable) {
                // The next authored workflow uses a fresh request and the visit owns the previous transfer.
            }
        }
        refresh();
        stamp++;
    }

    /** Erase the local view immediately and queue the server-side release in wire order. */
    public void close() {
        map = null;
        if (terrain != null) leaveTerrain();
        if (studio != null) {
            studio.close();
            studio = null;
        }
        if (worldStudio!=null) {
            worldStudio.dispose();
            worldStudio=null;
        }
        pending = null;
        queued = null;
        feedback = "";
        closing = true;
        due = 0;
    }

    /** Advance admission, correlated reads and closure without blocking the game.
     * @param now monotonic time in nanoseconds
     */
    public void tick(long now) {
        if (finished) return;
        if (!current()) {
            close();
            finished = true;
            return;
        }
        if (closing) {
            release(now);
            return;
        }
        if (pending != null) {
            if (!pending.reply.isDone()) return;
            var completed = pending;
            pending = null;
            try {
                if (!apply(completed)) {
                    close();
                    return;
                }
            } catch (CompletionException | IllegalArgumentException rejected) {
                if (completed.intervention == null || !current()) {
                    close();
                    return;
                }
                settled("Auftrag unbestätigt. Übersicht prüfen.");
            }
        }
        if (queued != null) {
            write();
            return;
        }
        if (terrain != null) {
            long before = terrain.getStamp();
            terrain.tick();
            if (terrain.getStamp() != before) stamp++;
            return;
        }
        if (studio != null) {
            long before = studio.getStamp();
            studio.tick();
            if (studio.getStamp() != before) stamp++;
            return;
        }
        if (worldStudio!=null) {
            long before=worldStudio.stamp();
            worldStudio.tick();
            if (worldStudio.stamp()!=before) stamp++;
            return;
        }
        if (due != 0 && now - due < 0) return;
        if (map == null) send(now, "enable", null, false, 0, data("action", "enable"));
        else if (offset>=0 || correctionsOffset>=0) send(now,"inspect",null,false,offset,correctionsOffset,
                data("action","inspect","offset",Math.max(0,offset),"correctionsOffset",Math.max(0,correctionsOffset)));
        else if (mode == Mode.DETAIL) {
            var tile = map.tile(centre);
            if (!map.getDetails().containsKey(tile)) region(now, tile, false);
        } else if (mode == Mode.COMPLETE && map.loaded() < map.getRegions()) region(now, map.next(), true);
    }

    /** Accept only an operation whose authority remained current through receipt.
     * @param completed request with a settled matching future
     * @return whether the reply can keep the window open
     */
    private boolean apply(Request completed) {
        var reply = completed.reply.join();
        if (!current()) return false;
        if (completed.intervention != null) {
            if ("wizard".equals(reply.operation()) && reply.special() != null) {
                var key = completed.intervention.confirmed(reply.special());
                if (!current()) return false;
                settled("Bestätigt · " + completed.intervention.action().getLabel() + " · " + key);
            } else {
                settled(refusal(reply));
            }
            return current();
        }
        if ("error".equals(reply.operation())) {
            if ("Ungültige Seite".equals(reply.message()) && completed.offset > 0) {
                offset = 0;
                map.clearEntities();
                stamp++;
                return true;
            }
            return switch (reply.message()) {
                case "Hintergrundübertragungen ausgelastet. Später erneut versuchen.",
                     "Eingang ausgelastet. Später erneut versuchen.",
                     "Freigabe geändert. Beleg prüfen." -> true;
                default -> false;
            };
        }
        if (!reply.operation().equals("wizard") || reply.special() == null
                || !text(reply.special(), "action").equals(completed.action)) return false;
        switch (completed.action) {
            case "enable" -> map = new WizardMap(reply.special());
            case "inspect" -> {
                if (completed.offset>=0) offset=map.entities(reply.special(),completed.offset);
                if (completed.correctionsOffset>=0) correctionsOffset=map.corrections(reply.special(),completed.correctionsOffset);
            }
            case "region" -> map.region(reply.special(), completed.tile, completed.full);
            default -> throw new IllegalArgumentException("Unbekannte Kartenantwort.");
        }
        stamp++;
        return current();
    }

    /** Read one clipped region on the existing wire.
     * @param now current monotonic time
     * @param tile region origin
     * @param full whether this advances the entire map
     */
    private void region(long now, WizardMap.Tile tile, boolean full) {
        send(now, "region", tile, full, 0, data("action", "region", "x", tile.x(), "y", tile.y()));
    }

    /** Enqueue a request, leaving room for ordinary play and the ordered disable.
     * @param now current monotonic time
     * @param action expected reply operation
     * @param tile region origin, or null for non-region operations
     * @param full whether this advances the entire map
     * @param page requested entity offset
     * @param body read-only protocol message
     */
    private void send(long now, String action, WizardMap.Tile tile, boolean full, int page, Struct body) {
        send(now,action,tile,full,page,-1,body);
    }

    /** @param now current monotonic time @param action expected reply operation
     * @param tile region origin @param full whether this advances the entire map
     * @param page requested entity offset @param correctionsPage requested correction offset
     * @param body read-only protocol message */
    private void send(long now,String action,WizardMap.Tile tile,boolean full,int page,int correctionsPage,Struct body) {
        due = now + INTERVAL;
        try {
            var reply = connection.inspect(body, stay, editor);
            if (reply != null) pending = new Request(action,tile,full,page,correctionsPage,null,reply);
        } catch (IOException unavailable) {
            if (!current()) close();
        }
    }

    /** Submit a confirmed proposal at most once and keep it tied to its exact receipt. */
    private void write() {
        var proposal = queued;
        queued = null;
        if (!proposal.valid(map)) {
            settled("Ziel nicht mehr verfügbar. Übersicht prüfen.");
            return;
        }
        try {
            var reply = connection.intervene(proposal.body(), stay, editor);
            if (reply != null) pending = new Request(proposal.action().getVerb(),null,false,0,-1,proposal,reply);
            else close();
        } catch (IOException unavailable) {
            settled("Auftrag unbestätigt. Übersicht prüfen.");
        }
    }

    /** Clear obsolete rows and request a new privileged read after any settled write.
     * @param message locally constructed status string
     */
    private void settled(String message) {
        feedback = message;
        map.clearEntities();
        offset = 0;
        correctionsOffset=0;
        stamp++;
    }

    /** Display only recognised refusals from the authoritative server.
     * @param reply correlated write reply
     * @return safe notice, distinguish rejection from an unconfirmed outcome
     */
    private static String refusal(AccountPacket reply) {
        if (!"error".equals(reply.operation())) return "Auftrag unbestätigt. Übersicht prüfen.";
        return switch (reply.message()) {
            case "Ungültiger Ablageort.", "Ungültiges Teleportziel.", "Ungültiger NPC-Standort.", "Kein Bodenstück.",
                 "Keine freie Fundstelle.", "Nur freie Stücke können den Typ wechseln.",
                 "Variante kann nicht umgewandelt werden", "Dauerhafte Ablage",
                 "Aufenthalt gewechselt. Übersicht aktualisieren.", "Bearbeitung nur im Startgebiet." ->
                    "Abgelehnt · " + reply.message();
            default -> "Auftrag unbestätigt. Übersicht prüfen.";
        };
    }

    /** Wait for a disable request or editor withdrawal before a later open on this stream.
     * @param now current monotonic time
     */
    private void release(long now) {
        if (release != null) {
            if (release.isDone()) finished = true;
        } else if (due == 0 || now - due >= 0) {
            due = now + INTERVAL;
            try {
                release = connection.inspect(data("action", "disable"), stay, editor);
            } catch (IOException unavailable) {
                if (!current()) finished = true;
            }
        }
    }
}
