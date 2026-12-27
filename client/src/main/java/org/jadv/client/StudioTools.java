package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.List;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import static org.jadv.protocol.Wizard.*;

/** Typed data editor, owned exclusively by the privileged window. */
final class StudioTools extends ScrollPane {
    /** Selected template kind. */
    final ComboBox<String> kind=options("ITEM","NPC","PROPERTY","EFFECT","BEHAVIOUR","RELATION");
    /** Property type. */
    private final ComboBox<String> type=options("INTEGER","FLOAT","STRING","BOOLEAN");
    /** Explicit inheritance operation. */
    private final ComboBox<String> op=options("SET","INHERIT","DISABLE");
    /** Deployed behaviour contracts. */
    private final ComboBox<String> behavior=options("");
    /** Parameter defaults and permissions supplied by the deployed server. */
    private final Label contracts=new Label();
    /** Editable identifiers and values. */
    private final List<String> fields=List.of("id","base","field","value","parameter","reference");
    /** Visible controls for the selected entry. */
    private final List<TextField> controls=fields.stream().map(k->new TextField()).toList();
    /** Current validation status. */
    final Label status=new Label();
    /** Current dependency labels. */
    private final ListView<String> list=new ListView<>();
    /** Approved definitions. */
    private List<Struct> entries=List.of();
    /** Form fields named by stable domain and property. */
    private final java.util.Map<String,TextField> rules=new java.util.TreeMap<>();
    /** Connected story forms. */
    private final VBox fieldsBox=new VBox(5);
    /** Additional definition panels. */
    final VBox form=new VBox(5);
    /** Privileged channel. */
    private final java.util.function.BiConsumer<Struct,java.util.function.Consumer<Struct>> channel;
    /** One sequential upload may own the server's comparison buffer. */
    private final Button compare=new Button("Lokale Kopie vergleichen");
    /** Only the latest complete successful comparison can be adopted. */
    private final Button adopt=new Button("Vergleich als Entwurf übernehmen");
    /** Reject callbacks after cancellation or window disposal. */
    private long uploadId;

