package de.jadventure.world;

import org.jadv.protocol.Game;
import org.jadv.protocol.Point;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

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
 */
record LevelInstance(int schema, String content, UUID id, LevelDefinition level, long revision,
                     Map<String,Point> positions, ItemStock stock, Map<String,String> replies) {
    /** Reject invalid persistent or proposed state before publishing any part of it. */
    LevelInstance {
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
        var map = level.collisionMap();
        var players = new Navigation(map, Game.PLAYER_RADIUS, List.of());
        if (!positions.keySet().equals(Set.of("Robin","Mira"))
                || positions.values().stream().anyMatch(p -> !players.canMove(p,p))) {
            throw new IllegalArgumentException("Ungültige Figurenposition");
        }
        var ground = new Navigation(map, 0, List.of());
        for (var item : stock.pieces().values()) {
            if (item.owner() != null && !positions.containsKey(item.owner())) {
                throw new IllegalArgumentException("Unbekannter Besitzer");
            }
            if (item.position() != null && !ground.canMove(item.position(),item.position())) {
                throw new IllegalArgumentException("Gesperrter Fundort");
            }
        }
    }
}
