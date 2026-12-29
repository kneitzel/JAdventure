package de.jadventure.world.level.model;

import com.fasterxml.jackson.core.type.TypeReference;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.terrain.DoorTerrain;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.MapData;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;

/**
 * Resolved, versioned play rules over a reusable map.
 * @param id stable level key
 * @param title public display name
 * @param mapId reusable terrain key
 * @param map geometry without level objects
 * @param starts initial actor positions
 * @param spawns initial offers and refill policy
 * @param personalSites individually released quest sites
 * @param doors explicit doors by stable edge key
 * @param milestones authored stage definitions
 * @param milestoneAliases explicit renames from the preceding edition
 * @param objects fixed objects keyed by placement name
 */
public record LevelDefinition(String id, String title, String mapId, MapData map, Map<String,Point> starts,
                              Map<String,ItemSpawn> spawns, Map<String,PlacedObject> objects,
                              @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                              Map<String,PersonalSite> personalSites,
                              @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                              Map<String,DoorRule> doors,
                              @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                              Map<String,Milestone> milestones,
                              @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                              Map<String,String> milestoneAliases) {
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
        personalSites = personalSites==null ? Map.of() : Map.copyOf(personalSites);
        doors = doors==null ? Map.of() : Map.copyOf(doors);
        milestones=milestones==null?Map.of():Map.copyOf(milestones);
        milestoneAliases=milestoneAliases==null?Map.of():Map.copyOf(milestoneAliases);
        for (String key:doors.keySet()) {
            if (map.edges().stream().noneMatch(edge->key.equals(edge.id()) && "door".equals(edge.piece())
                    && (edge.blocksMovement() || edge.blocksSight())))
                throw new IllegalArgumentException("Türregel ohne geschlossene Türkante: "+key);
        }
        if (!id.matches("[a-z0-9-]{1,48}") || !mapId.matches("[a-z0-9-]{1,48}")
                || title.isBlank() || title.length() > 48 || !starts.keySet().equals(Set.of("Robin","Mira","Drache"))
                || spawns.size()+personalSites.size() > ItemStock.MAX_GROUND || spawns.keySet().stream().anyMatch(String::isBlank)
                || objects.keySet().stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("Ungültiges Level");
        }
        var all = new ArrayList<>(map.obstacles());
        objects.values().forEach(obj -> all.add(obj.shape()));
        // Validate even objects that are neither visible nor solid.
        new MapData(map.width(), map.height(), all, map.rows(), map.edges());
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
        validateMilestones(milestones,milestoneAliases,terrain,objects,doors);
        personalSites.forEach((key, site) -> {
            if (!key.matches("[a-z0-9-]{1,48}") || !drops.canMove(site.position(),site.position()))
                throw new IllegalArgumentException("Ungültige persönliche Fundstelle: " + key);
        });
    }

    /** @param id stable level identifier
     * @param title public label
     * @param mapId authored terrain key
     * @param map base terrain
     * @param starts named actor positions
     * @param spawns ordinary physical offers
     * @param objects fixed objects */
    public LevelDefinition(String id, String title, String mapId, MapData map, Map<String,Point> starts,
                           Map<String,ItemSpawn> spawns, Map<String,PlacedObject> objects) {
        this(id,title,mapId,map,starts,spawns,objects,Map.of(),Map.of(),Map.of(),Map.of());
    }

    /** @param id stable level identifier
     * @param title public label
     * @param mapId authored terrain key
     * @param map base terrain
     * @param starts named actor positions
     * @param spawns ordinary physical offers
     * @param objects fixed objects
     * @param personalSites quest sites scoped to the visitor */
    public LevelDefinition(String id,String title,String mapId,MapData map,Map<String,Point> starts,
                           Map<String,ItemSpawn> spawns,Map<String,PlacedObject> objects,Map<String,PersonalSite> personalSites) {
        this(id,title,mapId,map,starts,spawns,objects,personalSites,Map.of(),Map.of(),Map.of());
    }

    /** @param id stable level identifier
     * @param title public label
     * @param mapId authored terrain key
     * @param map base terrain
     * @param starts named actor positions
     * @param spawns ordinary physical offers
     * @param objects fixed objects
     * @param personalSites individually released objectives
     * @param doors authored openings by edge key */
    public LevelDefinition(String id,String title,String mapId,MapData map,Map<String,Point> starts,
                           Map<String,ItemSpawn> spawns,Map<String,PlacedObject> objects,Map<String,PersonalSite> personalSites,
                           Map<String,DoorRule> doors) {
        this(id,title,mapId,map,starts,spawns,objects,personalSites,doors,Map.of(),Map.of());
    }

    /** @param goals authored milestones
     * @param aliases explicit names from prior versions
     * @param terrain resolved collision geometry
     * @param objects authored fixed placements
     * @param doorRules authored door scopes */
    private static void validateMilestones(Map<String,Milestone> goals,Map<String,String> aliases,MapData terrain,
                                           Map<String,PlacedObject> objects,Map<String,DoorRule> doorRules) {
        if (goals.size()>32 || aliases.size()>32 || goals.keySet().stream().anyMatch(key->!Milestone.key(key))
                || aliases.entrySet().stream().anyMatch(row->!Milestone.key(row.getKey())
                || goals.containsKey(row.getKey()) || !goals.containsKey(row.getValue()))
                || Set.copyOf(aliases.values()).size()!=aliases.size())
            throw new IllegalArgumentException("Ungültige Etappenzuordnung.");
        var doors=terrain.edges().stream().filter(DoorTerrain::door)
                .collect(java.util.stream.Collectors.toUnmodifiableMap(FieldEdge::id,java.util.function.Function.identity()));
        for (var entry:goals.entrySet()) {
            var goal=entry.getValue();
            boolean valid=switch (goal.trigger()) {
                case ARRIVE -> new Navigation(terrain,0,List.of()).canMove(goal.point(),goal.point());
                case USE -> {
                    var door=doors.get(goal.target());
                    var object=objects.get(goal.target());
                    boolean visible=object!=null && object.visible();
                    if (door!=null && visible)
                        throw new IllegalArgumentException("Mehrdeutige Bedienreferenz in Etappe "+entry.getKey());
                    yield visible || door!=null && (door.blocksMovement() || door.blocksSight());
                }
                case VICTORY -> "dragon".equals(goal.target());
            };
            if (!valid || !doors.keySet().containsAll(goal.opens())) throw new IllegalArgumentException("Ungültige Referenz in Etappe "+entry.getKey());
            for (String door:goal.opens()) {
                if (!doorRules.getOrDefault(door,DoorRule.DEFAULT).shared(true))
                    throw new IllegalArgumentException("Eine gemeinsame Etappe kann keine persönliche Tür öffnen: "+door);
            }
        }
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

    /** Check whether a standard visitor can stand on a proposed portal point.
     * @param terrain authoritative level geometry
     * @param point proposed arrival
     * @return true if the full player footprint fits
     */
    public static boolean permitsArrival(org.jadv.protocol.terrain.Terrain terrain, Point point) {
        return new Navigation(terrain, Game.PLAYER_RADIUS, List.of()).canMove(point, point);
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
        return new MapData(base.width(),base.height(),circles,base.rows(),base.edges());
    }
}
