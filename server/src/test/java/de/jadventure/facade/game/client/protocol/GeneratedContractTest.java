package de.jadventure.facade.game.client.protocol;

import com.google.protobuf.InvalidProtocolBufferException;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks a legacy v3 wire example with the generated V2 message classes (JADV-206, JADV-151). */
final class GeneratedContractTest {
    /**
     * An explicit empty Play in the existing account frame remains distinct from an absent Play.
     * @throws InvalidProtocolBufferException if a frame cannot be parsed
     */
    @Test
    void preservesLegacyFramePresence() throws InvalidProtocolBufferException {
        byte[] reference = HexFormat.of().parseHex("080110031a056672616d658a0100");
        Account frame = Account.parseFrom(reference);

        assertEquals("org.jadv.protocol.Account", Account.getDescriptor().getFullName());
        assertEquals(1L, frame.getRequest());
        assertEquals(3, frame.getVersion());
        assertEquals("frame", frame.getOperation());
        assertTrue(frame.hasPlay());
        assertEquals(Play.getDefaultInstance(), frame.getPlay());
        assertArrayEquals(reference, frame.toByteArray());
        assertFalse(Account.parseFrom(frame.toBuilder().clearPlay().build().toByteArray()).hasPlay());
    }
}
