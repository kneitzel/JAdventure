package org.jadv.client.render.quality;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Functional timing sequences using only supplied samples, without a performance workload. */
@Tag("JADV-51")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class AdaptiveGraphicsTest {
    /** One second with significant measured CPU pose pressure. */
    private static final AdaptiveGraphics.Times CPU = new AdaptiveGraphics.Times(23_000_000, 20_000_000, 12_000_000, 8_000_000);
    /** One second with independently measured GPU pressure. */
    private static final AdaptiveGraphics.Times GPU = new AdaptiveGraphics.Times(24_000_000, 9_000_000, 3_000_000, 20_000_000);
    /** An unclassified second with a missing GPU result. */
    private static final AdaptiveGraphics.Times UNKNOWN = new AdaptiveGraphics.Times(24_000_000, 17_000_000, 11_000_000, -1);
    /** Both engines have clear reserve. */
    private static final AdaptiveGraphics.Times FAST = new AdaptiveGraphics.Times(16_666_667, 9_000_000, 3_000_000, 10_000_000);

    /** Change exactly one fitting axis and hold through the three-second observation. */
    @Test void boundedSteps() {
        var quality = balanced();
        feed(quality, CPU, 2);
        quality.accept(CPU);
        assertEquals(AnimationQuality.BALANCED, quality.animation());
        quality.accept(CPU);
        assertEquals(AnimationQuality.SIMPLE, quality.animation());
        assertEquals(ModelQuality.BALANCED, quality.model());
        assertEquals(AdaptiveGraphics.Cause.CPU, quality.cause());

        feed(quality, GPU, 3);
        assertEquals(ModelQuality.BALANCED, quality.model());
        quality.accept(GPU);
        assertEquals(ModelQuality.BALANCED, quality.model());
        quality.accept(GPU);
        assertEquals(ModelQuality.SIMPLE, quality.model());
        assertEquals(AdaptiveGraphics.Cause.GPU, quality.cause());

        feed(quality, GPU, 8);
        assertEquals(ModelQuality.SIMPLE, quality.model());
        assertEquals(AnimationQuality.SIMPLE, quality.animation());
        assertEquals(ModelQuality.BALANCED, quality.modelLimit());
        assertEquals(AnimationQuality.BALANCED, quality.animationLimit());
        assertTrue(quality.report("Software aktiv").contains("Untergrenze erreicht"));
        assertTrue(quality.report("Software aktiv").contains("Renderziel · verfehlt"));
        assertTrue(quality.report("Software aktiv").contains("Bildschirmausgabe ungemessen"));
    }

    /** Require ten stable seconds after the observation interval and keep the selected ceilings. */
    @Test void stableReserve() {
        var quality = balanced();
        feed(quality, CPU, 4);
        feed(quality, FAST, 3);
        feed(quality, FAST, 9);
        assertEquals(AnimationQuality.SIMPLE, quality.animation());
        quality.accept(FAST);
        assertEquals(AnimationQuality.BALANCED, quality.animation());
        feed(quality, FAST, 22);
        assertEquals(AnimationQuality.BALANCED, quality.animation());
        assertEquals(ModelQuality.BALANCED, quality.model());
    }

    /** A missing timer or a pause cannot cause a reduction or fake evidence. */
    @Test void disqualifiedWindows() {
        var quality = balanced();
        feed(quality, UNKNOWN, 8);
        assertEquals(AdaptiveGraphics.Cause.UNKNOWN, quality.cause());
        assertEquals(AnimationQuality.BALANCED, quality.animation());
        assertEquals(ModelQuality.BALANCED, quality.model());
        quality.accept(CPU);
        for (String reason : new String[]{"Fokus verloren", "Laden", "Netzpause"}) {
            quality.pause(reason);
            assertTrue(quality.report("unbekannt").contains(reason));
            feed(quality, CPU, 3);
            assertEquals(AnimationQuality.BALANCED, quality.animation());
        }
        quality.accept(CPU);
        assertEquals(AnimationQuality.SIMPLE, quality.animation());
    }

    /** Restore preferences explicitly, without publishing one process's effective settings.
     * @param tmp disposable user directory
     * @throws IOException on an unsuccessful profile operation
     */
    @Test void manualAndPersistence(@TempDir Path tmp) throws IOException {
        var dir = tmp.resolve(".jadventure/jme");
        var automatic = dir.resolve("automatic-graphics.txt");
        var model = dir.resolve("model-quality.txt");
        var poses = dir.resolve("animation-quality.txt");
        assertTrue(AdaptiveGraphics.read(automatic));
        assertEquals(ModelQuality.BALANCED, ModelQuality.read(model));
        assertEquals(AnimationQuality.BALANCED, AnimationQuality.read(poses));
        ModelQuality.HIGH.save(model);
        AnimationQuality.BALANCED.save(poses);
        AdaptiveGraphics.save(automatic, true);
        var first = new AdaptiveGraphics(ModelQuality.read(model), AnimationQuality.read(poses), AdaptiveGraphics.read(automatic));
        var second = new AdaptiveGraphics(ModelQuality.read(model), AnimationQuality.read(poses), AdaptiveGraphics.read(automatic));
        feed(first, GPU, 4);
        assertEquals(ModelQuality.BALANCED, first.model());
        assertEquals(ModelQuality.HIGH, second.model());
        assertEquals(ModelQuality.HIGH, ModelQuality.read(model));
        first.select(ModelQuality.HIGH, AnimationQuality.BALANCED, false);
        AdaptiveGraphics.save(automatic, false);
        feed(first, GPU, 12);
        assertEquals(ModelQuality.HIGH, first.model());
        assertTrue(second.automatic());
        assertFalse(AdaptiveGraphics.read(automatic));
        Files.writeString(automatic, "unbekannt");
        assertTrue(AdaptiveGraphics.read(automatic));
    }

    /** A single synthetic hitch remains outside p95 and an invalid gap starts a fresh interval. */
    @Test void measuredWindows() {
        var samples = new GraphicsSamples();
        long now = 100_000_000;
        assertNull(samples.render(now, 0, 0));
        AdaptiveGraphics.Times second = null;
        for (int i = 1; i <= 56; i++) {
            samples.gpu(now, 5_000_000);
            now += i == 30 ? 120_000_000 : 16_666_667;
            second = samples.render(now, 7_000_000, 2_000_000);
            if (second != null) break;
        }
        assertNotNull(second);
        assertEquals(16_666_667, second.frame());
        assertEquals(5_000_000, second.gpu());
        samples.reset();
        now += 10_000_000_000L;
        assertNull(samples.render(now, 1, 0));
        for (int i = 1; i <= 60; i++) second = samples.render(now + i * 16_666_667L, 7_000_000, 2_000_000);
        assertNotNull(second);
        assertEquals(-1, second.gpu());
    }

    /** @return default independent window state */
    private static AdaptiveGraphics balanced() {
        return new AdaptiveGraphics(ModelQuality.BALANCED, AnimationQuality.BALANCED, true);
    }

    /** Deliver one equal interval repeatedly without sleeping.
     * @param graphics independent controller
     * @param times representative input
     * @param seconds number of synthetic inputs
     */
    private static void feed(AdaptiveGraphics graphics, AdaptiveGraphics.Times times, int seconds) {
        for (int i = 0; i < seconds; i++) graphics.accept(times);
    }
}
