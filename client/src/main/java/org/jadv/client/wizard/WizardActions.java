package org.jadv.client.wizard;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.client.wizard.model.WizardIntervention;
import org.jadv.client.wizard.model.WizardMap;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.ItemType;
import org.jadv.protocol.terrain.Point;

/** Separate proposal controls for the currently authorised map. */
final class WizardActions {
    /** Stable choices sorted by technical catalogue identifier. */
    private static final List<ItemType> TYPES = Game.ACCOUNT_TYPES.values().stream()
            .sorted(Comparator.comparing(ItemType::id)).toList();
    /** A dark background keeps each button separate from the terrain. */
    private static final Color BUTTON = new Color(0x263e48);
    /** The picked action or deliberate confirmation is marked in the same control set. */
    private static final Color CHOSEN = new Color(0x415e62);
    /** One heading, at most four actions, then destination, type and confirmation. */
    private static final int MAX_ROWS = 8;

    /** A proposal and its receipt never outlive this inspection. */
    private final WizardVisit visit;
    /** Whether the sidebar is displaying the proposal controls. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private boolean open;
    /** Source observed before leaving the entity list for this proposal. */
    private WizardMap.Entity source;
    /** Currently chosen action, or null until the user picks one. */
    private WizardIntervention.Action action;
    /** Destination proposed independently of the source and camera. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private Point destination;
    /** Which catalogue type is displayed. */
    private int type;
    /** Exact proposal displayed for explicit confirmation. */
    private WizardIntervention armed;
    /** Local feedback for an incomplete or invalid proposal. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private String hint = "";

    /** Attach a fresh panel to the current editor release.
     * @param visit current wizard connection binding
     */
    WizardActions(WizardVisit visit) {
        this.visit = visit;
    }

    /** Switch between the observation list and a fresh proposal.
     * @param target original selected record, or null before creating a piece
     */
    void toggle(WizardMap.Entity target) {
        open = !open;
        source = open ? target : null;
        clear();
    }

    /** Apply a map click to the proposed destination without modifying the source or the camera.
     * @param position destination selected on the map
     * @return whether this panel consumed the click
     */
    boolean destination(Point position) {
        if (!open || action == null || !action.isLocation()) return false;
        if (!visit.writePending()) {
            destination = position;
            armed = null;
            hint = "";
        }
        return true;
    }

    /** Require renewed confirmation after keyboard focus leaves the wizard window. */
    void disarm() {
        if (armed != null) hint = "";
        armed = null;
    }

    /** Lay out the visible proposal controls in the reserved sidebar.
     * @param destination output graphics
     * @param bounds available sidebar
     * @param line default UI row height
     */
    void paint(Graphics2D destination, Rectangle bounds, int line) {
        var g = (Graphics2D) destination.create();
        try {
            int height = rowHeight(bounds, line);
            g.clip(bounds);
            g.setFont(g.getFont().deriveFont(Math.min(g.getFont().getSize2D(), height - 5f)));
            g.setColor(new Color(TerrainTile.DARK));
            g.fill(bounds);
            control(g, bounds, height, 0, source == null ? "Neues Bodenstück" : source.label(), false);
            int row = 1;
            for (var candidate : options()) {
                control(g, bounds, height, row++, candidate.getLabel(), candidate == action);
            }
            if (action == null) return;
            if (action.isLocation()) {
                String label = this.destination == null ? "Ziel in Karte wählen"
                        : String.format(Locale.GERMANY, "Ziel %.1f / %.1f", this.destination.x(), this.destination.y());
                control(g, bounds, height, row++, label, false);
            }
            if (action.isCatalogue()) control(g, bounds, height, row++, "‹  " + TYPES.get(type).name() + "  ›", false);
            control(g, bounds, height, row, armed == null ? "Prüfen" : "Bestätigen", armed != null);
        } finally {
            g.dispose();
        }
    }

    /** Process the same rows drawn in the reserved sidebar.
     * @param x screen column
     * @param y screen row
     * @param bounds sidebar rectangle
     * @param line default UI row height
     */
    void click(int x, int y, Rectangle bounds, int line) {
        if (visit.writePending()) return;
        int row = (y - bounds.y) / rowHeight(bounds, line) - 1;
        if (row < 0) return;
        var options = options();
        if (row < options.size()) {
            clear();
            action = options.get(row);
            return;
        }
        if (action == null) return;
        int arguments = options.size() + (action.isLocation() ? 1 : 0);
        if (action.isCatalogue() && row == arguments) {
            type = Math.floorMod(type + (x < bounds.getCenterX() ? -1 : 1), TYPES.size());
            armed = null;
            hint = "";
            return;
        }
        if (row == arguments + (action.isCatalogue() ? 1 : 0)) confirm();
    }

    /** Present the exact prepared values, then submit that proposal only on a second click. */
    private void confirm() {
        if (armed == null) {
            var proposal = new WizardIntervention(action, action == WizardIntervention.Action.CREATE ? null : source,
                    destination, action.isCatalogue() ? TYPES.get(type).id() : "");
            if (!proposal.valid(visit.getMap())) {
                hint = action.isLocation() ? "Ziel innerhalb der Karte wählen." : "Objekt prüfen. Übersicht aktualisieren.";
                return;
            }
            armed = proposal;
            hint = action.getLabel() + (proposal.target() == null ? "" : " · " + proposal.target().key());
        } else if (visit.intervene(armed)) {
            clear();
        } else {
            disarm();
            hint = "Ziel nicht mehr verfügbar. Übersicht aktualisieren.";
        }
    }

    /** Clear unsent intent and restore the default catalogue choice. */
    private void clear() {
        action = null;
        destination = null;
        armed = null;
        hint = "";
        type = Math.max(0, TYPES.indexOf(Game.ACCOUNT_TYPES.get("shield")));
    }

    /** Determine which actions the original observation can supply.
     * @return supported controls for this proposal
     */
    private List<WizardIntervention.Action> options() {
        return Arrays.stream(WizardIntervention.Action.values()).filter(candidate -> candidate.offers(source)).toList();
    }

    /** Fit the proposal even in a short high-scale window.
     * @param bounds available sidebar
     * @param line preferred toolbar row height
     * @return row height shared by drawing and pointer mapping
     */
    private static int rowHeight(Rectangle bounds, int line) {
        return Math.max(12, Math.min(line, bounds.height / MAX_ROWS));
    }

    /** Paint one row with its own horizontal clip.
     * @param destination output graphics
     * @param bounds available sidebar
     * @param height row height
     * @param row row index
     * @param label visible field or button title
     * @param chosen whether this is the current action or confirmation
     */
    private static void control(Graphics2D destination, Rectangle bounds, int height, int row, String label, boolean chosen) {
        var g = (Graphics2D) destination.create(bounds.x, bounds.y + row * height, bounds.width, height);
        try {
            g.setColor(chosen ? CHOSEN : BUTTON);
            g.fillRoundRect(2, 1, bounds.width - 4, height - 2, 4, 4);
            g.setColor(Color.WHITE);
            g.drawString(label, 6, height - 5);
        } finally {
            g.dispose();
        }
    }
}
