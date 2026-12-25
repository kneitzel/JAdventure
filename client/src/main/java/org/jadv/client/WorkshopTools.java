package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.jadv.protocol.AccountPacket;

import static org.jadv.protocol.Wizard.*;

/** One private order at a time with an explicit approval per unit. */
final class WorkshopTools {
    /** Current transport. */
    Consumer<Struct> channel;
    /** Server verifies the interval independently. */
    final PauseTransition timer=new PauseTransition(Duration.millis(2100));
    /** Results and material breakdown. */
    private final Label status=new Label("Beim Dorfschmied Grundkurs beginnen.");
    /** Editable selections. */
    private final VBox form=new VBox(5);
    /** Last proposal. */
    private final Button confirm=new Button("Einheit bestätigen");
    /** Abort before release. */
    private final Button cancel=new Button("Abbrechen");
    /** Check the original completion without repeating a mutation. */
    private final Button retry=new Button("Abschluss erneut prüfen");
    /** Read-only queries survive screen reconstruction during reconnect. */
    private final BookingChecks checks;
    /** Localized operation choices. */
    private final ComboBox<String> operations=new ComboBox<>();
    /** Exact targets. */
    private final ComboBox<String> items=new ComboBox<>();
    /** Repeated requests. */
    private final Spinner<Integer> quantity=new Spinner<>(1,100,1);
    /** Original target identifiers. */
    private List<Struct> targets=List.of();
    /** Immutable submitted arguments until the next preview. */
    private Struct pending;
    /** Confirmed preview or active work, independent of subsequent requests. */
    private Struct active;
    /** One-based serial index. */
    private int unit;
    /** Series identity. */
    private String key;
    /** Approved target. */
    private String item;
    /** Approved operation. */
    private String recipe;
    /** Approved inventory. */
    private String revision="";

    /** @param workspace character dock
     * @param checks personal receipt queries */
    WorkshopTools(GameWorkspace workspace,BookingChecks checks) {
        this.checks=checks;
        operations.getItems().addAll("Kurzschwert weiß","Kurzschwert grün","Verzaubern","Reparieren","Verwerten");
        operations.getSelectionModel().selectFirst();
        var material=new ComboBox<String>();
        material.getItems().addAll("Erz","Holz","Kristall","Kraut");
        material.getSelectionModel().selectFirst();
        status.setId("craftStatus");
        status.setWrapText(true);
        status.setMaxWidth(330);
        form.getChildren().addAll(button("Train","Grundkurs",()->job("train","")),
                button("Study","Anleitung lesen",()->job("study","shortsword")),material,
                button("Collect","Sammeln",()->job("start",List.of("ore","wood","crystal","herb")
                        .get(material.getSelectionModel().getSelectedIndex()))),
                button("Menu","Bestand und Zielstücke laden",()->send(data("action","workshop","mode","menu"))),
                operations,items,new Label("Einheiten"),quantity,button("Preview","Prüfen",()->{
                    int i=operations.getSelectionModel().getSelectedIndex();
                    int j=items.getSelectionModel().getSelectedIndex();
                    if (i>=2 && j<0) { status.setText("Erst Zielstück laden und wählen."); return; }
                    recipe=List.of("white","green","enchant","repair","salvage").get(i);
                    item=i<2?"":text(targets.get(j),"id");
                    key=UUID.randomUUID().toString();
                    unit=1;
                    work("preview");
                }));
        confirm.setDisable(true);
        confirm.setOnAction(e->work("start"));
        cancel.setDisable(true);
        cancel.setId("craftCancel");
        cancel.setOnAction(e->{
            if (active==null) return;
            timer.pause();
            if (text(active,"mode").equals("start")) checks.job=BookingChecks.completion(active);
            send(BookingChecks.jobRequest(active,"cancel"));
        });
        retry.setDisable(checks.job==null);
        retry.setOnAction(e->send(checks.job));
        if (checks.job!=null) {
            form.setDisable(true);
            status.setText("Abschluss unklar. Bitte Beleg prüfen.");
        }
        workspace.tool("workshop","Werkstatt",new ScrollPane(new VBox(6,form,status,confirm,cancel,retry)),"right",false);
    }

    /** @param suffix control identifier
     * @param title caption
     * @param action user intent
     * @return configured button */
    private Button button(String suffix,String title,Runnable action) {
        var b=new Button(title);
        b.setId("craft"+suffix);
        b.setOnAction(e->action.run());
        return b;
    }

    /** @param mode profession action
     * @param type resource */
    private void job(String mode,String type) {
        key=UUID.randomUUID().toString();
        send(data("action","occupation","mode",mode,"type",type,"key",key));
    }

    /** @param mode step in the same series */
    private void work(String mode) {
        send(data("action","workshop","mode",mode,"recipe",recipe,"key",key,"unit",unit,"item",item,"revision",revision));
    }

    /** @param request one authorized action */
    private void send(Struct request) {
        form.setDisable(true);
        confirm.setDisable(true);
        cancel.setDisable(true);
        retry.setDisable(true);
        checks.track(request);
        pending=request;
        channel.accept(request);
    }

    /** @param reply one private result */
    void answer(AccountPacket reply) {
        var request=pending;
        pending=null;
        if (reply==null || reply.special()==null) {
            status.setText("Nicht bestätigt. Standort, Vorrat und letzte Buchung prüfen.");
            if (text(request,"mode").equals("cancel")) {
                if (reply!=null && timer.getStatus()==javafx.animation.Animation.Status.PAUSED) {
                    checks.job=null;
                    cancel.setDisable(false);
                    status.setText("Abbruch abgelehnt. Auftrag läuft weiter.");
                    timer.play();
                    return;
                }
                if (active!=null && text(active,"mode").equals("preview")) {
                    active=null;
                    form.setDisable(false);
                    status.setText("Vorschau verworfen. Bitte erneut prüfen.");
                    return;
                }
                if (reply==null) timer.stop();
            }
            if (checks.job!=null) {
                retry.setDisable(false);
                status.setText("Abschluss unklar. Bitte Beleg prüfen.");
                return;
            }
            if (text(request,"mode").equals("start")) active=null;
            if (text(request,"mode").equals("cancel")) status.setText("Abbruch nicht bestätigt. Bitte erneut abbrechen.");
            else form.setDisable(active!=null);
            cancel.setDisable(active==null);
            return;
        }
        checks.job=null;
        active=null;
        var body=reply.special();
        status.setText(text(body,"message"));
        switch (text(request,"mode")) {
            case "cancel" -> timer.stop();
            case "menu" -> {
                targets=rows(body,"targets");
                items.getItems().setAll(targets.stream().map(t->text(t,"label")).toList());
                items.getSelectionModel().selectFirst();
            }
            case "preview" -> {
                revision=text(body,"revision");
                confirm.setDisable(false);
                active=request;
                cancel.setDisable(false);
                return;
            }
            case "start" -> {
                active=request;
                cancel.setDisable(false);
                timer.setOnFinished(e->{
                    if (text(request,"action").equals("occupation"))
                        send(data("action","occupation","mode","gather","type",text(request,"type"),"key",key));
                    else work("finish");
                });
                timer.playFromStart();
                return;
            }
            case "finish" -> {
                if (unit<quantity.getValue()) { unit++; work("preview"); return; }
            }
        }
        form.setDisable(false);
    }

    /** @return whether departure could interrupt a request or its timed completion */
    boolean busy() {
        return pending!=null || timer.getStatus()==javafx.animation.Animation.Status.RUNNING;
    }

    /** Discard local timers when leaving the world. */
    void stop() { timer.stop(); }
}
