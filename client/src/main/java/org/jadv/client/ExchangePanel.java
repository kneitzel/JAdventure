package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import static org.jadv.protocol.Wizard.*;

/** Two-party exchange form. Select pieces by identity and sign exactly the released terms. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ExchangePanel extends TradeForm {
    /** Commands and views owned by the active play session. */
    private final AccountSession session;
    /** Full public character name. */
    private final EntryField name = new EntryField(false, 128);
    /** Decimal copper, within a nonnegative Java long. */
    private final EntryField copper = new EntryField(false, 19);
    /** Whole amount of the selected stack. */
    private final EntryField count = new EntryField(false, 10);
    /** Current verified agreement, or last personal receipt. */
    private Struct state;
    /** Piece explicitly chosen, empty for an explicit no-item offer. */
    private String item;
    /** Refuse silently empty offers after withdrawal of the selected item. */
    private boolean lost;
    /** Local feedback for a refused or malformed form submission. */
    private String warning = "";

    /** Drop draft choices and all past personal rows on view withdrawal. */
    void withdraw() {
        state = null;
        resetDraft();
        name.value("");
        warning = "";
        show(List.of());
    }

    /** Refresh while the player can see the exchange tool.
     * @param now monotonic display time
     */
    void poll(long now) { session.pollExchange(now); }

    /** Keep drafts only while the same agreement and eligible item remain available.
     * @return whether the panel needs to be drawn
     */
    boolean update() {
        var current = session.exchange();
        if (current != state) {
            if (current == null || state == null || !text(current, "key").equals(text(state, "key"))) resetDraft();
            if (item != null && !item.isEmpty() && !contains(current, item)) {
                item = null;
                lost = true;
            }
            state = current;
        }
        var view = new ArrayList<Row>();
        String feedback = session.exchangeStatus();
        if (!feedback.isEmpty()) view.add(detail(feedback));
        if (!warning.isEmpty()) view.add(detail(warning));
        var receipts = session.tradeReceipts();
        if (!receipts.swap().isEmpty())
            view.add(button("Tauschbeleg prüfen", "receipt", receipts.swap() + "/" + receipts.revision()));
        if (state == null || text(state, "key").isEmpty()) {
            view.add(detail(state == null ? "Tausch in der Nähe einer anderen Figur." : text(state, "message")));
            if (!receipts.checking()) {
                view.add(editor("Vollständiger Figurenname", "name", name));
                view.add(button("Einladen", "invite", ""));
            }
            return show(view);
        }
        String id = text(state, "key") + "/" + index(state, "revision");
        if (state.containsFields("terms")) {
            view.add(detail("Revision " + index(state, "revision")));
            for (var row : rows(state, "terms")) view.add(detail(text(row, "label"), grade(row)));
        } else view.add(detail(text(state, "message")));
        if (index(state, "revision") >= 2 && !receipts.checking() && !state.getFieldsOrThrow("signed").getBoolValue())
            view.add(button("Angezeigte Revision bestätigen", "sign", id));
        view.add(button("Tausch abbrechen", "cancel", id));
        if (!receipts.checking()) {
            if (lost) view.add(detail("Stück neu wählen oder ohne Stück anbieten."));
            if (item != null) {
                if (!item.isEmpty()) view.add(editor("Menge", "count", count));
                view.add(editor("Kupfer", "copper", copper));
                view.add(button("Mein Angebot ersetzen", "edit", id));
            }
            view.add(button("Ohne Stück anbieten", "empty", id));
            for (var row : rows(state, "items")) {
                String key = text(row, "id");
                view.add(button((key.equals(item) ? "✓ " : "") + text(row, "label"), "item", id + "/" + key, grade(row)));
            }
        }
        return show(view);
    }

    /** Reset unpublished contents when a different agreement is shown.
     * Empty offers require a deliberate selection even after an unrelated poll.
     */
    private void resetDraft() {
        lost = false;
        item = null;
        count.value("1");
        copper.value("0");
    }

    /** Check whether the released eligible items still include the exact piece.
     * @param body current personal rows, null during view loss
     * @param id draft piece ID
     * @return whether this piece remains eligible
     */
    private static boolean contains(Struct body, String id) {
        return body != null && rows(body, "items").stream().anyMatch(row -> id.equals(text(row, "id")));
    }

    /** Validate and submit visible controls, never retargeting a changed agreement.
     * @param control current action identity
     */
    @Override void activate(Control control) {
        warning = "";
        switch (control.action()) {
            case "receipt" -> {
                var receipt = session.tradeReceipts();
                if (control.key().equals(receipt.swap() + "/" + receipt.revision()))
                    submit(data("action", "exchange", "mode", "receipt", "key", receipt.swap(),
                            "revision", receipt.revision()));
            }
            case "invite" -> invite();
            default -> {
                if (state != null && !text(state, "key").isEmpty()) {
                    String version = text(state, "key") + "/" + index(state, "revision");
                    if (control.action().equals("item") && control.key().startsWith(version + "/")) {
                        String id = control.key().substring(version.length() + 1);
                        if (contains(state, id)) {
                            item = id;
                            lost = false;
                            count.value("1");
                        }
                    } else if (control.key().equals(version)) {
                        if (control.action().equals("empty")) {
                            item = "";
                            lost = false;
                        } else agreement(control.action());
                    }
                }
            }
        }
        update();
    }

    /** Require an explicit full name for the server's mutual visibility check. */
    private void invite() {
        if (name.rejected() || name.value().isBlank()) warning = "Vollständigen Figurennamen eingeben.";
        else submit(data("action", "exchange", "mode", "invite", "name", name.value().strip()));
    }

    /** Use the exact version whose terms were shown in both tools.
     * @param mode edit, sign or cancel
     */
    private void agreement(String mode) {
        String key = text(state, "key");
        int revision = index(state, "revision");
        if (!mode.equals("edit")) {
            submit(data("action", "exchange", "mode", mode, "key", key, "revision", revision));
            return;
        }
        try {
            String coins = copper.value();
            long amount = Long.parseLong(coins);
            int units = item == null || item.isEmpty() ? 0 : Integer.parseInt(count.value());
            if (copper.rejected() || item == null || amount < 0
                    || !item.isEmpty() && (count.rejected() || units <= 0 || !contains(state, item)))
                throw new IllegalArgumentException("Tauschangebot");
            var pieces = item.isEmpty() ? List.of() : List.of(data("id", item, "count", units));
            submit(data("action", "exchange", "mode", "edit", "key", key, "revision", revision,
                    "copper", Long.toString(amount), "pieces", pieces));
        } catch (IllegalArgumentException invalid) {
            warning = "Menge, Kupfer und gewähltes Stück prüfen.";
        }
    }

    /** Give immediate feedback for an unavailable session or a changed agreement.
     * @param intent detached exact request
     */
    private void submit(Struct intent) {
        if (!session.trade(intent)) warning = "Tausch beschäftigt oder Ansicht geändert. Freigabe erneut prüfen.";
    }
}
