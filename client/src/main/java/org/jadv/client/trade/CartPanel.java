package org.jadv.client.trade;

import org.jadv.client.workspace.tools.ScrollableToolForm;
import com.google.protobuf.Struct;
import java.awt.Color;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jadv.client.inventory.ItemComparisonView;
import org.jadv.client.session.facade.AccountSession;
import org.jadv.client.workspace.tools.EntryField;
import org.jadv.protocol.model.ItemGrade;

import static org.jadv.client.session.VisitTrade.grade;
import static org.jadv.protocol.extension.Wizard.*;

/** Merchant cart for one visit. Only the server prices or confirms any line. */
@RequiredArgsConstructor(access = AccessLevel.PUBLIC)
public final class CartPanel extends ScrollableToolForm {
    /** Personal improvement and warning colours, independent of item rarity. */
    private static final Color BETTER=new Color(0x82e0a1), WARNING=new Color(0xff8383);
    /** Ordered visit commands and current prices. */
    private final AccountSession session;
    /** Whole number for the next exact line. */
    private final EntryField quantity = new EntryField(false, 10);
    /** Draft selections in the player's order. */
    private final LinkedHashMap<String, Line> draft = new LinkedHashMap<>();
    /** Current selected offer key, never a row index. */
    private String selected = "";
    /** Most recent list released by the merchant. */
    private Struct menu;
    /** Validation feedback for the local quantity or contact. */
    private String warning = "";

    /** One detached cart row in selection order.
     * @param detail merchant label with named item and price
     * @param count positive quantity
     * @param grade optional released base grade
     */
    private record Line(String detail, int count, ItemGrade grade) {}

    /** Discard unpublished intent after permission loss or while in a different visit. */
    public void withdraw() {
        menu = null;
        selected = "";
        draft.clear();
        warning = "";
        show(java.util.List.of());
    }

    /** Draw controls only for the current counter and expose unknown payment independently.
     * @return whether the presentation changed
     */
    public boolean update() {
        var current = session.merchant();
        if (menu != current) {
            menu = current;
            selected = "";
            draft.clear();
            warning = "";
        }
        var view = new ArrayList<Row>();
        String feedback = session.marketStatus();
        if (session.cartQuote() == null && !feedback.isEmpty()) view.add(detail(feedback));
        if (!warning.isEmpty()) view.add(detail(warning));
        var receipts = session.tradeReceipts();
        if (!receipts.cart().isEmpty()) {
            view.add(button("Buchung prüfen", "receipt", receipts.cart()));
            return show(view);
        }
        view.add(button("Angebote laden und leeren", "menu", ""));
        if (menu == null) return show(view);
        view.add(detail(text(menu, "message")));
        var quote = session.cartQuote();
        if (quote != null) {
            view.add(detail(text(quote, "message")));
            view.add(button("Verbindlich buchen", "confirm", text(quote, "key")));
        } else if (!draft.isEmpty()) {
            view.add(button("Warenkorb prüfen", "preview", ""));
        }
        for (var entry : draft.entrySet()) {
            var line = entry.getValue();
            view.add(button("Entfernen · " + line.count() + " × " + line.detail(), "remove", entry.getKey(), line.grade()));
        }
        var selection = offer(selected);
        if (selection != null) {
            view.add(detail("Auswahl · " + text(selection, "label"), grade(selection)));
            var status=suitability(selection);
            if (status!=null) view.add(status);
            var comparison=ItemComparisonView.read(selection);
            if (comparison!=null) comparison.details().forEach(line->view.add(notice(line.label(),line.ink())));
            if (!selected.startsWith("back/")) view.add(editor("Menge", "quantity", quantity));
            view.add(button("Hinzufügen", "add", selected));
        }
        for (var offer : rows(menu, "offers")) {
            String id = text(offer, "id");
            if (draft.containsKey(id)) continue;
            view.add(button(text(offer,"label"),"select",id,grade(offer)));
            if (!id.equals(selected)) {
                var status=suitability(offer);
                if (status!=null) view.add(status);
            }
        }
        return show(view);
    }

    /** @param offer current personal merchant row @return its independent suitability line, if supplied */
    public static Row suitability(Struct offer) {
        var comparison=ItemComparisonView.read(offer);
        if (comparison!=null) return notice(comparison.summary().label(),comparison.summary().ink());
        if (!offer.containsFields("usable")) return null;
        String scope=offer.containsFields("itemLevel")?"Itemlevel "+index(offer,"itemLevel")
                +" · Mindeststufe "+index(offer,"minimumLevel"):"";
        if (!offer.getFieldsOrThrow("usable").getBoolValue()) {
            String reason=text(offer,"reason");
            return notice(scope.isEmpty()?reason:scope+" · "+reason,WARNING);
        }
        if (!offer.containsFields("improvement")) return scope.isEmpty()?null:detail(scope);
        return switch ((int)number(offer,"improvement")) {
            case 1 -> notice("+  "+scope,BETTER);
            case -1 -> notice("−  "+scope,WARNING);
            default -> detail(scope);
        };
    }

    /** Resolve the exact counter row visible in the menu.
     * @param id purchased type, sold item or personal buyback right
     * @return row or null after loss of the offer
     */
    private Struct offer(String id) {
        if (menu == null || id.isEmpty()) return null;
        return rows(menu, "offers").stream().filter(row -> id.equals(text(row, "id"))).findFirst().orElse(null);
    }

    /** Keep draft edits local. Confirm and receipt buttons carry their original UUID.
     * @param control exact visible choice
     */
    @Override protected void activate(Control control) {
        warning = "";
        if (session.cartBusy()) {
            warning = "Warte auf die Antwort zum Warenkorb.";
            update();
            return;
        }
        String id = control.key();
        switch (control.action()) {
            case "select" -> {
                if (offer(id) != null) {
                    selected = id;
                    quantity.value("1");
                }
            }
            case "add" -> add(id);
            case "remove" -> {
                if (draft.remove(id) != null) session.editCart();
            }
            case "menu" -> submit(data("action", "market", "mode", "menu"));
            case "preview" -> {
                if (!draft.isEmpty()) submit(data("action", "market", "mode", "preview", "cart",
                        draft.entrySet().stream().map(line -> data("id", line.getKey(),
                                "count", line.getValue().count())).toList()));
            }
            case "confirm", "receipt" -> submit(data("action", "market", "mode", control.action(), "key", id));
            default -> { }
        }
        update();
    }

    /** Add one unambiguous line. A buyback row always represents its full sold remainder.
     * @param id exact offer key
     */
    private void add(String id) {
        try {
            int count = id.startsWith("back/") ? 1 : Integer.parseInt(quantity.value());
            var offer = offer(id);
            if (offer == null || count < 1 || draft.size() >= 32 || draft.containsKey(id)
                    || !id.startsWith("back/") && quantity.rejected()) throw new IllegalArgumentException("Menge");
            draft.put(id, new Line(text(offer, "label"), count, grade(offer)));
            selected = "";
            session.editCart();
        } catch (IllegalArgumentException invalid) {
            warning = "Positive Menge und freie Warenkorbzeile prüfen.";
        }
    }

    /** Give immediate feedback if the exact command cannot be admitted.
     * @param intent detached request
     */
    private void submit(Struct intent) {
        if (!session.trade(intent)) warning = "Handel beschäftigt oder Ansicht geändert. Nähe und Freigabe prüfen.";
    }
}
