package de.jadventure.world.level.model;

import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.terrain.DoorTerrain;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;

/**
 * Durable checkpoint of one independently resumable run.
 * @param schema save format
 * @param content shared game content
 * @param id permanent instance identity
 * @param level fixed resolved definition, including server-only objects
 * @param revision last published revision
 * @param positions last known player locations, including disconnected players
 * @param stock pieces, ownership and timers in this run
 * @param replies completed requests scoped to this run
 * @param openDoors confirmed door keys by demo profile or the shared scope
 */
public record LevelInstance(int schema, String content, UUID id, LevelDefinition level, long revision,
                     Map<String,Point> positions, ItemStock stock, Map<String,String> replies,
                     @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                     Map<String,Set<String>> openDoors) {
    /** @param schema save format
     * @param content shared game content
     * @param id durable playthrough
     * @param level fixed authored definition
     * @param revision last published revision
     * @param positions saved profiles
     * @param stock physical pieces
     * @param replies replayable local replies */
    public LevelInstance(int schema,String content,UUID id,LevelDefinition level,long revision,Map<String,Point> positions,
                  ItemStock stock,Map<String,String> replies) {
        this(schema,content,id,level,revision,positions,stock,replies,Map.of());
    }
    /** Reject invalid persistent or proposed state before publishing any part of it. */
    public LevelInstance {
        Objects.requireNonNull(id);
        if (stock.spawns().size()+stock.pieces().values().stream()
                .filter(item->item.position()!=null && item.spawnId()==null).count()>ItemStock.MAX_GROUND)
            throw new IllegalArgumentException("Zu viele Bodenstücke");
        if (schema != 3 || !Game.CONTENT.equals(content) || revision < 0
                || !stock.spawns().equals(level.spawns())) {
            throw new IllegalArgumentException("Unpassende Version oder Fundstellen");
        }
        positions = Map.copyOf(positions);
        replies = Map.copyOf(replies);
        openDoors=doors(level,openDoors);
        var map = level.collisionMap();
        var shared=new DoorTerrain(map);
        openDoors.getOrDefault("*",Set.of()).forEach(shared::openDoor);
        if (!positions.keySet().equals(Set.of("Robin","Mira"))) {
            throw new IllegalArgumentException("Ungültige Figurenposition");
        }
        for (var entry:positions.entrySet()) {
            var view=new DoorTerrain(shared);
            openDoors.getOrDefault(entry.getKey(),Set.of()).forEach(view::openDoor);
            var player=new Navigation(view,Game.PLAYER_RADIUS,List.of());
            if (!player.canMove(entry.getValue(),entry.getValue())) throw new IllegalArgumentException("Ungültige Figurenposition");
        }
        var ground = new Navigation(shared, 0, List.of());
        for (var item : stock.pieces().values()) {
            if (item.owner() != null && !positions.containsKey(item.owner())) {
                throw new IllegalArgumentException("Unbekannter Besitzer");
            }
            if (item.position() != null && !ground.canMove(item.position(),item.position())) {
                throw new IllegalArgumentException("Gesperrter Fundort");
            }
        }
    }

    /** @param level fixed authored level
     * @param source optional persisted openings
     * @return validated immutable scopes */
    private static Map<String,Set<String>> doors(LevelDefinition level,Map<String,Set<String>> source) {
        if (source==null) return Map.of();
        var validated=new java.util.HashMap<String,Set<String>>();
        for (var scope:source.entrySet()) {
            if (!Set.of("*","Robin","Mira").contains(scope.getKey())) throw new IllegalArgumentException("Unbekannter Türzustand");
            for (String id:scope.getValue()) {
                var rule=level.doors().getOrDefault(id,DoorRule.DEFAULT);
                if (level.map().edges().stream().noneMatch(edge->edge.id().equals(id) && DoorTerrain.door(edge))
                        || rule.shared(false)!=scope.getKey().equals("*")) throw new IllegalArgumentException("Ungültiger Türzustand");
            }
            validated.put(scope.getKey(),Set.copyOf(scope.getValue()));
        }
        return Map.copyOf(validated);
    }

}
