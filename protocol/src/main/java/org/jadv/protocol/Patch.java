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
 */
public record Patch(int left,int top,String cells,ByteString memory) {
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

    /** Number of cells along the window edge. */
    public static final int SIDE=96;
    /** Maximum reference map extent. */
    public static final int SIZE=4096;

    /** Reject malformed data before rendering. */
    public Patch {
        if (memory.size()>SIDE*SIDE/8 || left<0 || top<0 || left>SIZE-SIDE || top>SIZE-SIDE || cells.length()!=SIDE*SIDE
                || !cells.matches("[a-zA-Z~=.#?\ue000-\uf8ff]+")) throw new IllegalArgumentException("Invalid terrain window");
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
        int left=0,top=0,seen=0;
        String cells="";
        ByteString memory=ByteString.EMPTY;
        for (int tag;(tag=in.readTag())!=0;) {
            int field=tag>>>3;
            if (field<=4 && (seen & 1<<field)!=0) throw new IOException("Duplicate window field");
            if (field<=4) seen|=1<<field;
            switch (tag) {
                case 8 -> left=in.readUInt32();
                case 16 -> top=in.readUInt32();
                case 26 -> cells=in.readStringRequireUtf8();
                case 34 -> memory=in.readBytes();
                default -> {
                    if (field<=4 || (tag&7)==3 || !in.skipField(tag)) throw new IOException("Invalid window field");
                }
            }
        }
        try {
            return new Patch(left,top,cells,memory);
        } catch (IllegalArgumentException failure) {
            throw new IOException(failure);
        }
    }
}
