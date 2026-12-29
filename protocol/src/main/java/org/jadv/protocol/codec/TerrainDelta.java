package org.jadv.protocol.codec;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.map.DoorPositions;
import org.jadv.protocol.map.FieldEdgeWire;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.map.PersonalMap;
import org.jadv.protocol.map.SightStep;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;

import static org.jadv.protocol.map.Patch.SIDE;

/** Changes to authorised terrain. A packed position uses 15 bits per axis.
 * @param origin observation window origin
 * @param viewport requested display origin
 * @param extent map dimensions minus one, or minus one for unchanged
 * @param eye confirmed observer, absent when unchanged
 * @param strength eyesight percentage, or minus one for unchanged
 * @param own newly visible and changed observed symbols
 * @param shared new or changed temporary observations
 * @param mapped explicit changes to persistent cartography
 * @param recalled personal history relative to the viewport, absent without a response
 * @param show positive corrections
 * @param hide negative corrections
 * @param departed borrowed observations that have ended
 * @param expired absolute positions of superseded private values outside the observation
 * @param discovered new private memory in the viewport outside the observation
 * @param edges complete current personal edge grant, null when unchanged
 * @param rememberedDoors previous door positions in the viewport, null when unchanged */
public record TerrainDelta(int origin,int viewport,int extent,Point eye,int strength,
                           ByteString own,ByteString shared,ByteString mapped,ByteString recalled,
                           ByteString show,ByteString hide,ByteString departed,ByteString expired,ByteString discovered,
                           List<FieldEdge> edges,List<FieldEdge.Segment> rememberedDoors) {
    /**
     * @param origin observation window origin
     * @param viewport requested display origin
     * @param extent map dimensions or minus one for unchanged
     * @param eye confirmed observer, absent when unchanged
     * @param strength eyesight percentage
     * @param own newly visible and changed observed symbols
     * @param shared new or changed temporary observations
     * @param mapped explicit changes to persistent cartography
     * @param recalled separately recalled personal history
     * @param show positive corrections
     * @param hide negative corrections
     * @param departed borrowed observations that have ended
     * @param expired superseded personal positions
     * @param discovered new private memory in the viewport
     */
    public TerrainDelta(int origin,int viewport,int extent,Point eye,int strength,ByteString own,ByteString shared,
                        ByteString mapped,ByteString recalled,ByteString show,ByteString hide,ByteString departed,
                        ByteString expired,ByteString discovered) {
        this(origin,viewport,extent,eye,strength,own,shared,mapped,recalled,show,hide,departed,expired,discovered,null,null);
    }
    /** Number of fields and exclusive upper bound for a layer index. */
    private static final int COUNT=SIDE*SIDE;
    /** Maximum encoded layer size in bytes. */
    private static final int LIMIT=4*COUNT;
    /** Empty window to be filled only from approved cells. */
    private static final String UNKNOWN="?".repeat(COUNT);

    /** Validate geometry, symbol ordering and mask bounds before application.
     * @throws IllegalArgumentException for malformed changes */
    public TerrainDelta {
        if (origin<0 || viewport<0 || extent< -1 || origin>>>30!=0 || viewport>>>30!=0
                || extent>=0 && extent>>>30!=0 || strength< -1 || strength>1000
                || eye!=null && (!Double.isFinite(eye.x()) || !Double.isFinite(eye.y()))
                || show.size()>COUNT/8 || hide.size()>COUNT/8 || departed.size()>COUNT/8)
            throw new IllegalArgumentException("Invalid sight parameters");
        if (expired.size()>4*MemoryChanges.LIMIT || expired.size()%4!=0)
            throw new IllegalArgumentException("Invalid memory replacement count");
        int last=-1;
        for (int i=0;i<expired.size();i+=4) {
            int position=word(expired,i)|word(expired,i+2)<<16;
            if (position<=last || position>>>30!=0) throw new IllegalArgumentException("Invalid memory position");
            last=position;
        }
        validate(own);
        validate(shared);
        validate(mapped);
        validate(discovered);
        if (recalled!=null) validate(recalled);
        if (edges!=null) edges=FieldEdge.checked(edges,32768,32768);
        if (rememberedDoors!=null) rememberedDoors=DoorPositions.checked(rememberedDoors);
    }

    /** Validate one ordered sequence of packed fixed32 entries.
     * @param cells bounded cell changes
     * @throws IllegalArgumentException for a duplicate, bad symbol or invalid position */
    private static void validate(ByteString cells) {
        if (cells.size()>LIMIT || cells.size()%4!=0) throw new IllegalArgumentException("Invalid cell count");
        int last=-1;
        for (int i=0;i<cells.size();i+=4) {
            int index=word(cells,i);
            char value=(char)word(cells,i+2);
            if (index<=last || index>=COUNT || !Patch.symbol(value))
                throw new IllegalArgumentException("Invalid released cell");
            last=index;
        }
    }

    /** Read one little-endian unsigned word.
     * @param data validated byte sequence
     * @param i byte offset
     * @return unsigned value */
    private static int word(ByteString data,int i) {
        return (data.byteAt(i)&255)|((data.byteAt(i+1)&255)<<8);
    }

    /** Count only transmitted cell values, including separately requested private history.
     * @return number of symbols on the wire */
    public int count() { return (own.size()+shared.size()+mapped.size()+discovered.size()+(recalled==null?0:recalled.size()))/4; }

    /** Encode two nonnegative coordinates.
     * @param x column
     * @param y row
     * @return packed coordinates */
    public static int pair(int x,int y) { return x|(y<<15); }

    /** Extract one bounded column.
     * @param pair packed coordinates
     * @return column */
    public static int x(int pair) { return pair&32767; }

    /** Extract one bounded row.
     * @param pair packed coordinates
     * @return row */
    public static int y(int pair) { return pair>>>15; }

    /** Expand an explicitly granted subset. Unknown values never enter the sparse input.
     * @param input new symbols
     * @param target working projection
     * @param memory optional mask to mark remembered fields
     * @throws IllegalArgumentException on conflicting observation and memory */
    private static void fill(ByteString input,char[] target,BitSet memory) {
        for (int i=0;i<input.size();i+=4) {
            int index=word(input,i);
            if (memory!=null) {
                if (target[index]!='?') throw new IllegalArgumentException("Conflicting terrain");
                memory.set(index);
            }
            target[index]=(char)word(input,i+2);
        }
    }

    /** Add targeted corrections to the same observation.
     * @param visible positive corrections
     * @param hidden negative corrections
     * @return immutable corrected update */
    public TerrainDelta corrected(ByteString visible,ByteString hidden) {
        return new TerrainDelta(origin,viewport,extent,eye,strength,own,shared,mapped,recalled,visible,hidden,departed,expired,discovered,edges,rememberedDoors);
    }

    /** Pure camera, recall and temporary-layer packets preserve previous corrections.
     * @param previous packed observation origin
     * @return true when no personal sight input changed */
    public boolean retains(int previous) {
        return previous==origin && eye==null && strength<0 && own.isEmpty() && mapped.isEmpty()
                && hide.isEmpty() && show.isEmpty() && edges==null;
    }

    /** Assemble a local step on the same input at both endpoints.
     * @param width complete width
     * @param height complete height
     * @param observer effective eye
     * @param vision effective strength
     * @param currentEdges applicable live edge grant
     * @return geometry and corrections */
    public SightStep step(int width,int height,Point observer,int vision,List<FieldEdge> currentEdges) {
        var cells=UNKNOWN.toCharArray();
        fill(own,cells,null);
        var memory=new BitSet();
        fill(mapped,cells,memory);
        var patch=new Patch(x(origin),y(origin),new String(cells),bytes(memory),width,height,currentEdges);
        return new SightStep(patch,observer,vision,Map.of(),show,hide);
    }

    /** Apply temporary changes to the overlap with the last borrowed layer.
     * @param previous prior borrowed layer or null
     * @param width complete width
     * @param height complete height
     * @return temporary layer or null when empty
     * @throws IllegalArgumentException on unknown or contradictory withdrawals or invalid window geometry */
    public Patch borrow(Patch previous,int width,int height) {
        if (previous==null && !departed.isEmpty()) throw new IllegalArgumentException("Invalid withdrawal");
        if (previous==null && shared.isEmpty()) return null;
        var cells=UNKNOWN.toCharArray();
        int left=x(origin),top=y(origin);
        if (previous!=null) {
            var lost=BitSet.valueOf(departed.toByteArray());
            for (int i=0;i<COUNT;i++) {
                int old=PersonalMap.index(previous,left+i%SIDE,top+i/SIDE);
                if (lost.get(i)) {
                    if (old<0 || previous.cells().charAt(old)=='?') throw new IllegalArgumentException("Unknown withdrawal");
                } else if (old>=0) cells[i]=previous.cells().charAt(old);
            }
        }
        for (int i=0;i<shared.size();i+=4) {
            int index=word(shared,i);
            if (index/8<departed.size() && (departed.byteAt(index/8)&1<<(index%8))!=0)
                throw new IllegalArgumentException("Contradictory withdrawal");
        }
        fill(shared,cells,null);
        var result=new String(cells);
        return UNKNOWN.equals(result)?null:new Patch(left,top,result,ByteString.EMPTY,width,height);
    }

    /** Decode only the last personally observed fixed values.
     * @param width complete width
     * @param height complete height
     * @return sparse grey values or null when none were supplied */
    public Patch history(int width,int height) {
        if (discovered.isEmpty() && (recalled==null || recalled.isEmpty())) return null;
        var cells=UNKNOWN.toCharArray();
        var grey=new BitSet();
        if (recalled!=null) fill(recalled,cells,grey);
        fill(discovered,cells,grey);
        return new Patch(x(viewport),y(viewport),new String(cells),bytes(grey),width,height);
    }

    /** Minimise a row-major bit mask.
     * @param bits selected positions
     * @return immutable little-endian bytes */
    public static ByteString bytes(BitSet bits) { return ByteString.copyFrom(bits.toByteArray()); }

    /** Encode the standalone message with its negotiated size bound.
     * @return exact payload
     * @throws IllegalArgumentException on excessive size
     * @throws java.io.UncheckedIOException on encoder failure */
    byte[] encode() { return Protobuf.encode(this::write); }

    /** Traverse this message in protocol order for both passes.
     * @param out local counter or destination
     * @throws IOException on encoder failure
     * @throws IllegalArgumentException on excessive size */
    void write(Protobuf out) throws IOException {
        out.writeUInt32(1,origin);
        out.writeUInt32(2,viewport);
        if (extent>=0) out.writeUInt32(3,extent);
        if (eye!=null) {
            out.writeDouble(4,eye.x());
            out.writeDouble(5,eye.y());
        }
        if (strength>=0) out.writeUInt32(6,strength);
        if (!own.isEmpty()) out.writeBytes(7,own);
        if (!shared.isEmpty()) out.writeBytes(8,shared);
        if (!mapped.isEmpty()) out.writeBytes(9,mapped);
        if (recalled!=null) out.writeBytes(10,recalled);
        if (!show.isEmpty()) out.writeBytes(11,show);
        if (!hide.isEmpty()) out.writeBytes(12,hide);
        if (!departed.isEmpty()) out.writeBytes(13,departed);
        if (!expired.isEmpty()) out.writeBytes(14,expired);
        if (!discovered.isEmpty()) out.writeBytes(15,discovered);
        if (edges!=null) out.writeBytes(16,FieldEdgeWire.encode(edges));
        if (rememberedDoors!=null) out.writeBytes(17,DoorPositions.encode(rememberedDoors));
    }

    /** Reject ambiguous geometry and duplicate packed fields.
     * @param input bounded protobuf payload
     * @return validated change
     * @throws IOException on malformed data */
    static TerrainDelta decode(byte[] input) throws IOException {
        if (input.length>5*LIMIT+3*COUNT/8+4*MemoryChanges.LIMIT+FieldEdgeWire.LIMIT+DoorPositions.WIRE_LIMIT+128) throw new IOException("Terrain too large");
        var in=CodedInputStream.newInstance(input);
        int origin=-1,viewport=-1,extent=-1,strength=-1,seen=0;
        double x=0,y=0;
        List<FieldEdge> edges=null;
        List<FieldEdge.Segment> marks=null;
        var values=new ByteString[9];
        Arrays.fill(values,ByteString.EMPTY);
        values[3]=null;
        for (int tag;(tag=Lengths.tag(in,input))!=0;) {
            int field=tag>>>3;
            if (field<=17 && (seen&1<<field)!=0) throw new IOException("Duplicate terrain field");
            if (field<=17) seen|=1<<field;
            switch (tag) {
                case 8 -> origin=in.readUInt32();
                case 16 -> viewport=in.readUInt32();
                case 24 -> extent=in.readUInt32();
                case 33 -> x=in.readDouble();
                case 41 -> y=in.readDouble();
                case 48 -> strength=in.readUInt32();
                case 58,66,74,82,90,98,106,114,122 -> values[field-7]=in.readBytes();
                case 130 -> edges=FieldEdgeWire.decode(in.readBytes());
                case 138 -> marks=DoorPositions.decode(in.readBytes());
                default -> {
                    if (field<=17 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid terrain field");
                }
            }
        }
        if (((seen&16)==0)!=((seen&32)==0) || (seen&8)!=0 && extent<0 || (seen&64)!=0 && strength<0)
            throw new IOException("Incomplete terrain parameters");
        try {
            return new TerrainDelta(origin,viewport,extent,(seen&16)==0?null:new Point(x,y),strength,
                    values[0],values[1],values[2],values[3],values[4],values[5],values[6],values[7],values[8],edges,marks);
        } catch (IllegalArgumentException invalid) {
            throw new IOException(invalid);
        }
    }
}
