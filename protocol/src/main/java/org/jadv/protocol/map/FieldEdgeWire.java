package org.jadv.protocol.map;

import com.google.protobuf.ByteString;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.jadv.protocol.terrain.FieldEdge;

/** Bounded, replaceable list of currently released edge placements. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
public final class FieldEdgeWire {
    /** Two coordinates, one flags byte, two string lengths and bounded ASCII names. */
    public static final int LIMIT = FieldEdge.LIMIT * (7 + 48 + 16);

    /**
     * @param edges complete live grant
     * @return length-delimited terrain field contents, empty to withdraw all edges
     */
    public static ByteString encode(List<FieldEdge> edges) {
        var bytes = ByteString.newOutput();
        try (var out = new DataOutputStream(bytes)) {
            for (var edge : edges) {
                out.writeShort(edge.x());
                out.writeShort(edge.y());
                int flags = edge.turns() | (edge.blocksMovement() ? 4 : 0) | (edge.blocksSight() ? 8 : 0);
                out.writeByte(flags);
                out.writeByte(edge.id().length());
                out.writeBytes(edge.id());
                out.writeByte(edge.piece().length());
                out.writeBytes(edge.piece());
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return bytes.toByteString();
    }

    /**
     * @param bytes complete live grant
     * @return validated model identifiers and rotations in source order
     * @throws IOException on invalid encoding or an oversized response
     */
    public static List<FieldEdge> decode(ByteString bytes) throws IOException {
        if (bytes.size() > LIMIT) throw new IOException("Too many field edges");
        var edges = new ArrayList<FieldEdge>();
        try (var in = new DataInputStream(bytes.newInput())) {
            while (in.available() > 0) {
                if (edges.size() == FieldEdge.LIMIT) throw new IOException("Too many field edges");
                int x = in.readUnsignedShort();
                int y = in.readUnsignedShort();
                int flags = in.readUnsignedByte();
                if (flags > 15) throw new IOException("Invalid field edge flags");
                String id = ascii(in, 48);
                String piece = ascii(in, 16);
                edges.add(new FieldEdge(id, x, y, flags & 3, piece, (flags & 4) != 0, (flags & 8) != 0));
            }
        } catch (IllegalArgumentException error) {
            throw new IOException("Invalid field edge", error);
        }
        return List.copyOf(edges);
    }

    /**
     * @param in bounded message input
     * @param limit maximum string length
     * @return exact identifier, further checked by the model
     * @throws IOException on a fragmented value or invalid length
     */
    private static String ascii(DataInputStream in, int limit) throws IOException {
        int length = in.readUnsignedByte();
        if (length == 0 || length > limit || length > in.available()) throw new IOException("Invalid edge identifier");
        return new String(in.readNBytes(length), StandardCharsets.US_ASCII);
    }
}
