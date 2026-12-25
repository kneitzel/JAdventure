package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.function.Consumer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.Vocation;

import static org.jadv.protocol.Wizard.*;

/** Server-authorised preview of an optional class specialisation. */
final class ClassTools {
    /** Shared private request channel. */
    Consumer<Struct> channel;
    /** Explain refused actions without changing focus. */
    private final Consumer<String> toast;
    /** Personal advancement. */
    private final Label profile=new Label();
    /** Unconfirmed preview. */
    private final Label preview=new Label();
    /** Desired path. */
    private final ComboBox<String> paths=new ComboBox<>();
    /** Confirm exactly the previewed path. */
    private final Button confirm=new Button("Richtung wechseln");
    /** Permanent point target. */
    private final ComboBox<String> attributes=new ComboBox<>();
    /** Confirm exactly one attribute point. */
    private final Button allocate=new Button();
    /** Solo trial for the selected path. */
    private final Button trial=new Button("Prüfung beginnen");
    /** Optional equipment snapshot. */
    private final Button save=new Button("Satz speichern");
    /** Restore on explicit request. */
    private final Button restore=new Button("Satz anlegen");
    /** Practice instructions. */
    private final Label lesson=new Label();
    /** Attempt status. */
    private final Label exercise=new Label();
    /** Valid moves. */
    private final VBox moves=new VBox(4);
    /** Lock all career controls during a mutation, never during a background read. */
    private final VBox contents=new VBox(8);
    /** Remaining points as previewed. */
    private int remaining;
    /** Level at preview. */
    private int level;
    /** Requested attribute. */
    private int requested;
    /** Latest submitted path. */
    private String pending;
    /** Bounded view refresh. */
    private final Timeline timer=new Timeline(new KeyFrame(Duration.seconds(1),e->send(false)));

    /** @param workspace profile
     * @param toast transient feedback */
    ClassTools(GameWorkspace workspace,Consumer<String> toast) {
        this.toast=toast;
        profile.setId("classDetails");
        profile.setWrapText(true);
        preview.setId("classPreview");
        preview.setWrapText(true);
        paths.setId("classPaths");
        paths.getItems().add("Grundklasse");
        paths.getSelectionModel().selectFirst();
        paths.setOnAction(e->{
            confirm.setDisable(true);
            trial.setDisable(true);
            save.setDisable(true);
            restore.setDisable(true);
            moves.getChildren().clear();
            exercise.setText("");
            send(false);
        });
        confirm.setId("classSwitch");
        confirm.setDisable(true);
        confirm.setOnAction(e->send(true));
        attributes.getItems().addAll("Kraft","Geschicklichkeit","Konstitution","Intelligenz","Weisheit","Charisma");
        attributes.getSelectionModel().selectFirst();
        attributes.setOnAction(e->{ allocate.setDisable(true); send(false); });
        allocate.setDisable(true);
        allocate.setOnAction(e->submit("allocate"));
        trial.setId("academyStart");
        lesson.setId("academyLesson");
        lesson.setWrapText(true);
        exercise.setWrapText(true);
        trial.setDisable(true);
        save.setDisable(true);
        restore.setDisable(true);
        trial.setOnAction(e->practice("trial","","",0));
        save.setOnAction(e->practice("gearSave","","",0));
        restore.setOnAction(e->practice("gearApply",java.util.UUID.randomUUID().toString(),"",0));
        contents.getChildren().addAll(profile,paths,preview,confirm,attributes,allocate,lesson,trial,exercise,moves,save,restore);
        var scroll=new javafx.scene.control.ScrollPane(contents);
        scroll.setFitToWidth(true);
        workspace.tool("career","Klasse und Entwicklung",scroll,"right",false);
        workspace.register(timer);
        timer.setCycleCount(Timeline.INDEFINITE);
        timer.play();
    }

    /** @param key confirmed character class */
    void select(String key) { if (!key.isEmpty()) paths.getItems().addAll(Vocation.require(key).paths()); }

    /** @return proposed path or no specialisation */
    private String selected() { return paths.getSelectionModel().getSelectedIndex()<1?"":paths.getValue(); }

    /** @param apply true after confirmation only */
    private void send(boolean apply) { submit(apply?"specialise":"career"); }

    /** @param action requested operation
     * @return true if the previous reply is still outstanding */
    private boolean busy(String action) {
        if (pending==null) return false;
        if (!action.equals("career")) toast.accept("Aktualisierung abwarten und erneut versuchen.");
        return true;
    }

    /** @param action read or explicitly confirmed operation */
    private void submit(String action) {
        if (busy(action) || channel==null || profile.getScene()==null) return;
        if (!action.equals("career")) contents.setDisable(true);
        pending=selected();
        requested=attributes.getSelectionModel().getSelectedIndex();
        channel.accept(data("action",action,"path",pending,"attribute",requested,"remaining",remaining,"atLevel",level));
    }

    /** @param action private training operation
     * @param key attempt
     * @param move current action
     * @param turn expected step */
    private void practice(String action,String key,String move,int turn) {
        if (busy(action) || channel==null) return;
        contents.setDisable(true);
        pending=selected();
        requested=attributes.getSelectionModel().getSelectedIndex();
        channel.accept(data("action",action,"path",pending,"move",move,"key",key,"turn",turn));
    }

    /** @param packet personal reply */
    void answer(AccountPacket packet) {
        var path=pending;
        pending=null;
        contents.setDisable(false);
        if (packet==null || packet.special()==null) {
            for (var button:java.util.List.of(trial,save,restore,allocate,confirm)) button.setDisable(true);
            moves.getChildren().clear();
            exercise.setText("");
            preview.setText("Klasse nicht verfügbar");
            return;
        }
        if (!selected().equals(path) || requested!=attributes.getSelectionModel().getSelectedIndex()) { send(false); return; }
        var body=packet.special();
        if (body.containsFields("message")) {
            exercise.setText(text(body,"message"));
            moves.getChildren().clear();
            if (body.containsFields("moves")) for (var m:rows(body,"moves")) {
                var b=new Button(text(m,"title"));
                b.setOnAction(e->practice("exercise",text(body,"key"),b.getText(),index(body,"turn")));
                moves.getChildren().add(b);
            }
            return;
        }
        lesson.setText(text(body,"lesson"));
        boolean learned=index(body,"learned")==1;
        trial.setDisable(path.isEmpty() || learned || index(body,"level")<10);
        save.setDisable(!learned);
        restore.setDisable(!learned);
        profile.setText(text(body,"name")+" · Stufe "+index(body,"level")+" · "+text(body,"current")+"\n"+text(body,"info"));
        level=index(body,"level");
        remaining=index(body,"remaining");
        allocate.setText(attributes.getValue()+text(body,"change"));
        allocate.setDisable(index(body,"canSpend")==0);
        preview.setText(text(body,"preview"));
        confirm.setDisable(index(body,"ready")==0);
    }

    /** Release profile resources. */
    void stop() { timer.stop(); channel=null; }
}
