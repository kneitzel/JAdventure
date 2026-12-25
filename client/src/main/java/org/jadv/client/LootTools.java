package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.List;
import java.util.function.Consumer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.jadv.protocol.AccountPacket;

import static org.jadv.protocol.Wizard.*;

/** Only private rewards enter this tool. Group summaries use the normal chat path. */
final class LootTools {
    /** Server transport. */
    Consumer<Struct> channel;
    /** Current level and purse. */
    private final Label status=new Label();
    /** Confirmed personal minimum. */
    private final ComboBox<String> filter=new ComboBox<>();
    /** Automatic collection while attached. */
    private final CheckBox automatic=new CheckBox("Automatisch abholen");
    /** Pending individual claims. */
    private final ListView<String> items=new ListView<>();
    /** Original decisions. */
    private final ListView<String> history=new ListView<>();
    /** Stable ids for the currently displayed rows. */
    private List<Struct> shown=List.of();
    /** Avoid feedback on server refresh. */
    private boolean updating;
    /** Action awaiting a reply, independent of later queued requests. */
    private String inFlight;
    /** Ordered explicit mutations waiting for an earlier reply. */
    private final java.util.ArrayDeque<Struct> queued=new java.util.ArrayDeque<>();
    /** Retain the continuation notice through background refreshes. */
    private boolean more;
    /** Poll visible windows only. */
    private final Timeline timer=new Timeline(new KeyFrame(Duration.seconds(1),e->poll()));

    /** Refresh an attached window when no earlier action is outstanding. */
    void poll() {
        if (status.getScene()!=null && inFlight==null) send(data("action","loot"));
    }

    /** @param workspace per-character docking */
    LootTools(GameWorkspace workspace) {
        status.setId("rewardStatus");
        status.setWrapText(true);
        filter.setId("rewardFilter");
        filter.getItems().setAll("Alle Stufen","Ab Weiß","Ab Grün","Ab Blau","Ab Silber","Nur Gold","Keine Ausrüstung");
        filter.setOnAction(e->{
            if (!updating) send(data("action","filter","minimum",filter.getSelectionModel().getSelectedIndex()));
        });
        items.setId("rewardItems");
        history.setId("rewardHistory");
        items.setPrefHeight(145);
        history.setPrefHeight(125);
        var take=new Button("Auswahl nehmen");
        take.setId("collectSelected");
        take.setOnAction(e->{
            int i=items.getSelectionModel().getSelectedIndex();
            if (i>=0 && i<shown.size()) collect(text(shown.get(i),"key"));
        });
        var all=new Button("Alles nehmen");
        all.setId("collectAll");
        all.setOnAction(e->collect("all"));
        workspace.tool("loot","Beute",new javafx.scene.control.ScrollPane(new VBox(6,status,
                new Label("Mein Beutefilter"),filter,automatic,items,take,all,new Label("Letzte Belohnungen"),history)),"right",false);
        workspace.register(timer);
        timer.setCycleCount(Timeline.INDEFINITE);
        timer.play();
    }

    /** @param item personal claim or all */
    private void collect(String item) { send(data("action","collect","item",item)); }

    /** @param request private intent */
    private void send(Struct request) {
        if (channel==null) return;
        if (inFlight!=null) {
            if (queued.size()<32) queued.addLast(request);
            else status.setText("Warteschlange voll. Bitte erneut versuchen.");
            return;
        }
        inFlight=text(request,"action");
        channel.accept(request);
    }

    /** @param reply personal state or unavailable */
    void answer(AccountPacket reply) {
        var action=inFlight;
        inFlight=null;
        if (reply==null || reply.special()==null) {
            status.setText("Abholung nicht bestätigt. Platz und Verbindung prüfen.");
            automatic.setSelected(false);
        } else {
            var body=reply.special();
            var entries=rows(body,"items");
            if (entries.isEmpty()) more=false;
            else if ("collect".equals(action))
                more=body.containsFields("more") && body.getFieldsOrThrow("more").getBoolValue();
            status.setText(text(body,"balance")+" Kupfer · "+text(body,"level")
                    +(more?" · Weitere Beute wartet. Erneut abholen.":""));
            if (queued.isEmpty()) {
                updating=true;
                filter.getSelectionModel().select(index(body,"minimum"));
                updating=false;
            }
            if (!entries.equals(shown)) {
                shown=entries;
                items.getItems().setAll(shown.stream().map(row->text(row,"name")).toList());
            }
            history.getItems().setAll(rows(body,"history").stream().map(row->text(row,"line")).toList());
            if ("loot".equals(action) && !automatic.isDisabled() && status.getScene()!=null && automatic.isSelected() && !shown.isEmpty() && queued.isEmpty()) collect("all");
        }
        if (!queued.isEmpty()) send(queued.removeFirst());
    }

    /** Release the connection with the play screen. */
    void stop() { timer.stop(); channel=null; queued.clear(); }

    /** @return whether accepted actions are still awaiting dispatch */
    boolean queued() { return !queued.isEmpty(); }
}
