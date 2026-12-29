package org.jadv.protocol.message;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.jadv.protocol.model.ItemType;
import org.jadv.protocol.model.WorkshopCatalog;
import org.jadv.protocol.terrain.MapData;

/** Trusted game data shared by the renderer and simulation. */
public final class Game {
    /** Stationary smith outside the character name alphabet. */
    public static final String SMITH = "Dorfschmied · NPC";
    /** NPC label outside the permitted character name alphabet. */
    public static final String ACCOUNT_DRAGON = "Drache · NPC";
    /** Farmer label cannot collide with a legal character name. */
    public static final String FARMER = "Bauer · NPC";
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
    /** @return original terrain from server resources for local profiles and save upgrades */
    public static MapData meadow() { return read("/meadow.json",MapData.class); }
    /** Item rules keyed by type ID. */
    public static final Map<String,ItemType> ITEM_TYPES = catalog();

    /** @param size optical size in millimetres
     * @param factor visibility percentage */
    public record Optics(int size,int factor) {
        /** Validate before constructing a sight target. */
        public Optics {
            if (size<1 || size>100000 || factor<1 || factor>1000) throw new IllegalArgumentException("Sichtbarkeit");
        }
    }

    /** @param id stable storage identifier
     * @param max maximum stack size
     * @param grams unit weight
     * @param type extra equipment definition, absent for shared local types
     * @param optics optional loose item dimensions */
    public record AccountItem(String id,int max,int grams,ItemType type,Optics optics) {
        /** Validate references without changing local scenarios. */
        public AccountItem {
            if (id.isBlank() || max<1 || grams<1 || type!=null && (!id.equals(type.id()) || type.name().isBlank()
                    || type.modelId().isBlank())) throw new IllegalArgumentException(id);
        }
    }

    /** Account-only physical policies, including local equipment. */
    public static final Map<String,AccountItem> ACCOUNT_ITEMS=accountItems();
    /** Visible account equipment definitions. */
    public static final Map<String,ItemType> ACCOUNT_TYPES=accountTypes();
    /** Shared original workshop choices. */
    public static final WorkshopCatalog WORKSHOP=read("/workshop.json",WorkshopCatalog.class).validate(ACCOUNT_TYPES);

    /** @return exactly one physical policy per type */
    private static Map<String,AccountItem> accountItems() {
        var result=new LinkedHashMap<String,AccountItem>();
        for (var item:read("/account-items.json",AccountItem[].class)) {
            if (result.put(item.id,item)!=null || (item.type==null)!=ITEM_TYPES.containsKey(item.id))
                throw new IllegalStateException(item.id);
        }
        if (!result.keySet().containsAll(ITEM_TYPES.keySet())) throw new IllegalStateException("Fehlende Gegenstände");
        return Collections.unmodifiableMap(result);
    }

    /** @return combined types without changing the local scenario */
    private static Map<String,ItemType> accountTypes() {
        var items=new LinkedHashMap<>(ITEM_TYPES);
        for (var item:ACCOUNT_ITEMS.values()) if (item.type!=null) items.put(item.id,item.type);
        return Collections.unmodifiableMap(items);
    }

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
