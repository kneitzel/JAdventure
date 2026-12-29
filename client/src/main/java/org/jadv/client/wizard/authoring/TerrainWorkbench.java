package org.jadv.client.wizard.authoring;

import com.google.protobuf.Struct;
import de.jadventure.world.terrain.GroundDraft.Target;
import de.jadventure.world.terrain.GroundDraft;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.wizard.model.WizardMap;
import org.jadv.protocol.codec.AccountPacket;

import static org.jadv.protocol.extension.Wizard.*;

/** One authorised online terrain workspace. All completion and draft changes run on the game thread. */
public final class TerrainWorkbench {
    /** Maximum terrain tiles retained for the current editing target. */
    private static final int TILES = 4;

    /** Submission on the already authorised wizard transport. */
    @FunctionalInterface
    public interface Wire {
        /** @param body request to send on the original release
         * @return correlated completion, or null after withdrawal
         * @throws IOException if the transport cannot admit the request
         */
        CompletableFuture<AccountPacket> send(Struct body) throws IOException;
    }

    /** Operations that share this workspace's single request slot. */
    @lombok.RequiredArgsConstructor
    private enum Kind {
        /** Description and version of the active layer. */ SCOPE("editScope"),
        /** A bounded terrain rectangle from the selected layer. */ REGION("region"),
        /** Authoritative validation without persistence. */ CHECK("editCheck"),
        /** A single explicit publication. */ APPLY("editApply"),
        /** Stored comparison for one confirmed revision. */ HISTORY("editHistory");

        /** Expected server action in the correlated special body. */
        final String action;
    }

    /** Immutable submitted contents including the draft's original version.
     * @param target captured editable layer
     * @param base originally observed version
     * @param restore earlier published version to restore, or zero when painting
     * @param packed detached sparse edit in the shared format
     * @param reason author's description
     */
    private record Proposal(Target target, int base, int restore, String packed, String reason) {
        /** @param kind validation or publication
         * @return immutable request for this exact proposal
         */
        Struct body(Kind kind) {
            return data("action", kind.action, "target", target.name(), "base", base, "restore", restore,
                    "packed", packed, "description", reason);
        }
    }

    /** Coordinate and change from a server comparison.
     * @param x target column
     * @param y target row
     * @param before previous character
     * @param after proposed or stored replacement
     */
    record Change(int x, int y, char before, char after) {}

    /** A validated preview or one stored revision, never part of personal exploration.
     * @param version global version
     * @param target coordinate space
     * @param author acting account if confirmed
     * @param time server UTC milliseconds
     * @param reason author description
     * @param changes exact detached comparison
     */
    record Comparison(int version, Target target, UUID author, long time, String reason, List<Change> changes) {}

    /** One request and the generation that may accept its response.
     * @param kind read, check or publication
     * @param body submitted wire body
     * @param targetEpoch target selection generation
     * @param historyEpoch newest valid comparison request
     * @param proposal isolated check or apply payload, if any
     * @param tile region origin if requested
     */
    private record Request(Kind kind, Struct body, long targetEpoch, long historyEpoch, Proposal proposal,
                           WizardMap.Tile tile) {}

