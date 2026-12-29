package org.jadv.client.window;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Pure checks of desktop geometry and disposable local preferences. */
@Tag("JADV-44") @Tag("JADV-88")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class GameWindowTest {
    /** One display must contain the entire grab strip, even at a seam. */
    @Test void title() {
        var left = new WindowBounds(-1600, 25, 1600, 1000);
        var right = new WindowBounds(0, 25, 1600, 1000);
        assertTrue(left.holdsTitle(new WindowBounds(-96, 1001, 520, 360)));
        assertFalse(left.holdsTitle(new WindowBounds(-95, 1001, 520, 360)));
        assertFalse(left.holdsTitle(new WindowBounds(-96, 1002, 520, 360)));
        assertTrue(left.holdsTitle(new WindowBounds(-70, 25, 70, 360)));
        var split = new WindowBounds(-50, 25, 70, 360);
        assertFalse(left.holdsTitle(split));
        assertFalse(right.holdsTitle(split));
    }

    /** Preserve a secondary display, then recover after simulated device loss. */
    @Test void unplug() {
        var primary = new WindowBounds(0, 25, 1440, 815);
        var second = new WindowBounds(-1920, -100, 1920, 1080);
        var window = new WindowBounds(-1600, 0, 1100, 660);
        assertEquals(window, window.restore(List.of(primary, second)));
        var recovered = window.restore(List.of(primary));
        assertTrue(primary.holdsTitle(recovered));
        assertEquals(window.width(), recovered.width());
        assertEquals(window.height(), recovered.height());
        assertTrue(primary.holdsTitle(new WindowBounds(Integer.MAX_VALUE, Integer.MIN_VALUE, 32768, 32768)
                .restore(List.of(primary))));
    }

    /** Each process gets a reachable window on both wide and narrow monitors. */
    @Test void paired() {
        for (int width : new int[]{520, 860, 1100, 1920}) {
            var display = new WindowBounds(0, 25, width, 800);
            var first = display.paired(0);
            var second = display.paired(1);
            assertNotEquals(first, second);
            assertTrue(display.holdsTitle(first));
            assertTrue(display.holdsTitle(second));
            if (width >= 1100) assertTrue(first.x() + first.width() <= second.x());
        }
    }

    /** Prefer a reachable saved map position and recover it when its display disappears. */
    @Test void inspection() {
        var first = new WindowBounds(0, 25, 1440, 815);
        var second = new WindowBounds(-1600, -200, 1600, 1000);
        var game = new WindowBounds(100, 100, 900, 600);
        var saved = new WindowBounds(-1500, 100, 700, 500);
        assertEquals(saved, WindowBounds.inspection(List.of(first, second), game, saved));
        assertTrue(second.holdsTitle(WindowBounds.inspection(List.of(first, second), game, game)));
        assertEquals(first.paired(1), WindowBounds.inspection(List.of(first), game, saved));
        var moved = new WindowBounds(first.paired(1).x(), 120, 600, 500);
        assertEquals(moved, WindowBounds.inspection(List.of(first), game, moved));
    }

    /** Check defaults, scale steps, restart, isolated pair and a failed start.
     * @param root disposable directory
     * @throws IOException if the test profile cannot be created
     */
    @Test void restart(@TempDir Path root) throws IOException {
        var file = root.resolve("jme/window-v1.txt");
        var fresh = new GameWindow(false, 0, file);
        assertTrue(fresh.fullscreen());
        assertEquals(100, fresh.scale());
        assertThrows(IllegalArgumentException.class, () -> fresh.scale(110));
        fresh.close();
        assertFalse(Files.exists(file));
        var window = new WindowBounds(-1500, 110, 700, 500);
        for (int percent = 75; percent <= 200; percent += 25) {
            var saved = new WindowPreference(false, window, percent);
            saved.save(file);
            assertEquals(saved, WindowPreference.read(file));
            var next = new GameWindow(false, 0, file);
            assertFalse(next.fullscreen());
            assertEquals(percent, next.scale());
        }
        var preferred = new WindowPreference(true, window, 125);
        preferred.save(file);
        var pair = new GameWindow(true, 1, file);
        assertFalse(pair.fullscreen());
        assertEquals(125, pair.scale());
        pair.scale(150);
        pair.close();
        assertEquals(preferred, WindowPreference.read(file));
    }

    /** Never partially accept damaged, oversized or future settings.
     * @param root disposable directory
     * @throws IOException if a test file cannot be created
     */
    @Test void invalid(@TempDir Path root) throws IOException {
        var file = root.resolve("window-v1.txt");
        for (String line : List.of("", "x 80 80 1100 660 125", "false 80 80 1100 660 125 other",
                "false 80 80 519 660 125", "true 80 80 700 359 125", "true 80 80 700 32769 125",
                "false 80 80 1100 660 90", "false 80 80 1100 660 225", "false x 80 1100 660 100",
                "false 80 80 1100 660 125" + " ".repeat(128))) {
            Files.writeString(file, line);
            assertEquals(WindowPreference.DEFAULT, WindowPreference.read(file), line);
        }
    }
}
