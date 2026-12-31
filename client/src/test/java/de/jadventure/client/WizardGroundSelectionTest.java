package de.jadventure.client;

import de.jadventure.client.DesktopLayout.Box;
import de.jadventure.facade.game.client.protocol.WizardGround.Action;
import de.jadventure.facade.game.client.protocol.WizardGroundObject;
import de.jadventure.facade.game.client.protocol.WizardGroundView;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verify independent wizard camera navigation and exact destination selection.
 *
 * <p>Adopt a region, pan by cells, select a released piece and prepare an operation
 * bound to that object's reference and target location. A withdrawn or differently
 * scoped region must not produce that operation.</p>
 */
@Tag("JADV-232")
@Tag("JADV-232/G")
class WizardGroundSelectionTest {
    /**
     * Select a separately chosen object and destination across windows of the same confirmed revision.
     */
    @Test
    void pansByCellsAndBindsTheExactObjectToAnIndependentDestination() {
        var tool = new WizardGroundSelection();
        var drop = WizardGroundObject.newBuilder().setId("1f602539-c264-43af-929c-b185930772d1")
                .setX(32).setY(16).setTemplate("item:shield").build();
        tool.adopt(region(32, 16, 5).addObjects(drop).build());
        tool.select(drop);
        assertEquals(48, tool.pan(1, 0).getX());
        assertEquals(16, tool.pan(1, 0).getY());

        tool.adopt(region(48, 16, 5).build());
        var grid = new Box(200, 150, 320, 320);
        tool.aim(grid, 230, 171);
        var move = tool.prepare(Action.PREPARE_MOVE, "");
        assertEquals("instance:yard-2", move.getArea());
        assertEquals(5, move.getRevision());
        assertEquals(drop.getId(), move.getTarget());
        assertEquals(49, move.getX());
        assertEquals(17, move.getY());
        tool.aim(grid, 241, 150);
        assertEquals(49, tool.destination().x(), "partial rows cannot be selected beyond the released cells");

        tool.adopt(region(48, 16, 6).build());
        assertNull(tool.prepare(Action.PREPARE_MOVE, ""));
        assertNull(tool.destination());
    }

    /**
     * Clear a previous selection on withdrawal or switching to a different area with the same revision.
     */
    @Test
    void cannotStageFromWithdrawnOrOtherAreaData() {
        var tool = new WizardGroundSelection();
        var drop = WizardGroundObject.newBuilder().setId("1f602539-c264-43af-929c-b185930772d1").build();
        tool.adopt(region(0, 0, 5).addObjects(drop).build());
        tool.select(drop);
        assertEquals(drop.getId(), tool.prepare(Action.PREPARE_REMOVE, "").getTarget());
        tool.adopt(region(0, 0, 5).setArea("instance:yard-3").build());
        assertNull(tool.object());
        assertNull(tool.prepare(Action.PREPARE_REMOVE, ""));
        tool.adopt(null);
        assertNull(tool.prepare(Action.PREPARE_CREATE, "item:shield"));
    }

    /**
     * Build a short edge region with fixed camera bounds.
     * @param x absolute camera origin
     * @param y absolute camera origin
     * @param revision confirmed ground state revision
     * @return test camera view, ready to attach objects
     */
    private static WizardGroundView.Builder region(int x, int y, long revision) {
        return WizardGroundView.newBuilder().setArea("instance:yard-2").setWidth(50).setHeight(18)
                .setX(x).setY(y).setRevision(revision).addRows("..").addRows("..");
    }
}
