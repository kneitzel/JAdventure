package org.jadv.client.wizard.authoring;

import com.google.protobuf.Struct;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jadv.protocol.codec.AccountPacket;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Functional headless studio controls and release-scoped data exchange. */
@Tag("JADV-125")
@Tag("JADV-127")
@Tag("JADV-128")
final class StudioWorkbenchTest {
    /** Created by JUnit. */
    StudioWorkbenchTest() {}

    /** @param temp disposable profile
     * @throws Exception on local file failure
     */
    @Test void comparison(@TempDir Path temp) throws Exception {
        var file = temp.resolve("jme/spielinhalt.json");
        Files.createDirectory(file.getParent());
        Files.writeString(file, "x".repeat(2200));
        var transport = new Transport();
        var current = new AtomicBoolean(true);
        var model = new StudioWorkbench(transport::send, current::get, file);
        model.compare();
        model.compare();
        assertEquals(1, transport.requests.size());
        assertEquals(2400, text(transport.requests.getFirst(), "part").length());
        transport.reply(data("message", "Weiter"));
        model.tick();
        assertEquals(2, transport.requests.size());
        assertEquals(2400, index(transport.requests.getLast(), "offset"));
        transport.reply(data("message", "Vergleich · Basis 0", "compared", true, "compatible", true));
        model.tick();
        assertTrue(model.isAdoptable());
        Files.delete(file);
        model.compare();
        model.adopt();
        assertFalse(model.isAdoptable());
        assertEquals(2, transport.requests.size());

        Files.writeString(file, "x".repeat(2200));
        model.compare();
        current.set(false);
        transport.reply(data("message", "Weiter"));
        model.tick();
        model.adopt();
        assertEquals(3, transport.requests.size());
        assertTrue(model.isClosed());
        assertNull(model.getDraft());
        assertEquals("", model.getSummary());
    }

    /** @param temp disposable profile
     * @throws Exception on local file failure
     */
    @Test void localExport(@TempDir Path temp) throws Exception {
        var file = temp.resolve("jme/spielinhalt.json");
        var wire = new Transport();
        var model = new StudioWorkbench(wire::send, () -> true, file);
        model.send(data("mode", "export"));
        wire.reply(data("message", "Paket bereit", "file", "{\"origin\":\"JAdventure.local/1\"}"));
        model.tick();
        assertEquals("{\"origin\":\"JAdventure.local/1\"}", Files.readString(file));
        model.send(data("mode", "export"));
        wire.reply(data("message", "Paket bereit", "file", "{}"));
        model.tick();
        assertEquals("{\"origin\":\"JAdventure.local/1\"}", Files.readString(file));
        assertTrue(model.getNotice().contains("kann nicht"));
    }

    /** @param temp disposable profile */
    @Test void activationAndClose(@TempDir Path temp) {
        var wire = new Transport();
        var model = new StudioWorkbench(wire::send, () -> true, temp.resolve("jme/spielinhalt.json"));
        model.send(data("mode", "reload"));
        wire.reply(data("message", "Entwurf geprüft", "base", 4, "dirty", true, "undo", true,
                "redo", false, "entries", List.of(), "contracts", List.of(),
                "rules", List.of(data("id", "trade.price", "value", "12"))));
        model.tick();
        var canvas = new WizardStudioCanvas(model, 0);
        var g = new BufferedImage(520, 360, BufferedImage.TYPE_INT_RGB).createGraphics();
        try {
            canvas.paint(g, 520, 360, 50);
            assertEquals(WizardTerrainCanvas.Exit.NONE, canvas.click(450, 56));
            assertEquals(1, wire.requests.size());
            canvas.paint(g, 520, 360, 50);
            canvas.click(420, 200);
            assertEquals(2, wire.requests.size());
            assertEquals("studio", text(wire.requests.getLast(), "action"));
            assertEquals("publish", text(wire.requests.getLast(), "mode"));
            assertEquals(4, index(wire.requests.getLast(), "base"));
            assertEquals(WizardTerrainCanvas.Exit.NONE, canvas.closeRequest());
            model.close();
            wire.reply(data("message", "Aktiv · Revision 5", "base", 5, "entries", List.of(),
                    "contracts", List.of(), "rules", List.of()));
            model.tick();
            assertNull(model.getDraft());
            assertEquals("", model.getNotice());
        } finally {
            canvas.dispose();
            g.dispose();
        }
    }

    /** Record actual outbound envelope and manually deliver one corresponding reply. */
    private static final class Transport {
        /** Stream of outbound operations. */
        final List<Struct> requests = new ArrayList<>();
        /** Current outstanding operation. */
        private CompletableFuture<AccountPacket> pending;

        /** @param request outbound studio operation
         * @return manually advanced future
         */
        CompletableFuture<AccountPacket> send(Struct request) {
            requests.add(request);
            pending = new CompletableFuture<>();
            return pending;
        }

        /** @param payload corresponding response data */
        void reply(Struct payload) {
            pending.complete(AccountPacket.command(1, "wizard", "", "", "", "").special(payload));
        }
    }
}
