package org.jadv.client.session;

import com.google.protobuf.Struct;
import java.io.IOException;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.connection.AccountConnection.CombatOrder;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.ItemOrder;

import static org.jadv.protocol.extension.Wizard.*;

/** One personal reward and resurrection slot. Mutations never repeat after an uncertain reply. */
@Accessors(fluent = true)
@RequiredArgsConstructor(access = AccessLevel.PUBLIC)
public final class VisitRewards {
    /** Time between reads from an attached tool. */
    private static final long INTERVAL = TimeUnit.MILLISECONDS.toNanos(500);
    /** Socket bound to this character's visit. */
    private final AccountConnection connection;
    /** Visit number until departure or reconnection. */
    private final long stay;
    /** Retain the slot even when an outstanding response becomes obsolete. */
    private CompletableFuture<AccountPacket> pending;
    /** Original request, null after visibility invalidation. */
    private CombatOrder active;
    /** One explicit choice waiting for the next private release. */
    private Struct waiting;
    /** Maximum receipt reads before the outcome remains explicitly uncertain. */
    private static final int RECEIPT_LIMIT = 3;
    /** Number of queries attempted for the current unconfirmed collection. */
    private int checks;
    /** Awaiting a read-only check after collection. */
    @Getter(AccessLevel.PUBLIC)
    private Struct receipt;
    /** Latest approved status or private rewards. */
    @Getter(AccessLevel.PUBLIC)
    private Struct view;
    /** Whether the latest private view contains resurrection offers. */
    @Getter(AccessLevel.PUBLIC)
    private boolean fallen;
    /** Local command result kept separate from background reads. */
    @Getter(AccessLevel.PUBLIC)
    private String notice = "";
    /** Collect automatically only when the player enabled it for this visit. */
    @Getter(AccessLevel.PUBLIC)
    private boolean automatic;
    /** Whether automatic collection is configured on the authoritative character. */
    private boolean authoritativePreference;
    /** A personally identified corpse addressed by the current panel, or null for all pending loot. */
    private Actor corpse;
    /** Whether the last view was obtained by an ordinary claim read. */
    private boolean freshLoot;
    /** Keep more-claims notice through reads until a new collection or the list is empty. */
    @Getter(AccessLevel.PUBLIC)
    private boolean more;
    /** Earliest next background request in monotonic nanoseconds. */
    private long next;
    /** Distinguish the first poll from any initial clock value. */
    private boolean polled;

    /** Return the actual slot occupancy including an invalidated response still in flight.
     * @return whether the connection still owns this request
     */
    public boolean busy() { return pending != null; }

    /** Report changes that need the current visit, including a bounded read of an uncertain collection.
     * @return whether leaving would interrupt a requested change
     */
    public boolean mutating() {
        return waiting != null || receipt != null || active != null && !read(active.action());
    }

    /** Discard released rows and previously queued selections before a new view can draw.
     * @param dead whether the current character is known to have fallen
     */
    public void withdraw(boolean dead) {
        view = null;
        corpse=null;
        cancelWaiting();
        active = null;
        fallen = dead;
    }

    /** Switch automatic collection for this visit.
     * @return whether the living character can change the setting
     */
    public boolean toggleAutomatic(long generation,boolean room) {
        if (fallen || receipt != null) return refuse("Automatik derzeit gesperrt.");
        if (authoritativePreference)
            return choose(data("action","lootPreference","automatic",!automatic),generation,room);
        automatic = !automatic;
        notice = automatic ? "Automatische Abholung an." : "Automatische Abholung aus.";
        return true;
    }

    /** Retain only the read-only continuation for this visit.
     * @param lookup original receipt identity or null
     */
    public void recover(Struct lookup) {
        receipt = lookup;
        checks = 0;
        if (receipt != null) notice = "Abholbeleg wird geprüft.";
    }

    /** Invalidate an old life choice before applying any response from the previous release.
     * @param dead whether the new actor has fallen
     */
    public void state(boolean dead) {
        if (dead == fallen) return;
        view = null;
        corpse=null;
        cancelWaiting();
        fallen = dead;
    }

