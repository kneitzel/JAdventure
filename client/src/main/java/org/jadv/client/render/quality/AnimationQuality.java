package org.jadv.client.render.quality;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.jadv.client.window.ProfileFile;

/** Manual limits on visible pose sampling, independent of geometry selection. */
@lombok.RequiredArgsConstructor
public enum AnimationQuality {
    /** Update nearby figures more frequently. */
    HIGH("Hoch", 6, 10),
    /** Default compromise between near and distant figures. */
    BALANCED("Ausgewogen", 4, 8),
    /** Reduce the cadence of incidental figures earlier. */
    SIMPLE("Einfach", 2, 5);

    /** Localised name in the quality menu. */
    @lombok.Getter
    private final String label;
    /** Maximum distance for the highest ordinary cadence, in metres. */
    private final int near;
    /** Maximum distance for the intermediate cadence, in metres. */
    private final int middle;

    /** Choose the presentation cadence independently of movement and geometry.
     * @param distance squared ground distance from this view's anchor, in square metres
     * @param important visible player, selected opponent or warning
     * @return maximum ordinary pose samples per second
     */
    public int rate(double distance, boolean important) {
        if (important || distance <= (double) near * near) return 60;
        return distance <= (double) middle * middle ? 30 : 15;
    }

    /** Cycle choices in the same order as the model-quality menu.
     * @return next manual profile
     */
    public AnimationQuality next() {
        return switch (this) {
            case HIGH -> BALANCED;
            case BALANCED -> SIMPLE;
            case SIMPLE -> HIGH;
        };
    }

    /** Locate the independently stored animation preference.
     * @return path of the local setting
     */
    public static Path preference() {
        return Path.of(System.getProperty("user.home"), ".jadventure", "jme", "animation-quality.txt");
    }

    /** Read a single bounded profile name.
     * @param file local settings path
     * @return confirmed preference or the default
     */
    public static AnimationQuality read(Path file) {
        try {
            return valueOf(new String(ProfileFile.read(file, 32), StandardCharsets.UTF_8).strip());
        } catch (IOException | IllegalArgumentException invalid) {
            return BALANCED;
        }
    }

    /** Replace the animation setting independently of other window settings.
     * @param file local settings path
     * @throws IOException if a private directory cannot be used or an atomic update fails
     */
    public void save(Path file) throws IOException {
        ProfileFile.write(file, (name() + "\n").getBytes(StandardCharsets.UTF_8));
    }
}