    /** Existing authenticated connection bound by the caller to its original release. */
    private final Wire wire;
    /** Open the palette on the exact same wizard release when explicitly requested. */
    private final java.util.function.Supplier<TerrainPalette> paletteFactory;
    /** Optional palette authoring content, separate from the current terrain draft. */
    private TerrainPalette palette;
    /** Current target whose scope can be read independently of earlier requests. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private Target target = Target.INSTANCE;
    /** Pending result is accepted only with its exact request. */
    private CompletableFuture<AccountPacket> future;
    /** In-flight request. */
    private Request sent;
    /** New deliberate compare, check or apply. */
    private Request queued;
    /** Incremented after an explicit target change or discarded context. */
    private long epoch;
    /** Incremented only on a valid new comparison selection. */
    private long historyEpoch;
    /** True when a fresh target description is needed. */
    private boolean scopeNeeded = true;
    /** True after the owning wizard window or grant was withdrawn. */
    private boolean closed;
    /** Confirmed current target and its fixed draft version. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private GroundDraft draft;
    /** Last authoritative global edition seen in this workbench. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private int latest;
    /** Authoritative validation of the exact proposal, separate from a durable comparison. */
    private Proposal checked;
    /** Version proposed for reversal, independent of the last comparison viewed. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private int restore;
    /** Newest accepted stored comparison. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private Comparison comparison;
    /** Exact changes returned during validation, not yet published. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private Comparison preview;
    /** Most recent requested drawing tile, or null before scope is ready. */
    private WizardMap.Tile wanted;
    /** Most recent attempted tile to avoid infinite automatic error retries. */
    private WizardMap.Tile attempted;
    /** Independent terrain regions for the current target. */
    @lombok.Getter
    private final LinkedHashMap<WizardMap.Tile, BufferedImage> terrain = new LinkedHashMap<>();
    /** Feedback specific to the current editor request. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private String notice = "";
    /** Current author description, retained only in this workbench. */
    private String reason = "";
    /** Invalidate the native raster whenever workbench output changes. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    private long stamp;

    /** Bind authoritative requests to the owning visit's transport.
     * @param wire scoped asynchronous sender
     */
    TerrainWorkbench(Wire wire) {
        this(wire, () -> null);
    }

    /** Bind the editor and its optional palette to the current wizard release.
     * @param wire scoped asynchronous sender
     * @param paletteFactory scoped palette sender and preview reader
     */
    public TerrainWorkbench(Wire wire, java.util.function.Supplier<TerrainPalette> paletteFactory) {
        this.wire = wire;
        this.paletteFactory = paletteFactory;
    }

    /** @return the scoped palette or null while an edit is being applied */
    public TerrainPalette openPalette() {
        if (closed || applying()) return null;
        if (palette == null) palette = paletteFactory.get();
        stamp++;
        return palette;
    }

    /** Forget the palette while preserving the separately staged terrain edits. */
    public void leavePalette() {
        if (palette != null) {
            palette.close();
            palette = null;
            stamp++;
        }
    }

    /** Select or reload one layer after explicit local discard if needed.
     * @param selected independent target
     */
    void select(Target selected) {
        if (closed || applying() || dirty()) return;
        reset(selected);
    }

    /** Set the terrain tile needed around the camera's centre.
     * @param x column in target metres
     * @param y row in target metres
     */
    void look(int x, int y) {
        if (draft == null) return;
        wanted = new WizardMap.Tile(Math.clamp(x, 0, draft.getScope().width() - 1) / WizardMap.SIDE * WizardMap.SIDE,
                Math.clamp(y, 0, draft.getScope().height() - 1) / WizardMap.SIDE * WizardMap.SIDE);
    }

    /** Preview a checked rectangle as one reversible brush stroke.
     * @param x western column
     * @param y southern row
     * @param width number of columns
     * @param height number of rows
     * @param brush shared terrain brush symbol
     */
    public void paint(int x, int y, int width, int height, char brush) {
        if (draft == null || applying() || restore != 0) return;
        try {
            draft.paint(GroundDraft.rectangle(draft.getScope(), x, y, width, height, brush));
            changed();
        } catch (IllegalArgumentException invalid) {
            feedback("Ungültiges Rechteck. Die Karte erlaubt bis zu 256 Felder je Entwurf.");
        }
    }

    /** Move to the previous or next local stroke.
     * @param forward true for redoing a stroke
     */
    void undo(boolean forward) {
        if (draft == null || applying() || restore != 0) return;
        draft.history(forward);
        changed();
    }

    /** Discard local intent and proofs while keeping the selected layer and loaded terrain. */
    void discard() {
        if (draft == null || applying()) return;
        draft.discard();
        restore = 0;
        changed();
    }

