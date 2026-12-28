package org.jadv.client;

import com.google.protobuf.Struct;
import org.jadv.protocol.Point;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.jadv.protocol.Wizard.index;
import static org.jadv.protocol.Wizard.number;
import static org.jadv.protocol.Wizard.rows;
import static org.jadv.protocol.Wizard.text;

/** Privileged terrain and entity data for one currently authorised inspection. */
final class WizardMap {
    /** Server region edge and maximum entity page length. */
    static final int SIDE = 256;
    /** Bounded full-map image, regardless of instance dimensions. */
    private static final int THUMBNAIL = 1024;
    /** Keep nearby regions at tile resolution for the detailed view. */
    private static final int DETAIL_LIMIT = 12;

    /** An unambiguous terrain request in instance coordinates.
     * @param x western edge in cells
     * @param y southern edge in cells
     */
    record Tile(int x, int y) {}

    /** Inspectable entity, including objects omitted from personal visibility.
     * @param kind technical entity category
     * @param key technical identifier in this instance
     * @param arrival player's current visit proof, empty for other kinds
     * @param label displayed name or object type
     * @param position absolute position
     * @param seconds remaining refill time, or -1 without a timer
     */
    record Entity(String kind, String key, String arrival, String label, Point position, long seconds) {
        /** Check identity without treating newer coordinates or refill times as different objects.
         * @param other fresh inspection row
         * @return whether the same technical target is still present in the same visit
         */
        boolean matches(Entity other) {
            return kind.equals(other.kind) && key.equals(other.key) && arrival.equals(other.arrival);
        }
    }

    /** Authoritative width. */
    final int width;
    /** Authoritative height. */
    final int height;
    /** Title for the current instance. */
    final String level;
    /** Region columns, rounded up at the boundary. */
    private final int columns;
    /** Number of regions that make up this instance. */
    final int regions;
    /** Add tiles to the detailed map without exceeding its cache budget. */
    final LinkedHashMap<Tile, BufferedImage> details = new LinkedHashMap<>();
    /** Detached entity pages currently displayed in the overview and region. */
    final List<Entity> entities = new ArrayList<>();
    /** Combined terrain overview, in north-up orientation. */
    final BufferedImage overview;
    /** Number of contiguous regions present in the overview. */
    int loaded;
    /** Terrain revision associated with all cached regions. */
    private long revision = -1;

    /** Validate the server's admission before allocating a map.
     * @param body correlated and authorised enable reply
     */
    WizardMap(Struct body) {
        level = text(body, "level");
        width = index(body, "width");
        height = index(body, "height");
        if (width <= 0 || height <= 0 || width > 32768 || height > 32768 || level.isBlank()) {
            throw new IllegalArgumentException("Ungültige Instanz.");
        }
        columns = Math.ceilDiv(width, SIDE);
        regions = columns * Math.ceilDiv(height, SIDE);
        int stride = Math.max(1, Math.ceilDiv(Math.max(width, height), THUMBNAIL));
        overview = new BufferedImage(Math.ceilDiv(width, stride), Math.ceilDiv(height, stride), BufferedImage.TYPE_INT_RGB);
        clearTerrain();
    }

    /** Locate the region covering a selected cell.
     * @param position scene coordinates
     * @return request rectangle origin
     */
    Tile tile(Point position) {
        return new Tile(Math.clamp((int) position.x(), 0, width - 1) / SIDE * SIDE,
                Math.clamp((int) position.y(), 0, height - 1) / SIDE * SIDE);
    }

    /** Find the next tile in the complete load order.
     * @return the tile that follows the contiguous prefix
     */
    Tile next() {
        return new Tile(loaded % columns * SIDE, loaded / columns * SIDE);
    }

    /** Centre the local camera within these dimensions.
     * @param point requested camera position
     * @return usable position inside the map
     */
    Point bound(Point point) {
        return new Point(Math.clamp(point.x(), 0, width - 0.5), Math.clamp(point.y(), 0, height - 0.5));
    }

