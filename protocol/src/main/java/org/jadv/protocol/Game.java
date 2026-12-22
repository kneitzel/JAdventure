package org.jadv.protocol;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/** Trusted game data shared by the renderer and simulation. */
public final class Game {
    /** Wire format revision. */
    public static final int VERSION = 3;
    /** Layout revision. */
    public static final String CONTENT = "jadventure-3";
    /** Collision footprint of a human. */
    public static final double PLAYER_RADIUS = .43;
    /** Collision footprint of the hatchling, even during flight. */
    public static final double DRAGON_RADIUS = .76;
    /** Maximum allowed distance to an item. */
    public static final double REACH = 1.6;
    /** JSON mapper with no polymorphic deserialization. */
    public static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    /** Original terrain retained for the default level and save upgrades. */
    public static final MapData MEADOW = read("/meadow.json", MapData.class);
    /** Item rules keyed by type ID. */
    public static final Map<String,ItemType> ITEM_TYPES = catalog();

    /** Loads the definitions independently of world placements.
     * @return immutable catalog in display order
     */
    private static Map<String,ItemType> catalog() {
        var result = new LinkedHashMap<String,ItemType>();
        for (String id : read("/types.json", String[].class)) {
            var item = read("/items/" + id + ".json", ItemType.class);
            if (!id.equals(item.id())) throw new IllegalStateException(id);
            if (result.put(id,item) != null) throw new IllegalStateException("Duplicate type: " + id);
        }
        return Collections.unmodifiableMap(result);
    }

    /** Reads one bundled resource.
     * @param name absolute path
     * @param type expected type
     * @param <T> content type
     * @return parsed resource
     */
    private static <T> T read(String name, Class<T> type) {
        try (var in = Objects.requireNonNull(Game.class.getResourceAsStream(name),name)) {
            return JSON.readValue(in,type);
        } catch (IOException e) {
            throw new IllegalStateException(name,e);
        }
    }

    /** Prevents construction. */
    private Game() {}
}