    /** Stage a previously accepted history row as a new, checked reversal. */
    void proposeRestore() {
        if (draft == null || applying()) return;
        if (dirty() || comparison == null || comparison.target != target) {
            feedback("Für die Wiederherstellung einen Vergleich dieses Ziels und einen leeren Entwurf wählen.");
            return;
        }
        draft = new GroundDraft(draft.getScope(), latest);
        restore = comparison.version;
        changed();
    }

    /** Update the live author description independently of any checked proposal.
     * @param value edited text after the SDL input field has accepted it
     */
    void reason(String value) {
        if (applying() || reason.equals(value)) return;
        reason = value;
        changed();
    }

    /** Request a later comparison only after checking its range locally.
     * @param version one-based known version
     */
    public void compare(int version) {
        if (applying()) return;
        if (version < 1 || version > latest) {
            feedback("Nur eine vorhandene Versionsnummer wählen.");
            return;
        }
        historyEpoch++;
        queued = request(Kind.HISTORY, data("action", Kind.HISTORY.action, "version", version), null, null);
    }

    /** Submit a read-only preflight for the current immutable proposal.
     * @param reason explicit description of the change
     */
    public void check(String reason) {
        if (applying()) return;
        reason(reason);
        var proposal = proposal();
        if (proposal == null) {
            feedback("Entwurf und Beschreibung mit 1–160 Zeichen erforderlich.");
            return;
        }
        checked = null;
        preview = null;
        queued = request(Kind.CHECK, proposal.body(Kind.CHECK), proposal, null);
        feedback("Server prüft den Entwurf …");
    }

    /** Publish only an explicitly checked, unchanged draft.
     * @param reason current description
     */
    void apply(String reason) {
        if (applying()) return;
        reason(reason);
        var proposal = proposal();
        if (proposal == null || !proposal.equals(checked)) {
            feedback("Diesen Entwurf zuerst prüfen.");
            return;
        }
        checked = null;
        queued = request(Kind.APPLY, proposal.body(Kind.APPLY), proposal, null);
        feedback("Auf Übernahmebestätigung warten …");
    }

    /** Determine whether leaving would discard unsaved intent.
     * @return true for draft fields or a selected restoration
     */
    public boolean dirty() { return restore != 0 || draft != null && !draft.cells().isEmpty(); }

    /** Keep local changes dormant while a publication settles.
     * @return true while a confirmed user request is queued or in flight
     */
    boolean applying() {
        return queued != null && queued.kind == Kind.APPLY || sent != null && sent.kind == Kind.APPLY;
    }

    /** Clear all privileged state immediately and ignore late completions. */
    public void close() {
        closed = true;
        leavePalette();
        reset(target);
        future = null;
        sent = null;
        latest = 0;
        reason = "";
    }

    /** Drain a settled request, then send at most one new one. */
    public void tick() {
        if (closed) return;
        if (future != null) {
            if (!future.isDone()) return;
            receive();
        }
        if (palette != null) {
            long before = palette.getStamp();
            palette.tick();
            if (palette.getStamp() != before) stamp++;
            return;
        }
        var request = next();
        if (request == null) return;
        try {
            future = wire.send(request.body);
            if (future != null) sent = request;
            else close();
        } catch (IOException unavailable) {
            failed(request, "");
        }
    }

    /** Clear pending context and select one new authoritative layer.
     * @param selected chosen editing target
     */
    private void reset(Target selected) {
        epoch++;
        target = selected;
        queued = null;
        draft = null;
        comparison = null;
        scopeNeeded = true;
        wanted = null;
        attempted = null;
        terrain.clear();
        restore = 0;
        changed();
    }

    /** Invalidate proof after local changes. No command is issued. */
    private void changed() {
        checked = null;
        preview = null;
        feedback("");
    }

    /** Set visible editor feedback and invalidate the native raster.
     * @param value local status message
     */
    private void feedback(String value) {
        notice = value;
        stamp++;
    }

