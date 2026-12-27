package org.jadv.protocol;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import com.google.protobuf.ByteString;

/**
 * One bounded terrain window in row-major order, with its south-west origin.
 * @param left first column
 * @param top first row
 * @param cells permitted symbols only
 * @param memory little-endian bit mask for previously observed cells
 * @param width complete level width, including any partial page
 * @param height complete level height, including any partial page
 */
public record Patch(int left,int top,String cells,ByteString memory,int width,int height) {
    /** Original reference layout.
     * @param left first column
     * @param top first row
     * @param cells permitted symbols
     * @param memory remembered cells */
    public Patch(int left,int top,String cells,ByteString memory) { this(left,top,cells,memory,SIZE,SIZE); }

    /**
     * @param left first column
     * @param top first row
     * @param cells unshaded window
     */
    public Patch(int left,int top,String cells) { this(left,top,cells,ByteString.EMPTY); }

    /**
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
            @Override public java.util.List<Obstacle> obstacles() { return java.util.List.of(); }
            @Override public Surface type(char symbol) {
                var value=known.get(symbol);
                return value!=null && value.symbol()==symbol?value:null;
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
    static boolean symbol(char value) {
        return value>='a' && value<='z' || value>='A' && value<='Z' || "~=.#".indexOf(value)>=0
                || Surface.dynamic(value);
    }

    /** Number of cells along the window edge. */
    public static final int SIDE=96;
    /** Maximum reference map extent. */
    public static final int SIZE=4096;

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

    /**
     * @return bounded nested protobuf
     * @throws IOException on encoder failure
     */
    byte[] encode() throws IOException {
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
        out.flush();
        return bytes.toByteArray();
    }

    /**
     * @param bytes server-supplied terrain
     * @return validated window
     * @throws IOException on malformed data
     */
    static Patch decode(byte[] bytes) throws IOException {
        var in=CodedInputStream.newInstance(bytes);
        int left=0,top=0,seen=0,width=SIZE,height=SIZE;
        String cells="";
        ByteString memory=ByteString.EMPTY;
        for (int tag;(tag=in.readTag())!=0;) {
            int field=tag>>>3;
            if (field<=6 && (seen & 1<<field)!=0) throw new IOException("Duplicate window field");
            if (field<=6) seen|=1<<field;
            switch (tag) {
                case 8 -> left=in.readUInt32();
                case 16 -> top=in.readUInt32();
                case 26 -> cells=in.readStringRequireUtf8();
                case 34 -> memory=in.readBytes();
                case 40 -> width=in.readUInt32();
                case 48 -> height=in.readUInt32();
                default -> {
                    if (field<=6 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid window field");
                }
            }
        }
        try {
            if ((seen&96)!=0 && (seen&96)!=96) throw new IOException("Incomplete extent");
            return new Patch(left,top,cells,memory,width,height);
        } catch (IllegalArgumentException failure) {
            throw new IOException(failure);
        }
    }
}
