package org.jadv.client.render.equipment;

import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import java.io.IOException;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import org.jadv.client.render.model.Artwork;
import org.jadv.client.render.model.Models;
import org.jadv.protocol.model.ItemGrade;

/** Optional original reliefs for the dagger and robe.
 * @param styles verified prototypes indexed by placement and stable base grade
 */
record GradeDetails(Map<Placement, Map<ItemGrade, Spatial>> styles) {
    /** The two item families, with an independent worn placement for the robe. */
    enum Placement {
        /** Ornament on the dagger hilt. */
        DAGGER,
        /** Ornament on the folded robe placed in the world. */
        ROBE_FOLDED,
        /** Ornament attached to the chest joint of the wearer. */
        ROBE_WORN
    }

    /** Keep available stages even if one optional mesh is absent from the model.
     * @param models game art cache
     * @return reviewed prototypes, possibly empty
     */
    static GradeDetails load(Models models) {
        try {
            var art = Artwork.GRADE_DETAILS;
            var mapping = art.mapping().path("placements");
            if (!(models.copy(art) instanceof Node root) || !mapping.isObject()) throw new IOException("Stufendetails fehlen");
            var styles = new EnumMap<Placement, Map<ItemGrade, Spatial>>(Placement.class);
            for (var place : Placement.values()) {
                var levels = new EnumMap<ItemGrade, Spatial>(ItemGrade.class);
                String key = place.name().toLowerCase(Locale.ROOT);
                for (var grade : ItemGrade.values()) {
                    String id = key + "_grade_" + grade.number();
                    if (!id.equals(mapping.path(key).path(Integer.toString(grade.number())).asText())) continue;
                    var shape = root.getChild(id);
                    if (shape != null) levels.put(grade, shape);
                }
                styles.put(place, Map.copyOf(levels));
            }
            return new GradeDetails(Map.copyOf(styles));
        } catch (IOException | RuntimeException error) {
            System.err.println("Stufendetails nicht verfügbar: " + error.getMessage());
            return new GradeDetails(Map.of());
        }
    }

    /** Construct a grade detail without recolouring or replacing the base article.
     * @param place intended model surface
     * @param grade confirmed grade, null when withheld
     * @return isolated ornament or null for a missing grade or model
     */
    Spatial copy(Placement place, ItemGrade grade) {
        if (grade == null) return null;
        var prototype = styles.getOrDefault(place, Map.of()).get(grade);
        return prototype == null ? null : prototype.clone(true);
    }
}
