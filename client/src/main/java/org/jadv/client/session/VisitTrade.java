package org.jadv.client.session;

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
import lombok.experimental.Accessors;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.connection.AccountConnection;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.protocol.model.ItemGrade;

import static org.jadv.protocol.extension.Wizard.*;

/** One bounded commerce slot, with explicit receipts and no automatic replay of approvals. */
@RequiredArgsConstructor(access = AccessLevel.PUBLIC)
@Accessors(fluent = true)
public final class VisitTrade {
    /** Minimum spacing between automatic exchange reads. */
    private static final long INTERVAL = Duration.ofMillis(750).toNanos();
    /** Safe rejection text that the server may supply to the player. */
    private static final Set<String> REFUSALS = Set.of("Zu wenig Kupfer", "Guthaben", "Vorschlag veraltet",
            "Ware nicht verfügbar", "Vorschau fehlt", "Handel gesperrt", "Handel unterbrochen", "Tausch nicht möglich",
            "Leerer Tausch", "Beim Dorfschmied außerhalb des Kampfes handeln",
            "Beim Dorfschmied außerhalb von Kampf und Tausch handeln", "Besitz gesperrt.", "Inventar ausgelastet.");
    /** Ordered account connection. */
    private final AccountConnection connection;
    /** Visit owning this client's forms. */
    private final long stay;
    /** Original result future, also counted while invalidated. */
    private CompletableFuture<AccountPacket> pending;
    /** Command awaiting the reply. */
    private Struct active;
    /** Permission generation at submission. */
    private long release;
    /** Position and stock counter at submission. */
    private long contact;
    /** Next poll, in monotonic nanoseconds. */
    private long next;
    /** Distinguish the first poll from any valid monotonic time. */
    private boolean polled;
    /** Released offers for the merchant at the last accepted contact. */
    private Struct menu;
    /** Monotonic time before a trade request left this client. */
    private long started;
    /** Maximum remaining life when the offers were sent, or zero when unrestricted. */
    private long menuLifetime;
    /** Time before requesting the current menu. */
    private long menuStarted;
    /** Maximum remaining life of the current proposal, or zero for an older reply. */
    private long quoteLifetime;
    /** Time before requesting the current proposal. */
    private long quoteStarted;
    /** Current explicitly priced cart. */
    private Struct quote;
    /** Position and private inventory counter belonging to the displayed cart. */
    private long pricedAt;
    /** Original personally recognised authored counter, absent for the legacy smith. */
    private Actor merchant;
    /** Last visible agreement and exact revision. */
    private Struct exchange;
    /** Exact appearance of the authorised trading partner. */
    private Actor partner;
    /** Cart commitment whose effect is still unknown. */
    private String cartKey = "";
    /** Exchange signature whose settlement is still unknown. */
    private String swapKey = "";
    /** Exact revision submitted for authorisation. */
    private int swapRevision;
    /** Whether the last submission needs reconciliation before editing. */
    private boolean swapChecking;
    /** Cart result, shown independently of subsequent views. */
    @Getter(AccessLevel.PUBLIC)
    private String marketStatus = "Beim Händler Angebote laden.";
    /** Feedback from an explicit exchange command. */
    @Getter(AccessLevel.PUBLIC)
    private String exchangeStatus = "";

    /** Private read-only recovery identifiers for one character.
     * @param cart original market proposal or empty
     * @param swap original exchange agreement or empty
     * @param revision exact original exchange revision or zero
     * @param checking whether the pending signature has not been reconciled
     */
    public record Receipts(String cart, String swap, int revision, boolean checking) {
        /** Unresolved identifier for either tool.
         * @return whether at least one original approval still needs a read
         */
        public boolean present() { return !cart.isEmpty() || !swap.isEmpty(); }
    }

    /** Retain the exact read identity even if a transport error has no reply.
     * @return lookup keys, excluding all drafts or eligible controls
     */
    public Receipts receipts() { return new Receipts(cartKey, swapKey, swapRevision, swapChecking); }

    /** Restore only same-character receipts, never executable choices.
     * @param keys prior unresolved approvals, or null
     */
    public void recover(Receipts keys) {
        if (keys == null) return;
        cartKey = keys.cart();
        swapKey = keys.swap();
        swapRevision = keys.revision();
        swapChecking = !swapKey.isEmpty();
        if (!cartKey.isEmpty()) marketStatus = "Buchung unklar. Beleg prüfen.";
        if (!swapKey.isEmpty()) exchangeStatus = "Tausch unklar. Beleg prüfen.";
    }

