package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.Frame;
import org.jadv.protocol.Game;

import static org.jadv.protocol.Wizard.*;

/** Display released observations. Neither animation nor history can dispatch an attack. */
final class FightTools {
    /** Current map. */
    private final Field field;
    /** Feedback that survives combat status refreshes. */
    private final Consumer<String> toast;
    /** Personal display. */
    private final Label status=new Label();
    /** May only refer to the current grant. */
    private final Label target=new Label();
    /** Offers granted to this character only. */
    private final VBox offers=new VBox(4);
    /** Last rendered eligible choices. */
    private java.util.List<Struct> shown=java.util.List.of();
    /** Local filter. */
    private final TextField search=new TextField();
    /** Released facts only. */
    private final ListView<String> lines=new ListView<>();
    /** Last visible pose per observed identity. */
    private final Map<Long,String> poses=new HashMap<>();
    /** Bounded local summaries. */
    private final ArrayDeque<String> history=new ArrayDeque<>();
    /** Private status independent of the animation clock. */
    private final Timeline timer=new Timeline(new KeyFrame(Duration.millis(200),e->poll()));
    /** Session-specific query channel. */
    Consumer<Struct> channel;
    /** Limit pending work. */
    private boolean waiting;
    /** First explicit choice while refreshing the visible offers. */
    private Choice pending;
    /** @param action acceptance or rejection
     * @param key exact offer to recheck */
    private record Choice(String action,String key) {}

    /** @return whether travel would discard a choice */
    boolean queued() { return pending!=null; }

    /** Last processed private event. */
    private long last;
    /** Current detail grant. */
    private String detail="";

    /** @param workspace profile
     * @param field observation view
     * @param toast transient feedback */
    FightTools(GameWorkspace workspace,Field field,Consumer<String> toast) {
        this.field=field;
        this.toast=toast;
        offers.setId("battleOffers");
        status.setId("battleStatus");
        status.setWrapText(true);
        target.setId("battleTarget");
        target.setWrapText(true);
        search.setPromptText("Kampfprotokoll filtern");
        search.setId("battleFilter");
        lines.setId("battleLines");
        search.textProperty().addListener((o,old,value)->render());
        workspace.tool("battle","Kampf",new VBox(6,status,target,offers),"left",false);
        workspace.tool("battleLog","Kampfprotokoll",new VBox(6,search,lines),"bottom",false);
        workspace.register(timer);
        timer.setCycleCount(Timeline.INDEFINITE);
        timer.play();
    }

    /** @return current selection, empty when absent */
    private String reference() {
        var selected=field.targets.actor(field.targets.selected());
        return selected==null || selected.reference()==0?"":Long.toString(selected.reference());
    }

    /** Fetch only when the relevant window is attached. */
    void poll() {
        if (waiting || channel==null || status.getScene()==null && lines.getScene()==null) return;
        waiting=true;
        channel.accept(data("action","battle","reference",reference()));
    }

    /** @param action acceptance or rejection
     * @param key server offer */
    private void choose(String action,String key) {
        if (channel==null || offers.isDisabled()) return;
        if (waiting) {
            pending=new Choice(action,key);
            offers.setDisable(true);
            return;
        }
        waiting=true;
        offers.setDisable(true);
        channel.accept(data("action",action,"choice",key,"reference",reference()));
    }

    /** @param packet personal view or connection failure */
    void answer(AccountPacket packet) {
        var choice=pending;
        pending=null;
        waiting=false;
        offers.setDisable(false);
        if (packet==null || packet.special()==null) {
            shown=java.util.List.of();
            offers.getChildren().clear();
            status.setText("Kampfstatus nicht verfügbar");
            if (choice!=null) toast.accept("Angebot nicht überprüfbar. Auswahl nicht gesendet.");
            target.setText("");
            return;
        }
        var body=packet.special();
        status.setText(text(body,"status"));
        var next=rows(body,"offers");
        if (!next.equals(shown)) {
            offers.getChildren().clear();
            shown=next;
            for (var o:shown) {
                var accept=new javafx.scene.control.Button("Annehmen");
                var reject=new javafx.scene.control.Button("Ablehnen");
                var terms=new Label(text(o,"label"));
                terms.setWrapText(true);
                accept.setOnAction(e->choose("revive",text(o,"key")));
                reject.setOnAction(e->choose("decline",text(o,"key")));
                offers.getChildren().addAll(terms,new javafx.scene.layout.HBox(4,accept,reject));
            }
        }
        if (choice!=null) {
            if (next.stream().anyMatch(o->text(o,"key").equals(choice.key()))) choose(choice.action(),choice.key());
            else toast.accept("Angebot nicht mehr verfügbar. Auswahl nicht gesendet.");
        }
        detail=text(body,"reference");
        target.setText(detail.equals(reference())?text(body,"target"):"");
        for (var entry:rows(body,"lines")) {
            long sequence=Long.parseLong(text(entry,"sequence"));
            if (sequence<=last) continue;
            last=sequence;
            append(text(entry,"line"));
        }
    }

    /** @param frame current authorised actors */
    void observe(Frame frame) {
        if (!detail.equals(reference())) target.setText("");
        var current=new java.util.HashSet<Long>();
        for (var actor:frame.actors()) {
            long id=actor.reference();
            if (id==0) continue;
            current.add(id);
            String next=actor.action();
            String previous=poses.put(id,next);
            if (next.equals(previous)) continue;
            if (Game.ACCOUNT_DRAGON.equals(actor.name())) {
                if (next.equals("fly")) append("Drache · Flug");
                if ("fly".equals(previous) && java.util.Set.of("walk","fire").contains(next)) append("Drache · Landung");
            }
            if ("attack".equals(next)) append(actor.name()+" · Angriff");
            if ("block".equals(next)) append(actor.name()+" · Block");
        }
        poses.keySet().retainAll(current);
    }

    /** @param line released summary */
    private void append(String line) {
        if (history.size()>=200) history.removeFirst();
        history.addLast(line);
        render();
    }

    /** Apply the local filter without asking for more data. */
    private void render() {
        String filter=search.getText().toLowerCase(java.util.Locale.ROOT);
        lines.getItems().setAll(history.stream().filter(s->s.toLowerCase(java.util.Locale.ROOT).contains(filter)).toList());
        if (!lines.getItems().isEmpty()) lines.scrollTo(lines.getItems().size()-1);
    }

    /** Forget history on character change. */
    void stop() {
        timer.stop();
        pending=null;
        channel=null;
        history.clear();
        poses.clear();
        lines.getItems().clear();
    }
}
