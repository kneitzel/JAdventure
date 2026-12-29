package org.jadv.client.render.equipment;

import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.jadv.client.render.model.Artwork;
import org.jadv.client.render.model.Models;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.ItemGrade;

/** Prototypes for the approved type keys. Each placement owns its transform.
 * @param pieces templates in the imported scene by type
 * @param garments wearable meshes for the common body family
 * @param details optional grade ornaments for the two probe items
 */
public record Gear(Map<Type, Spatial> pieces, Wearables garments, GradeDetails details) {
    /** The reviewed model identifiers and the placement of their rigid models on the ground. */
    @lombok.RequiredArgsConstructor
    public enum Type {
        /** Main hand. */ SWORD(.055f, .3375f),
        /** Both hands. */ GREATSWORD(.055f, .465f),
        /** Off hand. */ SHIELD(.03f, 0),
        /** Rigid torso. */ CHEST(.165f, 0),
        /** Leg guards. */ LEGS(.13f, 0),
        /** Either hand. */ DAGGER(.048f, .20f, Artwork.GEAR_EXPANSION),
        /** Main hand. */ MACE(.118f, .265f, Artwork.GEAR_EXPANSION),
        /** Two-handed short bow. */ BOW(.07f, 0, Artwork.GEAR_EXPANSION),
        /** Two-handed staff. */ STAFF(.066f, .07f, Artwork.GEAR_EXPANSION),
        /** Main hand. */ WAND(.05f, .13f, Artwork.GEAR_EXPANSION),
        /** Iron ground key. */ PLAIN_KEY(.032f, 0, Artwork.GEAR_EXPANSION),
        /** Decorated brass ground key. */ ORNATE_KEY(.032f, 0, Artwork.GEAR_EXPANSION),
        /** Ground model of boots. */ BOOTS(.073f, 0, Artwork.GEAR_EXPANSION),
        /** Folded travel coat. */ TRAVEL_COAT(.094f, 0, Artwork.GEAR_EXPANSION),
        /** Folded robe. */ ROBE(.094f, 0, Artwork.GEAR_EXPANSION);

        /** Clearance above the zero plane in metres. */
        @lombok.Getter
        private final float height;
        /** Offset for models with an asymmetric grip. */
        final float centre;
        /** Closed package providing the rigid model. */
        final Artwork art;

        /** Legacy items retain their single approved GLB.
         * @param height ground clearance
         * @param centre offset of an asymmetric model
         */
        Type(float height, float centre) {
            this(height, centre, Artwork.GEAR);
        }

        /** Match the public identifier independent of the local language.
         * @return key shared by the wire and the reviewed export */
        String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        /** Resolve only exact public identifiers, preserving silhouettes.
         * @param key released type, possibly absent
         * @return matching type or null
         */
        public static Type resolve(String key) {
            if (key == null) return null;
            var definition = Game.ACCOUNT_TYPES.get(key);
            String model = definition == null ? key : definition.modelId();
            for (var type : values()) if (type.key().equals(model)) return type;
            return null;
        }
    }

    /** Verify the local assignment and all required hand anchors before play.
     * @param models per-window artwork
     * @return independent templates for this scene
     * @throws IOException for missing or incompatible local art
     */
    public static Gear load(Models models) throws IOException {
        var pieces = new HashMap<>(load(models, Artwork.GEAR));
        try {
            pieces.putAll(load(models, Artwork.GEAR_EXPANSION));
        } catch (IOException | RuntimeException error) {
            System.err.println("Zusätzliche Gegenstandsmodelle nicht verfügbar: " + error.getMessage());
        }
        return new Gear(Map.copyOf(pieces), Wearables.load(models), GradeDetails.load(models));
    }

    /** Check one packaged family of rigid items before letting any part of it equip.
     * @param models current model cache
     * @param art exact model catalogue entry
     * @return verified item roots
     * @throws IOException for incomplete model assets
     */
    private static Map<Type, Spatial> load(Models models, Artwork art) throws IOException {
        var kinds = Arrays.stream(Type.values()).filter(type -> type.art == art).toList();
        var mapping = art.mapping().path("items");
        if (!(models.copy(art) instanceof Node model) || !mapping.isObject()
                || art == Artwork.GEAR && mapping.size() != kinds.size()) {
            throw new IOException("Ausrüstungsmodell unvollständig");
        }
        var pieces = new HashMap<Type, Spatial>();
        for (var kind : kinds) {
            String type = kind.key();
            var item = mapping.path(type);
            try {
                if (!type.equals(item.path("node").asText()) || !(model.getChild(type) instanceof Node node)
                        || node.getChild(type + "_art") == null || !item.path("anchors").isObject()) {
                    throw new IOException("Modell fehlt: " + type);
                }
                for (var anchor : item.path("anchors")) {
                    if (node.getChild(anchor.asText()) == null) throw new IOException("Griff fehlt: " + type);
                }
                pieces.put(kind, node);
            } catch (IOException error) {
                if (art == Artwork.GEAR) throw error;
                System.err.println("Gegenstandsmodell nicht verfügbar: " + error.getMessage());
            }
        }
        return pieces;
    }

    /** Clone an item without affecting another actor or a loose piece.
     * @param type verified key
     * @return instance centred on its grip or body, null for a missing model
     */
    Spatial copy(Type type) {
        return copy(type, null);
    }

    /** Clone the same base shape with a separately optional grade ornament.
     * @param type verified key
     * @param grade confirmed base grade, null if absent
     * @return independent model or null for a missing base shape
     */
    Spatial copy(Type type, ItemGrade grade) {
        var template = pieces.get(type);
        if (template == null) return null;
        var model = (Node) template.clone(true);
        var detail = switch (type) {
            case DAGGER -> details.copy(GradeDetails.Placement.DAGGER, grade);
            case ROBE -> details.copy(GradeDetails.Placement.ROBE_FOLDED, grade);
            default -> null;
        };
        if (detail != null) model.attachChild(detail);
        return model;
    }

    /** Turn the decorated face up, keeping the location on the parent.
     * @param type verified key
     * @return loose item centred at the origin
     */
    public Spatial loose(Type type) {
        return loose(type, null);
    }

    /** Lay a recognised item on the ground using only its released grade.
     * @param type verified key
     * @param grade confirmed grade, null when withheld
     * @return model or null if only a placeholder is available
     */
    public Spatial loose(Type type, ItemGrade grade) {
        var item = copy(type, grade);
        if (item == null) return null;
        var flat = new Quaternion().fromAngleAxis(-FastMath.HALF_PI, Vector3f.UNIT_X);
        if (type == Type.BOW) flat.multLocal(new Quaternion().fromAngleAxis(FastMath.HALF_PI, Vector3f.UNIT_Y));
        item.setLocalRotation(flat);
        item.setLocalTranslation(type == Type.BOW ? -.15f : 0, type.getHeight(), type.centre);
        return item;
    }
}