    /** @param selected freshly selected corpse @param generation current view release
     * @return whether the private corpse view may be opened */
    public boolean inspect(Actor selected,long generation) {
        if (fallen || mutating() || !connection.currentCorpse(stay,generation,selected))
            return refuse("Beute am Körper derzeit nicht verfügbar.");
        corpse=selected;
        clearLootRead();
        return true;
    }

    /** Return to uncollected personal claims even when the corpse has disappeared. */
    public boolean showPending() {
        if (corpse==null) return false;
        if (mutating()) return refuse("Bestätigung ausstehend. Auswahl erneut treffen.");
        corpse=null;
        clearLootRead();
        return true;
    }

    /** @return personally observed name shown for a current corpse browse, or empty otherwise */
    public String corpseName() { return corpse==null?"":corpse.name(); }

    /** Invalidate an in-flight pure read without releasing its connection slot. */
    private void clearLootRead() {
        view=null;
        freshLoot=false;
        polled=false;
        if (active!=null && read(active.action())) active=null;
    }

    /** Schedule one read or settle a lost reply using the original key, even with the tool closed.
     * @param now monotonic render time
     * @param generation current view release
     * @param visible whether this tool is visible
     * @param attached whether it has an open tab, even behind another tab
     * @param room whether a shared slot is available
     */
    public void poll(long now, long generation, boolean visible, boolean attached, boolean room) {
        if (corpse!=null && !connection.currentCorpse(stay,generation,corpse)) {
            corpse=null;
            clearLootRead();
        }
        if (!room || busy() || polled && now - next < 0) return;
        boolean localAutomatic=automatic && !authoritativePreference && attached && !fallen && corpse==null;
        if (!visible && !localAutomatic && receipt==null) return;
        next = now + INTERVAL;
        polled = true;
        Struct read=fallen?data("action","battle","reference","")
                :corpse==null?data("action","loot"):data("action","loot","reference",corpse.key());
        if (receipt==null && localAutomatic && freshLoot && view!=null
                && !rows(view,"items").isEmpty()) {
            freshLoot = false;
            if (!send(data("action","collect","item","all","request",UUID.randomUUID().toString()),generation)) {
                automatic = false;
                refuse("Automatische Abholung pausiert.");
            }
            return;
        }
        if (receipt != null) {
            if (checks >= RECEIPT_LIMIT) {
                automatic = false;
                notice = "Abholung unbestätigt. Inventar prüfen.";
                receipt = null;
                return;
            }
            checks++;
            read = receipt;
        }
        send(read, generation);
    }

    /** Accept a mutation only from the displayed release. If a refresh is pending, recheck after it.
     * @param body exact selected action
     * @param generation current view release
     * @param room whether an ordinary slot is available
     * @return whether the choice has been sent or retained for revalidation
     */
    public boolean choose(Struct body, long generation, boolean room) {
        if (receipt != null || waiting != null || busy() && (active == null || !read(active.action())))
            return refuse("Bestätigung ausstehend. Auswahl erneut treffen.");
        if (!allowed(body)) return refuse("Auswahl nicht gesendet. Angebot erneut prüfen.");
        if (!busy()) return room && send(body, generation) || refuse("Auswahl nicht gesendet. Anfragefenster voll.");
        waiting = body;
        notice = "Auswahl wird geprüft.";
        return true;
    }

    /** Keep a refusal in the same private tool.
     * @param message local explanation
     * @return false to indicate the action did not enter the queue
     */
    private boolean refuse(String message) {
        notice = message;
        return false;
    }

    /** Distinguish pure reads from explicit changes.
     * @param action wire action
     * @return whether an explicit action may wait for this read
     */
    private static boolean read(String action) { return action.equals("battle") || action.equals("loot"); }

    /** Verify that the exact original right is still advertised on this character's current page.
     * @param body queued or fresh selection
     * @return whether the action still applies
     */
    private boolean allowed(Struct body) {
        if (view == null) return false;
        return switch (text(body, "action")) {
            case "revive", "decline" -> fallen && rows(view, "offers").stream()
                    .anyMatch(offer -> text(offer, "key").equals(text(body, "choice"))
                            && (!"decline".equals(text(body, "action")) || flag(offer, "declinable")));
            case "collect" -> !fallen && attempt(body).equals(attempt(view)) && rows(view, "items").stream()
                    .anyMatch(item -> text(item, "key").equals(text(body, "item")) || "all".equals(text(body, "item")));
            case "filter" -> !fallen;
            case "lootPreference" -> !fallen && authoritativePreference;
            default -> false;
        };
    }

