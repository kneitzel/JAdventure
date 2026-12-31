package de.jadventure.application.world.authoring;

import de.jadventure.application.world.authoring.MapDraft.Layer;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Terrain;

import javax.swing.JComponent;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.Serial;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Optional;
import java.util.function.BiConsumer;

/**
 * Draw a scrollable cell projection of the checked offline map.
 *
 * <p>Painting and pointer coordinates use the same zero-based grid. The
 * complete map stays in the server model while painting touches only the
 * visible cells. Artwork is represented by top-down symbols with confirmed
 * quarter turns. The rendered collision overlay describes authored terrain
 * and closed gates in a fresh preview.</p>
 */
final class WorldMapCanvas extends JComponent {
    /** Swing serialization marker. The editor does not serialize this component. */
    @Serial
    private static final long serialVersionUID = 1L;
    /** Width and height of a grid cell in logical pixels. */
    static final int CELL_SIZE = 30;
    /** Margin between the viewport and the first map cell. */
    private static final int MARGIN = 16;
    /** Maximum editable canvas extent, matching explicit map terrain. */
    private static final int MAX_AXIS = 32_768;
    /** Empty canvas and sparse terrain background. */
    private static final Color PAPER = new Color(0x151d27);
    /** Base palette for walkable cells. */
    private static final Color GROUND = new Color(0x435f53);
    /** Base palette for unavailable or nonwalkable cells. */
    private static final Color GROUND_DARK = new Color(0x354742);
    /** Contrast color used for genuine movement restrictions. */
    private static final Color COLLISION = new Color(0xc38362);
    /** Shaded collision cells beyond the authored terrain pages. */
    private static final Color UNAVAILABLE = new Color(0x655263);
    /** Color for exact cursor selection and the planned stroke rectangle. */
    private static final Color SELECTION = new Color(0x83eee1);

    /** Callback receives the first and last exact cell in a gesture. */
    private final BiConsumer<Cell, Cell> gesture;
    /** Visible layers for the current editor window. */
    private final EnumSet<Layer> visible = EnumSet.allOf(Layer.class);
    /** Checked map used to draw and resolve coordinates. */
    private Map map;
    /** Last selected cell in the current map. */
    private Cell selected;
    /** First cell of a paint preview, or null outside a gesture. */
    private Cell from;
    /** Last cell of a paint preview, or null outside a gesture. */
    private Cell to;
    /** Whether drags should preview a checked rectangular terrain edit. */
    private boolean stroke;

