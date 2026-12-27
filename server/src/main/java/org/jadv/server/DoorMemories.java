package org.jadv.server;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.DoorPositions;
import org.jadv.protocol.FieldEdge;

/** Fixed personal map annotations, stored under the same visit fence as explored ground. */
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
final class DoorMemories {
    /** One bounded position-only document per character and map or durable private instance. */
    static final List<String> SCHEMA = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.known_doors (
                hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE,
                level_id VARCHAR(48) NOT NULL, positions TEXT NOT NULL,
                PRIMARY KEY(hero_id,level_id))
            """);

    /**
     * @param connection verified store
     * @param actor confirmed character
     * @param namespace map key or durable private run namespace
     * @return remembered grid positions independently of any door states
     * @throws SQLException on unavailable or invalid persisted data
     */
    static List<FieldEdge.Segment> read(Connection connection,UUID actor,String namespace) throws SQLException {
        try (var sql=connection.prepareStatement("SELECT positions FROM game_world.known_doors WHERE hero_id=? AND level_id=?")) {
            sql.setObject(1,actor);
            sql.setString(2,namespace);
            try (var row=sql.executeQuery()) {
                if (!row.next()) return List.of();
                var positions = CatalogStore.decode(row.getString(1),FieldEdge.Segment[].class);
                return DoorPositions.checked(List.of(positions));
            }
        }
    }

    /**
     * @param connection transaction holding the character's current checkpoint fence
     * @param actor confirmed character
     * @param namespace map key or durable private run namespace
     * @param positions complete new state when changed, null without a change
     * @throws SQLException on incomplete replacement
     */
    static void write(Connection connection,UUID actor,String namespace,List<FieldEdge.Segment> positions) throws SQLException {
        if (positions==null) return;
        try (var remove=connection.prepareStatement("DELETE FROM game_world.known_doors WHERE hero_id=? AND level_id=?")) {
            remove.setObject(1,actor);
            remove.setString(2,namespace);
            remove.executeUpdate();
        }
        if (positions.isEmpty()) return;
        try (var add=connection.prepareStatement("INSERT INTO game_world.known_doors(hero_id,level_id,positions) VALUES(?,?,?)")) {
            add.setObject(1,actor);
            add.setString(2,namespace);
            add.setString(3,CatalogStore.encode(positions));
            add.executeUpdate();
        }
    }

    /** Remove personal annotations when their private run is retired.
     * @param connection transaction holding the realm barrier
     * @param namespace durable private run namespace
     * @throws SQLException on failed cleanup */
    static void retire(Connection connection,String namespace) throws SQLException {
        try (var sql=connection.prepareStatement("DELETE FROM game_world.known_doors WHERE level_id=?")) {
            sql.setString(1,namespace);
            sql.executeUpdate();
        }
    }
}
