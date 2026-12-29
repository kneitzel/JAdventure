package org.jadv.client.render.equipment;

import com.fasterxml.jackson.databind.JsonNode;
import com.jme3.anim.SkinningControl;
import com.jme3.material.Material;
import com.jme3.scene.Geometry;
import com.jme3.scene.Spatial;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jadv.client.render.model.Rig;

import static org.jadv.client.render.equipment.Outfit.*;

/** Material partitions of one weighted model. Hidden garments stay bound to the same skeleton. */
public final class Wardrobe {
    /** Independent clothing meshes indexed by style and body part. */
    private final Map<Style, Map<Region, List<Geometry>>> sets = new HashMap<>();
    /** Body armour substitutes for the corresponding region. */
    private final Map<Region, List<Geometry>> armour = new HashMap<>();
    /** Additional garments skinned by the same joints and kept outside body detail swaps. */
    private final Map<Gear.Type, List<Geometry>> extra = new java.util.EnumMap<>(Gear.Type.class);
    /** Existing skinning control receives only the currently worn extra garments. */
    private final SkinningControl skin;
    /** Hand attachment controller of this instance only. */
    private final Grip grip;
    /** Local prototypes shared across humans. */
    private final Gear gear;
    /** Independent optional grade accent on the worn robe. */
    private Spatial robeDetail;
    /** Last applied selection. */
    private Outfit current;

    /** Bind every material once. A missing or multiply assigned partition is invalid.
     * @param data export description
     * @param parts unassigned skinned geometry by unique material
     * @param grip hand controller
     * @param gear local item library
     * @param skin humanoid armature binding
     * @throws IOException for incompatible materials
     */
    Wardrobe(JsonNode data, Map<String, Geometry> parts, Grip grip, Gear gear, SkinningControl skin) throws IOException {
        this.grip = grip;
        this.gear = gear;
        this.skin = skin;
        take(parts, data.path("bodyMaterials"));
        for (var style : Style.values()) {
            var sections = new java.util.EnumMap<Region, List<Geometry>>(Region.class);
            var materials = data.path("styles").path(style.name().toLowerCase(Locale.ROOT));
            for (var region : Region.values()) {
                sections.put(region, take(parts, materials.path(region.name().toLowerCase(Locale.ROOT))));
            }
            sets.put(style, sections);
        }
        for (var region : List.of(Region.CHEST, Region.LEGS)) {
            armour.put(region, take(parts, data.path("armor").path(region.name().toLowerCase(Locale.ROOT))));
        }
        if (!parts.isEmpty()) throw new IOException("Unbekannte Kleidungsbereiche");
        wear(Outfit.BASE);
    }

    /** Reserve all primitives of a single material group.
     * @param parts remaining skinned primitives
     * @param names ordered material assignment
     * @return all pieces of the garment
     * @throws IOException if a group is incomplete
     */
    private static List<Geometry> take(Map<String, Geometry> parts, JsonNode names) throws IOException {
        if (!names.isArray() || names.isEmpty()) throw new IOException("Kleidungsbereich fehlt");
        var result = new java.util.ArrayList<Geometry>();
        for (var name : names) {
            var piece = parts.remove(name.asText());
            if (piece == null) throw new IOException("Unbekanntes oder doppeltes Material: " + name.asText());
            result.add(piece);
        }
        return List.copyOf(result);
    }

    /** Select all regions and resolve both hands from the same observation.
     * @param outfit immutable local style and visible equipment
     * @return whether existing clothing or grips changed
     */
    public boolean wear(Outfit outfit) {
        if (outfit.equals(current)) return false;
        var items = outfit.equipment();
        for (var part : Region.values()) {
            boolean armoured = part == Region.CHEST && items.contains(Gear.Type.CHEST)
                    || part == Region.LEGS && items.contains(Gear.Type.LEGS);
            boolean covered = armoured || part == Region.BOOTS && wears(Gear.Type.BOOTS, items)
                    || part == Region.CHEST && wears(Gear.Type.ROBE, items);
            if (armour.containsKey(part)) show(armour.get(part), armoured);
            for (var style : Style.values()) {
                show(sets.get(style).get(part), !covered && style == outfit.style(part));
            }
        }
        extra.entrySet().removeIf(entry -> {
            if (items.contains(entry.getKey())) return false;
            entry.getValue().forEach(Spatial::removeFromParent);
            return true;
        });
        for (var type : items) {
            if (gear.garments().pieces().containsKey(type)) extra.computeIfAbsent(type, key -> gear.garments().bind(key, skin));
        }
        var lead = outfit.hand("main");
        var support = outfit.hand("off");
        if (current == null || lead != current.hand("main") || support != current.hand("off")
                || outfit.grade("main") != current.grade("main") || outfit.grade("off") != current.grade("off")) {
            Spatial main = lead == null ? null : gear.copy(lead, outfit.grade("main"));
            Spatial off = support == null || Outfit.twoHanded(lead) ? null : gear.copy(support, outfit.grade("off"));
            grip.equip(main, off, main != null && Outfit.twoHanded(lead));
        }
        var grade = extra.containsKey(Gear.Type.ROBE) ? outfit.grade("chest") : null;
        if (current == null || grade != current.grade("chest")) {
            if (robeDetail != null) robeDetail.removeFromParent();
            robeDetail = gear.details().copy(GradeDetails.Placement.ROBE_WORN, grade);
            if (robeDetail != null) Rig.attachInBind(skin, "chest", robeDetail);
        }
        current = outfit;
        return true;
    }

    /** @param type requested garment
     * @param items visible equipment
     * @return whether the garment can replace a base region */
    private boolean wears(Gear.Type type, java.util.Set<Gear.Type> items) {
        return gear.garments().pieces().containsKey(type) && items.contains(type);
    }

    /** Change visibility without dropping the joint binding.
     * @param group material group to switch
     * @param visible true for the selected style
     */
    private static void show(List<Geometry> group, boolean visible) {
        for (var piece : group) piece.setCullHint(visible ? Spatial.CullHint.Inherit : Spatial.CullHint.Always);
    }

    /** Get the independent dye layer underneath any chest armour.
     * @return first chest material of the selected style
     */
    public Material tunic() {
        return sets.get(current.style(Region.CHEST)).get(Region.CHEST).getFirst().getMaterial();
    }
}