    /** Keep the slot occupied until the original request settles.
     * @return whether a request is outstanding
     */
    public boolean busy() { return pending != null; }

    /** A departure must allow a submitted commitment or agreement change to settle.
     * @return whether the current visit still owns a changing or uncertain operation
     */
    public boolean mutating() {
        return !cartKey.isEmpty() || swapChecking || active != null && switch (text(active, "mode")) {
            case "invite", "edit", "sign", "cancel", "confirm" -> true;
            default -> false;
        };
    }

    /** Distinguish active market commands from ordinary exchange polling.
     * @return whether the draft must wait for the pending response
     */
    public boolean cartBusy() { return active != null && "market".equals(text(active, "action")); }

    /** Drop stale controls on view repair without forgetting unresolved transactions. */
    public void withdraw() {
        menu = quote = exchange = null;
        partner = null;
        merchant = null;
        recover(receipts());
    }

    /** Hide menus as soon as the merchant context is superseded.
     * @return complete personal menu or null when invalid
     */
    public Struct menu() { return currentCart() && within(menuStarted, menuLifetime) ? menu : null; }

    /** Hide the priced cart immediately after a position or inventory update.
     * @return confirmed preview terms or null
     */
    public Struct quote() { return currentCart() && within(quoteStarted, quoteLifetime) ? quote : null; }

    /** Compare a relative lease against time before dispatch, conservatively including transit.
     * @param sent time before the request
     * @param lifetime remaining nanoseconds supplied by the server, or zero
     * @return whether the offer can still be presented
     */
    private static boolean within(long sent, long lifetime) {
        return lifetime == 0 || System.nanoTime() - sent < lifetime;
    }

    /** Read a relative lease while keeping older ordinary offers usable.
     * @param body merchant reply
     * @return relative lease in nanoseconds, or zero for an untimed legacy view
     */
    private static long lifetime(Struct body) {
        if (!body.containsFields("validFor")) return 0;
        int valid = index(body, "validFor");
        if (valid < 1) throw new IllegalArgumentException("Handelsfrist fehlt");
        return Duration.ofMillis(valid).toNanos();
    }

    /** Compare immediately against the receiver, including intervening move-and-return.
     * @return whether the old merchant projection still applies
     */
    private boolean currentCart() {
        return pricedAt == connection.itemChanges() && connection.currentObservation(stay, release, merchant);
    }

    /** Hide live exchange terms when the original personal sighting is withdrawn.
     * @return visible terms or a completed private receipt, null during loss
     */
    public Struct exchange() {
        return connection.currentObservation(stay, release, partner) ? exchange : null;
    }

    /** Invalidate a local quotation on the first cart edit without issuing an order. */
    public void editCart() {
        quote = null;
        marketStatus = "Warenkorb erneut prüfen.";
    }

    /** Read a current agreement only while its tool is open. Do not accumulate missed reads.
     * @param now monotonic display time
     * @param world current rendered release
     * @param generation current view permissions
     * @param changes position and inventory counter for the displayed release
     */
    public void poll(long now, Play world, long generation, long changes) {
        if (busy() || polled && now - next < 0) return;
        polled = true;
        next = now + INTERVAL;
        send(data("action", "exchange", "mode", "view"), world, generation, changes);
    }

