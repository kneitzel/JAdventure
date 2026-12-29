package org.jadv.client.window;

import java.io.IOException;
import java.nio.file.Path;

/** Local single-client settings, independent of character layouts.
 * @param fullscreen whether to enter desktop fullscreen
 * @param bounds last normal window rectangle in logical units
 * @param scale UI percentage
 */
public record WindowPreference(boolean fullscreen, WindowBounds bounds, int scale) {
    /** Safe startup values when the file is absent or damaged. */
    public static final WindowPreference DEFAULT = new WindowPreference(true, new WindowBounds(80, 80, 1100, 660), 100);

    /** Validate the client scale steps.
     * @param percent requested UI percentage
     * @return true for a supported choice
     */
    static boolean supported(int percent) {
        return percent >= 75 && percent <= 200 && percent % 25 == 0;
    }

    /** Read a bounded version-one settings line, ignoring unrecognised values.
     * @param file preferences file
     * @return validated choices or the complete default
     */
    static WindowPreference read(Path file) {
        try {
            byte[] data = ProfileFile.read(file, 128);
            String[] fields = new String(data, java.nio.charset.StandardCharsets.UTF_8).strip().split(" ");
            if (fields.length != 6 || !("true".equals(fields[0]) || "false".equals(fields[0]))) return DEFAULT;
            var bounds = new WindowBounds(Integer.parseInt(fields[1]), Integer.parseInt(fields[2]),
                    Integer.parseInt(fields[3]), Integer.parseInt(fields[4]));
            int percent = Integer.parseInt(fields[5]);
            if (bounds.width() < WindowBounds.MIN_WIDTH || bounds.width() > 32768
                    || bounds.height() < WindowBounds.MIN_HEIGHT || bounds.height() > 32768
                    || !supported(percent)) return DEFAULT;
            return new WindowPreference(Boolean.parseBoolean(fields[0]), bounds, percent);
        } catch (IOException | NumberFormatException invalid) {
            return DEFAULT;
        }
    }

    /** Replace a settings file atomically, retaining the old file on failure.
     * @param file single-client preferences
     * @throws IOException if a private directory cannot be used or an atomic update fails
     */
    void save(Path file) throws IOException {
        String data = fullscreen + " " + bounds.x() + " " + bounds.y() + " "
                + bounds.width() + " " + bounds.height() + " " + scale + "\n";
        ProfileFile.write(file, data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
