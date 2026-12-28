package org.jadv.client;

import org.jadv.protocol.Point;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.util.Locale;

/** Wizard-only controls and north-up projection. Reads a detached privileged map model. */
final class WizardCanvas {
    /** Background for controls and empty regions. */
    private static final Color PANEL = new Color(0x16262d);
    /** Selected row or toolbar button background. */
    private static final Color ACTIVE = new Color(0x36505b);
    /** Text colour shared by controls and technical identifiers. */
    private static final Color TEXT = new Color(0xe4ebe5);
    /** Selection marker and title colour. */
    private static final Color GOLD = new Color(0xffd883);
    /** Toolbar labels in the order used by pointer routing. */
    private static final String[] BUTTONS = {"Übersicht", "Bereich", "Gesamtsicht", "Aktualisieren", "Eingriffe", "Gelände", "Inhalte", "Schließen"};

    /** Data and mode belong to the owning visit. */
    private final WizardVisit visit;
    /** Explicit proposals for this inspection stay separate from the drawn world. */
    private final WizardActions actions;
    /** Existing SDL handle borrowed while a terrain text field has focus. */
    private long window;
    /** Privileged terrain workbench currently displayed in place of the map controls. */
    private WizardTerrainCanvas terrain;
    /** Native content workbench currently displayed in place of the map controls. */
    private WizardStudioCanvas studio;
    /** Logical bounds of the terrain body. */
    private Rectangle area = new Rectangle();
    /** Logical bounds of the scrollable entity list. */
    private Rectangle list = new Rectangle();
    /** Window width used to lay out the toolbar. */
    private int width;
    /** Logical height of one control or entity row. */
    private int line = 23;
    /** Current text size in window units. */
    private float textSize = 12;
    /** First visible entity index in the independent list. */
    private int offset;
    /** Camera position in instance metres. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private Point centre;
    /** Independent scale within the selected projection. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
    private double zoom;
    /** Selected visible row. Always checked against the current published entity list. */
    private WizardMap.Entity selected;

    /** Bind only the previously saved camera position and zoom.
     * @param visit current privileged read session
     * @param settings character's local preferences
     */
    WizardCanvas(WizardVisit visit, WizardPreference settings) {
        this.visit = visit;
        actions = new WizardActions(visit);
        centre = settings.centre();
        zoom = settings.zoom();
    }

