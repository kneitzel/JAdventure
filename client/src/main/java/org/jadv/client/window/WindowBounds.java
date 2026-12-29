package org.jadv.client.window;

import java.util.List;

/** A window or a usable monitor area in logical desktop units.
 * @param x left edge, possibly negative
 * @param y top edge, possibly negative
 * @param width horizontal extent
 * @param height vertical extent
 */
public record WindowBounds(int x, int y, int width, int height) {
    /** Minimum game width. */
    public static final int MIN_WIDTH = 520;
    /** Minimum game height. */
    public static final int MIN_HEIGHT = 360;
    /** Leave room for window decorations on restore. */
    private static final int INSET = 32;

    /** Check whether this one display holds a draggable portion of the top strip.
     * @param window candidate window
     * @return true for at least 96 by 24 units, or the full width of a narrower title
     */
    public boolean holdsTitle(WindowBounds window) {
        long left = Math.max(x, window.x);
        long right = Math.min((long) x + width, (long) window.x + window.width);
        return right - left >= Math.min(96, window.width) && window.y >= y
                && (long) window.y + 24 <= (long) y + height;
    }

    /** Restore on the previous monitor when possible, otherwise use the primary monitor.
     * @param displays usable work areas in primary-first order
     * @return a placement that keeps the content on one display if it fits
     */
    WindowBounds restore(List<WindowBounds> displays) {
        if (displays.isEmpty()) return this;
        WindowBounds display = displays.stream().filter(d -> d.holdsTitle(this)).findFirst().orElse(displays.getFirst());
        int w = Math.clamp(width, MIN_WIDTH, Math.max(MIN_WIDTH, display.width - INSET));
        int h = Math.clamp(height, MIN_HEIGHT, Math.max(MIN_HEIGHT, display.height - INSET));
        int left = Math.clamp(x, display.x, display.x + Math.max(0, display.width - w));
        int top = Math.clamp(y, display.y + INSET, display.y + Math.max(INSET, display.height - h));
        return new WindowBounds(left, top, w, h);
    }

    /** Lay out the pair side by side or stagger the windows on a very narrow display.
     * @param profile zero for Robin, one for Mira
     * @return temporary position within this display
     */
    WindowBounds paired(int profile) {
        int w = Math.clamp((width - 30) / 2, MIN_WIDTH, 760);
        int h = Math.clamp(height - 100, MIN_HEIGHT, 660);
        int step = Math.max(0, Math.min(w + 10, width - w - 20));
        int top = y + 50 + (step < w ? 30 * profile : 0);
        return new WindowBounds(x + 10 + profile * step, top, w, h).restore(List.of(this));
    }

    /** Restore a character's map on a usable display, ensuring the game remains reachable.
     * @param displays current usable work areas
     * @param game measured game bounds
     * @param preferred character's previous map rectangle, or null on first open
     * @return a placement that keeps both titles reachable
     */
    static WindowBounds inspection(List<WindowBounds> displays, WindowBounds game, WindowBounds preferred) {
        if (displays.isEmpty()) return preferred == null ? new WindowBounds(400, 90, 660, 540) : preferred;
        var primary = displays.getFirst();
        if (displays.size() == 1) {
            var pair = primary.paired(1);
            if (preferred != null && primary.holdsTitle(preferred)) {
                var placed = preferred.restore(displays);
                var world = primary.paired(0);
                if (placed.x >= world.x + world.width) return placed;
            }
            return pair;
        }
        var occupied = displays.stream().filter(d -> d.holdsTitle(game)).findFirst().orElse(primary);
        var alternate = displays.stream().filter(d -> !d.equals(occupied)).toList();
        if (preferred != null && alternate.stream().anyMatch(d -> d.holdsTitle(preferred))) {
            return preferred.restore(alternate);
        }
        var next = alternate.getFirst();
        return new WindowBounds(next.x + 45, next.y + 55, 760, 660).restore(alternate);
    }
}
