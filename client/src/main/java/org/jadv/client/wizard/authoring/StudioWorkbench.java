package org.jadv.client.wizard.authoring;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;
import org.jadv.client.window.ProfileFile;
import org.jadv.protocol.codec.AccountPacket;

import static org.jadv.protocol.extension.Wizard.*;

/** One server-validated content draft on the current wizard release. Runs on the game thread. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PUBLIC)
@lombok.Getter(lombok.AccessLevel.PACKAGE)
public final class StudioWorkbench {
    /** Server package limit in bytes. */
    private static final int LIMIT = 96_000;
    /** Maximum encoded size in one ordinary wizard request. */
    private static final int BLOCK = 2_400;

    /** Submission with the original privileged release bound by the caller. */
    @FunctionalInterface
    public interface Wire {
        /** @param body supported studio command
         * @return correlated completion, or null once the release is obsolete
         * @throws IOException if the command cannot be admitted
         */
        CompletableFuture<AccountPacket> send(Struct body) throws IOException;
    }

    /** Checked catalogue and linked rules received together.
     * @param base current draft's checked base revision
     * @param dirty whether edits differ from that revision
     * @param undo whether the server can undo one change
     * @param redo whether the server can reapply one change
     * @param entries checked declarations, including inheritance and uses
     * @param contracts identifiers and descriptions of server-approved behaviour
     * @param rules connected scenario fields
     */
    record Draft(int base, boolean dirty, boolean undo, boolean redo, List<Struct> entries,
                 List<Struct> contracts, List<Struct> rules) {}

    /** Submit under the same authority as the displayed data. */
    private final Wire wire;
    /** Check the release before applying a reply or touching the local file. */
    private final BooleanSupplier current;
    /** Fixed private profile path for data-only exchange. */
    private final Path file;
    /** Displayed validated draft. */
    private Draft draft;
    /** Latest short server or local status. */
    private String notice = "Inhaltsstudio wird geöffnet …";
    /** Latest complete synthetic result or comparison. */
    private String summary = "";
    /** Accepted view or status change. */
    @lombok.Getter
    private long stamp;
    /** Successful check or server state replacement, including an equal form submission. */
    private long draftStamp;
    /** Completion for the single active request. */
    private CompletableFuture<AccountPacket> pending;
    /** Mode owning the current reply. */
    private String mode;
    /** Encoded current upload while blocks are being acknowledged. */
    private String encoded;
    /** Acknowledged prefix, extended only when submitting the next block. */
    private int offset;
    /** Server checked a complete comparison of the same draft base. */
    private boolean adoptable;
    /** Prevent any more sends or completion callbacks. */
    private boolean closed;

    /** Returns the current request status, including all transfer blocks.
     * @return true while the result is pending
     */
    boolean busy() { return pending != null; }

    /** Keep a confirmed activation visible until the server resolves it.
     * @return whether a publication is still pending
     */
    boolean activating() { return busy() && "publish".equals(mode); }

    /** Send a whitelisted operation in the wizard envelope.
     * @param request validated form or explicit user operation with its mode
     */
    public void send(Struct request) {
        if (closed || busy() || !current.getAsBoolean()) return;
        String next = text(request, "mode");
        if (!next.equals("adopt") && !next.equals("preview") && !next.equals("export")) adoptable = false;
        try {
            pending = wire.send(request.toBuilder().putFields("action",
                    com.google.protobuf.Value.newBuilder().setStringValue("studio").build()).build());
            if (pending == null) {
                close();
                return;
            }
            mode = next;
            feedback("Serverantwort ausstehend …");
        } catch (IOException unavailable) {
            fail("Studioauftrag nicht bestätigt. Vorgang erneut auslösen.");
        }
    }

    /** Start comparing the fixed package once. A failed or missing file invalidates an old offer. */
    void compare() {
        if (closed || busy() || !current.getAsBoolean()) return;
        adoptable = false;
        summary = "";
        try {
            byte[] bytes = ProfileFile.read(file, LIMIT);
            if (bytes.length == 0) {
                fail("Datei fehlt, ist leer oder überschreitet 96.000 Byte.");
                return;
            }
            encoded = Base64.getEncoder().encodeToString(bytes);
            offset = 0;
            block();
        } catch (IOException unreadable) {
            fail("Vergleichsdatei kann nicht gelesen werden.");
        }
    }

    /** Accept only an entire checked package at the displayed base. */
    void adopt() {
        if (!adoptable || busy()) return;
        adoptable = false;
        send(data("mode", "adopt"));
    }

    /** Queue the next data block, using the offset accepted by the previous reply. */
    private void block() {
        int end = Math.min(encoded.length(), offset + BLOCK);
        var request = data("mode", "compare", "offset", offset, "part", encoded.substring(offset, end),
                "last", end == encoded.length() ? 1 : 0);
        offset = end;
        send(request);
    }

    /** Apply one reply and send a new transfer block only while this release is current. */
    public void tick() {
        if (closed) return;
        if (!current.getAsBoolean()) {
            close();
            return;
        }
        if (pending == null || !pending.isDone()) return;
        var completed = pending;
        pending = null;
        try {
            var reply = completed.join();
            if (!current.getAsBoolean()) {
                close();
                return;
            }
            if (!reply.operation().equals("wizard") || reply.special() == null) {
                fail(reply.message().isEmpty() ? "Kein gültiger Studiobeleg." : reply.message());
                return;
            }
            receive(reply.special());
        } catch (CompletionException | IllegalArgumentException rejected) {
            fail("Kein gültiger Studiobeleg.");
        } catch (IOException unavailable) {
            fail("Lokale Kopie kann nicht neu angelegt werden.");
        }
    }

    /** Apply a complete checked reply on the still-current release.
     * @param body correlated validated operation result
     * @throws IOException if an explicitly requested local export cannot be saved
     */
    private void receive(Struct body) throws IOException {
        String message = text(body, "message");
        switch (mode) {
            case "compare" -> {
                if (offset < encoded.length() && message.equals("Weiter")) {
                    block();
                    return;
                }
                boolean complete = offset == encoded.length() && flag(body, "compared");
                adoptable = complete && flag(body, "compatible");
                encoded = null;
                summary = complete ? message : "";
                feedback(complete ? (adoptable ? "Vergleich geprüft" : "Andere Basis · Übernahme gesperrt") : message);
            }
            case "preview" -> {
                summary = message;
                feedback(message.startsWith("Vorschau ·") ? "Vorschau · fiktive Besucher" : message);
            }
            case "export" -> {
                if (body.containsFields("file")) {
                    byte[] bytes = text(body, "file").getBytes(StandardCharsets.UTF_8);
                    if (bytes.length == 0 || bytes.length > LIMIT) throw new IllegalArgumentException("Dateigröße");
                    ProfileFile.create(file, bytes);
                    feedback("Lokale Kopie angelegt");
                } else feedback(message);
            }
            default -> {
                if (body.containsFields("entries")) {
                    draft = new Draft(index(body, "base"), flag(body, "dirty"), flag(body, "undo"), flag(body, "redo"),
                            rows(body, "entries"), rows(body, "contracts"), rows(body, "rules"));
                    if (!message.startsWith("Fehler")) draftStamp++;
                }
                if (!mode.equals("discard")) summary = message;
                feedback(message);
            }
        }
    }

    /** Decode a true result only when the server sent a Boolean flag.
     * @param body received fields
     * @param key expected result name
     * @return whether the flag's type and value are correct
     */
    private static boolean flag(Struct body, String key) {
        var flag = body.getFieldsMap().get(key);
        return flag != null && flag.hasBoolValue() && flag.getBoolValue();
    }

    /** Discard incomplete comparison and show failure.
     * @param message visible failure
     */
    private void fail(String message) {
        if (encoded != null) summary = "";
        encoded = null;
        adoptable = false;
        feedback(message);
    }

    /** Invalidate the native presentation.
     * @param message latest operation feedback
     */
    private void feedback(String message) {
        notice = message;
        stamp++;
    }

    /** Erase every privileged view and detach any late completion. */
    public void close() {
        closed = true;
        pending = null;
        draft = null;
        encoded = null;
        mode = null;
        adoptable = false;
        summary = "";
        feedback("");
    }
}