    /** Paint to an off-screen image in SDL logical units.
     * @param g output graphics, owned by the caller
     * @param width current logical window width
     * @param height current logical window height
     * @param percent game UI preference
     */
    void paint(Graphics2D g, int width, int height, int percent) {
        if (studio != null) {
            studio.paint(g, width, height, percent);
            return;
        }
        if (terrain != null) {
            terrain.paint(g, width, height, percent);
            return;
        }
        this.width = width;
        textSize = Math.min(24 * percent / 100f, width / 49f);
        line = Math.round(textSize + 11);
        var map = visit.getMap();
        if (selected != null) selected = map.entities.stream().filter(selected::matches).findFirst().orElse(null);
        int side = Math.clamp(width / 3, 150, 360);
        area = new Rectangle(8, 2 * line, width - side - 22, height - 4 * line - 8);
        list = new Rectangle(width - side - 8, 2 * line, side, area.height);
        g.setColor(PANEL);
        g.fillRect(0, 0, width, height);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, Math.round(textSize)));
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(GOLD);
        label(g, map.level + "   " + map.width + " × " + map.height, 8, line - 7, width - 16);
        for (int i = 0; i < BUTTONS.length; i++) {
            var button = button(i);
            g.setColor(i == visit.getMode().ordinal() || i == 4 && actions.isOpen() ? ACTIVE : PANEL.brighter());
            g.fillRoundRect(button.x, button.y, button.width, button.height, 5, 5);
            g.setColor(TEXT);
            label(g, BUTTONS[i], button.x + 6, button.y + line - 9, button.width - 12);
        }
        map(g, map);
        if (actions.isOpen()) actions.paint(g, list, line);
        else list(g, map);
        footer(g, map, height);
    }

    /** Dispatch a confirmed click. The owning window handles the close request.
     * @param x logical window column
     * @param y logical window row
     * @return true to close this window
     */
    boolean click(int x, int y) {
        if (studio != null) return leaveStudio(studio.click(x, y));
        if (terrain != null) return leaveTerrain(terrain.click(x, y));
        var map = visit.getMap();
        for (int i = 0; i < BUTTONS.length; i++) {
            if (!button(i).contains(x, y)) continue;
            switch (i) {
                case 0 -> choose(WizardVisit.Mode.OVERVIEW);
                case 1 -> choose(WizardVisit.Mode.DETAIL);
                case 2 -> choose(WizardVisit.Mode.COMPLETE);
                case 3 -> {
                    selected = null;
                    visit.refresh();
                }
                case 4 -> actions.toggle(selected);
                case 5 -> {
                    var workbench = visit.openTerrain();
                    if (workbench != null) terrain = new WizardTerrainCanvas(workbench, window, visit.start);
                }
                case 6 -> {
                    var workbench = visit.openStudio();
                    if (workbench != null) studio = new WizardStudioCanvas(workbench, window);
                }
                case 7 -> { return true; }
                default -> throw new IllegalStateException();
            }
            return false;
        }
        if (list.contains(x, y)) {
            if (actions.isOpen()) {
                actions.click(x, y, list, line);
                return false;
            }
            int index = offset + (y - list.y) / line;
            if (index < map.entities.size()) {
                selected = map.entities.get(index);
                centre = map.bound(selected.position());
                choose(visit.getMode());
            }
        } else if (area.contains(x, y)) {
            var projection = projection(map);
            var clicked = new Point(centre.x() + (x - area.getCenterX()) / projection.scale,
                    centre.y() - (y - area.getCenterY()) / projection.scale);
            if (actions.destination(new Point(Math.floor(clicked.x()) + 0.5, Math.floor(clicked.y()) + 0.5))) return false;
            centre = map.bound(clicked);
            choose(visit.getMode());
        }
        return false;
    }

    /** Move the camera across the instance without touching the player's view.
     * @param x horizontal direction, negative for west
     * @param y vertical direction, negative for south
     */
    void pan(int x, int y) {
        var map = visit.getMap();
        var projection = projection(map);
        double step = 32 / projection.scale;
        centre = map.bound(new Point(centre.x() + x * step, centre.y() + y * step));
        choose(visit.getMode());
    }

    /** Restore the camera to the confirmed playing position and request local terrain.
     * @param position confirmed personal position at activation
     */
    void home(Point position) {
        centre = visit.getMap().bound(position);
        zoom = 1;
        choose(WizardVisit.Mode.DETAIL);
    }

    /** Scroll the entity list or zoom the independent map.
     * @param direction positive toward closer zoom or earlier list entries
     * @param x pointer column
     * @param y pointer row
     */
    void wheel(int direction, int x, int y) {
        if (studio != null) {
            studio.wheel(direction, x);
            return;
        }
        if (terrain != null) {
            terrain.zoom(direction);
            return;
        }
        if (list.contains(x, y)) {
            if (!actions.isOpen()) offset = Math.clamp(offset - direction * 3, 0, lastOffset(visit.getMap()));
        } else {
            zoom = Math.clamp(zoom * Math.pow(1.25, direction), 1, 16);
        }
    }

    /** Clear a prepared confirmation when the window loses focus. */
    void unfocus() {
        actions.disarm();
        if (terrain != null) terrain.blur();
        if (studio != null) studio.blur();
    }

    /** Borrow the existing map window for native text input.
     * @param window SDL handle, zero in isolated tests
     */
    void window(long window) { this.window = window; }

    /** Process navigator keys and editor text commands under the same focus fence.
     * @param key SDL key code
     * @param modifiers SDL modifier flags
     * @return whether an editor workbench consumed the event
     */
    boolean editorKey(int key, int modifiers) {
        if (studio != null) return studio.key(key, modifiers);
        return terrain != null && terrain.key(key, modifiers);
    }

    /** Deliver committed characters or provisional composition to the active editor.
     * @param event borrowed SDL input
     */
    void editorText(org.lwjgl.sdl.SDL_Event event) {
        if (studio != null) studio.inputText(event);
        else if (terrain != null) terrain.text(event);
    }

    /** Display terrain coordinates while hovering on an authorised editor.
     * @param x screen column
     * @param y screen row
     * @return whether the terrain view changed
     */
    boolean motion(int x, int y) {
        if (terrain == null) return false;
        terrain.motion(x, y);
        return true;
    }

    /** Draw a deliberate rectangle only in the terrain workbench.
     * @param x1 starting column
     * @param y1 starting row
     * @param x2 ending column
     * @param y2 ending row
     */
    void drag(int x1, int y1, int x2, int y2) {
        if (terrain != null) terrain.stroke(x1, y1, x2, y2);
    }

    /** Ask before closing a dirty workbench.
     * @return whether the native wizard window may close immediately
     */
    boolean requestClose() {
        if (studio != null) return leaveStudio(studio.closeRequest());
        return terrain == null || leaveTerrain(terrain.leave(WizardTerrainCanvas.Exit.WINDOW));
    }

    /** Erase the content view after an accepted departure.
     * @param exit user's accepted departure
     * @return whether the native wizard window should close
     */
    private boolean leaveStudio(WizardTerrainCanvas.Exit exit) {
        if (exit == WizardTerrainCanvas.Exit.NONE) return false;
        studio.dispose();
        studio = null;
        if (exit == WizardTerrainCanvas.Exit.MAP) visit.leaveStudio();
        return exit == WizardTerrainCanvas.Exit.WINDOW;
    }

    /** Retire the native inputs and every privileged form without asking after revocation. */
    void dispose() {
        unfocus();
        if (studio != null) {
            studio.dispose();
            studio = null;
        }
    }

    /** Carry out an accepted choice to dismiss the workbench or the window.
     * @param exit user's accepted departure
     * @return whether to close the native map window
     */
    private boolean leaveTerrain(WizardTerrainCanvas.Exit exit) {
        if (exit == WizardTerrainCanvas.Exit.NONE) return false;
        terrain.blur();
        terrain = null;
        visit.leaveTerrain();
        return exit == WizardTerrainCanvas.Exit.WINDOW;
    }

    /** Select a delivery mode at the current camera location.
     * @param mode data to request next
     */
    void choose(WizardVisit.Mode mode) {
        visit.choose(mode, centre);
    }

    /** Derive the same toolbar rectangle for rendering and input.
     * @param index button in toolbar order
     * @return click and draw bounds
     */
    private Rectangle button(int index) { return button(index, width, line); }

    /** Derive the toolbar bounds for this logical viewport.
     * @param index button in toolbar order
     * @param width logical window width
     * @param line logical line height
     * @return matching draw and pointer bounds
     */
    static Rectangle button(int index, int width, int line) {
        int step = Math.max(1, (width - 16) / BUTTONS.length);
        return new Rectangle(8 + step * index, line, step - 3, line - 3);
    }

    /** Bounds for an entity list that can be scrolled independently of the map.
     * @param map current entity projection
     * @return last useful first row
     */
    private int lastOffset(WizardMap map) {
        return Math.max(0, map.entities.size() - Math.max(1, list.height / line));
    }

    /** Draw visible entity identifiers and status only in this native window.
     * @param g destination graphics
     * @param map privileged map model
     */
    private void list(Graphics2D g, WizardMap map) {
        offset = Math.clamp(offset, 0, lastOffset(map));
        g.setColor(new Color(TerrainTile.DARK));
        g.fill(list);
        int count = Math.min(list.height / line, map.entities.size() - offset);
        for (int i = 0; i < count; i++) {
            var entity = map.entities.get(offset + i);
            int y = list.y + i * line;
            if (entity.equals(selected)) {
                g.setColor(ACTIVE);
                g.fillRect(list.x, y, list.width, line);
            }
            g.setColor(marker(entity));
            g.fillOval(list.x + 6, y + line / 2 - 3, 6, 6);
            g.setColor(TEXT);
            label(g, entity.label() + "  " + entity.key(), list.x + 18, y + line - 7, list.width - 24);
        }
    }

    /** Draw terrain and privileged markers through the same coordinate transformation.
     * @param destination output graphics
     * @param map current privileged data
     */
    private void map(Graphics2D destination, WizardMap map) {
        var g = (Graphics2D) destination.create();
        try {
            g.clip(area);
            g.setColor(new Color(TerrainTile.DARK));
            g.fill(area);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            var view = projection(map);
            tile(g, view, map.overview, 0, 0, map.width, map.height);
            if (visit.getMode() == WizardVisit.Mode.DETAIL) {
                for (var entry : map.details.entrySet()) {
                    var key = entry.getKey();
                    var image = entry.getValue();
                    tile(g, view, image, key.x(), key.y(), image.getWidth(), image.getHeight());
                }
            }
            for (var entity : map.entities) {
                int x = view.x(entity.position().x());
                int y = view.y(entity.position().y());
                if (!area.contains(x, y)) continue;
                int radius = entity.equals(selected) ? 5 : 3;
                g.setColor(Color.BLACK);
                g.fillOval(x - radius - 1, y - radius - 1, 2 * radius + 2, 2 * radius + 2);
                g.setColor(marker(entity));
                g.fillOval(x - radius, y - radius, 2 * radius, 2 * radius);
            }
            var destinationPoint = actions.getDestination();
            if (destinationPoint != null) {
                int x = view.x(destinationPoint.x());
                int y = view.y(destinationPoint.y());
                g.setColor(GOLD);
                g.drawOval(x - 7, y - 7, 14, 14);
                g.drawLine(x - 4, y, x + 4, y);
                g.drawLine(x, y - 4, x, y + 4);
            }
        } finally {
            g.dispose();
        }
    }

    /** Place a north-up raster in its original instance coordinates.
     * @param g clipped map graphics
     * @param view current projection
     * @param image image with northernmost cells at the top
     * @param x western edge in cells
     * @param y southern edge in cells
     * @param w width in cells
     * @param h height in cells
     */
    private static void tile(Graphics2D g, Projection view, java.awt.image.BufferedImage image,
                             int x, int y, int w, int h) {
        int left = view.x(x);
        int top = view.y(y + h);
        g.drawImage(image, left, top, view.x(x + w) - left, view.y(y) - top, null);
    }

    /** @param map current map dimensions
     * @return independent projection over the available body
     */
    private Projection projection(WizardMap map) {
        double sx = Math.max(1, area.width);
        double sy = Math.max(1, area.height);
        double base = visit.getMode() == WizardVisit.Mode.DETAIL
                ? Math.min(sx, sy) / WizardMap.SIDE : Math.min(sx / map.width, sy / map.height);
        return new Projection(area.getCenterX() - centre.x() * base * zoom,
                area.getCenterY() + centre.y() * base * zoom, base * zoom);
    }

    /** Display the current position, load count and the selected technical record.
     * @param g output graphics
     * @param map current map model
     * @param height window height
     */
    private void footer(Graphics2D g, WizardMap map, int height) {
        g.setColor(TEXT);
        String state = String.format(Locale.GERMANY, "%.1f / %.1f   ·   %d Figuren und Objekte",
                centre.x(), centre.y(), map.entities.size());
        String terrain = switch (visit.getMode()) {
            case OVERVIEW -> "";
            case DETAIL -> map.details.containsKey(map.tile(centre)) ? "   ·   Bereich geladen" : "   ·   Bereich lädt …";
            case COMPLETE -> "   ·   " + map.loaded + " / " + map.regions + " Bereiche";
        };
        label(g, state + terrain, 8, height - line - 6, width - 16);
        String feedback = actions.getHint().isEmpty() ? visit.getFeedback() : actions.getHint();
        if (!feedback.isEmpty()) {
            label(g, feedback, 8, height - 6, width - 16);
        } else if (selected != null) {
            String item = String.format(Locale.GERMANY, "%s · %s · %.1f / %.1f", selected.kind(), selected.key(),
                    selected.position().x(), selected.position().y());
            if (selected.seconds() >= 0) item += "   ·   Nachschub " + selected.seconds() + " s";
            label(g, item, 8, height - 6, width - 16);
        }
    }

    /** Resolve distinct map colours from technical entity kinds.
     * @param entity authoritative inspection row
     * @return colour used by the marker and its list row
     */
    private static Color marker(WizardMap.Entity entity) {
        return switch (entity.kind()) {
            case "player" -> GOLD;
            case "npc" -> new Color(0xff9473);
            case "item", "spawn", "vacant" -> new Color(0x8be4c4);
            default -> TEXT;
        };
    }

    /** Draw bounded text clipped at the right edge of its own column.
     * @param destination output graphics
     * @param text visible contents
     * @param x left edge
     * @param baseline text baseline
     * @param w available width
     */
    private void label(Graphics2D destination, String text, int x, int baseline, int w) {
        var g = (Graphics2D) destination.create();
        try {
            g.clipRect(x, baseline - line, w, line * 2);
            g.drawString(text, x, baseline);
        } finally {
            g.dispose();
        }
    }

    /** North-up affine map.
     * @param west screen column for instance coordinate zero
     * @param south screen row for instance coordinate zero
     * @param scale logical drawing units per metre
     */
    private record Projection(double west, double south, double scale) {
        /** @param world columns east of the origin
         * @return logical screen column
         */
        int x(double world) { return (int) Math.round(west + world * scale); }

        /** @param world rows north of the origin
         * @return logical screen row
         */
        int y(double world) { return (int) Math.round(south - world * scale); }
    }
}
