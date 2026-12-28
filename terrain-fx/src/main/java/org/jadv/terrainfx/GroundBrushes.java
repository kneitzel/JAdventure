package org.jadv.terrainfx;

import de.jadventure.world.GroundDraft;
import de.jadventure.world.WorldCatalog.Part;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import org.jadv.protocol.BuildKit;
import java.util.List;

/** Identical terrain controls for local part files and remote drafts. */
public final class GroundBrushes {
    /** Factory only. */
    private GroundBrushes() {}

    /**
     * Build the legacy brushes followed by the bundled surfaces for offline authoring.
     * @param brushes editor selection, optionally shared with placement tools
     * @return labelled terrain previews with protocol symbols as user data
     */
    public static GridPane palette(ToggleGroup brushes) {
        var ground = new GridPane(8, 7);
        int index = 0;
        for (var brush : GroundDraft.Brush.values()) {
            ground.add(control(brushes, brush.symbol, brush.label, brush.control), index % 2, index / 2);
            index++;
        }
        for (var material : BuildKit.Ground.values()) {
            if (material == BuildKit.Ground.GRASS) continue;
            ground.add(control(brushes, material.symbol(), material.label(), "brush-kit-" + material.id()),
                    index % 2, index / 2);
            index++;
        }
        return ground;
    }

    /**
     * @param brushes shared selection
     * @param symbol character persisted in the raster
     * @param label visible brush title
     * @param id UI and test identifier
     * @return terrain brush with a rendered sample
     */
    private static ToggleButton control(ToggleGroup brushes, char symbol, String label, String id) {
        var button = new ToggleButton(label);
        button.setId(id);
        button.setUserData(String.valueOf(symbol));
        button.setToggleGroup(brushes);
        button.setMaxWidth(Double.MAX_VALUE);
        var image = new Canvas(68, 34);
        TerrainPaint.ground(image.getGraphicsContext2D(), new Part(List.of(String.valueOf(symbol).repeat(2)), List.of()),
                0, 0, 34);
        button.setGraphic(image);
        button.setContentDisplay(ContentDisplay.TOP);
        button.setPrefWidth(91);
        button.setWrapText(true);
        return button;
    }
}
