package org.jadv.client.wizard;

import java.io.IOException;
import java.nio.file.Path;
import org.jadv.client.window.ProfileFile;
import org.jadv.client.window.WindowBounds;
import org.jadv.client.wizard.model.WizardMap;
import org.jadv.protocol.terrain.Point;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Separate local geometry for a wizard's character. Map contents are never stored here.
 * @param bounds native window rectangle
 * @param centre camera centre
 * @param zoom camera magnification relative to the overview
 */
public record WizardPreference(WindowBounds bounds, Point centre, double zoom) {
    /** Read previously chosen values, falling back atomically on invalid input.
     * @param file character-specific preferences
     * @param map current instance dimensions
     * @return usable preference even on first launch
     */
    public static WizardPreference read(Path file, WizardMap map) {
        var fallback = new WizardPreference(null, new Point(map.getWidth() / 2.0, map.getHeight() / 2.0), 1);
        try {
            var fields = new String(ProfileFile.read(file, 256), UTF_8).strip().split(" ");
            if (fields.length != 7) return fallback;
            var bounds = new WindowBounds(Integer.parseInt(fields[0]), Integer.parseInt(fields[1]),
                    Integer.parseInt(fields[2]), Integer.parseInt(fields[3]));
            double x = Double.parseDouble(fields[4]);
            double y = Double.parseDouble(fields[5]);
            double zoom = Double.parseDouble(fields[6]);
            if (bounds.width() < WindowBounds.MIN_WIDTH || bounds.width() > 32768
                    || bounds.height() < WindowBounds.MIN_HEIGHT || bounds.height() > 32768
                    || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(zoom)
                    || zoom < 1 || zoom > 16) return fallback;
            return new WizardPreference(bounds, map.bound(new Point(x, y)), zoom);
        } catch (IOException | NumberFormatException unavailable) {
            return fallback;
        }
    }

    /** Save only the user's window bounds and camera, using the private profile writer.
     * @param file character-specific preferences
     * @throws IOException if a private, atomic write fails
     */
    public void save(Path file) throws IOException {
        String text = bounds.x() + " " + bounds.y() + " " + bounds.width() + " " + bounds.height() + " "
                + centre.x() + " " + centre.y() + " " + zoom + "\n";
        ProfileFile.write(file, text.getBytes(UTF_8));
    }
}