    /**
     * Create a canvas that reports actual map-cell gestures to its editor.
     * @param gesture consumer of one selected cell or rectangular stroke
     */
    WorldMapCanvas(BiConsumer<Cell, Cell> gesture) {
        this.gesture = gesture;
        setToolTipText("");
        var mouse = new MouseAdapter() {
            /** {@inheritDoc} */
            @Override
            public void mousePressed(MouseEvent event) {
                if (event.getButton() == MouseEvent.BUTTON1) {
                    from = cellAt(event.getX(), event.getY()).orElse(null);
                    to = from;
                    repaint();
                }
            }

            /** {@inheritDoc} */
            @Override
            public void mouseDragged(MouseEvent event) {
                if (from != null && stroke) {
                    to = cellAt(event.getX(), event.getY()).orElse(null);
                    repaint();
                }
            }

            /** {@inheritDoc} */
            @Override
            public void mouseReleased(MouseEvent event) {
                if (event.getButton() == MouseEvent.BUTTON1 && from != null) {
                    var first = from;
                    var last = cellAt(event.getX(), event.getY()).orElse(null);
                    from = null;
                    to = null;
                    repaint();
                    if (last != null && (stroke || first.equals(last))) {
                        WorldMapCanvas.this.gesture.accept(first, last);
                    }
                }
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    /**
     * Replace the map projection without changing a checked draft.
     * @param map current map, or null for a world without maps
     * @param selected cell to highlight, or null for no selection
     */
    void display(Map map, Cell selected) {
        this.map = map;
        this.selected = selected;
        revalidate();
        repaint();
    }

    /**
     * Show or hide one visual layer without affecting edit permissions.
     * @param layer visual layer
     * @param shown whether the layer should be drawn
     */
    void visible(Layer layer, boolean shown) {
        if (shown) {
            visible.add(layer);
        } else {
            visible.remove(layer);
        }
        repaint();
    }

    /**
     * Choose between single-cell interaction and rectangular terrain painting.
     * @param stroke whether the current tool supports a paint drag
     */
    void stroke(boolean stroke) {
        this.stroke = stroke;
    }

    /**
     * Convert pixels to the exact cell used by the renderer.
     * @param x horizontal logical pixel coordinate
     * @param y vertical logical pixel coordinate
     * @return the cell if the pointer is inside the current map
     */
    Optional<Cell> cellAt(int x, int y) {
        if (map == null || x < MARGIN || y < MARGIN) {
            return Optional.empty();
        }
        var cell = new Cell((x - MARGIN) / CELL_SIZE, (y - MARGIN) / CELL_SIZE);
        return shownCell(cell) ? Optional.of(cell) : Optional.empty();
    }

    /**
     * Get the logical pixel area of a map cell.
     * @param cell absolute map cell
     * @return its painted bounds from the canvas origin
     */
    static Rectangle bounds(Cell cell) {
        return new Rectangle(MARGIN + cell.x() * CELL_SIZE, MARGIN + cell.y() * CELL_SIZE, CELL_SIZE, CELL_SIZE);
    }

    /** {@inheritDoc} */
    @Override
    public Dimension getPreferredSize() {
        return map == null ? new Dimension(720, 440)
                : new Dimension(axisSize(map.width()), axisSize(map.height()));
    }

    /**
     * Calculate a scrollable pixel extent without overflowing for legacy maps.
     * @param cells map cells on one axis
     * @return representable extent with an outer margin
     */
    private static int axisSize(int cells) {
        return Math.min(cells, MAX_AXIS) * CELL_SIZE + 2 * MARGIN;
    }

    /**
     * Include only cells inside the displayed extent, even on a larger legacy map.
     * @param cell absolute map cell
     * @return whether the canvas can display the cell
     */
    private boolean shownCell(Cell cell) {
        return map.contains(cell) && cell.x() < MAX_AXIS && cell.y() < MAX_AXIS;
    }

    /** {@inheritDoc} */
    @Override
    public String getToolTipText(MouseEvent event) {
        return cellAt(event.getX(), event.getY()).map(cell -> "Cell " + cell.x() + ", " + cell.y()
                + " · chunk " + cell.x() / Terrain.CHUNK_SIZE + ", " + cell.y() / Terrain.CHUNK_SIZE).orElse(null);
    }

    /** {@inheritDoc} */
    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        var g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(PAPER);
            g.fillRect(0, 0, getWidth(), getHeight());
            if (map == null) {
                g.setColor(SELECTION);
                g.drawString("Open a world containing a map", MARGIN, 2 * MARGIN);
                return;
            }
            var clip = g.getClipBounds();
            if (clip == null) {
                clip = new Rectangle(0, 0, getWidth(), getHeight());
            }
            paintCells(g, clip);
            paintDecorations(g, clip);
            if (visible.contains(Layer.COLLISION)) {
                paintCollision(g, clip);
            }
            paintEntries(g, clip);
            paintSelection(g);
        } finally {
            g.dispose();
        }
    }

    /**
     * Paint the clipped grid and highlight actual terrain chunk boundaries.
     * @param g drawing context
     * @param clip visible region
     */
    private void paintCells(Graphics2D g, Rectangle clip) {
        for (int y = first(clip.y); y <= last(clip.y, clip.height, map.height()); y++) {
            for (int x = first(clip.x); x <= last(clip.x, clip.width, map.width()); x++) {
                var cell = new Cell(x, y);
                var tile = bounds(cell);
                int terrain = map.terrain().symbol(cell);
                if (visible.contains(Layer.TERRAIN) && terrain != 0) {
                    g.setColor(terrain == '.' ? GROUND : GROUND_DARK);
                    g.fillRect(tile.x, tile.y, CELL_SIZE, CELL_SIZE);
                }
                g.setColor(PAPER);
                g.drawRect(tile.x, tile.y, CELL_SIZE, CELL_SIZE);
                g.setColor(SELECTION.darker().darker());
                if (x % Terrain.CHUNK_SIZE == 0) {
                    g.drawLine(tile.x, tile.y, tile.x, tile.y + CELL_SIZE);
                }
                if (y % Terrain.CHUNK_SIZE == 0) {
                    g.drawLine(tile.x, tile.y, tile.x + CELL_SIZE, tile.y);
                }
            }
        }
    }

    /**
     * Project stock floors and rotated pieces from the saved coordinates.
     * @param g drawing context
     * @param clip visible region
     */
    private void paintDecorations(Graphics2D g, Rectangle clip) {
        for (var layer : Layer.values()) {
            if (!visible.contains(layer)) {
                continue;
            }
            for (var piece : map.terrain().decorations()) {
                if (Layer.of(piece.artwork()) == layer && shownCell(piece.cell())) {
                    var tile = bounds(piece.cell());
                    if (clip.intersects(tile)) {
                        drawPiece(g, tile, piece, layer);
                    }
                }
            }
        }
    }

    /**
     * Draw a flat floor swatch or a top-down stock-piece mark with its orientation.
     * @param g drawing context
     * @param tile exact containing cell
     * @param piece checked placed artwork
     * @param layer appropriate visual layer
     */
    private static void drawPiece(Graphics2D g, Rectangle tile, Terrain.Decoration piece, Layer layer) {
        var mark = (Graphics2D) g.create();
        try {
            mark.translate(tile.getCenterX(), tile.getCenterY());
            mark.rotate(piece.turns() * Math.PI / 2);
            if (layer == Layer.TERRAIN) {
                float hue = Math.floorMod(piece.artwork().hashCode(), 70) / 360f;
                mark.setColor(Color.getHSBColor(hue, .38f, .52f));
                mark.fillRect(-14, -14, 28, 28);
                mark.setColor(new Color(0xddcfad));
                mark.drawString(piece.artwork().substring(0, Math.min(3, piece.artwork().length())), -10, 4);
                return;
            }
            mark.setColor(layer == Layer.BUILDINGS ? new Color(0xdbbb86) : new Color(0xa6c5a5));
            mark.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (piece.artwork()) {
                case "straight-wall" -> mark.drawLine(-12, 9, 12, 9);
                case "wall-corner" -> mark.drawPolyline(new int[]{-12, 12, 12}, new int[]{9, 9, -11}, 3);
                case "doorframe", "door", "passage" -> {
                    mark.drawLine(-12, 9, -6, 9);
                    mark.drawLine(6, 9, 12, 9);
                    if (piece.artwork().equals("door")) {
                        mark.drawLine(-5, 9, 5, 9);
                    }
                }
                default -> {
                    mark.fillOval(-8, -8, 16, 16);
                    mark.setColor(PAPER);
                    mark.drawString(piece.artwork().substring(0, 1).toUpperCase(java.util.Locale.ROOT), -4, 4);
                }
            }
        } finally {
            mark.dispose();
        }
    }

    /**
     * Draw collision independently of either the base floor or decorative placements.
     * @param g drawing context
     * @param clip visible region
     */
    private void paintCollision(Graphics2D g, Rectangle clip) {
        for (int y = first(clip.y); y <= last(clip.y, clip.height, map.height()); y++) {
            for (int x = first(clip.x); x <= last(clip.x, clip.width, map.width()); x++) {
                var cell = new Cell(x, y);
                int terrain = map.terrain().symbol(cell);
                if (terrain == 0) {
                    var tile = bounds(cell);
                    g.setColor(UNAVAILABLE);
                    g.fillRect(tile.x + 2, tile.y + 2, CELL_SIZE - 4, CELL_SIZE - 4);
                } else if (!map.terrain().isWalkable(cell)) {
                    var tile = bounds(cell);
                    g.setColor(COLLISION);
                    g.drawLine(tile.x + 5, tile.y + 5, tile.x + CELL_SIZE - 5, tile.y + CELL_SIZE - 5);
                    if (terrain == '#') {
                        g.drawLine(tile.x + 5, tile.y + CELL_SIZE - 5, tile.x + CELL_SIZE - 5, tile.y + 5);
                    }
                }
            }
        }
        g.setColor(COLLISION);
        for (var cell : map.gates().values()) {
            if (!shownCell(cell)) {
                continue;
            }
            var tile = bounds(cell);
            if (clip.intersects(tile)) {
                g.drawRect(tile.x + 3, tile.y + 3, CELL_SIZE - 7, CELL_SIZE - 7);
            }
        }
    }

    /**
     * Mark selectable preview starts without changing terrain.
     * @param g drawing context
     * @param clip visible region
     */
    private void paintEntries(Graphics2D g, Rectangle clip) {
        g.setColor(new Color(0xc4e4ae));
        var starts = new ArrayList<>(map.entries().values());
        starts.add(map.start());
        for (var cell : starts) {
            if (!shownCell(cell)) {
                continue;
            }
            var tile = bounds(cell);
            if (clip.intersects(tile)) {
                g.fillOval(tile.x + 11, tile.y + 11, 8, 8);
            }
        }
    }

    /**
     * Show the focus cell or the exact inclusive rectangle that will be painted.
     * @param g drawing context
     */
    private void paintSelection(Graphics2D g) {
        g.setColor(SELECTION);
        g.setStroke(new BasicStroke(2f));
        if (from != null && to != null) {
            var preview = bounds(from).union(bounds(to));
            g.drawRect(preview.x, preview.y, preview.width - 1, preview.height - 1);
        } else if (selected != null) {
            var tile = bounds(selected);
            g.drawRect(tile.x, tile.y, tile.width - 1, tile.height - 1);
        }
    }

    /**
     * Convert a clipped lower pixel edge to a nonnegative grid coordinate.
     * @param pixel lower edge
     * @return first grid coordinate
     */
    private static int first(int pixel) {
        return Math.max(0, (pixel - MARGIN) / CELL_SIZE);
    }

    /**
     * Convert a clipped upper pixel edge to an in-map grid coordinate.
     * @param pixel lower edge
     * @param length visible extent
     * @param size number of cells on the axis
     * @return last grid coordinate
     */
    private static int last(int pixel, int length, int size) {
        return (int) Math.min(Math.min(size, MAX_AXIS) - 1, ((long) pixel + length - MARGIN) / CELL_SIZE);
    }
}
