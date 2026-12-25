package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.function.Predicate;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import org.jadv.protocol.Wizard;

/** One transient chat window per active character. No local file history. */
final class ChatPane extends VBox {
    /** Server disclosure before any input. */
    private final Label policy=new Label("Protokollstatus wird geladen");
    /** Recent live messages, cleared on every new game session. */
    private final ListView<String> lines=new ListView<>();
    /** Player-selectable channels. */
    private final ComboBox<String> channel=new ComboBox<>();
    /** Direct target or ignore name. */
    private final TextField name=new TextField();
    /** Message composer. */
    private final TextField body=new TextField();

    /** Keep unsent text when the local queue rejects a message.
     * @param submit private channel returning local acceptance */
    ChatPane(Predicate<Struct> submit) {
        setMinSize(0,0);
        setPadding(new javafx.geometry.Insets(6));
        setSpacing(5);
        lines.setId("chatLines");
        lines.setMinHeight(44);
        lines.setPrefHeight(115);
        setVgrow(lines,Priority.ALWAYS);
        lines.setCellFactory(view->new ListCell<>() {
            @Override protected void updateItem(String item,boolean empty) {
                super.updateItem(item,empty);
                setText(empty?null:item);
                setWrapText(true);
                setPrefWidth(Math.max(80,view.getWidth()-28));
            }
        });
        policy.setWrapText(true);
        channel.getItems().addAll("Gruppe","Sagen","Flüstern");
        channel.getSelectionModel().selectFirst();
        channel.setId("chatChannel");
        name.setPromptText("Figurenname");
        name.setId("chatName");
        body.setId("chatBody");
        body.setPromptText("Nachricht · Eingabetaste zum Senden");
        var mute=new Button("Ignorieren");
        var allow=new Button("Zulassen");
        mute.setOnAction(e->submit.test(Wizard.data("action","ignore","name",name.getText())));
        allow.setOnAction(e->submit.test(Wizard.data("action","unignore","name",name.getText())));
        var send=new Button("Senden");
        send.setId("chatSend");
        send.setOnAction(e->{
            if (body.getText().isBlank()) return;
            String selected=switch (channel.getSelectionModel().getSelectedIndex()) {
                case 0 -> "GROUP";
                case 1 -> "SAY";
                default -> "WHISPER";
            };
            if (submit.test(Wizard.data("action","chat","channel",selected,"name",name.getText(),"body",body.getText())))
                body.clear();
        });
        send.disableProperty().bind(body.disableProperty());
        body.setDisable(true);
        body.setOnAction(e->send.fire());
        HBox.setHgrow(body,Priority.ALWAYS);
        getChildren().addAll(policy,lines,new FlowPane(5,5,channel,name,mute,allow),new HBox(5,body,send));
    }

    /** @return only lines already displayed to this same local character */
    java.util.List<String> displayed() { return java.util.List.copyOf(lines.getItems()); }

    /** @param reply one authorized response */
    void receive(Struct reply) {
        policy.setText(Wizard.text(reply,"logging"));
        body.setDisable(false);
        for (var message:Wizard.rows(reply,"messages")) {
            String title=switch (Wizard.text(message,"channel")) {
                case "SAY" -> "Sagen";
                case "GROUP" -> "Gruppe";
                case "WHISPER" -> "Flüstern";
                default -> "System";
            };
            append(title+" · "+Wizard.text(message,"name")+" · "+Wizard.text(message,"body"));
        }
    }

    /** @param text safe local feedback or live message */
    void append(String text) {
        if (lines.getItems().size()>=100) lines.getItems().removeFirst();
        lines.getItems().add(text);
        lines.scrollTo(lines.getItems().size()-1);
    }
}