    /** Submit one exact command in the observed visit. Changes never rebase an earlier approval.
     * @param command exact menu, preview, confirm, invite, edit, sign, cancel or receipt
     * @param world current rendered release
     * @param generation current view permissions
     * @param changes position and inventory counter for the displayed release
     * @return whether a correlated request was accepted
     */
    public boolean send(Struct command, Play world, long generation, long changes) {
        if (busy()) return false;
        String action = text(command, "action");
        String mode = text(command, "mode");
        boolean market=action.equals("market");
        Actor counter=null;
        if (market && !mode.equals("receipt")) {
            String reference=mode.equals("menu") && command.containsFields("reference")?text(command,"reference")
                    :merchant==null?"":Long.toString(merchant.reference());
            if (command.containsFields("reference") && (mode.equals("confirm")
                    || !reference.equals(text(command,"reference")))) return false;
            if (!reference.isEmpty()) {
                counter=AccountConnection.service(world,reference,Actor.ServiceRole.MERCHANT);
                if (counter==null || !connection.currentObservation(stay,generation,counter)) return false;
                if (!mode.equals("confirm")) command=command.toBuilder()
                        .putAllFields(data("reference",reference).getFieldsMap()).build();
            } else if (AccountConnection.smith(world)==null) return false;
        }
        if (!(market ? permitsCart(command) : permitsExchange(command))) return false;
        try {
            started = System.nanoTime();
            var result = connection.belongings(command, stay, generation, changes, world.inventoryRevision());
            if (result == null) return false;
            active = command;
            pending = result;
            release = generation;
            contact = changes;
            if (market) {
                if (mode.equals("menu")) {
                    menu = null;
                    merchant = counter;
                }
                if (mode.equals("confirm")) cartKey = text(command, "key");
                quote = null;
                marketStatus = mode.equals("confirm") ? "Warte auf Buchungsbeleg …" : "Handel wird geprüft …";
            } else {
                if (mode.equals("sign")) {
                    swapKey = text(command, "key");
                    swapRevision = index(command, "revision");
                    swapChecking = true;
                }
                if (!mode.equals("view")) exchangeStatus = "Tausch wird geprüft …";
            }
            return true;
        } catch (IOException unavailable) {
            connection.close();
            return false;
        }
    }

    /** Enforce the merchant context and distinguish a proposal from a receipt lookup.
     * @param command exact local intent
     * @return whether the command may be sent
     */
    private boolean permitsCart(Struct command) {
        String mode = text(command, "mode");
        if (mode.equals("receipt")) return !cartKey.isEmpty() && cartKey.equals(text(command, "key"));
        if (!cartKey.isEmpty()) return false;
        return switch (mode) {
            case "menu" -> true;
            case "preview" -> menu() != null;
            case "confirm" -> quote() != null && text(quote, "key").equals(text(command, "key"));
            default -> false;
        };
    }

    /** Require the exact currently displayed agreement or original receipt key.
     * @param command local request
     * @return whether its operation and visible version are consistent
     */
    private boolean permitsExchange(Struct command) {
        String mode = text(command, "mode");
        return switch (mode) {
            case "view" -> true;
            case "receipt" -> !swapKey.isEmpty() && swapKey.equals(text(command, "key"))
                    && swapRevision == index(command, "revision");
            case "invite" -> swapKey.isEmpty() && (exchange() == null || partner == null);
            case "edit", "sign", "cancel" -> (!swapChecking || mode.equals("cancel")) && exchange() != null
                    && partner != null && text(exchange, "key").equals(text(command, "key"))
                    && index(exchange, "revision") == index(command, "revision");
            default -> false;
        };
    }

    /** Consume the correlated result on the game thread.
     * @param generation current permission generation
     * @param world projected personal view for checking the partner
     * @return false on a terminal account rejection
     */
    public boolean tick(long generation, Play world) {
        if (!busy() || !pending.isDone()) return true;
        var completed = pending;
        var command = active;
        pending = null;
        active = null;
        try {
            var answer = completed.join();
            if ("expired".equals(answer.operation()) || "Sitzung beendet.".equals(answer.message())) return false;
            if (!"belongings".equals(answer.operation()) || answer.special() == null)
                refused(command, answer.message() != null && REFUSALS.contains(answer.message()) ? answer.message() : "");
            else if ("market".equals(text(command, "action"))) acceptCart(command, answer.special(), generation);
            else acceptExchange(command, answer.special(), generation == release ? world : null);
        } catch (IllegalArgumentException | CompletionException unavailable) {
            refused(command, "");
        }
        return true;
    }

    /** Refuse stale or malformed replies without exposing transport errors or retrying purchases.
     * @param command original request
     * @param reason allowlisted server feedback or empty
     */
    private void refused(Struct command, String reason) {
        if ("market".equals(text(command, "action"))) {
            quote = null;
            if (!cartKey.isEmpty()) marketStatus = "Buchung unklar. Beleg prüfen.";
            else marketStatus = reason.isEmpty() ? "Handel nicht bestätigt. Angebote prüfen." : reason;
        } else {
            exchange = null;
            partner = null;
            if (!swapKey.isEmpty()) {
                swapChecking = true;
                exchangeStatus = "Tausch unklar. Beleg prüfen.";
            } else if (!text(command, "mode").equals("view") || exchangeStatus.isEmpty())
                exchangeStatus = reason.isEmpty() ? "Tausch nicht verfügbar. Nähe und Freigabe prüfen." : reason;
        }
    }

