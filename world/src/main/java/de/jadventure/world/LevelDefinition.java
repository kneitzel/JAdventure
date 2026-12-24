package de.jadventure.world;

import com.fasterxml.jackson.core.type.TypeReference;
import org.jadv.protocol.Game;
import org.jadv.protocol.MapData;
import org.jadv.protocol.Obstacle;
import org.jadv.protocol.Point;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resolved, versioned play rules over a reusable map.
 * @param id stable level key
 * @param title public display name
 * @param mapId reusable terrain key
 * @param map geometry without level objects
 * @param starts initial actor positions
 * @param spawns initial offers and refill policy
 * @param objects fixed objects keyed by placement name
 */
public record LevelDefinition(String id, String title, String mapId, MapData map, Map<String,Point> starts,
                              Map<String,ItemSpawn> spawns, Map<String,PlacedObject> objects) {
    /** Physical and visual attributes are independent. These objects cannot be collected.
     * @param shape circular footprint and optional visual representation
     * @param visible include in public scenery
     * @param blocksMovement include in server collision checks
     */
    public record PlacedObject(Obstacle shape, boolean visible, boolean blocksMovement) {}

    /** Validate all placements against the actual level before touching a save. */
    public LevelDefinition {
        starts = Map.copyOf(starts);
        spawns = Map.copyOf(spawns);
        objects = Map.copyOf(objects);
        if (!id.matches("[a-z0-9-]{1,48}") || !mapId.matches("[a-z0-9-]{1,48}")
                || title.isBlank() || title.length() > 48 || !starts.keySet().equals(Set.of("Robin","Mira","Drache"))
                || spawns.size() > ItemStock.MAX_GROUND || spawns.keySet().stream().anyMatch(String::isBlank)
                || objects.keySet().stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Ungültiges Level");
        }
        var all = new ArrayList<>(map.obstacles());
        objects.values().forEach(obj -> all.add(obj.shape()));
        // Validate even objects that are neither visible nor solid.
        new MapData(map.width(), map.height(), all, map.rows());
        var terrain = project(map, objects, false);
        var occupied = new ArrayList<Obstacle>();
        starts.forEach((name, point) -> {
            double radius = name.equals("Drache") ? Game.DRAGON_RADIUS : Game.PLAYER_RADIUS;
            if (!new Navigation(terrain, radius, occupied).canMove(point, point)) {
                throw new IllegalArgumentException("Gesperrter Start: " + name);
            }
            occupied.add(new Obstacle("actor",point.x(),point.y(),radius));
        });
        var drops = new Navigation(terrain, 0, List.of());
        spawns.forEach((key, site) -> {
            if (!drops.canMove(site.position(), site.position())) {
                throw new IllegalArgumentException("Gesperrte Fundstelle: " + key);
            }
        });
    }

    /** Resolves the original meadow, including custom legacy offers.
     * @param sites default or user-defined spawns
     * @return default level definition
     */
    public static LevelDefinition meadow(Map<String,ItemSpawn> sites) {
        try (var in = LevelDefinition.class.getResourceAsStream("/meadow-starts.json")) {
            Map<String,Point> starts = Game.JSON.readValue(in, new TypeReference<>() {});
            return new LevelDefinition("drachenwiese","Drachenwiese","meadow",Game.meadow(),starts,sites,Map.of());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Geometry used for all server motion, interaction and save validation.
     * @return base terrain plus blocking level objects
     */
    public MapData collisionMap() {
        return project(map, objects, false);
    }

    /** Geometry permitted to cross the network.
     * @return base terrain plus visible level objects
     */
    public MapData publicMap() {
        return project(map, objects, true);
    }

    /** Builds a separate immutable view without mutating the shared terrain.
     * @param base assembled map
     * @param objects placed objects
     * @param visual true for client scenery, false for server collisions
     * @return selected circles on the same raster
     */
    private static MapData project(MapData base, Map<String,PlacedObject> objects, boolean visual) {
        if (objects.isEmpty()) return base;
        var circles = new ArrayList<>(base.obstacles());
        objects.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue)
                .filter(o -> visual ? o.visible() : o.blocksMovement())
                .map(PlacedObject::shape).forEach(circles::add);
        return new MapData(base.width(),base.height(),circles,base.rows());
    }
}
