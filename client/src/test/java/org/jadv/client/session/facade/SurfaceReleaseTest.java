package org.jadv.client.session.facade;

import java.util.Map;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.terrain.Surface;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the version gate independently of textures and privileged inspection. */
@Tag("JADV-148")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class SurfaceReleaseTest {
    /** First synthetic terrain version. */
    private static final char TILE = Surface.FIRST;
    /** Same family, different version and symbol. */
    private static final char OTHER = TILE + 1;

    /** Build a sparse permitted window.
     * @param symbols granted symbols in display order
     * @return bounded window with the remaining cells dark
     */
    private static Patch patch(char... symbols) {
        return new Patch(0, 0, new String(symbols) + "?".repeat(Patch.SIDE * Patch.SIDE - symbols.length));
    }

    /** Create a public metadata response without an image.
     * @param symbol assigned version
     * @return checked terrain
     */
    private static Surface surface(char symbol) {
        return new Surface(symbol, "stone", symbol - TILE + 1, "Stein", "Fels", "#406080",
                "", true, 100, 0, 150);
    }

    /** Accept one permitted version, never a delayed answer from a previous grant. */
    @Test void delayed() {
        var versions = new WorldVisit.Descriptions();
        var reply = AccountPacket.command(1, "resource", "", "", "", "").special(surface(TILE).wire());
        versions.select(patch('w', TILE, TILE, OTHER));
        assertEquals(TILE, versions.next(0));
        versions.select(patch(OTHER));
        versions.select(patch(TILE, OTHER));
        versions.accept(reply, 0);
        assertTrue(versions.definitions().isEmpty());
        assertEquals(TILE, versions.next(0));
        versions.accept(reply, 0);
        assertEquals(OTHER, versions.next(0));
        versions.accept(reply, 0);
        versions.select(patch(TILE, OTHER));
        assertEquals(0, versions.next(0));
        assertEquals(Map.of(TILE, surface(TILE)), versions.definitions());
        assertThrows(UnsupportedOperationException.class, () -> versions.definitions().clear());
        versions.select(patch('w'));
        assertTrue(versions.definitions().isEmpty());
        assertEquals(0, versions.next(0));
    }

    /** A busy service may recover. Do not retry after loss or after a second refusal. */
    @Test void overload() {
        verifyRetry("Eingang ausgelastet. Später erneut versuchen.");
        verifyRetry("Hintergrundübertragungen ausgelastet. Später erneut versuchen.");
    }

    /** Exercise one of the explicit overload responses sent by Peer.
     * @param message exact protocol text
     */
    private static void verifyRetry(String message) {
        var versions = new WorldVisit.Descriptions();
        var busy = new AccountPacket(1, AccountPacket.VERSION, "error", "", "", "", "",
                message, false, false, false,
                org.jadv.protocol.codec.Roster.EMPTY, null, null);
        versions.select(patch(TILE, OTHER));
        assertEquals(TILE, versions.next(0));
        versions.accept(busy, 0);
        assertEquals(OTHER, versions.next(1));
        versions.accept(busy, 1);
        versions.select(patch(TILE));
        assertEquals(0, versions.next(1_999_999_999));
        assertEquals(TILE, versions.next(2_000_000_000));
        versions.accept(busy, 2_000_000_000);
        assertEquals(0, versions.next(5_000_000_000L));
        versions.select(null);
        versions.select(patch(TILE));
        assertEquals(TILE, versions.next(6_000_000_000L));
    }

    /** Malformed descriptions never cause polling. A fresh grant starts its own request. */
    @Test void malformed() {
        var versions = new WorldVisit.Descriptions();
        versions.select(patch(TILE));
        assertEquals(TILE, versions.next(0));
        var reply = AccountPacket.command(1, "resource", "", "", "", "").special(Wizard.data("symbol", (int) TILE));
        assertThrows(IllegalArgumentException.class, () -> versions.accept(reply, 0));
        versions.select(patch(TILE));
        assertTrue(versions.definitions().isEmpty());
        assertEquals(0, versions.next(0));
        versions.select(null);
        versions.select(patch(TILE));
        assertEquals(TILE, versions.next(0));
    }
}