    /** Decode merchant states with a fresh view for terms and independent authority for a receipt.
     * @param command original action
     * @param body corresponding reply
     * @param generation current permission generation
     * @throws IllegalArgumentException on contradictory reply fields
     */
    private void acceptCart(Struct command, Struct body, long generation) {
        String mode = text(command, "mode");
        String state = text(body, "state");
        String message = text(body, "message");
        switch (state) {
            case "menu" -> {
                if (!mode.equals("menu")) throw new IllegalArgumentException("Unpassende Antwort");
                items(body, "offers");
                for (var offer:rows(body,"offers")) validateComparison(offer);
                if (generation == release && connection.itemChanges() == contact
                        && connection.currentObservation(stay,generation,merchant)) {
                    menuLifetime = lifetime(body);
                    if (menuLifetime == 0 && rows(body, "offers").stream()
                            .anyMatch(row -> text(row, "id").startsWith("back/")))
                        throw new IllegalArgumentException("Rückkauffrist fehlt");
                    menuStarted = started;
                    menu = body;
                    pricedAt = contact;
                    marketStatus = "";
                } else marketStatus = "Ansicht geändert. Angebote erneut laden.";
            }
            case "preview" -> {
                String key = text(body, "key");
                if ((!mode.equals("preview") && !mode.equals("confirm")) || !ItemOrder.canonical(key)
                        || mode.equals("confirm") && (key.equals(text(command, "key"))
                        || !text(command, "key").equals(text(body, "replaces"))))
                    throw new IllegalArgumentException("Unpassende Vorschau");
                long lifetime = lifetime(body);
                cartKey = "";
                if (generation == release && connection.itemChanges() == contact
                        && connection.currentObservation(stay,generation,merchant)) {
                    quoteLifetime = lifetime;
                    quoteStarted = started;
                    quote = body;
                    pricedAt = contact;
                    marketStatus = "Warenkorb erneut prüfen.";
                } else marketStatus = "Ansicht geändert. Warenkorb erneut prüfen.";
            }
            case "paid", "absent" -> {
                if ((!mode.equals("receipt") && !(state.equals("paid") && mode.equals("confirm")))
                        || !cartKey.equals(text(body, "key")))
                    throw new IllegalArgumentException("Unpassender Handelsbeleg");
                cartKey = "";
                menu = quote = null;
                marketStatus = message;
            }
            default -> throw new IllegalArgumentException("Unbekannter Handelszustand");
        }
    }

    /** @param offer exact released good @throws IllegalArgumentException on contradictory comparison terms */
    private static void validateComparison(Struct offer) {
        boolean graded=offer.containsFields("itemLevel") || offer.containsFields("minimumLevel");
        if (graded && (index(offer,"itemLevel")<1 || index(offer,"minimumLevel")<1))
            throw new IllegalArgumentException("Ungültige Stufenangabe");
        if (!graded && !offer.containsFields("usable")) return;
        var usable=offer.getFieldsMap().get("usable");
        if (usable==null || !usable.hasBoolValue()) throw new IllegalArgumentException("Ungültige Eignung");
        if (!usable.getBoolValue()) {
            if (text(offer,"reason").isBlank() || offer.containsFields("improvement"))
                throw new IllegalArgumentException("Ungültiger Eignungsgrund");
        } else if (graded) {
            double change=number(offer,"improvement");
            if (change!=-1 && change!=0 && change!=1) throw new IllegalArgumentException("Ungültiger Vergleich");
        } else if (offer.containsFields("improvement")) throw new IllegalArgumentException("Vergleich ohne Ausrüstung");
    }

