package org.jadv.client.render.equipment;

import com.jme3.anim.SkinningControl;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jadv.client.render.model.Artwork;
import org.jadv.client.render.model.Models;

/** Weighted garment partitions imported independently of the body and its interchangeable meshes.
 * @param pieces detached prototypes that share the MeadowHuman bind matrices
 */
record Wearables(Map<Gear.Type, List<Geometry>> pieces) {
    /** Equipment IDs whose visible fabric is driven by the existing body rig. */
    private static final List<Gear.Type> TYPES = List.of(Gear.Type.BOOTS, Gear.Type.TRAVEL_COAT, Gear.Type.ROBE);

    /** Validate the expected garments and their material partitions before attaching them.
     * @param models game art cache
     * @return reviewed garments, or an empty collection if the optional art is damaged
     */
    static Wearables load(Models models) {
        try {
            var art = Artwork.WEARABLES;
            var mapping = art.mapping().path("garments");
            if (!mapping.isObject() || mapping.size() != TYPES.size()) throw new IOException("Kleidung unvollständig");
            var remaining = new HashMap<>(models.parts(art));
            var fitted = new EnumMap<Gear.Type, List<Geometry>>(Gear.Type.class);
            for (var type : TYPES) {
                var list = new ArrayList<Geometry>();
                var materials = mapping.path(type.key());
                if (!materials.isArray() || materials.isEmpty()) throw new IOException("Kleidungszuordnung fehlt");
                for (var material : materials) {
                    var geometry = remaining.remove(material.asText());
                    if (geometry == null || !geometry.getMesh().isAnimated()) throw new IOException("Kleidungsmesh unvollständig");
                    list.add(geometry);
                }
                fitted.put(type, List.copyOf(list));
            }
            if (!remaining.isEmpty()) throw new IOException("Nicht zugeordnete Kleidungsbereiche");
            return new Wearables(Map.copyOf(fitted));
        } catch (IOException | RuntimeException error) {
            System.err.println("Zusätzliche Kleidung nicht verfügbar: " + error.getMessage());
            return new Wearables(Map.of());
        }
    }

    /** Attach individually writable meshes prepared for the skinning mode already in use.
     * @param type worn item with a compatible mesh
     * @param skin the actor's permanent humanoid skinning control
     * @return geometry belonging to this actor only
     */
    List<Geometry> bind(Gear.Type type, SkinningControl skin) {
        var root = (Node) skin.getSpatial();
        return pieces.get(type).stream().map(part -> {
            var geometry = part.clone(true);
            var mesh = part.getMesh().deepClone();
            mesh.prepareForAnim(!skin.isHardwareSkinningUsed());
            geometry.setMesh(mesh);
            root.attachChild(geometry);
            return geometry;
        }).toList();
    }
}
