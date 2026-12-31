package de.jadventure.client;

import de.jadventure.client.DesktopLayout.Box;
import de.jadventure.facade.game.client.protocol.WizardGround;
import de.jadventure.facade.game.client.protocol.WizardGround.Action;
import de.jadventure.facade.game.client.protocol.WizardGroundObject;
import de.jadventure.facade.game.client.protocol.WizardGroundView;
import java.util.List;

/**
 * Maintain the wizard tool's camera, object selection and destination for one region revision.
 *
 * <p>Adopt a released region before deriving pointer coordinates or building an
 * operation. Selection uses the supplied ground references and the current
 * area and revision. If a replacement release invalidates the selection,
 * an ordinary picture of the previous area cannot be reused as a request.
 * Send the generated request through {@link WizardDesktopState}, which checks
 * the active operation and owns the proposal and reply lifetime.</p>
 */
final class WizardGroundSelection {
    /** Number of map cells on each axis in the server's camera window. */
    static final int SPAN = 16;
    /** Number of selectable rows in one page of the tool. */
    static final int PAGE_SIZE = 4;
    /** Most recent authorized region, or null until inspection succeeds. */
    private WizardGroundView region;
    /** Exact selected ground object, including its embedded piece identity. */
    private WizardGroundObject object;
    /** Destination chosen independently from the object selection. */
    private Cell destination;
    /** Offset into the currently visible objects. */
    private int page;

    /**
     * Adopt the latest region without carrying an old selection across an area change or object revision.
     * @param next latest authorized area view, or null after withdrawal
     */
    void adopt(WizardGroundView next) {
        if (next == null || region == null || !region.getArea().equals(next.getArea())
                || region.getRevision() != next.getRevision()) {
            object = null;
            destination = null;
        }
        if (next == null || region == null || region.getX() != next.getX() || region.getY() != next.getY()
                || !region.getArea().equals(next.getArea())) {
            page = 0;
        }
        region = next;
        if (region != null) {
            page = Math.min(page, lastPage());
        }
    }

    /**
     * Move the wizard camera by whole windows without changing any player state.
     * @param east signed horizontal window offset
     * @param north signed vertical window offset
     * @return bounded request for the next local camera origin
     */
    WizardGround pan(int east, int north) {
        int x = Math.clamp(region.getX() + east * SPAN, 0, lastOrigin(region.getWidth()));
        int y = Math.clamp(region.getY() + north * SPAN, 0, lastOrigin(region.getHeight()));
        return WizardGround.newBuilder().setAction(Action.REGION).setArea(region.getArea()).setX(x).setY(y).build();
    }

    /**
     * Find the last aligned origin on a map axis.
     * @param extent length in cells
     * @return final origin still inside the map
     */
    private static int lastOrigin(int extent) {
        return Math.max(0, extent - 1) / SPAN * SPAN;
    }

    /**
     * Convert a framebuffer press to a server coordinate inside the published camera rows.
     * @param grid rectangle of the complete square camera window
     * @param x physical horizontal coordinate
     * @param y physical vertical coordinate
     */
    void aim(Box grid, float x, float y) {
        if (region == null || !grid.contains(x, y)) {
            return;
        }
        int column = (int) ((x - grid.x()) * SPAN / grid.width());
        int row = (int) ((y - grid.y()) * SPAN / grid.height());
        if (row < region.getRowsCount()) {
            String symbols = region.getRows(row);
            if (column < symbols.codePointCount(0, symbols.length())) {
                destination = new Cell(region.getX() + column, region.getY() + row);
            }
        }
    }

    /**
     * Select a ground row from the current revision without changing the map destination.
     * @param item exact row presented in the camera window
     */
    void select(WizardGroundObject item) {
        if (region != null && region.getObjectsList().contains(item)) {
            object = item;
        }
    }

    /** {@return current selected ground object or null} */
    WizardGroundObject object() {
        return object;
    }

    /** {@return chosen map destination or null} */
    Cell destination() {
        return destination;
    }

    /** {@return rows in the current selection page} */
    List<WizardGroundObject> visibleObjects() {
        var objects = region.getObjectsList();
        return objects.subList(page * PAGE_SIZE, Math.min((page + 1) * PAGE_SIZE, objects.size()));
    }

    /** {@return zero-based page displayed by the tool} */
    int page() {
        return page;
    }

    /** {@return last valid page of the current list} */
    int lastPage() {
        return Math.max(0, region.getObjectsCount() - 1) / PAGE_SIZE;
    }

    /**
     * Change the object list page independently of the camera position.
     * @param step signed increment
     */
    void page(int step) {
        page = Math.clamp(page + step, 0, lastPage());
    }

    /**
     * Build a preview request bound to the displayed area's exact revision and chosen object or destination.
     * @param action one of the four ground mutations
     * @param template typed template address for creation or conversion
     * @return request if the required local inputs are present, otherwise null
     */
    WizardGround prepare(Action action, String template) {
        if (region == null || switch (action) {
            case PREPARE_CREATE, PREPARE_MOVE, PREPARE_CHANGE, PREPARE_REMOVE -> false;
            default -> true;
        }) {
            return null;
        }
        boolean usesObject = action != Action.PREPARE_CREATE;
        boolean usesCell = action == Action.PREPARE_CREATE || action == Action.PREPARE_MOVE;
        boolean usesTemplate = action == Action.PREPARE_CREATE || action == Action.PREPARE_CHANGE;
        if ((usesObject && object == null) || (usesCell && destination == null) || (usesTemplate && template.isBlank())) {
            return null;
        }
        var request = WizardGround.newBuilder().setAction(action).setArea(region.getArea()).setRevision(region.getRevision());
        if (usesObject) {
            request.setTarget(object.getId());
        }
        if (usesCell) {
            request.setX(destination.x()).setY(destination.y());
        }
        if (usesTemplate) {
            request.setTemplate(template.strip());
        }
        return request.build();
    }

    /**
     * One selected destination in absolute area-cell coordinates.
     * @param x east coordinate
     * @param y north coordinate
     */
    record Cell(int x, int y) { }
}
