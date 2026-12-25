package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.jadv.protocol.AccountPacket;

import static org.jadv.protocol.Wizard.*;

/** Only the local hero's sources are listed. Never substitute a costlier rank. */
final class SkillTools {
    /** Current selection, validated again on the server. */
    private final Targets targets;
    /** Ground position selected with the control key. */
    private final Field field;
    /** Explicit area opt-in. */
    private final javafx.scene.control.CheckBox extra=new javafx.scene.control.CheckBox("Weitere feindliche Ziele treffen");
    /** Resource balances and reservations. */
    private final Label values=new Label();
    /** Visible failures or preparation state. */
    private final Label status=new Label();
    /** Named rank filter. */
    private final TextField search=new TextField();
    /** Exact source selection list. */
    private final VBox choices=new VBox(5);
    /** Shortcut for one exact source. */
    private final Button quick=new Button("Fähigkeit hier ablegen");
    /** Accept replacements even when the previous rank cannot be cast. */
    final javafx.scene.layout.StackPane shortcut=new javafx.scene.layout.StackPane(quick);
    /** Re-query while open or displaying a shortcut. */
    private final Timeline timer=new Timeline(new KeyFrame(Duration.millis(500),e->read()));
    /** Session-bound communication. */
    Consumer<Struct> channel;
    /** One outstanding operation. */
    private boolean waiting;
    /** Bound source. */
    private String bound="";
    /** Approved grants. */
    private List<Struct> grants=List.of();

    /** @param workspace single profile
     * @param field personal authorised view */
    SkillTools(GameWorkspace workspace,Field field) {
        this.field=field;
        this.targets=field.targets;
        values.setId("skillResources");
        status.setId("skillMessage");
        search.setPromptText("Rang, Name oder Quelle");
        search.textProperty().addListener((o,previous,current)->render());
        var pane=new ScrollPane(new VBox(7,values,status,extra,search,choices));
        pane.setFitToWidth(true);
        workspace.tool("skills","Fähigkeiten",pane,"left",false);
        shortcut.setOnDragOver(e->{
            if (dragKey(e.getGestureSource())!=null) e.acceptTransferModes(TransferMode.COPY);
            e.consume();
        });
        shortcut.setOnDragDropped(e->{
            var key=dragKey(e.getGestureSource());
            boolean found=key!=null && key.equals(e.getDragboard().getString());
            if (found) { bound=key; render(); }
            e.setDropCompleted(found);
            e.consume();
        });
        quick.setOnAction(e->cast(bound));
        readiness();
        workspace.register(timer);
        timer.setCycleCount(Timeline.INDEFINITE);
        timer.play();
    }

    /** Stop before changing character. */
    void stop() { timer.stop(); channel=null; grants=List.of(); }

    /** Resolve the gesture against the latest training view.
     * @param source original gesture source, possibly detached by a cooldown refresh
     * @return the same active grant in this visit, or null if lost or from another tool */
    String dragKey(Object source) {
        if (source instanceof Button button && button.getProperties().get(this) instanceof String key
                && grants.stream().anyMatch(g->text(g,"selection").equals(key)
                && !g.getFieldsOrThrow("passive").getBoolValue())) return key;
        return null;
    }

    /** Read while needed. */
    private void read() {
        if (bound.isEmpty() && values.getScene()==null) return;
        send(data("action","skills"));
    }

    /** @param key exact source */
    private void cast(String key) {
        var point=field.groundAim;
        if (!waiting && ready(key)) send(data("action","cast","request",UUID.randomUUID().toString(),"selection",key,
                "target",Long.toString(targets.attack()),"ally",targets.selected(),"extra",extra.isSelected(),
                "x",point==null?-1:point.x(),"y",point==null?-1:point.y()));
    }

    /** @param request one owner operation */
    private void send(Struct request) {
        if (waiting || channel==null) return;
        waiting=true;
        readiness();
        channel.accept(request);
    }

    /** @param packet personal reply or null on disconnect */
    void answer(AccountPacket packet) {
        waiting=false;
        readiness();
        if (packet==null || packet.special()==null) {
            status.setText(packet==null?"Verbindung prüfen":packet.message());
            return;
        }
        var body=packet.special();
        values.setText(text(body,"resources"));
        status.setText(text(body,"message")+" "+text(body,"preparing"));
        var next=rows(body,"skills");
        if (!next.equals(grants)) {
            grants=next;
            render();
        }
    }

    /** Build the buttons from current ranks and real-time deadlines. */
    private void render() {
        readiness();
        choices.getChildren().clear();
        quick.setText(bound.isEmpty()?"Fähigkeit hier ablegen":"Rang nicht verfügbar");
        for (var grant:grants) {
            String name=text(grant,"name"),key=text(grant,"selection");
            boolean passive=grant.getFieldsOrThrow("passive").getBoolValue();
            double left=number(grant,"wait");
            String wait=left>0?" · Bereit in "+(int)Math.ceil(left/1000)+" s":"";
            if (bound.equals(key)) quick.setText(name+wait);
            if (!(name+" "+key).toLowerCase(java.util.Locale.ROOT).contains(search.getText().toLowerCase(java.util.Locale.ROOT))) continue;
            var button=new Button(name+"\n"+text(grant,"cost")+wait);
            button.setId("skill-"+choices.getChildren().size());
            button.setDisable(passive); // cast() checks readiness, dragging only requires the grant.
            button.setOnAction(e->{
                if (ready(key)) cast(key);
                else status.setText("Noch nicht bereit. Auf die Schnelltaste ziehen ist möglich.");
            });
            button.getProperties().put(this,key);
            button.setOnDragDetected(e->{
                var content=new ClipboardContent();
                content.putString(key);
                button.startDragAndDrop(TransferMode.COPY).setContent(content);
                e.consume();
            });
            choices.getChildren().add(button);
        }
    }

    /** @param key exact grant identifier
     * @return true for a current active technique off cooldown */
    private boolean ready(String key) {
        return !key.isEmpty() && grants.stream().anyMatch(g->text(g,"selection").equals(key)
                && !g.getFieldsOrThrow("passive").getBoolValue() && number(g,"wait")<=0);
    }

    /** Apply the same readiness to list and bound shortcut. An empty target accepts drops. */
    private void readiness() {
        choices.setDisable(waiting);
        quick.setDisable(waiting || !bound.isEmpty() && !ready(bound));
    }
}