    /** Replace or extend the entity list with one validated page.
     * @param body correlated inspect reply
     * @param offset requested offset
     * @return next outstanding offset or -1 at the end of the enumeration
     */
    int entities(Struct body, int offset) {
        int total = index(body, "total");
        var records = rows(body, "rows");
        if (index(body, "offset") != offset || offset > total
                || records.size() != Math.min(SIDE, total - offset)) {
            throw new IllegalArgumentException("Ungültige Kartenliste.");
        }
        revise(body);
        var page = records.stream().map(WizardMap::entity).toList();
        if (offset == 0) entities.clear();
        entities.addAll(page);
        return entities.size() < total ? entities.size() : -1;
    }

    /** Interpret one detached row including the server-issued current target proof.
     * @param row authoritative inspection record
     * @return immutable entity used only in the wizard window
     */
    private static Entity entity(Struct row) {
        String kind = text(row, "kind");
        String arrival = "player".equals(kind) ? text(row, "arrival") : "";
        return new Entity(kind, text(row, "key"), arrival, text(row, "label"),
                new Point(number(row, "x"), number(row, "y")), whole(row, "seconds", -1));
    }

    /** Paint one correlated region into the independent map.
     * @param body correlated region reply
     * @param tile origin of the requested region
     * @param full whether this request advances the complete image
     */
    void region(Struct body, Tile tile, boolean full) {
        int x = index(body, "x");
        int y = index(body, "y");
        int w = index(body, "width");
        int h = index(body, "height");
        var cells = text(body, "cells");
        if (x != tile.x || y != tile.y || w != Math.min(SIDE, width - x)
                || h != Math.min(SIDE, height - y) || cells.length() != w * h) {
            throw new IllegalArgumentException("Ungültiger Kartenbereich.");
        }
        revise(body);
        if (full && !tile.equals(next())) return;
        if (full) {
            aggregate(cells, tile, w, h);
            loaded++;
        } else {
            var detail = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            for (int i = 0; i < cells.length(); i++) {
                detail.setRGB(i % w, h - 1 - i / w, colour(cells.charAt(i)));
            }
            details.put(tile, detail);
            if (details.size() > DETAIL_LIMIT) details.pollFirstEntry();
        }
    }

    /** Advance the geometry revision without mixing data from two terrain versions.
     * @param body authoritative response with a terrain version
     */
    private void revise(Struct body) {
        long fresh = whole(body, "version", 0);
        if (revision > fresh) throw new IllegalArgumentException("Veraltete Geländeausgabe.");
        if (revision != fresh) {
            revision = fresh;
            clearTerrain();
        }
    }

    /** Reset every cached tile before a new geometry version is accepted. */
    private void clearTerrain() {
        loaded = 0;
        details.clear();
        var g = overview.createGraphics();
        try {
            g.setColor(new java.awt.Color(TerrainTile.DARK));
            g.fillRect(0, 0, overview.getWidth(), overview.getHeight());
        } finally {
            g.dispose();
        }
    }

    /** Sample the received tile into the bounded overview.
     * @param cells complete wire region
     * @param tile region origin
     * @param w region width
     * @param h region height
     */
    private void aggregate(String cells, Tile tile, int w, int h) {
        int stride = Math.max(1, Math.ceilDiv(Math.max(width, height), THUMBNAIL));
        int firstX = Math.ceilDiv(tile.x, stride);
        int firstY = Math.ceilDiv(tile.y, stride);
        for (int py = firstY; py * stride < tile.y + h; py++) {
            int row = (py * stride - tile.y) * w;
            for (int px = firstX; px * stride < tile.x + w; px++) {
                overview.setRGB(px, overview.getHeight() - 1 - py, colour(cells.charAt(row + px * stride - tile.x)));
            }
        }
    }

    /** Resolve canonical terrain colours and use a stable neutral colour for authored symbols.
     * @param symbol authoritative terrain character
     * @return opaque RGB colour
     */
    private static int colour(char symbol) {
        return TerrainTile.builtInColour(symbol);
    }

    /** Read a finite integer within the exact range of a wire number.
     * @param body response with the tagged number
     * @param key field name
     * @param minimum smallest allowed value
     * @return checked integer
     */
    private static long whole(Struct body, String key, long minimum) {
        double value = number(body, key);
        if (value < minimum || value > 9_007_199_254_740_991L || value != (long) value) {
            throw new IllegalArgumentException("Ungültige Kartenzahl.");
        }
        return (long) value;
    }
}
