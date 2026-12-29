package de.jadventure.world.terrain;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import org.jadv.protocol.terrain.BuildKit;

/** Sparse edits in local target coordinates. No reference to a live player map. */
public final class GroundDraft {
    /** Explicitly separate template and runtime lifetimes. */
    public enum Target {
        /** Reusable raster, with local coordinates. */ PART,
        /** Assembled map before level overrides. */ MAP,
        /** Definition for new instances. */ LEVEL,
        /** Only the running instance. */ INSTANCE
    }

    /**
     * @param x zero-based column
     * @param y zero-based row
     * @param value replacement terrain symbol
     */
    public record Cell(int x,int y,char value) {
        /** @return address independent of the replacement value */
        public long key() { return ((long)y<<32) | Integer.toUnsignedLong(x); }
    }

    /**
     * @param target independent editing scope
     * @param width local width
     * @param height local depth
     * @param uses human-readable consumers of this target
     */
    public record Scope(Target target,int width,int height,String uses) {
        /** Check dimensions before any preview allocation. */
        public Scope {
            if (target==null || width<1 || height<1 || width>32768 || height>32768 || uses.isBlank())
                throw new IllegalArgumentException("Ungültiges Bearbeitungsziel.");
        }
    }

    /** Original basic brush symbols for callers using the four-control palette. */
    public static final String BASIC="gw~=";

    /** Toolkit-independent names and identities for the two workbenches' basic controls. */
    @lombok.RequiredArgsConstructor
    public enum Brush {
        /** Walkable grass. */ GRASS('g', "Gras", "brush-g"),
        /** Walkable road. */ PATH('w', "Weg", "brush-w"),
        /** Blocking water. */ WATER('~', "Wasser", "brush-water"),
        /** Walkable bridge. */ BRIDGE('=', "Brücke", "brush-bridge");

        /** Terrain character used by both authoring paths. */
        @lombok.Getter
        private final char symbol;
        /** Shared visible brush name. */
        @lombok.Getter
        private final String label;
        /** Stable control identity for the local editor and its checks. */
        @lombok.Getter
        private final String control;
    }
    /** Maximum changed cells per publication. */
    public static final int LIMIT=256;
    /** Immutable target including consumers. */
    @lombok.Getter
    private final Scope scope;
    /** Revision read before the first local stroke. */
    @lombok.Getter
    private final int base;
    /** Current sparse overlay. */
    private Map<Long,Cell> changes=Map.of();
    /** State before each reversible stroke. */
    private final ArrayDeque<Map<Long,Cell>> undo=new ArrayDeque<>();
    /** Previously undone steps. */
    private final ArrayDeque<Map<Long,Cell>> redo=new ArrayDeque<>();

    /**
     * @param scope selected target
     * @param base server revision
     */
    public GroundDraft(Scope scope,int base) {
        if (base<0) throw new IllegalArgumentException("Ungültige Basis.");
        this.scope=scope;
        this.base=base;
    }

    /**
     * @param scope authoritative bounds
     * @param cells requested stroke or publication
     * @param allowed valid brush symbols
     */
    public static void validate(Scope scope,List<Cell> cells,IntPredicate allowed) {
        if (cells.isEmpty() || cells.size()>LIMIT) throw new IllegalArgumentException("1 bis 256 Felder erforderlich.");
        var keys=new HashSet<Long>();
        for (var c:cells) {
            if (c.x<0 || c.y<0 || c.x>=scope.width || c.y>=scope.height || !keys.add(c.key())
                    || !allowed.test(c.value)) throw new IllegalArgumentException("Ungültiges oder doppeltes Feld.");
        }
    }

    /**
     * @param scope brush bounds
     * @param x first column
     * @param y first row
     * @param width rectangle width
     * @param height rectangle depth
     * @param value paint
     * @return validated rectangle, one history step
     */
    public static List<Cell> rectangle(Scope scope,int x,int y,int width,int height,char value) {
        if (width<1 || height<1 || (long)width*height>LIMIT)
            throw new IllegalArgumentException("1 bis 256 Felder markieren.");
        var result=new java.util.ArrayList<Cell>();
        for (int j=0;j<height;j++) for (int i=0;i<width;i++) result.add(new Cell(x+i,y+j,value));
        validate(scope,result,c->BuildKit.terrainSymbol(c) || org.jadv.protocol.terrain.Surface.dynamic(c));
        return List.copyOf(result);
    }

    /** @param stroke a deliberate edit, checked in full before recording */
    public void paint(List<Cell> stroke) {
        validate(scope,stroke,c->BuildKit.terrainSymbol(c) || org.jadv.protocol.terrain.Surface.dynamic(c));
        var next=new LinkedHashMap<>(changes);
        for (var c:stroke) next.put(c.key(),c);
        if (next.size()>LIMIT) throw new IllegalArgumentException("Entwurf auf 256 Felder begrenzen.");
        if (next.equals(changes)) return;
        undo.push(changes);
        if (undo.size()>60) undo.removeLast();
        redo.clear();
        changes=next;
    }

    /** @param forward true for redo */
    public void history(boolean forward) {
        var from=forward?redo:undo;
        if (from.isEmpty()) return;
        (forward?undo:redo).push(changes);
        changes=from.pop();
    }

    /** @return detached preview for drawing or validation */
    public List<Cell> cells() { return List.copyOf(changes.values()); }

    /** Erase the entire local edit without sending a command. */
    public void discard() {
        changes=Map.of();
        undo.clear();
        redo.clear();
    }

    /** @return six bytes per cell in network order, Base64 for the existing Struct */
    public String packed() {
        var buffer=java.nio.ByteBuffer.allocate(6*changes.size());
        for (var c:changes.values()) buffer.putShort((short)c.x).putShort((short)c.y).putChar(c.value);
        return java.util.Base64.getEncoder().encodeToString(buffer.array());
    }

    /**
     * @param packed bounded field payload
     * @return cells to be checked against server dimensions and palette
     */
    public static List<Cell> unpack(String packed) {
        if (packed.length()>8*LIMIT || packed.length()%8!=0)
            throw new IllegalArgumentException("Ungültige Feldliste.");
        var buffer=java.nio.ByteBuffer.wrap(java.util.Base64.getDecoder().decode(packed));
        if (buffer.remaining()%6!=0) throw new IllegalArgumentException("Unvollständige Felder.");
        var result=new java.util.ArrayList<Cell>();
        while (buffer.hasRemaining()) result.add(new Cell(buffer.getShort(),buffer.getShort(),buffer.getChar()));
        return result;
    }
}