    /** Admit the exact request, retaining a pure lookup until collection is answered.
     * @param body owned action or status query
     * @param generation released visibility epoch
     * @return whether the socket accepted the request
     */
    private boolean send(Struct body, long generation) {
        var selected=corpse!=null && "loot".equals(text(body,"action"))?corpse:null;
        var order=new CombatOrder(body,stay,generation,selected);
        try {
            pending = connection.combat(order);
            if (pending == null) return false;
            active = order;
            if ("collect".equals(order.action())) {
                checks = 0;
                var lookup=data("action","claimReceipt","request",text(body,"request"),"item",text(body,"item"));
                receipt=attempt(body).isEmpty()?lookup:lookup.toBuilder().putFields("attempt",body.getFieldsOrThrow("attempt")).build();
            }
            if (!read(order.action())) notice = "Bestätigung ausstehend.";
            return true;
        } catch (IOException | IllegalArgumentException dropped) {
            return false;
        }
    }

    /** Consume at most one release and revalidate the waiting choice against the result.
     * @return false when the server withdraws the session
     */
    public boolean tick() {
        if (!busy() || !pending.isDone()) return true;
        var order = active;
        var completion = pending;
        pending = null;
        active = null;
        try {
            var answer = completion.join();
            if ("expired".equals(answer.operation()) || "Sitzung beendet.".equals(answer.message())) return false;
            if (order != null) accept(order, answer);
        } catch (CompletionException | IllegalArgumentException failed) {
            view = null;
            automatic = false;
            notice = "Antwort unbestätigt. Erneut prüfen.";
        }
        if (waiting != null) {
            var choice = waiting;
            waiting = null;
            if (order == null || !allowed(choice) || !send(choice, order.generation())) {
                notice = "Auswahl nicht gesendet. Angebot erneut prüfen.";
            }
        }
        return true;
    }

    /** Validate the private view and match any receipt to its original selector.
     * @param order previously admitted action
     * @param answer correlated reply
     * @throws IllegalArgumentException for an invalid response
     */
    private void accept(CombatOrder order, AccountPacket answer) {
        if ("error".equals(answer.operation())) {
            if (receipt != null) {
                automatic = false;
                notice = "Abholbeleg wird geprüft.";
                return;
            }
            if (order.selected()!=null) {
                corpse=null;
                clearLootRead();
            } else {
                view=null;
                freshLoot=false;
            }
            notice = switch (answer.message()) {
                case "Erst wiederbeleben", "Beute nicht verfügbar", "Angebot abgelaufen" -> answer.message()+".";
                default -> "Auswahl oder Abholung abgewiesen. Erneut prüfen.";
            };
            return;
        }
        if (!"belongings".equals(answer.operation()) || answer.special() == null)
            throw new IllegalArgumentException("Unvollständige Beuteantwort");
        if (!connection.currentObservation(stay, order.generation(), null)) {
            withdraw(fallen);
            return;
        }
        if (order.selected()!=null && !connection.currentCorpse(stay,order.generation(),order.selected())) {
            corpse=null;
            clearLootRead();
            return;
        }
        var body = answer.special();
        switch (order.action()) {
            case "battle", "revive", "decline" -> {
                if (!text(body, "reference").isEmpty() || !text(body, "target").isEmpty())
                    throw new IllegalArgumentException("Unpassende Kampfreferenz");
                keys(body, "offers", "label");
                for (var offer : rows(body, "offers")) flag(offer, "declinable");
                text(body, "status");
                if (!read(order.action())) confirmReturn(order, body);
                if (fallen) view = body;
            }
            default -> {
                var attempt=attempt(body);
                if (!attempt.isEmpty() && !ItemOrder.canonical(attempt))
                    throw new IllegalArgumentException("Ungültiger Beuteversuch");
                if (body.containsFields("automatic")) {
                    authoritativePreference=true;
                    automatic=flag(body,"automatic");
                }
                keys(body, "items", "name");
                for (var piece:rows(body,"items")) if (piece.containsFields("quest") && flag(piece,"quest")
                        && index(piece,"quantity")==0) throw new IllegalArgumentException("Ungültiger Questfund");
                keys(body, "active", "enemy");
                for (var trial : rows(body, "active")) flag(trial, "eligible");
                for (var entry : rows(body, "history")) {
                    if (!ItemOrder.canonical(text(entry, "attempt"))) throw new IllegalArgumentException("Ungültiger Versuch");
                    text(entry, "line");
                }
                long balance = Long.parseLong(text(body, "balance"));
                if (index(body, "minimum") > 6 || balance < 0
                        || !Long.toString(balance).equals(text(body, "balance"))) throw new IllegalArgumentException("Ungültige Beute");
                text(body, "level");
                if (receipt != null) {
                    for (String key : java.util.List.of("item", "request"))
                        if (!text(receipt, key).equals(text(body, key))) throw new IllegalArgumentException("Unpassender Abholbeleg");
                    if (!attempt(receipt).equals(attempt)) throw new IllegalArgumentException("Unpassender Abholbeleg");
                    boolean confirmed = flag(body, "confirmed");
                    if (confirmed) more = flag(body, "more");
                    if (!confirmed) automatic = false;
                    notice = confirmed ? "Abholung bestätigt." : "Kein Abholbeleg. Inventar prüfen.";
                    receipt = null;
                }
                if (rows(body,"items").isEmpty()) more = false;
                if (!fallen && (corpse!=null)==!attempt.isEmpty()) view=body;
                if (corpse!=null && attempt.isEmpty()) polled=false;
                freshLoot="loot".equals(order.action()) && attempt.isEmpty();
                if ("filter".equals(order.action())) notice = "Mindestqualität gespeichert.";
                if ("lootPreference".equals(order.action())) notice=automatic?"Automatische Abholung an.":"Automatische Abholung aus.";
            }
        }
    }

