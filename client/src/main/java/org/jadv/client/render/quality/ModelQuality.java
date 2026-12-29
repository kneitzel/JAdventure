package org.jadv.client.render.quality;

import com.jme3.renderer.Camera;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.jadv.client.window.ProfileFile;

/** Manual thresholds for the same two geometry variants. */
@lombok.RequiredArgsConstructor
public enum ModelQuality {
    /** Keep full geometry down to the smallest projected span. */
    HIGH("Hoch", 110),
    /** Default switch point. */
    BALANCED("Ausgewogen", 180),
    /** Prefer simpler geometry sooner. */
    SIMPLE("Einfach", 250);

    /** Half-width of the hysteresis band in physical pixels. */
    private static final int MARGIN = 10;
    /** A single portable value in the local UI. */
    @lombok.Getter
    private final String label;
    /** Centre of the transition band, in physical pixels. */
    private final int centre;

    /** Keep the existing level inside the entire hysteresis band.
     * @param span projected upright silhouette in physical pixels
     * @param simplified currently showing the simpler mesh
     * @return whether to show the simpler mesh
     */
    public boolean simplify(float span, boolean simplified) {
        return simplified ? span < centre + MARGIN : span < centre - MARGIN;
    }

    /** Project a fixed upright span with the active orthographic world camera.
     * @param camera fitted camera for this viewport
     * @param metres nominal upright span in metres
     * @return projected vertical extent in physical framebuffer pixels
     */
    public static float projected(Camera camera, float metres) {
        float height = camera.getHeight() * (camera.getViewPortTop() - camera.getViewPortBottom());
        return metres * Math.abs(camera.getUp().y) * height / (camera.getFrustumTop() - camera.getFrustumBottom());
    }

    /** Cycle choices in the same order as the quality menu.
     * @return next manual profile
     */
    public ModelQuality next() {
        return switch (this) {
            case HIGH -> BALANCED;
            case BALANCED -> SIMPLE;
            case SIMPLE -> HIGH;
        };
    }

    /** Locate the machine-local preference independently of gameplay saves.
     * @return path of the model quality setting
     */
    public static Path preference() {
        return Path.of(System.getProperty("user.home"), ".jadventure", "jme", "model-quality.txt");
    }

    /** Accept one bounded profile name. Missing or invalid settings use the default.
     * @param file local settings path
     * @return valid profile
     */
    public static ModelQuality read(Path file) {
        try {
            return valueOf(new String(ProfileFile.read(file, 32), StandardCharsets.UTF_8).strip());
        } catch (IOException | IllegalArgumentException invalid) {
            return BALANCED;
        }
    }

    /** Replace the preference without modifying any other display setting.
     * @param file local settings path
     * @throws IOException on an unsafe path or unavailable atomic replacement
     */
    public void save(Path file) throws IOException {
        ProfileFile.write(file, (name() + "\n").getBytes(StandardCharsets.UTF_8));
    }
}
