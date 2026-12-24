package org.jadv.client;

import com.google.protobuf.Struct;
import java.util.function.Consumer;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.VBox;
import org.jadv.protocol.AccountPacket;
import static org.jadv.protocol.Wizard.*;

/** Character-private choice and approval. Closing the window never confirms. */
final class StoryTools {
    /** Active character transport. */
    Consumer<Struct> channel;
    /** Enabled replies from the current speaker. */
    private final VBox choices=new VBox(5);
    /** Text for this visitor only. */
    private final Label status=new Label("In der Nähe des Bauern öffnen.");
    /** One active request. */
    private final VBox box=new VBox(6);

    /** @param workspace personal dock */
    StoryTools(GameWorkspace workspace) {
        status.setId("storyStatus");
        status.setWrapText(true);
        status.setMaxWidth(325);
        box.getChildren().addAll(button("open","Mit dem Bauern sprechen",data("action","farmer","mode","menu")),status,choices);
        workspace.tool("story","Gespräch",new ScrollPane(box),"right",false);
    }

    /** @param id stable choice
     * @param caption public label
     * @param request authorized operation
     * @return control scoped to this offer */
    private Button button(String id,String caption,Struct request) {
        var b=new Button(caption);
        b.setId("story-"+id);
        b.setWrapText(true);
        b.setMaxWidth(325);
        b.setOnAction(e->{ box.setDisable(true); channel.accept(request); });
        return b;
    }

    /** @param packet personal result */
    void answer(AccountPacket packet) {
        box.setDisable(false);
        choices.getChildren().clear();
        if (packet==null || packet.special()==null) {
            status.setText("Gespräch beendet. Nähe und Voraussetzungen prüfen.");
            return;
        }
        var body=packet.special();
        status.setText(text(body,"message"));
        switch (text(body,"state")) {
            case "menu" -> {
                for (var option:rows(body,"rows")) {
                    var id=text(option,"id");
                    choices.getChildren().add(button(id,text(option,"label"),
                            data("action","farmer","mode","preview","id",id,"key",text(body,"key"))));
                }
            }
            case "preview" -> choices.getChildren().add(button("confirm","Wahl bestätigen",
                    data("action","farmer","mode","confirm","key",text(body,"key"))));
        }
    }
}
