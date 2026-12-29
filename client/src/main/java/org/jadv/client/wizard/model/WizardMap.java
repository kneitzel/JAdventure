package org.jadv.client.wizard.model;

import com.google.protobuf.Struct;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.jadv.client.render.terrain.TerrainTile;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.number;
import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;

/** Privileged terrain and entity data for one currently authorised inspection. */
public final class WizardMap {
    /** Server region edge and maximum entity page length. */
    public static final int SIDE = 256;
    /** Bounded full-map image, regardless of instance dimensions. */
    private static final int THUMBNAIL = 1024;
    /** Keep nearby regions at tile resolution for the detailed view. */
    private static final int DETAIL_LIMIT = 12;

    /** An unambiguous terrain request in instance coordinates.
     * @param x western edge in cells
     * @param y southern edge in cells
     */
    public record Tile(int x, int y) {}

    /** Inspectable entity, including objects omitted from personal visibility.
     * @param kind technical entity category
     * @param key technical identifier in this instance
     * @param arrival player's current visit proof, empty for other kinds
     * @param label displayed name or object type
     * @param position absolute position
     * @param seconds remaining refill time, or -1 without a timer
     */
    public record Entity(String kind, String key, String arrival, String label, Point position, long seconds) {
        /** Check identity without treating newer coordinates or refill times as different objects.
         * @param other fresh inspection row
         * @return whether the same technical target is still present in the same visit
         */
        public boolean matches(Entity other) {
            return kind.equals(other.kind) && key.equals(other.key) && arrival.equals(other.arrival);
        }
    }

    /** One aggregated correction bucket in this inspected level.
     * @param windowStart start of the minute on the simulation clock, in seconds
     * @param x map column in metres
     * @param y map row in metres
     * @param movement registered movement category
     * @param outcome correction outcome
     * @param count occurrences in this bucket
     * @param actors distinct figures affected */
    public record Correction(long windowStart,int x,int y,String movement,String outcome,int count,int actors) {}

    /** Authoritative width. */
    @lombok.Getter
    private final int width;
    /** Authoritative height. */
    @lombok.Getter
    private final int height;
    /** Title for the current instance. */
    @lombok.Getter
    private final String level;
    /** Region columns, rounded up at the boundary. */
    private final int columns;
    /** Number of regions that make up this instance. */
    @lombok.Getter
    private final int regions;
    /** Add tiles to the detailed map without exceeding its cache budget. */
    private final LinkedHashMap<Tile, BufferedImage> details = new LinkedHashMap<>();
    /** Detached entity pages currently displayed in the overview and region. */
    private final List<Entity> entities = new ArrayList<>();
    /** Detached, bounded correction pages belonging to this inspection. */
    private final List<Correction> corrections=new ArrayList<>();
    /** @return read-only tile index */
    public java.util.Map<Tile,BufferedImage> getDetails() { return java.util.Collections.unmodifiableMap(details); }

    /** @return read-only visitor list */
    public List<Entity> getEntities() { return java.util.Collections.unmodifiableList(entities); }

    /** @return read-only correction report */
    public List<Correction> getCorrections() { return java.util.Collections.unmodifiableList(corrections); }

    /** Discard pages on leaving a region. */
    public void clearEntities() { entities.clear(); }

    /** @param page validated replacement page */
    void replaceEntities(List<Entity> page) {
        entities.clear();
        entities.addAll(page);
    }

    /** Whether the current server provides the optional correction report. */
    boolean correctionData;

    /** @return whether the current server provides the optional correction report */
    public boolean correctionData() { return correctionData; }
    /** Combined terrain overview, in north-up orientation. */
    @lombok.Getter
    private final BufferedImage overview;
    /** Number of contiguous regions present in the overview. */
    int loaded;

    /** @return number of contiguous regions present in the overview */
    public int loaded() { return loaded; }
    /** Terrain revision associated with all cached regions. */
    private long revision = -1;

    /** Validate the server's admission before allocating a map.
     * @param body correlated and authorised enable reply
     */
    public WizardMap(Struct body) {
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
    public Tile tile(Point position) {
        return new Tile(Math.clamp((int) position.x(), 0, width - 1) / SIDE * SIDE,
                Math.clamp((int) position.y(), 0, height - 1) / SIDE * SIDE);
    }

    /** Find the next tile in the complete load order.
     * @return the tile that follows the contiguous prefix
     */
    public Tile next() {
        return new Tile(loaded % columns * SIDE, loaded / columns * SIDE);
    }

    /** Centre the local camera within these dimensions.
     * @param point requested camera position
     * @return usable position inside the map
     */
    public Point bound(Point point) {
        return new Point(Math.clamp(point.x(), 0, width - 0.5), Math.clamp(point.y(), 0, height - 0.5));
    }

    /** Replace or extend the entity list with one validated page.
     * @param body correlated inspect reply
     * @param offset requested offset
     * @return next outstanding offset or -1 at the end of the enumeration
     */
    public int entities(Struct body, int offset) {
        int total = index(body, "total");
        var records = rows(body, "rows");
        if (index(body, "offset") != offset || offset > total
                || records.size() != Math.min(SIDE, total - offset)) {
            throw new IllegalArgumentException("Ungültige Kartenliste.");
        }
        revise(body);
        var page = records.stream().map(WizardMap::entity).toList();
        if (offset == 0) replaceEntities(page);
        else entities.addAll(page);
        return entities.size() < total ? entities.size() : -1;
    }

    /** @param body correlated inspect reply
     * @param offset requested correction offset
     * @return the next requested offset, or -1 when the enumeration ends or has expired */
    public int corrections(Struct body,int offset) {
        if (!body.containsFields("corrections") && !body.containsFields("correctionsTotal")
                && !body.containsFields("correctionsOffset")) {
            corrections.clear();
            correctionData=false;
            return -1;
        }
        int total=index(body,"correctionsTotal");
        var records=rows(body,"corrections");
        if (index(body,"correctionsOffset")!=offset || records.size()!=Math.min(SIDE,Math.max(0,total-offset)))
            throw new IllegalArgumentException("Ungültige Korrekturliste.");
        var page=records.stream().map(this::correction).toList();
        correctionData=true;
        if (offset>total) {
            corrections.clear();
            return -1;
        }
        if (offset==0) corrections.clear();
        corrections.addAll(page);
        int next=offset+page.size();
        return next<total?next:-1;
    }

    /** @param row authoritative aggregate from this inspection
     * @return one bounded aggregate, with no individual actor identifiers */
    private Correction correction(Struct row) {
        long start=whole(row,"windowStart",0);
        int x=index(row,"x"),y=index(row,"y"),count=index(row,"count"),actors=index(row,"actors");
        String movement=text(row,"movement"),outcome=text(row,"outcome");
        if (start%60!=0 || x>=width || y>=height || count<1 || actors<1 || actors>count
                || !movement.matches("[a-z][a-z-]{0,20}") || !(outcome.equals("corrected") || outcome.equals("unplaceable")))
            throw new IllegalArgumentException("Ungültige Korrekturzeile.");
        return new Correction(start,x,y,movement,outcome,count,actors);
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
    public void region(Struct body, Tile tile, boolean full) {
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
