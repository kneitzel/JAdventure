package de.jadventure.facade.cluster;

import com.google.protobuf.MessageLite;
import com.google.protobuf.Parser;
import de.jadventure.facade.game.client.protocol.NodeControlFence;
import de.jadventure.application.cluster.ClusterAccess.ControlFence;
import de.jadventure.business.world.area.AreaId;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;

/**
 * Versioned fixed length framing for the generated private node messages.
 *
 * <p>Use this framing only after mutual TLS and peer-name validation. Each connection carries
 * one request and one result. A bounded frame is read before invoking the generated parser.</p>
 */
final class NodeControlWire {
    /** Version independent of the public account WebSocket. */
    static final int VERSION = 1;
    /** Bounded bytes accepted or emitted by one private frame. */
    private static final int MAX_FRAME = 65_536;
    /** Connection and read timeout on the private network. */
    static final int TIMEOUT_MILLIS = 4_000;

    /** No state belongs to this frame codec. */
    private NodeControlWire() { }

    /**
     * Encode one generated message with a network-order positive length.
     * @param stream established private authenticated output
     * @param message generated envelope or result
     * @throws IOException if the result cannot be sent within the framing bounds
     */
    static void send(DataOutputStream stream, MessageLite message) throws IOException {
        int length = message.getSerializedSize();
        requireLength(length);
        stream.writeInt(length);
        message.writeTo(stream);
        stream.flush();
    }

    /**
     * Read and parse exactly one bounded frame on an authenticated connection.
     * @param stream established private input
     * @param parser generated parser for the current direction
     * @param <T> generated message type
     * @return complete received message
     * @throws IOException if the frame is truncated, too large or malformed
     */
    static <T> T receive(DataInputStream stream, Parser<T> parser) throws IOException {
        int length = stream.readInt();
        requireLength(length);
        byte[] frame = stream.readNBytes(length);
        if (frame.length != length) {
            throw new IOException("Incomplete private node frame");
        }
        return parser.parseFrom(frame);
    }

    /**
     * Convert one exact scope from the generated protocol to the application port.
     * @param fence requested activation scope
     * @return typed fence for the database checks
     */
    static ControlFence fromWire(NodeControlFence fence) {
        if (!fence.getUnknownFields().asMap().isEmpty()) {
            throw new IllegalArgumentException("Invalid private node fence");
        }
        return new ControlFence(new AreaId(fence.getArea()), fence.getRevision(), exactUuid(fence.getActivation()));
    }

    /**
     * Project one confirmed assignment scope with no credential data.
     * @param fence checked original identity
     * @return generated scope for a private result
     */
    static NodeControlFence toWire(ControlFence fence) {
        return NodeControlFence.newBuilder().setArea(fence.area().value()).setRevision(fence.revision())
                .setActivation(fence.activation().toString()).build();
    }

    /**
     * Parse one canonical UUID without accepting shortened aliases.
     * @param value original wire value
     * @return exact requested identity
     */
    static UUID exactUuid(String value) {
        UUID parsed = UUID.fromString(value);
        if (!parsed.toString().equals(value)) {
            throw new IllegalArgumentException("Invalid private node identity");
        }
        return parsed;
    }

    /**
     * Apply the private framing limit before allocating a message buffer.
     * @param length announced number of bytes
     * @throws IOException if the length is outside the private protocol
     */
    private static void requireLength(int length) throws IOException {
        if (length < 1 || length > MAX_FRAME) {
            throw new IOException("Invalid private node frame length");
        }
    }
}
