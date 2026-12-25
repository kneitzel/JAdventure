package org.jadv.client.editor;

import de.jadventure.world.GroundDraft;
import de.jadventure.world.WorldCatalog.Part;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import java.util.List;

/** Identical terrain controls for local part files and remote drafts. */
public final class GroundBrushes {
    /** Factory only. */
    private GroundBrushes() {}

    /**
     * @param brushes editor selection, optionally shared with placement tools
     * @return labelled terrain previews with protocol symbols as user data
     */
    public static GridPane palette(ToggleGroup brushes) {
        var ground=new GridPane(8,7);
        String[] names={"Gras","Weg","Wasser","Brücke"};
        for (int i=0;i<names.length;i++) {
            String symbol=GroundDraft.BASIC.substring(i,i+1);
            var button=new ToggleButton(names[i]);
            button.setId("brush-"+switch(symbol) { case "~" -> "water"; case "=" -> "bridge"; default -> symbol; });
            button.setUserData(symbol);
            button.setToggleGroup(brushes);
            button.setMaxWidth(Double.MAX_VALUE);
            var image=new Canvas(68,34);
            Atlas.tile(image.getGraphicsContext2D(),new Part(List.of(symbol.repeat(2)),List.of()),0,0,34);
            button.setGraphic(image);
            button.setContentDisplay(ContentDisplay.TOP);
            button.setPrefWidth(91);
            ground.add(button,i%2,i/2);
        }
        return ground;
    }
}
