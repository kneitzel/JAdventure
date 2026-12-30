package de.jadventure.facade.game.client.protocol;

import com.google.protobuf.InvalidProtocolBufferException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reads V1 protocol v3 frames using Java classes supplied by the shared V2 protocol artifact. */
final class GeneratedContractTest {
    /** Synthetic UUID used as the hero and item identifier in the fixtures. */
    private static final String SAMPLE_ID = "00000000-0000-0000-0000-000000000001";

    // Recorded using V1 org.jadv.protocol.codec.AccountPacket and Wire at 38a026e.
    // All transport examples use visit 1 and release 2 with synthetic command values.
    /** Entry request carrying the selected hero and vocation in a roster. */
    private static final String ENTER = "980101a00102ba013d080110031a05656e74657282012f3a0770616c6164696e1a24"
            + "30303030303030302d303030302d303030302d303030302d303030303030303030303031";
    /** Play request with a movement intent and a previously observed sequence. */
    private static final String MOVE = "980101a00102ba012f080210031a04706c61798a012270070a046d6f76651204776573741a00"
            + "210000000000002a40290000000000002e40";
    /** Play request to pick up a ground item with inventory revision zero. */
    private static final String TAKE = "980101a00102ba0156080310031a04706c61798a0149b0010070070a0474616b6512047069636b1a24"
            + "30303030303030302d303030302d303030302d303030302d303030303030303030303031"
            + "210000000000000000290000000000000000";
    /** Outcome response carrying a receipt for inventory revision one. */
    private static final String OUTCOME = "980101a00102c201a201080310031a076f7574636f6d658a019101b00101c2018a01"
            + "0a047069636b120474616b651a2430303030303030302d303030302d303030302d303030302d303030303030303030303031"
            + "2001282a32024f4b3a2430303030303030302d303030302d303030302d303030302d303030303030303030303031"
            + "4a280a2430303030303030302d303030302d303030302d303030302d3030303030303030303030311003";

    /**
     * An explicit empty Play in the existing account frame remains distinct from an absent Play.
     * @throws InvalidProtocolBufferException if a frame cannot be parsed
     */
    @Test
    @Tag("JADV-206")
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

    /**
     * The entry request carries the selected hero and vocation in its roster.
     * @throws InvalidProtocolBufferException if a frame cannot be parsed
     */
    @Test
    @Tag("JADV-206")
    void readsLegacyEntryRequest() throws InvalidProtocolBufferException {
        Transport legacy = Transport.parseFrom(HexFormat.of().parseHex(ENTER));
        Transport entry = request(account(1, "enter")
                .setRoster(Roster.newBuilder().setSelected(SAMPLE_ID).setVocation("paladin")));

        assertEquals(entry, legacy);
        assertEquals(entry, Transport.parseFrom(entry.toByteArray()));
    }

    /**
     * The move request keeps the acknowledged view sequence and destination in metres.
     * @throws InvalidProtocolBufferException if a frame cannot be parsed
     */
    @Test
    @Tag("JADV-206")
    void readsLegacyMoveRequest() throws InvalidProtocolBufferException {
        Transport legacy = Transport.parseFrom(HexFormat.of().parseHex(MOVE));
        Transport move = request(account(2, "play")
                .setPlay(Play.newBuilder().setAction("move").setActionId("west").setX(13).setY(15).setBase(7)));

        assertEquals(move, legacy);
        assertEquals(move, Transport.parseFrom(move.toByteArray()));
    }

    /**
     * A zero inventory revision is an explicit precondition when taking a piece.
     * @throws InvalidProtocolBufferException if a frame cannot be parsed
     */
    @Test
    @Tag("JADV-206")
    void readsLegacyTakeRequest() throws InvalidProtocolBufferException {
        Transport legacy = Transport.parseFrom(HexFormat.of().parseHex(TAKE));
        Transport take = request(account(3, "play").setPlay(Play.newBuilder()
                .setAction("take").setActionId("pick").setItem(SAMPLE_ID).setBase(7).setInventoryRevision(0)));

        assertEquals(take, legacy);
        assertTrue(legacy.getRequest().getPlay().hasInventoryRevision());
        assertTrue(Transport.parseFrom(take.toByteArray()).getRequest().getPlay().hasInventoryRevision());
    }

    /**
     * The correlated outcome carries the possession receipt, including the carried lot size.
     * @throws InvalidProtocolBufferException if a frame cannot be parsed
     */
    @Test
    @Tag("JADV-206")
    void readsLegacyPossessionReceipt() throws InvalidProtocolBufferException {
        Transport legacy = Transport.parseFrom(HexFormat.of().parseHex(OUTCOME));
        InventoryResult receipt = InventoryResult.newBuilder().setRequest("pick").setAction("take").setItem(SAMPLE_ID)
                .setRevision(1).setAtMs(42).setMessage("OK").addCarried(SAMPLE_ID).putAmounts(SAMPLE_ID, 3).build();
        Transport outcome = Transport.newBuilder().setVisit(1).setRelease(2).setResponse(account(3, "outcome")
                .setPlay(Play.newBuilder().setInventoryRevision(1).setReceipt(receipt))).build();

        assertEquals(outcome, legacy);
        assertEquals(outcome, Transport.parseFrom(outcome.toByteArray()));
    }

    /**
     * Start a version 3 payload for a numbered operation.
     * @param request account request number
     * @param operation account operation name
     * @return builder accepting operation-specific fields
     */
    private static Account.Builder account(long request, String operation) {
        return Account.newBuilder().setRequest(request).setVersion(3).setOperation(operation);
    }

    /**
     * Wrap an account payload in a request using the fixtures' visit and release.
     * @param account builder of the request payload
     * @return transport request carrying the account payload
     */
    private static Transport request(Account.Builder account) {
        return Transport.newBuilder().setVisit(1).setRelease(2).setRequest(account).build();
    }
}