    /** Freeze current form values for comparison to an authoritative check.
     * @return immutable proposal or null with incomplete input
     */
    private Proposal proposal() {
        String text = reason.strip();
        if (draft == null || !dirty() || text.isEmpty() || text.length() > 160) return null;
        return new Proposal(target, draft.getBase(), restore, draft.packed(), text);
    }

    /** Prepare the newest explicit request or the next needed viewport read.
     * @return a request to submit, or null with an up-to-date viewport
     */
    private Request next() {
        if (closed) return null;
        if (scopeNeeded) {
            scopeNeeded = false;
            return request(Kind.SCOPE, data("action", Kind.SCOPE.action, "target", target.name()), null, null);
        }
        if (queued != null) {
            var result = queued;
            queued = null;
            return result;
        }
        if (draft == null || wanted == null || wanted.equals(attempted) || terrain.containsKey(wanted)) return null;
        attempted = wanted;
        return request(Kind.REGION, data("action", Kind.REGION.action, "target", target.name(), "x", wanted.x(), "y", wanted.y()),
                null, wanted);
    }

    /** Bind the operation to the current selection and comparison request.
     * @param kind expected reply
     * @param body wire request
     * @param proposal immutable write inputs if applicable
     * @param tile requested tile origin if applicable
     * @return local correlated command
     */
    private Request request(Kind kind, Struct body, Proposal proposal, WizardMap.Tile tile) {
        return new Request(kind, body, epoch, historyEpoch, proposal, tile);
    }

    /** Accept only an in-scope settled request and ignore superseded comparisons. */
    private void receive() {
        var request = sent;
        var reply = future;
        sent = null;
        future = null;
        if (request.targetEpoch != epoch || request.kind == Kind.HISTORY && request.historyEpoch != historyEpoch
                || request.kind == Kind.CHECK && !request.proposal.equals(proposal())) return;
        try {
            var packet = reply.join();
            if (!"wizard".equals(packet.operation()) || packet.special() == null) {
                failed(request, packet.message());
                return;
            }
            var body = packet.special();
            if (!request.kind.action.equals(text(body, "action"))) throw new IllegalArgumentException("Unpassende Geländeantwort.");
            switch (request.kind) {
                case SCOPE -> scope(body);
                case REGION -> region(request.tile, body);
                case HISTORY -> {
                    var stored = comparison(body);
                    if (stored.version != index(request.body, "version")) throw new IllegalArgumentException("Unpassende Version.");
                    comparison = stored;
                    feedback("Vergleich der Version " + stored.version + " geladen.");
                }
                case CHECK -> {
                    preview = checkedComparison(request, body);
                    checked = request.proposal;
                    feedback("Prüfung bestätigt. Übernehmen schreibt den Entwurf.");
                }
                case APPLY -> {
                    var confirmed = checkedComparison(request, body);
                    reset(target);
                    latest = Math.max(latest, confirmed.version);
                    comparison = confirmed;
                    feedback("Version " + confirmed.version + " bestätigt.");
                }
            }
        } catch (CompletionException | IllegalArgumentException invalid) {
            failed(request, "");
        }
    }

    /** Apply a target description without changing the displayed history proof.
     * @param body correlated scope response
     */
    private void scope(Struct body) {
        var selected = Target.valueOf(text(body, "target"));
        if (selected != target) throw new IllegalArgumentException("Unpassendes Bearbeitungsziel.");
        int base = index(body, "version");
        latest = Math.max(latest, base);
        draft = new GroundDraft(new GroundDraft.Scope(target, index(body, "width"), index(body, "height"), text(body, "uses")), base);
        stamp++;
    }

