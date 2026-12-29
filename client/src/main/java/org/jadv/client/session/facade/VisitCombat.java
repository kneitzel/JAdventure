package org.jadv.client.session.facade;

import com.google.protobuf.Struct;
import com.google.protobuf.Value;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.client.session.SkillList;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.connection.AccountConnection.CombatOrder;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.ItemOrder;

/** One combat request on the visit's ordered socket. Only the game thread consumes completions. */
@Accessors(fluent = true)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class VisitCombat {
    /** Minimum spacing shared by both background reads. */
    private static final long INTERVAL = TimeUnit.MILLISECONDS.toNanos(200);
    /** Limit including attempts invalidated by a new view. */
    private static final int MAX_CHECKS = 5;
    /** Socket owned by this visit. */
    private final AccountConnection connection;
    /** Original visit number, independent of replacement projections. */
    private final long stay;
    /** At most one reservation, retained even after a withdrawal until the transport settles it. */
    private CompletableFuture<AccountPacket> pending;
    /** Expected response, cleared when an outstanding request loses its authority. */
    private CombatOrder active;
    /** One explicit choice can wait for a background read, never for another cast. */
    private CombatOrder waiting;
    /** Pure lookup fields for a sent cast whose outcome has not yet been received. */
    @Getter(AccessLevel.PACKAGE)
    private Struct receipt;
    /** Number of consecutive receipt attempts after a loss, limited to five. */
    private int checks;
    /** Do not immediately resubmit the same activation after its completion. */
    private String previous;
    /** Most recent read that supplied the displayed battle state. */
    private CombatOrder displayed;
    /** Personal status, approved opponent detail and private history. */
    private Struct battle;
    /** Current owner-only balances, ranks and deadlines. */
    @Getter(AccessLevel.PACKAGE)
    private Struct skills;
    /** After a career change all casts must use the freshly released exact source. */
    private boolean checkGrants;
    /** Earliest next background request in monotonic nanoseconds. */
    private long next;
    /** Distinguish the first poll from any valid monotonic timestamp. */
    private boolean polled;
    /** Alternate when both tools are visible. */
    private boolean preferSkills;
    /** Locally authored feedback for the last explicit activation, independent of reads. */
    @Getter(AccessLevel.PACKAGE)
    private String status = "";

    /** Count the transport reservation including any obsolete read.
     * @return true until the completion is consumed
     */
    public boolean busy() { return pending != null; }

    /** Distinguish explicit input from background traffic.
     * @return whether a cast is queued or awaiting acknowledgement
     */
    public boolean casting() { return waiting != null || receipt != null; }

    /** Resume only the original receipt request, never the action, target or old grants.
     * @param lookup previously built read-only query or null
     */
    public void recover(Struct lookup) {
        receipt = lookup;
        if (lookup != null) {
            previous = Wizard.text(lookup, "request");
            status = "Fähigkeitsbeleg wird geprüft.";
        }
    }

    /** Invalidate pending results without releasing the transport reservation early. */
    public void withdraw() {
        active = waiting = displayed = null;
        battle = skills = null;
        status = "";
    }

    /** Drop the skill release and any read started before the character change. */
    public void invalidateGrants() {
        skills = null;
        checkGrants = true;
        if (active != null && "skills".equals(active.action())) active = null;
    }

    /** Cancel only unsent input. An admitted request still needs its correlated reply. */
    public void cancelCast() {
        if (waiting == null) return;
        waiting = null;
        status = "Fähigkeit abgebrochen. Nicht gesendet.";
    }

    /** Recheck a selection even when the receiver has advanced since the last game tick.
     * @return the private release or null after any loss
     */
    public Struct battle() {
        if (displayed != null && !connection.currentObservation(stay, displayed.generation(), displayed.selected())) {
            displayed = null;
            battle = null;
        }
        return battle;
    }

    /** Compare two choices independently of changes in position and animation.
     * @param original observation at submission
     * @param current observation currently chosen
     * @return whether they denote the same continuous selection, including no target
     */
    private static boolean same(Actor original, Actor current) {
        return original == null ? current == null : original.sameObservation(current);
    }

    /** Track selection even under back pressure. Do not accumulate missed polls.
     * @param now monotonic display time in nanoseconds
     * @param generation current permission generation
     * @param selected personal observation, null without a target
     * @param showBattle whether combat status is visible
     * @param showSkills whether ability sources are visible
     * @param room whether a shared slot is available
     */
    public void poll(long now, long generation, Actor selected, boolean showBattle, boolean showSkills, boolean room) {
        if (displayed != null && !same(displayed.selected(), selected)) {
            displayed = null;
            battle = null;
        }
        if (active != null && "battle".equals(active.action()) && !same(active.selected(), selected)) active = null;
        if (waiting != null && waiting.selected() != null && !same(waiting.selected(), selected)) cancelCast();
        if (!room || busy() || polled && now - next < 0) return;
        if (receipt != null) {
            if (checks >= MAX_CHECKS) {
                unresolved();
                return;
            }
            polled = true;
            next = now + INTERVAL;
            checks++;
            send(new CombatOrder(receipt, stay, generation, null));
            return;
        }
        if (!showBattle && !showSkills) return;
        boolean readSkills = showSkills && (!showBattle || preferSkills);
        String reference = CombatOrder.reference(selected);
        var order = readSkills ? new CombatOrder(Wizard.data("action", "skills"), stay, generation, null)
                : new CombatOrder(Wizard.data("action", "battle", "reference", reference), stay, generation, selected);
        preferSkills = !readSkills;
        polled = true;
        next = now + INTERVAL;
        send(order);
    }

    /** Select one explicit activation without changing its recipient or request key later.
     * @param body immutable player choice
     * @param generation permission generation at selection
     * @param selected personal observation, null without a target
     * @return whether this visit accepted the activation
     */
    public boolean cast(Struct body, long generation, Actor selected) {
        if (casting() || body == null || !"cast".equals(body.getFieldsOrDefault("action",
                Value.getDefaultInstance()).getStringValue())) return false;
        var order = new CombatOrder(body, stay, generation, selected);
        if (!connection.permitsCombat(order)) {
            status = "Fähigkeit oder Ziel nicht verfügbar. Nicht gesendet.";
            return false;
        }
        if (checkGrants && !SkillList.read(skills).ready(Wizard.text(body, "selection"))) {
            status = "Fähigkeit nicht freigegeben. Nicht gesendet.";
            return false;
        }
        var key = Wizard.text(body, "request");
        if (key.equals(previous)) return false;
        previous = key;
        if (!busy()) return send(order);
        waiting = order;
        status = "Fähigkeit vorgemerkt.";
        return true;
    }

    /** Revalidate at actual admission, including after a delayed read. Never retry a cast.
     * @param order immutable request captured on selection
     * @return whether the connection accepted the request
     */
    private boolean send(CombatOrder order) {
        try {
            pending = connection.combat(order);
            if (pending != null) {
                active = order;
                if ("cast".equals(order.action())) {
                    receipt = Wizard.data("action", "skillReceipt", "request", Wizard.text(order.body(), "request"),
                            "selection", Wizard.text(order.body(), "selection"));
                    checks = 0;
                    status = "Fähigkeit gesendet.";
                }
                return true;
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            // The transport owns its timeout and any disconnect.
        }
        unavailable(order, "Fähigkeit oder Ziel nicht verfügbar. Nicht gesendet.");
        return false;
    }

    /** Consume one completion, then advance at most one explicit choice into the same slot.
     * @return false on a terminal session rejection
     */
    public boolean tick() {
        if (!busy() || !pending.isDone()) return true;
        var order = active;
        var completed = pending;
        pending = null;
        active = null;
        try {
            var answer = completed.join();
            if ("expired".equals(answer.operation()) || "Sitzung beendet.".equals(answer.message())) return false;
            if (order != null) accept(order, answer);
        } catch (CompletionException | IllegalArgumentException invalid) {
            if (order != null) unavailable(order, "Fähigkeit nicht bestätigt. Zustand prüfen.");
        }
        if (waiting != null) {
            var nextCast = waiting;
            waiting = null;
            if (order != null && "skills".equals(order.action())
                    && !SkillList.read(skills).ready(Wizard.text(nextCast.body(), "selection"))) {
                status = "Rang nicht verfügbar. Nicht gesendet.";
            } else send(nextCast);
        }
        return true;
    }

    /** Clear only the invalidated tool. Background failures cannot overwrite an action result.
     * @param order original request
     * @param message locally chosen explanation for a cast
     */
    private void unavailable(CombatOrder order, String message) {
        switch (order.action()) {
            case "battle" -> {
                displayed = null;
                battle = null;
            }
            case "skills" -> skills = null;
            case "cast" -> status = message;
            case "skillReceipt" -> unresolved();
        }
    }

    /** Match the response shape, release and observer-local reference before exposing private data.
     * @param order original request
     * @param answer correlated reply
     * @throws IllegalArgumentException if required fields are missing or inconsistent
     */
    private void accept(CombatOrder order, AccountPacket answer) {
        var body = answer.special();
        boolean cast = "cast".equals(order.action());
        if (cast && "error".equals(answer.operation())) receipt = null;
        if (cast && "belongings".equals(answer.operation()) && body != null) {
            SkillList.read(body);
            receipt = null;
        }
        if (!connection.currentObservation(stay, order.generation(), order.selected())) {
            unavailable(order, "Ziel nicht mehr verfügbar. Ergebnis prüfen.");
            return;
        }
        if (!"belongings".equals(answer.operation()) || body == null) {
            unavailable(order, "error".equals(answer.operation()) ? refusal(answer.message())
                    : "Fähigkeit nicht bestätigt. Zustand prüfen.");
            return;
        }
        if ("skillReceipt".equals(order.action())) {
            settle(order.body(), body);
            return;
        }
        if ("battle".equals(order.action())) {
            validateBattle(body, Wizard.text(order.body(), "reference"));
            displayed = order;
            battle = body;
            return;
        }
        if (!cast) SkillList.read(body);
        skills = body;
        if (cast) {
            status = "Bereits ausgeführt".equals(Wizard.text(body, "message"))
                    ? "Bereits ausgeführt." : "Fähigkeit angenommen.";
        }
    }

    /** Never treat a missing or expired transient receipt as proof of failure.
     * Count attempts even if a withdrawal discards an outstanding answer. */
    private void unresolved() {
        if (checks >= MAX_CHECKS) {
            receipt = null;
            status = "Fähigkeit unbestätigt. Vorräte prüfen.";
        } else status = "Fähigkeitsbeleg wird geprüft.";
    }

    /** Accept only an exact owner-scoped receipt. A receipt cannot update a live projection.
     * @param query read-only identity
     * @param body server receipt
     * @throws IllegalArgumentException on missing or inconsistent identity
     */
    private void settle(Struct query, Struct body) {
        for (String key : java.util.List.of("request", "selection")) {
            if (!Wizard.text(query, key).equals(Wizard.text(body, key)))
                throw new IllegalArgumentException("Unpassender Fähigkeitsbeleg.");
        }
        switch (Wizard.text(body, "result")) {
            case "confirmed" -> status = Wizard.text(query, "selection").startsWith("Technik/")
                    ? "Annahme der Technik bestätigt." : "Abrechnung des Rangs bestätigt.";
            case "unknown" -> status = "Kein Fähigkeitsbeleg. Vorräte prüfen.";
            case "pending" -> {
                unresolved();
                return;
            }
            default -> throw new IllegalArgumentException("Ungültiger Fähigkeitsbeleg.");
        }
        receipt = null;
    }

    /** Reject foreign details and malformed or unordered personal history.
     * @param body battle reply
     * @param requested decimal reference at submission or empty
     * @throws IllegalArgumentException on a contradictory or malformed release
     */
    private static void validateBattle(Struct body, String requested) {
        String reference = Wizard.text(body, "reference");
        if (reference.isEmpty() != Wizard.text(body, "target").isEmpty()
                || !reference.isEmpty() && !reference.equals(requested)) {
            throw new IllegalArgumentException("Unpassendes Kampfziel.");
        }
        Wizard.text(body, "status");
        for (var offer : Wizard.rows(body, "offers")) {
            Wizard.text(offer, "label");
            if (!ItemOrder.canonical(Wizard.text(offer, "key"))) throw new IllegalArgumentException("Ungültiges Angebot.");
        }
        var lines = Wizard.rows(body, "lines");
        if (lines.size() > 64) throw new IllegalArgumentException("Kampfprotokoll zu lang.");
        long last = 0;
        for (var line : lines) {
            String text = Wizard.text(line, "sequence");
            long number = Long.parseLong(text);
            if (number <= last || !Long.toString(number).equals(text)) {
                throw new IllegalArgumentException("Ungültige Reihenfolge.");
            }
            last = number;
            Wizard.text(line, "line");
        }
    }

    /** Allow only localised, known reasons in player feedback.
     * @param message untrusted reply
     * @return safe rejection text
     */
    private static String refusal(String message) {
        return switch (message) {
            case "Quelle, Vorrat oder Abklingzeit prüfen", "Technik noch nicht bereit oder Vorrat fehlt",
                    "Außer Reichweite", "Ziel oder Haltung prüfen", "Technik gesperrt", "Zauber gesperrt",
                    "Schild fehlt", "Haltung gesperrt", "Unbekannte Quelle", "Nicht gelernt", "Figur ist tot",
                    "Aura gesperrt", "Keine freie Kombination", "Pfeile fehlen", "Waffe und Haltung prüfen",
                    "Ziel prüfen", "Ziel oder Reichweite prüfen", "Voraussetzung fehlt" ->
                    message + ".";
            default -> "Fähigkeit abgewiesen. Ziel und Vorrat prüfen.";
        };
    }
}
