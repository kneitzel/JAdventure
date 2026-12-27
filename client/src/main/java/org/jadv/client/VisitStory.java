package org.jadv.client;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jadv.protocol.AccountConnection;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.Actor;
import org.jadv.protocol.ItemOrder;
import org.jadv.protocol.Play;

import static org.jadv.protocol.Wizard.*;

/** Private conversation and journal requests for one admitted character. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@lombok.experimental.Accessors(fluent = true)
final class VisitStory {
    /** Bound passive journal refreshes without accumulating work in the background. */
    private static final long INTERVAL = Duration.ofSeconds(1).toNanos();
    /** Exact active socket. */
    private final AccountConnection connection;
    /** Visit that owns the dialogue, book and pins. */
    private final long stay;
    /** Original request retained until its reply is drained, even if its display has been invalidated. */
    private CompletableFuture<AccountPacket> pending;
    /** Command awaiting the reply. */
    private Struct active;
    /** Permission generation captured at request admission. */
    private long release;
    /** Monotonic contact counter at admission, or null for a read without a speaker. */
    private Long contact;
    /** Dispatch time used to conservatively expire the menu. */
    private long started;
    /** Next automatic refresh within this visit. */
    private long nextRead = Long.MIN_VALUE;
    /** Current zero-based chapter page. */
    private int page;
    /** Whether the user dismissed a pending menu or preview. */
    private boolean dismissed;
    /** Permission generation of the last book. */
    private long bookGeneration;
    /** The currently authorised book, independently of conversation contact. */
    private Struct book;
    /** Only the original read after an uncertain mutation. No draft or approval is retained. */
    @Getter(AccessLevel.PACKAGE)
    private Struct receipt;
    /** Released menu or quote from the farmer. */
    private Offer offer;
    /** Local choices of which active objectives are shown. */
    private final Set<String> pins = new HashSet<>();
    /** Conversation result or reason the user needs a new offer. */
    @Getter(AccessLevel.PACKAGE)
    private String dialogueStatus = "In der Nähe des Bauern Gespräch öffnen.";
    /** Personal journal result independent of the last refresh. */
    @Getter(AccessLevel.PACKAGE)
    private String journalStatus = "";

    /** Keep a reply bound to the contact that produced it.
     * @param body released terms
     * @param changes contact and movement counter at dispatch
     * @param started monotonic dispatch time
     * @param life remaining authorisation in nanoseconds
     * @param generation confirmed permission generation
     */
    private record Offer(Struct body, long changes, long started, long life, long generation) {}

    /** @return whether the shared request slot remains occupied */
    boolean busy() { return pending != null; }

    /** Check whether the player may dismiss an outstanding unconfirmed conversation view.
     * @return whether a menu or preview is still being prepared
     */
    boolean preparingOffer() {
        return active != null && "farmer".equals(action(active)) && Set.of("menu", "preview").contains(mode(active));
    }

    /** @return whether leaving would abandon a pending explicit decision or receipt */
    boolean mutating() {
        return receipt != null || active != null && !isRead(active) && !preparingOffer();
    }

    /** Restore only an original lookup after reconnecting into the same character.
     * @param original read-only query or null
     */
    void recover(Struct original) {
        receipt = original;
        if (original != null) journalStatus = "Ergebnis unklar. Beleg prüfen.";
    }

    /** Remove old views on withdrawal, while preserving historical receipt identities. */
    void withdraw() {
        book = null;
        offer = null;
        nextRead = Long.MIN_VALUE;
    }

    /** View the last book only while the same visit still has current authority.
     * @return the released chapters or null during withdrawal
     */
    Struct book() {
        return connection.currentObservation(stay, bookGeneration, null) ? book : null;
    }

    /** View an unexpired menu or preview, including intervening contact changes.
     * @return private offer or null when invalid
     */
    Struct offer() {
        return offer != null && offer.changes() == connection.itemChanges()
                && System.nanoTime() - offer.started() < offer.life()
                && connection.currentObservation(stay, offer.generation(), null) ? offer.body() : null;
    }

    /** End the uncommitted conversation locally without sending an approval. */
    void dismiss() {
        dismissed = true;
        offer = null;
        dialogueStatus = "Gespräch beendet.";
    }

    /** Check whether an active objective is pinned for this visit.
     * @param run original chapter identity
     * @return whether that objective is pinned
     */
    boolean pinned(String run) { return pins.contains(run); }

    /** Toggle only an objective still present and active in the authorised journal.
     * @param run exact chapter identifier
     */
    void pin(String run) {
        var current = book();
        if (current == null || rows(current, "chapters").stream().noneMatch(row ->
                run.equals(text(row, "run")) && !"closed".equals(text(row, "phase")))) return;
        if (!pins.remove(run)) pins.add(run);
    }

    /** Clear expired contact feedback and refresh one page while an interested tool is visible.
     * @param now monotonic render time
     * @param world current rendered release
     * @param generation current permission generation
     * @param changes rendered contact counter
     * @param visible whether an interested panel is active
     * @param room whether one request fits the shared budget
     */
    void poll(long now, Play world, long generation, long changes, boolean visible, boolean room) {
        if (offer != null && offer() == null) {
            offer = null;
            dialogueStatus = "Gespräch nicht mehr aktuell. Erneut öffnen.";
        }
        if (visible && room && !busy() && (nextRead == Long.MIN_VALUE || now - nextRead >= 0)) {
            nextRead = now + INTERVAL;
            send(data("action", "journal", "page", page), world, generation, changes);
        }
    }

    /** Recheck a chosen command before admission, using the contact bound to the rendered view.
     * @param command exact action and selection
     * @param world current rendered release
     * @param generation permission generation
     * @param changes contact counter of the rendered view
     * @return whether the operation entered the ordered queue
     */
    boolean send(Struct command, Play world, long generation, long changes) {
        if (busy() || !permits(command)) return false;
        Actor speaker = isRead(command) ? null : speaker(world, command);
        if (!isRead(command) && speaker == null) {
            feedback(command, "Ansprechpartner nicht erreichbar. Nähe und Sicht prüfen.");
            return false;
        }
        try {
            started = System.nanoTime();
            contact = speaker == null ? null : changes;
            var exchange = connection.story(command, stay, generation, contact, speaker);
            if (exchange == null) return false;
            release = generation;
            pending = exchange;
            active = command;
            var lookup = lookup(command);
            if (lookup != null) receipt = lookup;
            if (!"journal".equals(action(command))) feedback(command, "Auftrag gesendet …");
            if ("farmer".equals(action(command))) {
                dismissed = false;
                offer = null;
            }
            if ("journal".equals(action(command))) page = index(command, "page");
            return true;
        } catch (IOException unavailable) {
            connection.close();
            return false;
        }
    }

    /** Keep explicit commands and original receipts independent of background refreshes.
     * @param command exact candidate
     * @return whether it is authorised by a current view or pending receipt
     */
    private boolean permits(Struct command) {
        if ("journal".equals(action(command))) {
            if (!command.containsFields("mode")) return true;
            var current=book();
            if (current==null) return false;
            if ("stage-use".equals(mode(command))) return current.containsFields("milestones") && rows(current,"milestones").stream().anyMatch(stage->
                    !text(stage,"use").isEmpty() && text(stage,"use").equals(text(command,"key")));
            if (!ItemOrder.canonical(text(command,"key"))) return false;
            return switch (mode(command)) {
                case "accept-flower-walk" -> current.getFieldsOrDefault("flowerWalk",
                        com.google.protobuf.Value.getDefaultInstance()).getBoolValue();
                case "finish-flower-walk" -> current.containsFields("flowerWalk") && rows(current,"chapters").stream().anyMatch(row->
                        "blumenweg".equals(text(row,"story")) && "flower-ready".equals(text(row,"phase"))
                                && text(command,"key").equals(text(row,"run")));
                default -> false;
            };
        }
        if (receipt != null) return receipt.equals(command);
        if ("farmer".equals(action(command))) {
            var current = offer();
            return switch (mode(command)) {
                case "menu" -> true;
                case "preview" -> current != null && "menu".equals(text(current, "state"))
                        && text(current, "key").equals(text(command, "key")) && rows(current, "rows").stream()
                        .anyMatch(row -> text(row, "id").equals(text(command, "id")));
                case "confirm" -> current != null && "preview".equals(text(current, "state"))
                        && text(current, "key").equals(text(command, "key"));
                default -> false;
            };
        }
        var current = book();
        if (current == null) return false;
        return switch (action(command)) {
            case "healer" -> true;
            case "mediate" -> Set.of("coins", "deed").contains(mode(command)) && rows(current, "warrants").stream()
                    .anyMatch(row -> text(row, "id").equals(text(command, "id")));
            case "delivery" -> canDeliver(current, command);
            default -> false;
        };
    }

    /** Match a delivery to the active chapter and its current objective.
     * @param book last confirmed private page
     * @param command original story, mode and exact active run
     * @return whether the published task admits that action
     */
    private static boolean canDeliver(Struct book, Struct command) {
        String story = text(command, "story"), run = text(command, "run"), mode = mode(command);
        if (!ItemOrder.canonical(text(command, "key"))) return false;
        if (run.isEmpty()) return mode.equals("daily") && story.equals("eicheln") && "yes".equals(text(book, "daily"))
                || mode.equals("adventure") && book.containsFields("next") && story.equals(text(book, "next"));
        return rows(book, "chapters").stream().anyMatch(row -> run.equals(text(row, "run"))
                && story.equals(text(row, "story")) && row.containsFields("revision")
                && text(row, "revision").equals(text(command, "revision"))
                && deliveryModes(text(row, "phase")).contains(mode));
    }

    /** Supply the exact supported delivery actions for a current chapter.
     * @param phase server-published current chapter phase
     * @return admissible local controls
     */
    static Set<String> deliveryModes(String phase) {
        return switch (phase) {
            case "acorns" -> Set.of("gather", "deliver");
            case "smith" -> Set.of("deliver");
            case "mill" -> Set.of("help");
            case "return" -> Set.of("return");
            case "reward" -> Set.of("coins", "potion");
            default -> Set.of();
        };
    }

    /** Select a personally observed contact for this exact command.
     * @param view current private frame
     * @param command selected action
     * @return reachable actor or null until one is authorised
     */
    static Actor speaker(Play view, Struct command) {
        var farmer = AccountConnection.storyContact(view, false);
        if (!"delivery".equals(action(command)) || !"finde_bauer".equals(text(command, "story"))) return farmer;
        if ("deliver".equals(mode(command)) || farmer == null && Set.of("coins", "potion").contains(mode(command)))
            return AccountConnection.storyContact(view, true);
        return farmer;
    }

    /** Determine whether contact is unnecessary for this owner-only request.
     * @param request candidate command
     * @return true for book or historical receipt queries
     */
    private static boolean isRead(Struct request) {
        return Set.of("journal", "deliveryReceipt", "mediateReceipt").contains(action(request))
                || "farmer".equals(action(request)) && "receipt".equals(mode(request));
    }

    /** Extract the operation name from a locally constructed command.
     * @param command exact selection
     * @return stable protocol name
     */
    private static String action(Struct command) { return text(command, "action"); }

    /** Extract the optional operation variant from a locally constructed command.
     * @param command exact selected action
     * @return selected mode or an empty identifier
     */
    private static String mode(Struct command) { return command.containsFields("mode") ? text(command, "mode") : ""; }

    /** Turn an explicit choice into its correlated read, without transmitting it automatically.
     * @param command original mutation
     * @return a read-only query when the operation has a durable receipt
     */
    private static Struct lookup(Struct command) {
        return switch (action(command)) {
            case "farmer" -> "confirm".equals(mode(command))
                    ? data("action", "farmer", "mode", "receipt", "key", text(command, "key")) : null;
            case "delivery", "mediate" -> command.toBuilder().putAllFields(
                    data("action", action(command) + "Receipt").getFieldsMap()).build();
            default -> null;
        };
    }

    /** Consume the original future without applying a retired view.
     * @param generation permission generation of this game tick
     * @return false on a terminal account failure
     */
    boolean tick(long generation) {
        if (!busy() || !pending.isDone()) return true;
        var completion = pending;
        var command = active;
        pending = null;
        active = null;
        try {
            var answer = completion.join();
            if ("expired".equals(answer.operation()) || "Sitzung beendet.".equals(answer.message())) return false;
            if (!"belongings".equals(answer.operation()) || answer.special() == null) refused(command, answer.message());
            else apply(command, answer.special(), generation);
        } catch (CompletionException | IllegalArgumentException unavailable) {
            refused(command, "");
        }
        return true;
    }

    /** Apply only complete outputs and exact durable results.
     * @param command original request
     * @param body corresponding reply
     * @param generation current permission generation
     * @throws IllegalArgumentException if it contradicts the request
     */
    private void apply(Struct command, Struct body, long generation) {
        boolean current = generation == release && connection.currentObservation(stay, generation, null);
        if ("journal".equals(action(command))) {
            if (current) {
                acceptBook(body, index(command, "page"));
                bookGeneration = generation;
            }
        } else if (command.equals(receipt) || lookup(command) != null) {
            String key = command.containsFields("key") ? text(command, "key") : text(command, "id");
            String outcome = text(body, "state");
            if (!key.equals(text(body, "key")) || !Set.of("done", "absent").contains(outcome)
                    || "absent".equals(outcome) && !command.equals(receipt)
                    || command.containsFields("id") && !mode(command).equals(text(body, "mode")))
                throw new IllegalArgumentException("Widersprüchlicher Beleg");
            String message = text(body, "message");
            receipt = null;
            book = null;
            nextRead = Long.MIN_VALUE;
            feedback(command, message);
        } else if ("farmer".equals(action(command))) {
            if (dismissed) return;
            if (current && contact != null && contact == connection.itemChanges()) acceptOffer(command, body);
            else dialogueStatus = "Gespräch nicht mehr aktuell. Erneut öffnen.";
        } else if (current) feedback(command, text(body, "message"));
    }

    /** Verify pages and exact personal rows before displaying any action.
     * @param body projected chapter list
     * @param requested original zero-based page
     * @throws IllegalArgumentException if the response is malformed
     */
    private void acceptBook(Struct body, int requested) {
        if (index(body, "page") != requested || !body.getFieldsOrDefault("more", com.google.protobuf.Value.getDefaultInstance()).hasBoolValue()
                || !Set.of("yes", "no").contains(text(body, "daily"))) throw new IllegalArgumentException("Ungültige Chronik");
        text(body, "factions");
        if (body.containsFields("next")) {
            if (!Set.of("drachenwache", "heimkehr").contains(text(body, "next"))) throw new IllegalArgumentException("Unbekannte Aufgabe");
            text(body, "title");
        }
        var runs = new HashSet<String>();
        var ids = new HashSet<String>();
        for (var chapter : rows(body, "chapters")) {
            String id = checkedId(chapter, "run");
            if (!ids.add(id) || !text(chapter,"story").matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,99}"))
                throw new IllegalArgumentException("Ungültiger Durchlauf");
            text(chapter, "label");
            if (chapter.containsFields("revision") && Long.parseLong(text(chapter, "revision")) < 0)
                throw new IllegalArgumentException("Ungültige Kapitelrevision");
            if (!"closed".equals(text(chapter, "phase"))) runs.add(id);
            if ("reward".equals(text(chapter, "phase"))) index(chapter, "coins");
        }
        ids.clear();
        for (var warrant : rows(body, "warrants")) {
            if (!ids.add(checkedId(warrant, "id"))) throw new IllegalArgumentException("Doppelter Vorfall");
            text(warrant, "label");
        }
        ids.clear();
        if (body.containsFields("milestones")) for (var stage:rows(body,"milestones")) {
            String key=text(stage,"id"), use=text(stage,"use");
            if (!key.matches("[a-z0-9-]{1,48}") || !ids.add(key) || !stage.getFieldsOrThrow("done").hasBoolValue()
                    || !use.isEmpty() && !use.matches("[a-z0-9-]{1,48}")) throw new IllegalArgumentException("Ungültiger Etappenstand");
            text(stage,"title");
        }
        pins.retainAll(runs);
        book = body;
    }

    /** Verify that a menu or preview exactly answers the action still held at the counter.
     * @param command original menu or selection
     * @param body private terms for this character
     * @throws IllegalArgumentException on contradictory terms
     */
    private void acceptOffer(Struct command, Struct body) {
        String state = text(body, "state"), message = text(body, "message");
        checkedId(body, "key");
        int life = index(body, "validFor");
        if (life < 1 || life > 30000 || !mode(command).equals(state)) throw new IllegalArgumentException("Ungültiges Angebot");
        if ("menu".equals(state)) {
            var choices = new HashSet<String>();
            for (var row : rows(body, "rows")) {
                if (!choices.add(text(row, "id"))) throw new IllegalArgumentException("Doppelte Wahl");
                text(row, "label");
            }
        } else if (!text(command, "key").equals(text(body, "replaces")) || !text(command, "id").equals(text(body, "id"))) {
            throw new IllegalArgumentException("Unpassende Vorschau");
        }
        offer = new Offer(body, contact, started, Duration.ofMillis(life).toNanos(), release);
        dialogueStatus = message;
    }

    /** Validate a stable identifier before exposing a corresponding action.
     * @param body approved record
     * @param field expected UUID field
     * @return canonical textual UUID
     * @throws IllegalArgumentException if the field is missing or malformed
     */
    private static String checkedId(Struct body, String field) {
        String id = text(body, field);
        if (!ItemOrder.canonical(id)) throw new IllegalArgumentException("Ungültige Auftragskennung");
        return id;
    }

    /** Remove failed views without replaying a write, and retain its original read key.
     * @param command failed action
     * @param message untrusted diagnosis
     */
    private void refused(Struct command, String message) {
        if ("farmer".equals(action(command))) offer = null;
        if (!"farmer".equals(action(command)) || receipt != null) book = null;
        feedback(command, receipt != null ? "Ergebnis unklar. Beleg prüfen."
                : Set.of("Gespräch abgelaufen", "Bauer nicht erreichbar", "Auftrag geändert", "Ansprechpartner fehlt",
                "Tagesauftrag erforderlich", "Heute erledigt", "Passendes Stück fehlt", "Genug Eicheln").contains(message)
                ? message : "Nicht bestätigt. Standort und Aufgabe prüfen.");
    }

    /** Deliver status only to the appropriate private tools.
     * @param command original request
     * @param message checked feedback
     */
    private void feedback(Struct command, String message) {
        if ("farmer".equals(action(command))) dialogueStatus = message;
        else journalStatus = message;
    }
}
