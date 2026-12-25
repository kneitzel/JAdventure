package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.List;
import java.util.function.Consumer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.jadv.protocol.AccountPacket;

import static org.jadv.protocol.Wizard.*;

/** Only server-confirmed terms can be signed. An empty side is an explicit gift. */
final class TradeTools {
    /** Server transport. */
    Consumer<Struct> channel;
    /** Complete visible terms. */
    private final Label status=new Label();
    /** Previous item disappeared and an empty offer needs explicit consent. */
    private boolean lost;
    /** Ignore transient JavaFX selections while replacing rows. */
    private boolean refreshing;
    /** Replacing the terms requires an explicit selection after a refresh loses the old one. */
    private final Button edit=new Button("Mein Angebot ersetzen");
    /** Full recipient name. */
    private final TextField name=new TextField();
    /** Decimal copper. */
    private final TextField coins=new TextField("0");
    /** Individual amount. */
    private final TextField quantity=new TextField("1");
    /** Own eligible pieces only. */
    private final ListView<String> goods=new ListView<>();
    /** Sign exactly the rendered revision. */
    private final Button sign=new Button("Angezeigte Revision bestätigen");
    /** Current rows. */
    private List<Struct> pieces=List.of();
    /** Exchange identity. */
    private String key="";
    /** Shared revision. */
    private int revision;
    /** Single in-flight request. */
    private boolean waiting;
    /** Mutations cannot be silently ignored during a pending poll. */
    private final java.util.List<Button> actions=new java.util.ArrayList<>();
    /** Refresh while docked. */
    private final Timeline timer=new Timeline(new KeyFrame(Duration.seconds(1),e->{
        if (status.getScene()!=null && !waiting) send("view");
    }));

    /** @param workspace personal dock */
    TradeTools(GameWorkspace workspace) {
        name.setPromptText("Figurenname");
        name.setId("swapName");
        goods.setId("swapGoods");
        goods.setPrefHeight(145);
        status.setId("swapStatus");
        status.setMaxWidth(325);
        status.setWrapText(true);
        var invite=new Button("Einladen");
        invite.setId("swapInvite");
        edit.setId("swapEdit");
        sign.setId("swapSign");
        sign.setDisable(true);
        var cancel=new Button("Abbrechen");
        var clear=new Button("Ohne Stück anbieten");
        clear.setOnAction(e->{ lost=false; goods.getSelectionModel().clearSelection(); edit.setDisable(waiting); });
        goods.getSelectionModel().selectedIndexProperty().addListener((o,old,i)->{ if (!refreshing && i.intValue()>=0) { lost=false; edit.setDisable(waiting); } });
        actions.addAll(java.util.List.of(invite,edit,cancel));
        invite.setOnAction(e->send("invite"));
        edit.setOnAction(e->send("edit"));
        sign.setOnAction(e->send("sign"));
        cancel.setOnAction(e->send("cancel"));
        workspace.tool("exchange","Spielertausch",new ScrollPane(new VBox(6,name,invite,goods,clear,
                new Label("Menge"),quantity,new Label("Kupfer"),coins,edit,status,
                new Label("Eine leere Seite ist ein Geschenk."),sign,cancel)),"right",false);
        workspace.register(timer);
        timer.setCycleCount(Timeline.INDEFINITE);
        timer.play();
    }

    /** @param mode intent bound to exact displayed revision */
    private void send(String mode) {
        if (waiting || channel==null) return;
        var lines=new java.util.ArrayList<Struct>();
        int selected=goods.getSelectionModel().getSelectedIndex();
        if (mode.equals("edit") && lost && selected<0) {
            sign.setDisable(true);
            status.setText("Stück neu wählen oder ohne Stück anbieten.");
            return;
        }
        if (mode.equals("edit") && selected>=0) {
            try { lines.add(data("id",text(pieces.get(selected),"id"),"count",Integer.parseInt(quantity.getText()))); }
            catch (NumberFormatException invalid) { status.setText("Menge prüfen"); sign.setDisable(true); return; }
        }
        waiting=true;
        actions.forEach(b->b.setDisable(true));
        sign.setDisable(true);
        channel.accept(data("action","exchange","mode",mode,"key",key,"revision",revision,
                "name",name.getText(),"copper",coins.getText(),"pieces",lines));
    }

    /** @param packet personal result */
    void answer(AccountPacket packet) {
        waiting=false;
        actions.forEach(b->b.setDisable(false));
        edit.setDisable(lost);
        if (packet==null || packet.special()==null) {
            status.setText("Nicht bestätigt. Nähe, Vorrat und Revision prüfen.");
            return;
        }
        var body=packet.special();
        String next=text(body,"key");
        int version=index(body,"revision");
        var list=rows(body,"items");
        if (!key.equals(next) || !list.equals(pieces)) {
            int old=goods.getSelectionModel().getSelectedIndex();
            String id=key.equals(next) && old>=0?text(pieces.get(old),"id"):"";
            if (!key.equals(next) && old>=0) lost=true;
            refreshing=true;
            try {
                pieces=list;
                goods.getItems().setAll(pieces.stream().map(p->text(p,"label")).toList());
                goods.getSelectionModel().clearSelection();
                if (!id.isEmpty()) {
                    for (int i=0;i<pieces.size();i++) if (id.equals(text(pieces.get(i),"id"))) goods.getSelectionModel().select(i);
                    lost=goods.getSelectionModel().getSelectedIndex()<0;
                }
            } finally {
                refreshing=false;
            }
        }
        edit.setDisable(lost);
        key=next;
        revision=version;
        status.setText(text(body,"message"));
        sign.setDisable(key.isEmpty() || revision<2);
    }

    /** Release the timer on departure. */
    void stop() { timer.stop(); channel=null; }
}
