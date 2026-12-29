package org.jadv.protocol.codec;

import com.google.protobuf.ByteString;
import java.io.IOException;
import java.util.BitSet;
import org.jadv.protocol.map.Patch;

import static org.jadv.protocol.map.Patch.SIDE;

/** A separate request for missing private history. Coordinates refer to the displayed window.
 * @param left first column
 * @param top first row
 * @param missing little-endian bits of the cells absent on this device */
public record Recall(int left,int top,ByteString missing) {
    /** Reject oversized requests before expansion.
     * @throws IllegalArgumentException on invalid origin or empty selection */
    public Recall {
        if (left<0 || top<0 || left>32768-SIDE || top>32768-SIDE || missing.isEmpty()
                || missing.size()>SIDE*SIDE/8 || missing.byteAt(missing.size()-1)==0)
            throw new IllegalArgumentException("Invalid memory request");
    }

    /** Request only unknown cells in the current window.
     * @param patch last local projection
     * @return request or null when the window is complete */
    public static Recall missing(Patch patch) {
        var bits=new BitSet();
        for (int i=0;i<patch.cells().length();i++)
            if (patch.cells().charAt(i)=='?' && patch.left()+i%SIDE<patch.width() && patch.top()+i/SIDE<patch.height())
                bits.set(i);
        return bits.isEmpty()?null:new Recall(patch.left(),patch.top(),ByteString.copyFrom(bits.toByteArray()));
    }

    /** Test one in-window position.
     * @param index row-major index
     * @return whether the device lacks this cell */
    public boolean needs(int index) {
        return index/8<missing.size() && (missing.byteAt(index/8)&1<<(index%8))!=0;
    }

    /** Serialize the origin and mask in one bounded field.
     * @return little-endian request bytes */
    ByteString encode() {
        return ByteString.copyFrom(new byte[]{(byte)left,(byte)(left>>>8),(byte)top,(byte)(top>>>8)}).concat(missing);
    }

    /** Read a bounded selection before querying private history.
     * @param bytes origin and mask
     * @return validated request
     * @throws IOException on invalid input */
    static Recall decode(ByteString bytes) throws IOException {
        if (bytes.size()<5 || bytes.size()>4+SIDE*SIDE/8) throw new IOException("Invalid memory request");
        try {
            var data=bytes.asReadOnlyByteBuffer().order(java.nio.ByteOrder.LITTLE_ENDIAN);
            return new Recall(data.getShort(),data.getShort(),bytes.substring(4));
        } catch (IllegalArgumentException invalid) {
            throw new IOException(invalid);
        }
    }
}
