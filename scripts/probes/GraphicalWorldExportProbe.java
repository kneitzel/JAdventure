package de.jadventure.application.world.authoring;

import de.jadventure.application.world.authoring.MapDraft.Brush;
import de.jadventure.business.world.area.Map.Cell;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Export the ordinary graphical editor's test draft for the account-client probe.
 *
 * <p>Use the same checked grid adapter as the native workbench. The test
 * runner supplies a temporary output path and checks that the original world
 * stays byte-identical after export and the isolated account preview.</p>
 */
final class GraphicalWorldExportProbe {
    /** Use the public command-line entry point. */
    private GraphicalWorldExportProbe() { }

    /**
     * Execute the documented sequence of reusable-piece and terrain edits.
     * @param args original sample directory and an unused output path
     * @throws IOException if a checked operation, publication or reopen fails
     */
    public static void main(String[] args) throws IOException {
        var source = Path.of(args[0]);
        var output = Path.of(args[1]);
        var world = new WorldDraft(WorldFolder.read(source));
        var address = new WorldAddress("map:lantern-yard");
        var editor = new MapDraft(world, address);
        editor.place(new Cell(29, 3), "straight-wall", 0, "");
        editor.place(new Cell(33, 3), "straight-wall", 0, "");
        editor.rotate(1);
        editor.move(1, new Cell(32, 3));
        editor.remove(1);
        if (!world.undo()) {
            throw new AssertionError("Expected the removed piece to be recoverable");
        }
        editor.paint(new Cell(31, 5), new Cell(32, 5), Brush.WALL);
        WorldFolder.publish(world.catalog(), output, List.of(WorldFolder.inputRoot(source)));
        var map = WorldFolder.read(output).open(address);
        if (map.map().terrain().decorations().size() != 2 || map.isCellOpen(new Cell(31, 5))
                || map.isCellOpen(new Cell(32, 5)) || !map.isCellOpen(new Cell(29, 3))) {
            throw new AssertionError("The reopened map must retain both cosmetic pieces and its terrain boundary");
        }
    }
}
