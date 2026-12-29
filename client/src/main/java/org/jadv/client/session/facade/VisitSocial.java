package org.jadv.client.session.facade;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.message.Actor;

/** One render-thread queue for live group state and one-shot chat deliveries in a single visit. */
@Accessors(fluent = true)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class VisitSocial {
    /** Minimum time between background reads. */
    private static final long INTERVAL = TimeUnit.MILLISECONDS.toNanos(500);
    /** Client-side history bound, independent of how many lines arrive together. */
    private static final int HISTORY = 100;
    /** Number of explicit choices retained behind the current request. */
    private static final int WAITING = 8;
    /** Only the admitted visit's ordered socket can carry these requests. */
    private final AccountConnection connection;
    /** Visit at world entry, independent of subsequent view repairs. */
    private final long stay;
    /** Display name confirmed at character admission. */
    private final String name;
    /** One queued command together with its original selection.
     * @param body request including the displayed revision
     * @param observed personal observation, or null for commands independent of a sighting
     */
    private record Order(Struct body, Actor observed) {}

    /** Immutable actions including their original revision, in click order. */
    private final ArrayDeque<Order> queue = new ArrayDeque<>();
    /** Completed actions awaiting display, in acknowledgement order and without any message text. */
    private final ArrayDeque<String> results = new ArrayDeque<>();
    /** Local label of the explicit action currently awaiting a response. */
    private String operation = "";
    /** Completed deliveries only. Identical messages can be separate sends. */
    private List<Struct> history = List.of();
    /** Full response retained for the final permission check before rendering. */
    private AccountPacket displayed;
    /** The sole read or action in flight. A withdrawal cannot release its slot early. */
    private CompletableFuture<AccountPacket> pending;
    /** Authority under which the outstanding request was issued. */
    private long submitted;
    /** Whether the request is a periodic read without explicit player feedback. */
    private boolean reading;
    /** True after the first scheduled read in this visit. */
    private boolean polled;
    /** Earliest next scheduled read in monotonic nanoseconds. */
    private long next;
    /** A later successful read can clear a temporary failure without hiding an action refusal. */
    private boolean refreshFailed;
    /** Locally authored feedback. Never echo chat contents or arbitrary server errors. */
    @Getter(AccessLevel.PACKAGE)
    private String status = "";

    /** Count the actual transport reservation, even when waiting for a repair.
     * @return whether the shared request budget includes one social request
     */
    public boolean busy() {
        return pending != null;
    }

    /** Distinguish change requests from reads which can be discarded on travel.
     * @return whether a message or group mutation is still unresolved
     */
    public boolean mutating() { return !queue.isEmpty() || busy() && !reading; }

    /** Keep provisional characters intact between the receiver and the next render-thread tick.
     * @return whether an otherwise live conversation awaits reconciliation
     */
    public boolean replacing() { return displayed != null && busy() && live(); }

    /** Guard against a receiver-side transition between game ticks.
     * @return whether this character still owns the live connection
     */
    private boolean live() {
        return connection.visit() == stay && !connection.revoked() && !connection.inputClosed();
    }

    /** Check the listener's most recent group authority before using any seat or invitation.
     * @return full social body or null after withdrawal, replacement or failure
     */
    public Struct group() {
        return displayed != null && live() && connection.latest() != null && connection.currentGroup(displayed)
                ? displayed.special() : null;
    }

    /** Read previously delivered lines without making a network request.
     * @return immutable history, empty immediately on loss of this connection or visit
     */
    public List<Struct> messages() {
        return live() ? history : List.of();
    }

    /** Clear dependent actions and locations. Keep delivered lines in this visit only. */
    public void withdraw() {
        displayed = null;
        if (!queue.isEmpty()) status = "Freigabe geändert. Wartende Aufträge verworfen.";
        else if (busy() && !reading) status = "Freigabe geändert. Ergebnis prüfen.";
        while (!queue.isEmpty()) {
            var order = queue.removeFirst();
            remember(label(Wizard.text(order.body(), "action")), "Freigabe geändert. Nicht gesendet.");
        }
    }

    /** Read immediately on first use and then at most twice a second while idle.
     * @param now monotonic display time in nanoseconds
     * @param generation current view release
     */
    public void poll(long now, long generation) {
        if (busy() || polled && now - next < 0) return;
        polled = true;
        next = now + INTERVAL;
        send(new Order(Wizard.data("action", "read"), null), generation, true);
    }

    /** Capture the displayed revision once. A later reply cannot silently rebase a queued action.
     * @param intent single player choice
     * @param observed original selection, null for a manually addressed order
     * @param generation current view release
     * @return whether the queue accepted the action
     */
    public boolean submit(Struct intent, long generation, Actor observed) {
        var current = group();
        if (current == null || intent == null || queue.size() >= WAITING) return false;
        String action = intent.getFieldsOrDefault("action", Value.getDefaultInstance()).getStringValue();
        if (action.isBlank() || "read".equals(action)) return false;
        var body = intent.toBuilder().removeFields("groupRevision");
        if (Wizard.changesGroup(action) && current.containsFields("groupRevision")) {
            body.putFields("groupRevision", current.getFieldsOrThrow("groupRevision"));
        }
        var order = new Order(body.build(), observed);
        if (!busy()) return send(order, generation, false);
        queue.addLast(order);
        status = "Auftrag vorgemerkt.";
        return true;
    }

    /** Retrieve one outcome independently of any later pending status.
     * @return the oldest undisplayed result, or empty
     */
    public String result() {
        return results.isEmpty() ? "" : results.removeFirst();
    }

    /** Keep one result per completed or cancelled choice.
     * @param action local label
     * @param outcome safe status text
     */
    private void remember(String action, String outcome) {
        if (results.size() >= HISTORY) results.removeFirst();
        results.addLast(action + " · " + outcome);
    }

    /** Describe the action without storing the recipient or any chat contents.
     * @param action checked operation name
     * @return local description for the result
     */
    private static String label(String action) {
        return switch (action) {
            case "chat" -> "Chat";
            case "ignore", "unignore" -> "Ignorierliste";
            case "pin", "symbol" -> "Gruppensignal";
            case "invite", "request", "accept", "decline" -> "Einladung";
            case "follow", "stop" -> "Folgen";
            default -> "Gruppe";
        };
    }

    /** Enqueue exactly once without retrying a failed transmission.
     * @param order read or previously bound command
     * @param generation release at selection
     * @param background whether this is an idle read
     * @return whether the connection admitted the request
     */
    private boolean send(Order order, long generation, boolean background) {
        var body = order.body();
        try {
            pending = connection.social(body, stay, generation, order.observed());
            if (pending != null) {
                submitted = generation;
                reading = background;
                if (!reading) {
                    operation = label(Wizard.text(body, "action"));
                    refreshFailed = false;
                    status = "Auftrag gesendet.";
                }
                return true;
            }
            if (order.observed() != null && live() && generation == connection.invalidations()
                    && connection.latest() != null) {
                status = "Ziel nicht mehr verfügbar. Nicht gesendet.";
                return false;
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            // The connection owns timeout and disconnect handling.
        }
        withdraw();
        refreshFailed = background;
        status = "Gruppe und Chat nicht verfügbar.";
        return false;
    }

    /** Consume a completed delivery once and advance at most one explicit queued action.
     * @param generation latest permission generation on the game thread
     * @return false on a terminal session rejection
     */
    public boolean tick(long generation) {
        if (!busy() || !pending.isDone()) return true;
        var completed = pending;
        pending = null;
        displayed = null;
        try {
            var answer = completed.join();
            if ("expired".equals(answer.operation()) || "Sitzung beendet.".equals(answer.message())) return false;
            if ("social".equals(answer.operation()) && answer.special() != null && live()) {
                accept(answer, generation);
            } else {
                refreshFailed = reading;
                status = reading ? "Gruppe nicht verfügbar." : refusal(answer.message());
            }
        } catch (CompletionException | IllegalArgumentException invalid) {
            withdraw();
            refreshFailed = reading;
            status = "Gruppe und Chat nicht bestätigt.";
        }
        if (!reading && submitted == generation) remember(operation, status);
        while (!queue.isEmpty() && submitted == generation) {
            var order = queue.removeFirst();
            if (send(order, generation, false)) break;
            remember(label(Wizard.text(order.body(), "action")), status);
        }
        return true;
    }

    /** Only recognised errors may be shown. Sent text cannot enter a status message.
     * @param reason server rejection
     * @return allowlisted or generic feedback
     */
    private static String refusal(String reason) {
        return switch (reason) {
            case "Höchstens fünf Nachrichten in zehn Sekunden.", "Bis zu 500 Textzeichen senden.",
                    "Keine Gruppe.", "Ignorierliste voll.", "Position nicht freigegeben.",
                    "Kein sichtbarer Gegner.", "Gruppenaktion nicht möglich.", "Andere Figur wählen." -> reason;
            default -> "Auftrag abgewiesen. Gruppe und Eingabe prüfen.";
        };
    }

    /** Separate live lines from group authority. A filtered reply has no self and grants no controls.
     * @param answer correlated social reply
     * @param generation current permission generation on the game thread
     * @throws IllegalArgumentException if the envelope is incomplete or for another character
     */
    private void accept(AccountPacket answer, long generation) {
        var body = answer.special();
        if (body.containsFields("self") && !name.equals(Wizard.text(body, "self"))) {
            throw new IllegalArgumentException("Andere Figur.");
        }
        Wizard.text(body, "logging");
        var members = Wizard.rows(body, "members");
        var offers = Wizard.rows(body, "offers");
        var pins = Wizard.rows(body, "pins");
        for (var pin : pins) {
            Wizard.text(pin, "name");
            Wizard.text(pin, "label");
            Wizard.number(pin, "x");
            Wizard.number(pin, "y");
        }
        var following = Wizard.text(body, "following");
        var symbol = Wizard.text(body, "symbol");
        if (!body.containsFields("self") && (!members.isEmpty() || !offers.isEmpty() || !pins.isEmpty()
                || !following.isEmpty() || !symbol.isEmpty() || body.containsFields("groupRevision"))) {
            throw new IllegalArgumentException("Unvollständige Freigabe.");
        }
        if (body.containsFields("groupRevision") && Long.parseLong(Wizard.text(body, "groupRevision")) < 0) {
            throw new IllegalArgumentException("Ungültiger Gruppenstand.");
        }
        var lines = Wizard.rows(body, "messages");
        for (var line : lines) {
            Wizard.text(line, "name");
            Wizard.text(line, "channel");
            Wizard.text(line, "body");
        }
        var allowed = connection.authorised(answer);
        if (allowed != answer) lines = Wizard.rows(allowed.special(), "messages");
        if (!lines.isEmpty()) {
            var combined = new ArrayList<>(history);
            combined.addAll(lines);
            history = List.copyOf(combined.subList(Math.max(0, combined.size() - HISTORY), combined.size()));
        }
        if (submitted == generation && allowed.special().containsFields("self") && connection.currentGroup(allowed)) {
            displayed = allowed;
            if (refreshFailed) status = "";
            refreshFailed = false;
            if (!reading) status = "Auftrag bestätigt.";
        } else {
            if (!reading && submitted == generation) {
                status = "Auftrag beantwortet. Gruppe wird aktualisiert.";
                refreshFailed = true;
            }
            withdraw();
        }
    }
}
