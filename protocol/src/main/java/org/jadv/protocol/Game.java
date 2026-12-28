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

    /** Additional account materials have no equipment slots. */
    public static final Map<String,ItemType> ACCOUNT_TYPES = accountTypes();

    /** @return combined types without changing the local scenario */
    private static Map<String,ItemType> accountTypes() {
        var items=new LinkedHashMap<>(ITEM_TYPES);
        Map.of("potion","Heiltrank","poison","Giftdosis","ore","Eisenerz","acorn","Eichel","letter","Brief des Bauern").forEach((id,label)->
                items.put(id,new ItemType(id,label,java.util.List.of(),"bag")));
        Map.of("pick","Spitzhacke","hammer","Schmiedehammer","hatchet","Holzfälleraxt","sickle","Sichel",
                "manual","Anleitung Kurzschwert","wood","Holz","crystal","Kristall","herb","Kraut").forEach((id,label)->
                items.put(id,new ItemType(id,label,java.util.List.of(),"bag")));
        items.put("arrow",new ItemType("arrow","Pfeil",java.util.List.of("ammo"),"bag"));
        Map.of("bag","Ledertasche","quiver","Köcher","pack","Leichter Rucksack","ring","Ring")
                .forEach((id,label)->items.put(id,new ItemType(id,label,java.util.List.of("accessory"),"bag")));
        Map.of("wand","Zauberstab","staff","Stab","dagger","Dolch","mace","Streitkolben","bow","Kurzbogen",
                "boots","Stiefel","bread","Brot","mana","Manatrank").forEach((id,label)->{
            var slots=switch (id) {
                case "boots" -> java.util.List.of("feet");
                case "bread","mana" -> java.util.List.<String>of();
                case "staff","bow" -> java.util.List.of("main","off");
                default -> java.util.List.of("main");
            };
            items.put(id,new ItemType(id,label,slots,slots.isEmpty()?"bag":id));
        });
        items.put("travel-coat",new ItemType("travel-coat","Reisemantel",java.util.List.of("back"),"travel-coat"));
        items.put("robe",new ItemType("robe","Robe",java.util.List.of("chest"),"robe"));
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
