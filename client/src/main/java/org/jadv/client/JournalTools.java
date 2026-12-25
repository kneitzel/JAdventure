package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import org.jadv.protocol.AccountPacket;
import static org.jadv.protocol.Wizard.*;

/** Personal story tools with separately movable pins and faction view. */
final class JournalTools {
    /** Session transport. */
    Consumer<Struct> channel;
    /** Personal tasks. */
    private final VBox chapters=new VBox(7);
    /** Directed relationship summary. */
    private final VBox relations=new VBox(7);
    /** Compact tracked objectives. */
    private final VBox pinned=new VBox(5);
    /** Current character only. */
    private final Set<String> selected=new HashSet<>();
    /** Last receipt. */
    private final Label status=label("Bei der Mühle und beim Bauern nachfragen.");
    /** Only one outstanding operation. */
    private final javafx.beans.property.BooleanProperty waiting=new javafx.beans.property.SimpleBooleanProperty();

    /** @param workspace personal layout */
    JournalTools(GameWorkspace workspace) {
        status.setId("journalStatus");
        workspace.tool("journal","Questbuch",pane("journalOpen",chapters),"right",false);
        workspace.tool("relations","Fraktionen",pane("relationsOpen",relations),"left",false);
        workspace.tool("pinned","Angeheftet",pane("pinsOpen",pinned),"left",false);
    }

    /** @param id refresh control
     * @param view current contents
     * @return scrollable section */
    private ScrollPane pane(String id,VBox view) {
        var button=new Button("Aktualisieren");
        button.setId(id);
        button.setOnAction(e->send(data("action","journal")));
        var box=new VBox(7,button);
        box.disableProperty().bind(waiting);
        if (view==chapters) box.getChildren().add(status);
        else {
            var copy=label("");
            copy.textProperty().bind(status.textProperty());
            box.getChildren().add(copy);
        }
        box.getChildren().add(view);
        return new ScrollPane(box);
    }

    /** @param value approved text
     * @return wrapped paragraph */
    private Label label(String value) {
        var l=new Label(value);
        l.setWrapText(true);
        l.setMaxWidth(325);
        return l;
    }

    /** @param request one operation */
    private void send(Struct request) {
        if (waiting.get()) return;
        waiting.set(true);
        channel.accept(request);
    }

    /** @param title public caption
     * @param mode command
     * @param story story key
     * @param run original instance */
    private void add(String title,String mode,String story,String run) {
        var button=new Button(title);
        button.setId("journal-"+mode);
        button.setOnAction(e->send(data("action","delivery","story",story,"mode",mode,"run",run,"key",UUID.randomUUID().toString())));
        chapters.getChildren().add(button);
    }

    /** @param caption page direction
     * @param page destination history page */
    private void pageButton(String caption,int page) {
        var button=new Button(caption);
        button.setOnAction(e->send(data("action","journal","page",page)));
        chapters.getChildren().add(button);
    }

    /** @param packet personal result */
    void answer(AccountPacket packet) {
        waiting.set(false);
        if (packet==null || packet.special()==null) {
            chapters.getChildren().clear();
            relations.getChildren().clear();
            pinned.getChildren().clear();
            status.setText("Nicht bestätigt. Aktualisieren und Standort, Auftrag und Guthaben prüfen.");
            return;
        }
        var body=packet.special();
        if (body.containsFields("message")) {
            status.setText(text(body,"message"));
            send(data("action","journal"));
            return;
        }
        relations.getChildren().setAll(label(text(body,"factions")));
        for (var w:rows(body,"warrants")) for (String mode:java.util.List.of("coins","deed")) {
            var b=new Button((mode.equals("coins")?"50 Kupfer zahlen":"Tagesabschluss einsetzen")+" · "+text(w,"label"));
            b.setOnAction(e->send(data("action","mediate","id",text(w,"id"),"mode",mode)));
            relations.getChildren().add(b);
        }
        chapters.getChildren().clear();
        pinned.getChildren().clear();
        var heal=new Button("Heilplatz beim Bauern nutzen");
        heal.setOnAction(e->send(data("action","healer")));
        chapters.getChildren().add(heal);
        if (body.containsFields("next") && !text(body,"next").isEmpty())
            add(text(body,"title")+" annehmen","adventure",text(body,"next"),"");
        if (text(body,"daily").equals("yes")) add("Tagesauftrag annehmen","daily","eicheln","");
        int page=body.containsFields("page")?index(body,"page"):0;
        if (page>0) pageButton("Vorherige Seite",page-1);
        if (body.containsFields("more") && body.getFieldsOrThrow("more").getBoolValue())
            pageButton("Nächste Seite",page+1);
        for (var chapter:rows(body,"chapters")) {
            String id=text(chapter,"run"),story=text(chapter,"story"),phase=text(chapter,"phase");
            var l=label(text(chapter,"label"));
            l.setId("chapter-"+phase);
            chapters.getChildren().add(l);
            if (phase.equals("closed")) { selected.remove(id); continue; }
            var pin=new CheckBox("Anheften");
            var compact=label(l.getText());
            pin.setSelected(selected.contains(id));
            if (pin.isSelected()) pinned.getChildren().add(compact);
            pin.setOnAction(e->{
                if (pin.isSelected()) { selected.add(id); pinned.getChildren().add(compact); }
                else { selected.remove(id); pinned.getChildren().remove(compact); }
            });
            chapters.getChildren().add(pin);
            switch (phase) {
                case "acorns" -> {
                    add("Eichel sammeln","gather",story,id);
                    add("Passende Eicheln abgeben","deliver",story,id);
                }
                case "smith" -> add("Brief übergeben","deliver",story,id);
                case "return" -> add("Heimkehr melden","return",story,id);
                case "mill" -> add("Hilfe holen","help",story,id);
                case "reward" -> {
                    add(index(chapter,"coins")+" Kupfer wählen","coins",story,id);
                    add("Heiltrank wählen","potion",story,id);
                }
            }
        }
    }
}
