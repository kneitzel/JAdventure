package org.jadv.probe;

import java.nio.ByteBuffer;

/** Shared measurement of the test strip in an RGBA framebuffer. */
final class Strip {
    /** Stateless operation. */
    private Strip() {
    }

    /** Measure the visible green strip. Accept both width bounds, from 1/25 to 1/4 inclusive.
     * @param pixels RGBA framebuffer
     * @param width framebuffer width
     * @param row scanline from the bottom
     * @return mean horizontal coordinate, normalized to the framebuffer width
     * @throws IllegalStateException if the green region is absent or has an implausible width
     */
    static float centre(ByteBuffer pixels, int width, int row) {
        int count = 0;
        long total = 0;
        for (int x = 0; x < width; x++) {
            if (Byte.toUnsignedInt(pixels.get((row * width + x) * 4 + 1)) > 180) {
                count++;
                total += x;
            }
        }
        if (count == 0 || count < Math.ceilDiv(width, 25) || count > width / 4) {
            throw new IllegalStateException("Missing strip at row " + row + ", green pixels=" + count);
        }
        return (float) total / count / width;
    }
}