    /** @param body request or displayed private reward reply
     * @return exact attempt selector, or empty for the ordinary pending list */
    private static String attempt(Struct body) {
        return body.containsFields("attempt")?text(body,"attempt"):"";
    }

    /** Distinguish a confirmed return, a prior return and a successfully declined offer.
     * @param order exact original choice
     * @param body response with matched decision
     * @throws IllegalArgumentException if the reply does not confirm the requested choice
     */
    private void confirmReturn(CombatOrder order, Struct body) {
        if (!text(order.body(), "choice").equals(text(body,"choice")))
            throw new IllegalArgumentException("Unpassende Wiederkehr");
        String decision = text(body, "decision");
        if ("decline".equals(order.action()) && "declined".equals(decision)) notice = "Angebot abgelehnt.";
        else if ("revive".equals(order.action()) && "revived".equals(decision)) notice = "Wiederkehr bestätigt.";
        else if ("revive".equals(order.action()) && "already".equals(decision)) notice = "Wiederkehr bereits bestätigt.";
        else throw new IllegalArgumentException("Wahl unbestätigt");
    }

    /** Retain only immutable, distinct UUIDs from the current response.
     * @param body private reply
     * @param field field containing choice rows
     * @param label readable field on each row
     * @throws IllegalArgumentException if a private row is malformed
     */
    private static void keys(Struct body, String field, String label) {
        var keys = new HashSet<String>();
        for (var row : rows(body, field)) {
            String key = text(row, "key");
            if (!ItemOrder.canonical(key) || !keys.add(key)) throw new IllegalArgumentException("Ungültige Auswahl");
            text(row, label);
        }
    }

    /** Read a boolean without accepting absent or incorrectly typed fields.
     * @param body response
     * @param name required field
     * @return confirmed flag
     * @throws IllegalArgumentException when the flag is missing or not boolean
     */
    private static boolean flag(Struct body, String name) {
        var value = body.getFieldsMap().get(name);
        if (value == null || !value.hasBoolValue()) throw new IllegalArgumentException("Ungültiger Beleg");
        return value.getBoolValue();
    }

    /** Invalidate an unsent choice after a change of state. */
    private void cancelWaiting() {
        if (waiting == null) return;
        waiting = null;
        notice = "Auswahl nicht gesendet. Angebot erneut prüfen.";
    }
}