    /** Bind the editor to the active wizard session.
     * @param channel active wizard request and response delivery */
    StudioTools(java.util.function.BiConsumer<Struct,java.util.function.Consumer<Struct>> channel) {
        this.channel=channel;
        status.setId("studioStatus");
        status.setWrapText(true);
        list.setId("studioList");
        list.setPrefHeight(145);
        kind.setId("studioKind");
        op.setId("studioMode");
        behavior.setId("studioLogic");
        contracts.setId("studioContracts");
        contracts.setWrapText(true);
        list.getSelectionModel().selectedIndexProperty().addListener((o,old,i)->{
            if (i.intValue()<0 || i.intValue()>=entries.size()) return;
            var e=entries.get(i.intValue());
            kind.setValue(text(e,"kind"));
            type.setValue(text(e,"type"));
            op.setValue(text(e,"operation"));
            behavior.setValue(text(e,"implementation"));
            for (int j=0;j<fields.size();j++) controls.get(j).setText(text(e,fields.get(j)));
        });
        form.getChildren().addAll(status,list,new Label("Art, Werttyp und Übernahme"),kind,type,op);
        var labels=List.of("Kennung","Grundtyp","Eigenschaft","Wert","Parameter für das Verhalten","Verweis");
        for (int i=0;i<fields.size();i++) {
            controls.get(i).setId("studio-"+fields.get(i));
            form.getChildren().addAll(new Label(labels.get(i)),controls.get(i));
        }
        form.getChildren().addAll(new Label("Java-Verhalten"),behavior,contracts);
        var save=new Button("Eintrag prüfen und vormerken");
        save.setId("studioPut");
        save.setOnAction(e->send(data("action","studio","mode","put","kind",kind.getValue(),"type",type.getValue(),
                "operation",op.getValue(),"implementation",behavior.getValue(),"id",controls.get(0).getText(),
                "base",controls.get(1).getText(),"field",controls.get(2).getText(),"value",controls.get(3).getText(),
                "parameter",controls.get(4).getText(),"reference",controls.get(5).getText())));
        form.getChildren().add(save);
        var load=new Button("Regeln und Abhängigkeiten laden");
        load.setId("rulesOpen");
        load.setOnAction(e->send(data("action","studio","mode","read")));
        var validate=new Button("Regelpaket prüfen");
        validate.setId("rulesCheck");
        validate.setOnAction(e->send(data("action","studio","mode","rules","rules",
                rules.entrySet().stream().map(entry->data("id",entry.getKey(),"value",entry.getValue().getText())).toList())));
        form.getChildren().addAll(load,fieldsBox,validate);
        var time=new TextField("0");
        var seed=new TextField("19");
        var preview=new Button("Testfiguren erproben");
        preview.setId("studioPreview");
        preview.setOnAction(e->send(data("action","studio","mode","preview","time",time.getText(),"seed",seed.getText())));
        var export=new Button("Lokale Kopie schreiben");
        export.setId("studioExport");
        export.setOnAction(e->send(data("action","studio","mode","export")));
        compare.setId("studioCompare");
        compare.setOnAction(e->{
            adopt.setDisable(true);
            try {
                var file=local();
                if (!java.nio.file.Files.isRegularFile(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                        || java.nio.file.Files.size(file)>96000) throw new java.io.IOException();
                try (var input=java.nio.file.Files.newInputStream(file,java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    byte[] bytes=input.readNBytes(96001);
                    if (bytes.length>96000) throw new java.io.IOException();
                    compare(java.util.Base64.getEncoder().encodeToString(bytes));
                }
            } catch (java.io.IOException failure) { status.setText("Lokales Paket fehlt oder ist zu groß."); }
        });
        adopt.setDisable(true);
        adopt.setId("studioAdopt");
        adopt.setOnAction(e->{
            adopt.setDisable(true);
            send(data("action","studio","mode","adopt"));
        });
        form.getChildren().addAll(new Label("Testzeit in Millisekunden ab 1970 · Zufallsstart"),time,seed,preview,export,compare,adopt);
        var revision=new TextField("0");
        var restore=new Button("Revision als Entwurf laden");
        restore.setOnAction(e->send(data("action","studio","mode","restore","revision",revision.getText())));
        var reload=new Button("Entwurf verwerfen und aktuellen Stand laden");
        reload.setOnAction(e->send(data("action","studio","mode","reload")));
        var publish=new Button("Geprüften Entwurf für neue Vorgänge aktivieren");
        publish.setId("studioPublish");
        publish.setOnAction(e->send(data("action","studio","mode","publish")));
        form.getChildren().addAll(new Label("Frühere Revision"),revision,restore,reload,publish);
        setContent(form);
        setFitToWidth(true);
    }

    /** @return data-only path in this local profile */
    private java.nio.file.Path local() { return ToolLayout.WIZARD.file().resolveSibling("spielinhalt.json"); }

    /** Keep a comparison pending until a definitive reply or rejection.
     * @param encoded bounded local package to submit once */
    void compare(String encoded) {
        if (compare.isDisabled()) return;
        compare.setDisable(true);
        adopt.setDisable(true);
        upload(encoded,0,++uploadId);
    }

    /** @param encoded bounded upload
     * @param offset acknowledged prefix
     * @param id comparison owning this callback */
    private void upload(String encoded,int offset,long id) {
        int end=Math.min(encoded.length(),offset+2400);
        channel.accept(data("action","studio","mode","compare","offset",offset,"part",encoded.substring(offset,end),
                "last",end==encoded.length()?1:0),body->{
            if (id!=uploadId) return;
            status.setText(text(body,"message"));
            if (status.getText().equals("Weiter") && end<encoded.length()) upload(encoded,end,id);
            else {
                endUpload();
                adopt.setDisable(end!=encoded.length() || !body.containsFields("compared")
                        || !body.getFieldsOrThrow("compared").getBoolValue());
            }
        });
    }

    /** @param values allowed options
     * @return initialized choice */
    private ComboBox<String> options(String... values) {
        var combo=new ComboBox<String>();
        combo.getItems().addAll(values);
        combo.getSelectionModel().selectFirst();
        return combo;
    }

    /** @param request validated server operation */
    void send(Struct request) {
        channel.accept(request,body->{
            status.setText(text(body,"message"));
            if (body.containsFields("file")) {
                try {
                    var path=local();
                    java.nio.file.Files.createDirectories(path.getParent());
                    java.nio.file.Files.writeString(path,text(body,"file"),java.nio.file.StandardOpenOption.CREATE_NEW);
                    status.setText("Kopie gespeichert · "+path);
                } catch (java.io.IOException conflict) { status.setText("Datei vorhanden oder nicht schreibbar. Kopie zuerst verschieben."); }
            }
            if (!body.containsFields("entries")) return;
            if (!text(body,"message").startsWith("Fehler") && !text(request,"mode").equals("put")) {
                fieldsBox.getChildren().clear();
                rules.clear();
                fieldsBox.getChildren().addAll(new Label("Quest → Dialog → Fraktion → Angebot"),
                        new Label("Klasse → Fähigkeit · Boss → Klasse → Beute"),
                        new Label("Rezept → Material, Verkauf und Verwertung"));
                for (var option:rows(body,"rules")) {
                    String key=text(option,"id");
                    var input=new TextField(text(option,"value"));
                    input.setId("rule-"+key.replace('.','-'));
                    rules.put(key,input);
                    fieldsBox.getChildren().addAll(new Label(key),input);
                }
            }
            if (body.containsFields("contracts")) {
                var selected=behavior.getValue();
                var definitions=rows(body,"contracts");
                behavior.getItems().setAll("");
                behavior.getItems().addAll(definitions.stream().map(v->text(v,"key")).toList());
                behavior.setValue(selected==null?"":selected);
                contracts.setText(String.join("\n",definitions.stream()
                        .map(v->text(v,"key")+" · "+text(v,"description")).toList()));
            }
            entries=rows(body,"entries");
            list.getItems().setAll(entries.stream().map(e->text(e,"label")).toList());
        });
    }

    /** Finish or abandon the comparison before accepting new input. */
    void endUpload() {
        uploadId++;
        compare.setDisable(false);
    }

    /** Revoke cached editor data. */
    void discard() {
        uploadId++;
        compare.setDisable(true);
        adopt.setDisable(true);
        entries=List.of();
        list.getItems().clear();
        rules.clear();
        fieldsBox.getChildren().clear();
        controls.forEach(TextField::clear);
        status.setText("");
        form.getChildren().clear();
    }
}
