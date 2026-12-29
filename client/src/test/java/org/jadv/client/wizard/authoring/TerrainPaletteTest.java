package org.jadv.client.wizard.authoring;

import com.google.protobuf.Struct;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.jadv.protocol.terrain.Texture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_TEXT_INPUT;

/** Qualitative palette and upload checks with own generated pixels and a disposable profile. */
@Tag("JADV-63") @Tag("JADV-64")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
public final class TerrainPaletteTest {
    /** Validate a solid colour, allow only a reviewed PNG and publish the exact selected material.
     * @param root isolated author profile
     * @throws Exception on failed file or loopback fixture
     */
    @Test void checkedUpload(@TempDir Path root) throws Exception {
        var wire = new Wire();
        var palette = wire.palette;
        var older = material(1, (char) Surface.FIRST, "");
        wire.reply(wire.next("palette"), data("total", 1, "rows", List.of(older.wire())));

        var solid = form("", "", false);
        palette.preview(solid);
        assertEquals("#526e3b", palette.getPreview().surface().colour());
        assertNull(palette.getPreview().image());
        var path = root.resolve("own-pattern.png");
        var bytes = png(48, 7);
        Files.write(path, bytes);
        assertTrue(bytes.length > 2048);
        assertTrue(palette.dirty());
        palette.preview(form(path.toString(), "", false));
        assertNull(palette.getPreview());
        assertTrue(palette.getNotice().contains("Herkunft"));
        assertTrue(wire.pending.isEmpty());

        var candidate = form(path.toString(), "Eigenes synthetisches JADV-Prüfraster", true);
        palette.preview(candidate);
        await(palette, () -> palette.getPreview() != null);
        assertArrayEquals(bytes, palette.getPreview().bytes());
        assertEquals(48, palette.getPreview().image().getWidth());
        palette.publish(solid);
        assertFalse(palette.publishing());
        palette.publish(candidate);
        palette.publish(candidate);
        assertTrue(palette.dirty());
        var transmitted = new ByteArrayOutputStream();
        while (transmitted.size() < bytes.length) {
            var request = wire.next("upload");
            assertEquals(transmitted.size(), index(request.body, "offset"));
            byte[] fragment = Base64.getDecoder().decode(text(request.body, "bytes"));
            assertTrue(fragment.length <= 2048);
            transmitted.writeBytes(fragment);
            if (transmitted.size() == bytes.length) {
                assertEquals(Texture.digest(bytes), text(request.body, "digest"));
                assertEquals(candidate.origin(), text(request.body, "origin"));
                assertEquals("own-game-transfer-cache", text(request.body, "rights"));
                wire.reply(request, data("digest", Texture.digest(bytes), "width", 48, "height", 48));
            } else wire.reply(request, data("offset", transmitted.size()));
        }
        assertArrayEquals(bytes, transmitted.toByteArray());
        var define = wire.next("define");
        assertEquals(Texture.digest(bytes), text(define.body, "texture"));
        assertFalse(define.body.containsFields("path"));
        assertFalse(define.body.containsFields("origin"));
        assertEquals(List.of(older), palette.entries());
        var newer = material(2, (char) (Surface.FIRST + 1), Texture.digest(bytes));
        wire.reply(define, newer.wire());
        assertEquals(newer, palette.getSelected());
        assertFalse(palette.publishing());
        assertFalse(palette.dirty());
        wire.reply(wire.next("palette"), data("total", 2, "rows", List.of(older.wire(), newer.wire())));
        assertEquals(List.of(older, newer), palette.entries());
        palette.select(older);
        assertEquals(older, palette.getSelected());
        assertNull(palette.getSelectedImage());
    }

    /** Reject structurally unsafe source files and do not advance an old upload after withdrawal.
     * @param root isolated author profile
     * @throws Exception on fixture failure
     */
    @Test void invalidAndWithdrawn(@TempDir Path root) throws Exception {
        var wire = new Wire();
        var palette = wire.palette;
        wire.reply(wire.next("palette"), data("total", 0, "rows", List.of()));
        var path = root.resolve("own-pattern.png");
        for (byte[] corrupt : List.of(new byte[Texture.LIMIT + 1], new byte[62], png(7, 1))) {
            Files.write(path, corrupt);
            palette.preview(form(path.toString(), "Eigenes synthetisches JADV-Prüfraster", true));
            await(palette, () -> palette.getNotice().startsWith("PNG prüfen."));
            assertNull(palette.getPreview());
        }
        var bytes = png(48, 11);
        Files.write(path, bytes);
        var checked = form(path.toString(), "Eigenes synthetisches JADV-Prüfraster", true);
        palette.preview(checked);
        await(palette, () -> palette.getPreview() != null);
        palette.publish(checked);
        var fragment = wire.next("upload");
        wire.active = false;
        wire.reply(fragment, data("offset", 2048));
        assertNull(palette.getPreview());
        assertNull(palette.getSelected());
        assertTrue(palette.entries().isEmpty());
        assertFalse(palette.publishing());
        assertTrue(wire.pending.isEmpty());
    }

