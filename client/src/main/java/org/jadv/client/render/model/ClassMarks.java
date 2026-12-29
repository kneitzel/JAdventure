package org.jadv.client.render.model;

import com.jme3.anim.SkinningControl;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.jadv.protocol.model.Vocation;

/** Rigid original ornaments, independent of all equipment slots and skinning detail levels.
 * @param styles immutable templates keyed by the released class name
 */
public record ClassMarks(Map<String, Spatial> styles) {
    /** Shared attachment on the bind-pose humanoid torso. */
    private static final String ANCHOR = "chest";

    /** Read the five closed assignments, leaving play available if the art is damaged.
     * @param models local and packaged model loader
     * @return reviewed class prototypes, possibly empty
     */
    static ClassMarks load(Models models) {
        try {
            var art = Artwork.CLASS_MARKS;
            var mapping = art.mapping();
            var classes = mapping.path("classes");
            if (!(models.copy(art) instanceof Node root) || !ANCHOR.equals(mapping.path("anchor").asText())
                    || !classes.isObject() || classes.size() != Vocation.HUMAN.size()) {
                throw new IOException("Klassenmerkmale unvollständig");
            }
            var styles = new HashMap<String, Spatial>();
            for (var vocation : Vocation.HUMAN) {
                String key = vocation.key();
                if (!key.equals(classes.path(key).asText()) || !(root.getChild(key) instanceof Node node)
                        || node.getChild(key + "_art") == null) {
                    throw new IOException("Merkmal fehlt für " + key);
                }
                styles.put(key, node);
            }
            return new ClassMarks(Map.copyOf(styles));
        } catch (IOException | RuntimeException error) {
            System.err.println("Klassenmerkmale nicht verfügbar: " + error.getMessage());
            return new ClassMarks(Map.of());
        }
    }

    /** Provide a readable name for the preview control's shape cue.
     * @param key published class
     * @return label for the pattern previewed with that class
     */
    public static String label(String key) {
        return switch (key) {
            case "warrior" -> "Schulterplatten";
            case "mage" -> "Spitzkragen";
            case "priest" -> "Stola";
            case "rogue" -> "Schultermantel";
            case "paladin" -> "Sonnenwappen";
            default -> "";
        };
    }

    /** One class marker owned by a single body and independent of its wardrobe. */
    @lombok.RequiredArgsConstructor
    public final class Attachment {
        /** Owning armature and animation attachment node factory. */
        private final SkinningControl skin;
        /** Currently released class key. */
        private String vocation = "";
        /** Only this actor's ornament, discarded on withdrawal. */
        private Spatial visible;

        /** Materialise the currently released class, or clear a preceding appearance.
         * @param next released class key, empty for an anonymous or classless body
         */
        public void apply(String next) {
            if (vocation.equals(next)) return;
            if (visible != null) visible.removeFromParent();
            vocation = next;
            visible = null;
            var template = styles.get(next);
            if (template == null) return;
            visible = template.clone(true);
            Rig.attachInBind(skin, ANCHOR, visible);
        }
    }
}