    /** Verify shared identity and exact agreement version before exposing current terms.
     * @param command original action
     * @param body corresponding exchange reply
     * @param world fresh personal projection, absent when invalidated
     * @throws IllegalArgumentException on contradictory reply fields
     */
    private void acceptExchange(Struct command, Struct body, Play world) {
        String mode = text(command, "mode");
        String key = text(body, "key");
        int revision = index(body, "revision");
        String message = text(body, "message");
        items(body, "items");
        if (body.containsFields("terms")) {
            var terms = rows(body, "terms");
            if (key.isEmpty() || terms.size() < 2 || terms.size() > 26)
                throw new IllegalArgumentException("Ungültige Tauschbedingungen");
            for (var term : terms) {
                if (text(term, "label").isBlank()) throw new IllegalArgumentException("Leere Tauschbedingung");
                grade(term);
            }
        }
        if (key.isEmpty()) {
            if (revision != 0) throw new IllegalArgumentException("Unpassende Tauschrevision");
            if (body.containsFields("receipt")) {
                if (!(mode.equals("sign") || mode.equals("cancel") || mode.equals("receipt") || mode.equals("edit"))
                        || !text(command, "key").equals(text(body, "receipt"))
                        || index(command, "revision") != index(body, "receiptRevision"))
                    throw new IllegalArgumentException("Unpassender Tauschbeleg");
                String result = text(body, "result");
                if (!Set.of("paid", "absent", "pending", "unsigned", "revised").contains(result))
                    throw new IllegalArgumentException("Unbekannter Tauschzustand");
                if (swapKey.equals(text(body, "receipt")) && swapRevision == index(body, "receiptRevision")) {
                    if (result.equals("pending")) swapChecking = false;
                    else clearSignature();
                }
                exchangeStatus = message;
            } else if (!mode.equals("view")) throw new IllegalArgumentException("Tauschbeleg fehlt");
            else if (!swapKey.isEmpty()) swapChecking = true;
            exchange = body;
            partner = null;
            return;
        }
        if (!ItemOrder.canonical(key) || revision <= 0 || mode.equals("cancel") || mode.equals("receipt"))
            throw new IllegalArgumentException("Unpassende Tauschantwort");
        if (mode.equals("edit") || mode.equals("sign")) {
            int expected = index(command, "revision") + (mode.equals("edit") ? 1 : 0);
            if (!text(command, "key").equals(key) || revision != expected)
                throw new IllegalArgumentException("Unpassende Tauschrevision");
        }
        if (!body.containsFields("signed") || !body.getFieldsOrThrow("signed").hasBoolValue())
            throw new IllegalArgumentException("Tauschzustimmung fehlt");
        boolean signed = body.getFieldsOrThrow("signed").getBoolValue();
        if (mode.equals("sign") && !signed) throw new IllegalArgumentException("Tauschzustimmung unbestätigt");
        var observed = partner(world, text(body, "peer"));
        if (!swapKey.isEmpty()) {
            if (observed != null && swapKey.equals(key)) {
                if (swapRevision != revision || !signed) clearSignature();
                else swapChecking = false;
            } else swapChecking = true;
        }
        exchange = observed == null ? null : body;
        partner = observed;
        if (!mode.equals("view")) exchangeStatus = "";
    }

    /** Forget a signature after an exact terminal outcome or a verified revision change. */
    private void clearSignature() {
        swapKey = "";
        swapRevision = 0;
        swapChecking = false;
    }

    /** Resolve exactly one associated live player from this release.
     * @param world current release
     * @param name verified participant name
     * @return independently visible player or null
     */
    private static Actor partner(Play world, String name) {
        if (world == null || name.isBlank()) return null;
        Actor match = null;
        for (Actor actor : world.frame().actors()) {
            if (actor.observation()==0 || actor.reference()<=0 || actor.attitude()!=0 || actor.animal()!=null
                    || actor.inspection()!=null || actor.returning() || !name.equals(actor.name())) continue;
            if (match != null) return null;
            match = actor;
        }
        return match;
    }

    /** Validate item keys once for both the merchant and player projection.
     * @param body whole private release
     * @param field offers or eligible personal pieces
     * @throws IllegalArgumentException on a duplicate or incomplete row
     */
    private static void items(Struct body, String field) {
        var ids = new HashSet<String>();
        for (Struct row : rows(body, field)) {
            String id = text(row, "id");
            if (id.isBlank() || !ids.add(id) || text(row, "label").isBlank())
                throw new IllegalArgumentException("Ungültiges Handelsangebot");
            grade(row);
        }
    }

    /** Read optional grade metadata attached to an already authorised trade row.
     * @param row current offer, selection or term
     * @return confirmed grade or null for a legacy row
     * @throws IllegalArgumentException on an invalid number
     */
    public static ItemGrade grade(Struct row) {
        if (!row.containsFields("grade")) return null;
        var grade = ItemGrade.listed(Wizard.index(row, "grade"));
        if (grade == null) throw new IllegalArgumentException("Ungültige Gegenstandsstufe");
        return grade;
    }
}
