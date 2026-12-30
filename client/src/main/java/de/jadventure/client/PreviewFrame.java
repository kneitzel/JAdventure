package de.jadventure.client;

import com.google.protobuf.InvalidProtocolBufferException;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.TerrainDelta;
import de.jadventure.facade.game.client.protocol.Transport;
import de.jadventure.facade.game.client.protocol.VisibleActor;

/** Generated protocol messages for the isolated preview. */
final class PreviewFrame {
    /** The schema stores two zero-based dimensions as packed 15-bit coordinates. */
    private static final int COORDINATE_MASK = 0x7fff;

    /** Prevent instantiation. */
    private PreviewFrame() {
    }

    /**
     * Serialize the preview's local fixture as a wire-version 3 update.
     * @return encoded camera input
     */
    static byte[] example() {
        int extent = 31 | 23 << 15;
        var actor = VisibleActor.newBuilder().setX(16).setY(12).setReference(1);
        var terrain = TerrainDelta.newBuilder().setOrigin(0).setViewport(0).setExtent(extent)
                .setEyeX(16).setEyeY(12).setStrength(100);
        var play = Play.newBuilder().setSequence(1).addActors(actor).setTerrain(terrain);
        var update = Account.newBuilder().setVersion(3).setOperation("frame").setPlay(play);
        return Transport.newBuilder().setVisit(1).setRelease(1).setUpdate(update).build().toByteArray();
    }

    /**
     * Apply the first actor and extent of the synthetic fixture to the local camera.
     * @param encoded fixture bytes
     * @param camera destination of the viewing position
     * @throws InvalidProtocolBufferException if the fixture cannot be decoded
     */
    static void apply(byte[] encoded, CameraRig camera) throws InvalidProtocolBufferException {
        Play play = Transport.parseFrom(encoded).getUpdate().getPlay();
        VisibleActor self = play.getActors(0);
        int extent = play.getTerrain().getExtent();
        camera.accept(self.getX(), self.getY(), (extent & COORDINATE_MASK) + 1, (extent >>> 15) + 1);
    }
}
