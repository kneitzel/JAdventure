package org.jadv.protocol.map;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Scenery;
import org.jadv.protocol.terrain.Surface;
import org.jadv.protocol.terrain.Terrain;

/**
 * One bounded terrain window in row-major order, with its south-west origin.
 * @param left first column
 * @param top first row
 * @param cells permitted symbols only
 * @param memory little-endian bit mask for previously observed cells
 * @param width complete level width, including any partial page
 * @param height complete level height, including any partial page
 * @param edges currently visible placements in the window
 * @param rememberedDoors state-neutral positions of previously seen doors
 */
public record Patch(int left,int top,String cells,ByteString memory,int width,int height,List<FieldEdge> edges,
                    List<FieldEdge.Segment> rememberedDoors) {
    /**
     * @param left first column
     * @param top first row
     * @param cells permitted terrain
     * @param memory remembered cells
     * @param width complete level width
     * @param height complete level height
     * @param edges current edge grant
     */
    public Patch(int left,int top,String cells,ByteString memory,int width,int height,List<FieldEdge> edges) {
        this(left,top,cells,memory,width,height,edges,List.of());
    }

    /**
     * @param positions separate door memories projected onto this same window
     * @return patch with the same live geometry and new private positions
     */
    public Patch rememberDoors(List<FieldEdge.Segment> positions) {
        if (positions.isEmpty() && rememberedDoors.isEmpty()) return this;
        var marks = positions.stream().filter(edge -> DoorPositions.inside(edge,left,top,width,height)).toList();
        return marks.equals(rememberedDoors) ? this : new Patch(left,top,cells,memory,width,height,edges,marks);
    }

    /**
     * @param left first column
     * @param top first row
     * @param cells permitted symbols
     * @param memory remembered cells
     * @param width complete level width
     * @param height complete level height
     */
    public Patch(int left,int top,String cells,ByteString memory,int width,int height) {
        this(left,top,cells,memory,width,height,List.of());
    }

    /**
     * @param x absolute column
     * @param y absolute row
     * @return whether the field is currently visible in this window
     */
    public boolean live(int x, int y) {
        int index = PersonalMap.index(this, x, y);
        return index >= 0 && !remembered(index) && cells.charAt(index) != '?';
    }

    /** Original reference layout.
     * @param left first column
     * @param top first row
     * @param cells permitted symbols
     * @param memory remembered cells */
    public Patch(int left,int top,String cells,ByteString memory) { this(left,top,cells,memory,SIZE,SIZE); }

    /** Construct a reference window without memory.
     * @param left first column
     * @param top first row
     * @param cells unshaded window
     */
    public Patch(int left,int top,String cells) { this(left,top,cells,ByteString.EMPTY); }

    /** Distinguish a remembered cell from a live observation.
     * @param index row-major index within this window
     * @return true for remembered terrain only
     */
    public boolean remembered(int index) {
        return index>=0 && index/8<memory.size() && (memory.byteAt(index/8)&(1<<(index%8)))!=0;
    }

    /** Interpret only current cells of this release as geometric evidence.
     * Remembered, missing and unresolved symbols remain unknown. Display symbols for
     * fixtures may conservatively obscure additional cells. No hidden geometry is inferred.
     * @param definitions immutable surface versions released for this visit
     * @return read-only terrain in absolute coordinates for local visibility checks */
    public Terrain released(java.util.Map<Character,Surface> definitions) {
        var known=java.util.Map.copyOf(definitions);
        return new Terrain() {
            @Override public int width() { return width; }
            @Override public int height() { return height; }
            @Override public List<FieldEdge> edges() { return edges; }
            @Override public java.util.List<Obstacle> obstacles() { return java.util.List.of(); }
            @Override public Surface type(char symbol) {
                var value=known.get(symbol);
                return value!=null && value.symbol()==symbol?value:null;
            }
            @Override public boolean opaque(char symbol) {
                return Scenery.bySymbol(symbol)!=null || Terrain.super.opaque(symbol);
            }
            @Override public boolean open(int x,int y,int right,int bottom) {
                if (x<left || y<top || right>=left+SIDE || bottom>=top+SIDE) return false;
                for (int row=y;row<=bottom;row++) for (int col=x;col<=right;col++)
                    if (opaque(col,row)) return false;
                return true;
            }
            @Override public char cell(double x,double y) {
                if (!(x>=left && x<left+SIDE && y>=top && y<top+SIDE)) return '?';
                int index=((int)y-top)*SIDE+(int)x-left;
                char symbol=cells.charAt(index);
                return remembered(index) || Surface.dynamic(symbol) && type(symbol)==null?'?':symbol;
            }
        };
    }

    /** Check the alphabet of a sparse released cell. Unknown cells are never sent.
     * @param value candidate symbol
     * @return whether the symbol names fixed terrain */
    public static boolean symbol(char value) {
        return value>='a' && value<='z' || value>='A' && value<='Z' || "~=.#".indexOf(value)>=0
                || Surface.dynamic(value);
    }

    /** Number of cells along the window edge. */
    public static final int SIDE=96;
    /** Maximum reference map extent. */
    public static final int SIZE=4096;

    /** A clipped pair of viewport coordinates within this level.
     * @param left first column
     * @param top first row
     */
    public record Origin(int left, int top) {
        /** Compare this origin with the currently published one.
         * @param patch available display
         * @return true for the same aligned rectangle
         */
        public boolean matches(Patch patch) {
            return left == patch.left && top == patch.top;
        }
    }

    /** Align both dimensions against the same level.
     * @param centre camera centre in world metres
     * @return south-west origin, clamped independently on both axes
     */
    public Origin origin(Point centre) {
        return new Origin(origin(centre.x(), width), origin(centre.y(), height));
    }

    /** Check whether the released window already covers the requested camera origin.
     * @param centre camera centre in world metres
     * @return true for the requested aligned rectangle
     */
    public boolean aligned(Point centre) {
        return origin(centre).matches(this);
    }

    /** Align the camera to the shared sixteen-metre grid.
     * @param coordinate finite camera coordinate
     * @param extent length of the selected axis
     * @return clamped origin
     */
    public static int origin(double coordinate,int extent) {
        return Math.clamp((int)Math.clamp(coordinate,0,extent)/16*16-40,0,last(extent));
    }

    /** Last eight-metre batch origin that preserves the complete edge.
     * @param extent valid length of one axis
     * @return maximum origin with at most seven padded fields on a long axis */
    public static int last(int extent) { return Math.max(0,Math.ceilDiv(extent,8)*8-SIDE); }

    /** Reject malformed data before rendering.
     * @throws IllegalArgumentException on invalid coordinates or disclosure outside the map */
    public Patch {
        if (memory.size()>SIDE*SIDE/8 || left<0 || top<0 || width<1 || height<1 || width>32768 || height>32768
                || left>last(width) || top>last(height) || cells.length()!=SIDE*SIDE)
            throw new IllegalArgumentException("Invalid terrain window");
        edges = FieldEdge.checked(edges, width, height);
        rememberedDoors = DoorPositions.checked(rememberedDoors);
        if (rememberedDoors.stream().anyMatch(edge -> !DoorPositions.inside(edge,left,top,width,height)))
            throw new IllegalArgumentException("Remembered door outside terrain window");
        for (var edge : edges) {
            if (!edge.beside((x,y) -> x >= left && y >= top && x < left + SIDE && y < top + SIDE
                    && x < width && y < height)) throw new IllegalArgumentException("Field edge outside terrain window");
        }
        for (int i=0;i<cells.length();i++) {
            char value=cells.charAt(i);
            if (value!='?' && !symbol(value)) throw new IllegalArgumentException("Invalid terrain symbol");
        }
        for (int i=0;i<memory.size();i++) {
            for (int bits=memory.byteAt(i)&255;bits!=0;bits&=bits-1)
                if (cells.charAt(i*8+Integer.numberOfTrailingZeros(bits))=='?')
                    throw new IllegalArgumentException("Unknown memory");
        }
        if (left+SIDE>width || top+SIDE>height) {
            for (int i=0;i<cells.length();i++) if (left+i%SIDE>=width || top+i/SIDE>=height) {
                if (cells.charAt(i)!='?')
                    throw new IllegalArgumentException("Invalid edge padding");
            }
        }
    }

    /** Encode one bounded terrain window.
     * @return bounded nested protobuf
     * @throws IOException on encoder failure
     */
    public byte[] encode() throws IOException {
        var bytes=new ByteArrayOutputStream();
        var out=CodedOutputStream.newInstance(bytes);
        out.writeUInt32(1,left);
        out.writeUInt32(2,top);
        out.writeString(3,cells);
        if (!memory.isEmpty()) out.writeBytes(4,memory);
        if (width!=SIZE || height!=SIZE) {
            out.writeUInt32(5,width);
            out.writeUInt32(6,height);
        }
        if (!edges.isEmpty()) out.writeBytes(7, FieldEdgeWire.encode(edges));
        if (!rememberedDoors.isEmpty()) out.writeBytes(8,DoorPositions.encode(rememberedDoors));
        out.flush();
        return bytes.toByteArray();
    }

    /** Validate a complete window before use.
     * @param bytes server-supplied terrain
     * @return validated window
     * @throws IOException on malformed data
     */
    public static Patch decode(byte[] bytes) throws IOException {
        var in=CodedInputStream.newInstance(bytes);
        int left=0,top=0,seen=0,width=SIZE,height=SIZE;
        String cells="";
        ByteString memory=ByteString.EMPTY;
        List<FieldEdge> edges=List.of();
        List<FieldEdge.Segment> marks=List.of();
        for (int tag;(tag=in.readTag())!=0;) {
            int field=tag>>>3;
            if (field<=8 && (seen & 1<<field)!=0) throw new IOException("Duplicate window field");
            if (field<=8) seen|=1<<field;
            switch (tag) {
                case 8 -> left=in.readUInt32();
                case 16 -> top=in.readUInt32();
                case 26 -> cells=in.readStringRequireUtf8();
                case 34 -> memory=in.readBytes();
                case 40 -> width=in.readUInt32();
                case 48 -> height=in.readUInt32();
                case 58 -> edges=FieldEdgeWire.decode(in.readBytes());
                case 66 -> marks=DoorPositions.decode(in.readBytes());
                default -> {
                    if (field<=8 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid window field");
                }
            }
        }
        try {
            if ((seen&96)!=0 && (seen&96)!=96) throw new IOException("Incomplete extent");
            var patch = new Patch(left,top,cells,memory,width,height,edges,marks);
            if (edges.stream().anyMatch(edge -> !edge.beside(patch::live)))
                throw new IOException("Hidden field edge in window");
            return patch;
        } catch (IllegalArgumentException failure) {
            throw new IOException(failure);
        }
    }
}