    /** Accept a clipped read for the current target only.
     * @param tile requested origin
     * @param body correlated terrain bytes and dimensions
     */
    private void region(WizardMap.Tile tile, Struct body) {
        int x = index(body, "x"), y = index(body, "y");
        int w = index(body, "width"), h = index(body, "height");
        var cells = text(body, "cells");
        if (x != tile.x() || y != tile.y() || w != Math.min(WizardMap.SIDE, draft.getScope().width() - x)
                || h != Math.min(WizardMap.SIDE, draft.getScope().height() - y) || cells.length() != w * h) {
            throw new IllegalArgumentException("Unpassender Geländebereich.");
        }
        int version = index(body, "version");
        if (version > latest) terrain.clear();
        latest = Math.max(latest, version);
        var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < cells.length(); i++) image.setRGB(i % w, h - 1 - i / w, TerrainTile.builtInColour(cells.charAt(i)));
        terrain.put(tile, image);
        if (terrain.size() > TILES) terrain.pollFirstEntry();
        stamp++;
    }

    /** Validate and detach the server comparison for a check or explicit apply.
     * @param request original proposal
     * @param body correlated comparison fields
     * @return verified comparison for this target and draft
     */
    private static Comparison checkedComparison(Request request, Struct body) {
        var result = comparison(body);
        if (result.target != request.proposal.target || result.version <= request.proposal.base
                || !result.reason.equals(request.proposal.reason)) throw new IllegalArgumentException("Unpassender Entwurf.");
        return result;
    }

    /** Decode visible metadata without interpreting it as personal discoveries.
     * @param body authoritative fields
     * @return detached comparison
     */
    private static Comparison comparison(Struct body) {
        var values = rows(body, "cells");
        if (values.isEmpty() || values.size() > GroundDraft.LIMIT) throw new IllegalArgumentException("Ungültiger Vergleich.");
        var changes = values.stream().map(row -> new Change(coordinate(row, "x"), coordinate(row, "y"),
                symbol(row, "before"), symbol(row, "value"))).toList();
        double time = number(body, "time");
        if (time < 0 || time > 9_007_199_254_740_991L || time != (long) time) {
            throw new IllegalArgumentException("Ungültige Vergleichszeit.");
        }
        return new Comparison(index(body, "version"), Target.valueOf(text(body, "target")),
                UUID.fromString(text(body, "author")), (long) time, text(body, "description"), changes);
    }

    /** Bound a comparison position before it reaches screen arithmetic.
     * @param row current comparison field
     * @param key coordinate name
     * @return valid local coordinate
     */
    private static int coordinate(Struct row, String key) {
        int value = index(row, key);
        if (value >= 32768) throw new IllegalArgumentException("Ungültiges Vergleichsfeld.");
        return value;
    }

    /** Decode a single terrain character in a comparison row.
     * @param row comparison row
     * @param key terrain field name
     * @return one canonical character
     */
    private static char symbol(Struct row, String key) {
        String value = text(row, key);
        if (value.length() != 1) throw new IllegalArgumentException("Ungültiges Vergleichsfeld.");
        return value.charAt(0);
    }

    /** Leave the local draft available for correction after an authoritative refusal.
     * @param request failed request
     * @param message untrusted reply diagnostic
     */
    private void failed(Request request, String message) {
        if (request.kind == Kind.CHECK || request.kind == Kind.APPLY) {
            checked = null;
            preview = null;
        }
        if (message.matches("Konflikt bei [0-9]+/[0-9]+ seit Version [0-9]+|Spieler auf Feld [0-9]+/[0-9]+")) {
            feedback(message);
            return;
        }
        String fallback = request.kind == Kind.APPLY ? "Übernahme unbestätigt. Version prüfen." : "Geländeauftrag nicht bestätigt.";
        feedback(switch (message) {
            case "Unbekannte Version.", "Ungültiges oder doppeltes Feld.", "Keine Änderung.", "Falsches Ziel.",
                 "Basis und Beschreibung (1–160 Zeichen) prüfen.", "Ungültiges Bearbeitungsziel.",
                 "Bearbeitung nur im Startgebiet.", "NPC wäre blockiert.", "Patrouille wäre blockiert.",
                 "NPC-Start wäre blockiert.", "Start wäre blockiert.", "Fundstelle wäre blockiert.",
                 "Bodenstück wäre blockiert.", "Dauerhaftes Bodenstück wäre blockiert.", "Dorfschmied wäre blockiert." -> message;
            default -> fallback;
        });
    }
}
