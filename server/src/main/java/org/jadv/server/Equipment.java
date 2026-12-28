package org.jadv.server;

import de.jadventure.world.Gear;
import de.jadventure.world.ItemStock;
import de.jadventure.world.Packing;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Character-owned equipment presets retain UUIDs even if an item is later lost. */
final class Equipment {
    /** Locations refer to the current piece. Presets survive temporary absence. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.item_place (
              id UUID PRIMARY KEY REFERENCES game_world.item_location(id) ON DELETE CASCADE,
              place_key VARCHAR(64) NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.gear_set (
              hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE,
              title VARCHAR(64) NOT NULL, layout_json TEXT NOT NULL, PRIMARY KEY(hero_id,title))
            """);

    /** @param choices exact pieces and desired positions */
    record Preset(List<Gear.Selection> choices) {
        /** Bound work and reject duplicate pieces. */
        Preset {
            choices=List.copyOf(choices);
            if (choices.isEmpty() || choices.size()>Gear.HUMAN.size()
                    || choices.stream().map(Gear.Selection::id).distinct().count()!=choices.size())
                throw new IllegalArgumentException("Unzulässiger Satz");
        }
    }

    /** Caller owns the transaction. */
    private Equipment() {}

    /** @param connection current transaction
     * @param hero verified owner
     * @param title local name
     * @param preset exact gear
     * @param stock current inventory
     * @throws SQLException on write conflict */
    static void save(Connection connection,UUID hero,String title,Preset preset,ItemStock stock) throws SQLException {
        if (title==null || title.isBlank() || title.length()>64) throw new IllegalArgumentException("Name fehlt");
        Gear.equip(stock,hero.toString(),preset.choices,Packing.DEFAULT,Map.of(),false);
        try (var remove=connection.prepareStatement("DELETE FROM game_world.gear_set WHERE hero_id=? AND title=?");
             var add=connection.prepareStatement("INSERT INTO game_world.gear_set VALUES(?,?,?)")) {
            remove.setObject(1,hero);
            remove.setString(2,title);
            remove.executeUpdate();
            add.setObject(1,hero);
            add.setString(2,title);
            add.setString(3,CatalogStore.encode(preset));
            add.executeUpdate();
        }
    }

    /** @param connection current transaction
     * @param hero verified owner
     * @param title personal name
     * @return the preset for fresh evaluation
     * @throws IllegalArgumentException if the named set has not been saved
     * @throws SQLException on storage failure */
    static Preset load(Connection connection,UUID hero,String title) throws SQLException {
        var preset=find(connection,hero,title);
        if (preset==null) throw new IllegalArgumentException("Unbekannter Satz");
        return preset;
    }

    /** @param connection current transaction
     * @param hero verified owner
     * @param title personal name
     * @return the named preset or null when the character has not saved this set
     * @throws SQLException on storage failure */
    static Preset find(Connection connection,UUID hero,String title) throws SQLException {
        try (var query=connection.prepareStatement("SELECT layout_json FROM game_world.gear_set WHERE hero_id=? AND title=?")) {
            query.setObject(1,hero);
            query.setString(2,title);
            try (var rows=query.executeQuery()) {
                if (!rows.next()) return null;
                return CatalogStore.decode(rows.getString(1),Preset.class);
            }
        }
    }
}
