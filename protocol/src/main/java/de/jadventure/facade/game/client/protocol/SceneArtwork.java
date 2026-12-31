package de.jadventure.facade.game.client.protocol;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Identify which decorative map placements the stock client can render.
 *
 * <p>An authored placement key selects one of the bundled floor textures, courtyard
 * models or scenery styles. Use {@link #contains(String)} when validating definitions
 * and {@link #floor(String)} or {@link #kit(String)} when choosing a renderer.
 * Authors and personal view producers share {@link #PLACEMENT_LIMIT}. These keys
 * select appearance and never convey terrain, object identity or action authority.</p>
 */
public final class SceneArtwork {
    /** Number of cosmetic placements allowed per authored map and personal frame. */
    public static final int PLACEMENT_LIMIT = 256;
    /** Original ground image keys. */
    private static final Set<String> FLOOR = Set.of("earth", "gravel", "paving", "rock", "mud", "shore", "flagstones", "planks");
    /** Original courtyard GLB basenames. */
    private static final Set<String> KIT = Set.of("straight-wall", "wall-corner", "passage", "doorframe", "door", "banner",
            "torch-holder", "niche");
    /** Existing V1 scenery styles. */
    private static final Set<String> SCENERY = Set.of("humanwell", "timberhouse", "orcfire", "orcpalisade", "orchut", "tree", "boulder");
    /** Stable alphabetical palette exposed to offline authoring tools. */
    private static final List<String> KEYS = Stream.of(FLOOR, KIT, SCENERY)
            .flatMap(Set::stream).sorted().toList();

    /** Catalogue only. */
    private SceneArtwork() { }

    /**
     * List the stock appearance choices supported by the regular client.
     * @return immutable catalogue keys in alphabetical order
     */
    public static List<String> keys() {
        return KEYS;
    }

    /**
     * Check whether the name resolves to an approved cosmetic placement.
     * @param key catalogue identifier
     * @return true for an original floor, structural piece or scenery style
     */
    public static boolean contains(String key) {
        return floor(key) || kit(key) || SCENERY.contains(key);
    }

    /**
     * Check which ground keys select a bundled floor image.
     * @param key known placement key
     * @return whether the key denotes a floor texture
     */
    public static boolean floor(String key) {
        return FLOOR.contains(key);
    }

    /**
     * Check which structure keys select a bundled GLB model.
     * @param key known placement key
     * @return whether the key denotes a courtyard model
     */
    public static boolean kit(String key) {
        return KIT.contains(key);
    }
}
