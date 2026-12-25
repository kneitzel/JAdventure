package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import org.jadv.protocol.AccountPacket;

import static org.jadv.protocol.Wizard.*;

/** Explicit private cart. Editing never confirms an older proposal. */
final class MarketTools {
    /** Server transport. */
    Consumer<Struct> channel;
    /** Eligible positions. */
    private List<Struct> rows=List.of();
    /** Unsubmitted choices. */
    private final List<Struct> cart=new ArrayList<>();
    /** One outstanding transaction. */
    private boolean waiting;
    /** Current opaque key. */
    private String key="";
    /** Uncertain booking, retained only for a receipt lookup. */
    private final BookingChecks checks;
    /** Query the ledger without repeating a purchase. */
    private final Button receipt=new Button("Buchung prüfen");
    /** Final approval. */
    private final Button confirm=new Button("Verbindlich buchen");
    /** Public product labels and personal sale offers. */
    private final ListView<String> choices=new ListView<>();
    /** Pending selections. */
    private final ListView<String> basket=new ListView<>();
    /** Amount for next line. */
    private final TextField count=new TextField("1");
    /** Price, balance or error. */
    private final Label status=new Label("Beim Dorfschmied Angebote laden.");

    /** @param workspace personal dock
     * @param checks character-owned receipt queries */
    MarketTools(GameWorkspace workspace,BookingChecks checks) {
        this.checks=checks;
        var menu=new Button("Angebote laden und leeren");
        var add=new Button("Hinzufügen");
        var preview=new Button("Warenkorb prüfen");
        menu.setId("marketOpen");
        add.setId("marketAdd");
        choices.setId("marketOffers");
        preview.setId("marketCheck");
        confirm.setId("marketPay");
        receipt.setId("marketReceipt");
        receipt.setDisable(checks.cart==null);
        receipt.setOnAction(e->send(checks.cart));
        if (checks.cart!=null) status.setText("Buchung unklar. Bitte Beleg prüfen.");
        status.setId("marketState");
        status.setWrapText(true);
        status.setMaxWidth(320);
        choices.setPrefHeight(170);
        basket.setPrefHeight(100);
        confirm.setDisable(true);
        menu.setOnAction(e->{ if (!waiting && checks.cart==null) { clear(); send(data("action","market","mode","menu")); } });
        add.setOnAction(e->{
            int i=choices.getSelectionModel().getSelectedIndex();
            if (waiting || checks.cart!=null || i<0 || i>=rows.size()) return;
            try {
                int n=Integer.parseInt(count.getText());
                String id=text(rows.get(i),"id");
                if (n<1 || cart.size()>=32 || cart.stream().anyMatch(a->text(a,"id").equals(id)))
                    throw new IllegalArgumentException();
                cart.add(data("id",id,"count",n));
                basket.getItems().add(n+" × "+text(rows.get(i),"label"));
                key="";
                confirm.setDisable(true);
                status.setText("Bitte prüfen");
            } catch (IllegalArgumentException issue) { status.setText("Menge oder doppelte Zeile prüfen"); }
        });
        preview.setOnAction(e->{ if (!cart.isEmpty()) send(data("action","market","mode","preview","cart",cart)); });
        confirm.setOnAction(e->send(data("action","market","mode","confirm","key",key)));
        workspace.tool("market","Handel",new ScrollPane(new VBox(6,menu,choices,new Label("Menge"),count,add,
                basket,preview,status,confirm,receipt)),"right",false);
    }

    /** Discard all stale product references. */
    private void clear() {
        key="";
        cart.clear();
        choices.getItems().clear();
        basket.getItems().clear();
        confirm.setDisable(true);
    }

    /** @param request private intent */
    private void send(Struct request) {
        if (waiting || channel==null) return;
        String mode=text(request,"mode");
        if (checks.cart!=null && !mode.equals("receipt")) return;
        checks.track(request);
        key="";
        receipt.setDisable(true);
        waiting=true;
        confirm.setDisable(true);
        channel.accept(request);
    }

    /** @param reply one verified response or failure */
    void answer(AccountPacket reply) {
        waiting=false;
        if (reply==null || reply.special()==null) {
            status.setText("Nicht bestätigt. Nähe, Vorrat und Geld prüfen.");
            if (checks.cart!=null) {
                status.setText("Buchung unklar. Bitte Beleg prüfen.");
                receipt.setDisable(false);
            }
            return;
        }
        checks.cart=null;
        var body=reply.special();
        status.setText(text(body,"message"));
        switch (text(body,"state")) {
            case "menu" -> {
                rows=rows(body,"offers");
                choices.getItems().setAll(rows.stream().map(r->text(r,"label")).toList());
                choices.getSelectionModel().selectFirst();
            }
            case "preview" -> { key=text(body,"key"); confirm.setDisable(false); }
            default -> clear();
        }
    }
}