    /** Keep an unpreviewed text entry on Continue and preserve the separate placement draft on Discard. */
    @Test void paletteDeparture() {
        for (boolean brush : new boolean[]{false, true}) {
            var wire = new Wire();
            var workbench = new TerrainWorkbench(body -> CompletableFuture.completedFuture(
                    AccountPacket.command(1, "wizard", "", "", "", "").special(data("action", "editScope",
                            "target", "INSTANCE", "version", 0, "width", 32, "height", 25, "uses", "Probe"))),
                    () -> wire.palette);
            workbench.tick();
            workbench.tick();
            workbench.paint(2, 3, 1, 1, '~');
            assertTrue(workbench.dirty());
            var view = new WizardTerrainCanvas(workbench, 0, new Point(15, 15));
            var frame = new BufferedImage(600, 440, BufferedImage.TYPE_INT_RGB);
            var graphics = frame.createGraphics();
            try {
                view.paint(graphics, 600, 440, 100);
                view.click(535, 20);
                var version = material(1, (char) Surface.FIRST, "");
                wire.reply(wire.next("palette"), data("total", 1, "rows", List.of(version.wire())));
                view.paint(graphics, 600, 440, 100);
                view.click(390, 40);
                view.click(140, 40);
                try (var stack = MemoryStack.stackPush(); var event = SDL_Event.calloc()) {
                    event.type(SDL_EVENT_TEXT_INPUT).text().text(stack.UTF8("Entwurf"));
                    view.text(event);
                }
                assertNull(wire.palette.getPreview());
                assertTrue(wire.palette.dirty());
                int exitX = brush ? 420 : 40;
                view.click(exitX, 20);
                view.paint(graphics, 600, 440, 100);
                assertTrue((frame.getRGB(0, 0) & 0x00ffffff) < 0x102020);
                view.click(198, 228);
                assertTrue(wire.palette.dirty());
                view.paint(graphics, 600, 440, 100);
                view.click(exitX, 20);
                view.paint(graphics, 600, 440, 100);
                view.click(386, 228);
                assertFalse(wire.palette.dirty());
                assertTrue(workbench.dirty());
                if (brush) {
                    view.paint(graphics, 600, 440, 100);
                    view.stroke(162, 162, 162, 162);
                    assertTrue(workbench.getDraft().cells().stream().anyMatch(cell -> cell.value() == version.symbol()));
                }
            } finally {
                graphics.dispose();
            }
        }
    }

    /** Generate a synthetic local RGB fixture with deterministic coordinate-derived colours.
     * @param side edge in pixels
     * @param seed reproducible colour order
     * @return own PNG bytes
     * @throws IOException on encoder failure
     */
    public static byte[] png(int side, int seed) throws IOException {
        var image = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        var random = new Random(seed);
        for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) image.setRGB(x, y, random.nextInt(0x1000000));
        var output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", output)) throw new IOException("Kein PNG-Encoder");
        return output.toByteArray();
    }

    /** @param path explicitly selected file or empty
     * @param origin local declaration identifying that sample
     * @param rights explicit usage confirmation
     * @return valid author form aside from intentionally omitted provenance
     */
    private static TerrainPalette.Form form(String path, String origin, boolean rights) {
        return new TerrainPalette.Form("swamp", "Sumpf", "Probe", "#526e3b", true, 50, 100, 8, path, origin, rights);
    }

    /** @param version confirmed family ordinal
     * @param symbol assigned terrain value
     * @param digest exact approved image identity, if present
     * @return simulated durable surface from the existing server protocol
     */
    private static Surface material(int version, char symbol, String digest) {
        var local = form("", "", false).material(digest);
        return Surface.read(local.wire(), symbol, version);
    }

    /** Await an async PNG validation without a graphical session.
     * @param model palette under test
     * @param ready condition after a bounded decode
     * @throws InterruptedException on cancellation
     */
    private static void await(TerrainPalette model, BooleanSupplier ready) throws InterruptedException {
        long end = System.nanoTime() + 2_000_000_000L;
        while (!ready.getAsBoolean() && System.nanoTime() - end < 0) {
            model.tick();
            Thread.sleep(2);
        }
        assertTrue(ready.getAsBoolean());
    }

    /** @param body captured request
     * @param result its correlated asynchronous reply
     */
    private record Pending(Struct body, CompletableFuture<AccountPacket> result) {}

    /** Controllable test wire with one editor release. */
    private static final class Wire {
        /** Model exercised by the test. */
        final TerrainPalette palette;
        /** Captured requests. */
        final ArrayDeque<Pending> pending = new ArrayDeque<>();
        /** Whether the test grants access. */
        volatile boolean active = true;

        /** Capture only the scoped authoring transport. */
        Wire() {
            palette = new TerrainPalette(body -> {
                var result = new CompletableFuture<AccountPacket>();
                pending.addLast(new Pending(body, result));
                return result;
            }, ignored -> null, () -> active);
        }

        /** @param action expected next operation
         * @return captured request
         */
        Pending next(String action) {
            palette.tick();
            var request = pending.removeFirst();
            assertEquals(action, text(request.body, "action"));
            return request;
        }

        /** @param request original correlated request
         * @param response trusted synthetic server payload
         */
        void reply(Pending request, Struct response) {
            request.result.complete(AccountPacket.command(1, "wizard", "", "", "", "").special(response));
            palette.tick();
        }
    }
}
