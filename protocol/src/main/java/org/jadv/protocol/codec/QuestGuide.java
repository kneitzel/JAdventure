package org.jadv.protocol.codec;

import com.google.protobuf.CodedInputStream;
import java.io.IOException;
import org.jadv.protocol.terrain.Point;

/** One personal map hint. Unknown areas carry a coarse direction without a position.
 * @param direction heading for an unexplored area, or null for a known map marker
 * @param explored centre of a personally known fixed terrain cell, or null for a heading */
public record QuestGuide(Direction direction,Point explored) {
    /** Bound the map overlay independently of the size of the current terrain window. */
    public static final int LIMIT=20;

    /** Broad directions in a north-up map, including a target in the same coarse area. */
    public enum Direction { NORTH, NORTH_EAST, EAST, SOUTH_EAST, SOUTH, SOUTH_WEST, WEST, NORTH_WEST, NEARBY, ONWARD }

    /** Check the mutually exclusive wire forms. */
    public QuestGuide {
        if ((direction==null)==(explored==null) || explored!=null && (!cell(explored.x()) || !cell(explored.y())))
            throw new IllegalArgumentException("Invalid personal quest guide");
    }

    private static boolean cell(double value) {
        return value>=.5 && value<32768 && value==Math.floor(value)+.5;
    }

    void write(Protobuf out) throws IOException {
        if (direction!=null) out.writeUInt32(1,direction.ordinal()+1);
        else out.writeUInt32(2,(int)explored.x() | (int)explored.y()<<15);
    }

    static QuestGuide read(byte[] bytes) throws IOException {
        var in=CodedInputStream.newInstance(bytes);
        var form=Lengths.tag(in,bytes);
        if (form!=8 && form!=16) throw new IOException("Invalid personal quest guide field");
        long value=in.readUInt64();
        if (!in.isAtEnd()) throw new IOException("Multiple personal quest guide fields");
        if (form==8) {
            var directions=Direction.values();
            if (value<1 || value>directions.length) throw new IOException("Invalid quest direction");
            return new QuestGuide(directions[(int)value-1],null);
        }
        if (value<0 || value>=(1L<<30)) throw new IOException("Invalid explored quest cell");
        return new QuestGuide(null,new Point((value & 32767)+.5,(value>>>15)+.5));
    }
}
