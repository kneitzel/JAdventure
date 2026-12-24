package org.jadv.server;

import de.jadventure.world.Party.Location;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.Point;

/** Durable account-world positions, independent of local profile saves. */
final class Positions {
    /** Selected database. */
    private final Database database;

    /** @param database store shared by all characters */
    Positions(Database database) { this.database=database; }

    /**
     * @param id verified character
     * @return saved position or null for a new character
     */
    Location load(UUID id) {
        try {
            return database.transaction(connection -> {
                try (var sql = connection.prepareStatement("SELECT level_id,x,y FROM game_world.location WHERE hero_id=?")) {
                    sql.setObject(1,id);
                    try (var row=sql.executeQuery()) {
                        return row.next() ? new Location(row.getString(1),new Point(row.getDouble(2),row.getDouble(3))) : null;
                    }
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Position nicht lesbar.",failure);
        }
    }

    /**
     * @param hero verified character
     * @param level active instance key
     * @return previously observed pages only
     */
    Map<Integer,String> memory(UUID hero,String level) {
        try {
            return database.transaction(connection -> {
                var result=new java.util.HashMap<Integer,String>();
                try (var sql=connection.prepareStatement(
                        "SELECT page_id,cells FROM game_world.knowledge WHERE hero_id=? AND level_id=?")) {
                    sql.setObject(1,hero);
                    sql.setString(2,level);
                    try (var rows=sql.executeQuery()) {
                        while (rows.next()) result.put(rows.getInt(1),rows.getString(2));
                    }
                }
                return result;
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Erkundung nicht lesbar.",failure);
        }
    }

    /** @param locations snapshot under the single session lock */
    void save(Map<UUID,Location> locations) { save(locations,Map.of()); }

    /**
     * @param locations group of players at a checkpoint
     * @param terrain only changed pages for the same characters
     */
    void save(Map<UUID,Location> locations,Map<UUID,Map<Integer,String>> terrain) {
        save(locations,terrain,Map.of());
    }

    /** @param locations verified positions
     * @param terrain changed exploration pages
     * @param skills resource snapshots from the same world step */
    void save(Map<UUID,Location> locations,Map<UUID,Map<Integer,String>> terrain,
              Map<UUID,de.jadventure.world.Abilities.State> skills) {
        if (locations.isEmpty()) return;
        try {
            database.transaction(connection -> {
                for (var entry:skills.entrySet()) Skills.write(connection,entry.getKey(),entry.getValue());
                try (var remove = connection.prepareStatement("DELETE FROM game_world.location WHERE hero_id=?");
                     var add = connection.prepareStatement("INSERT INTO game_world.location(hero_id,level_id,x,y) VALUES(?,?,?,?)")) {
                    for (var entry : locations.entrySet()) {
                        var loc = entry.getValue();
                        remove.setObject(1,entry.getKey());
                        remove.addBatch();
                        add.setObject(1,entry.getKey());
                        add.setString(2,loc.level());
                        add.setDouble(3,loc.point().x());
                        add.setDouble(4,loc.point().y());
                        add.addBatch();
                    }
                    remove.executeBatch();
                    add.executeBatch();
                }
                try (var remove=connection.prepareStatement(
                        "DELETE FROM game_world.knowledge WHERE hero_id=? AND level_id=? AND page_id=?");
                     var add=connection.prepareStatement(
                        "INSERT INTO game_world.knowledge(hero_id,level_id,page_id,cells) VALUES(?,?,?,?)")) {
                    for (var entry:terrain.entrySet()) {
                        var id=entry.getKey();
                        for (var page:entry.getValue().entrySet()) {
                            for (var sql:java.util.List.of(remove,add)) {
                                sql.setObject(1,id);
                                sql.setString(2,locations.get(id).level());
                                sql.setInt(3,page.getKey());
                            }
                            add.setString(4,page.getValue());
                            remove.addBatch();
                            add.addBatch();
                        }
                    }
                    remove.executeBatch();
                    add.executeBatch();
                    return null;
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Position nicht gespeichert.",failure);
        }
    }
}
