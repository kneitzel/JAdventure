package org.jadv.server.travel;

import de.jadventure.world.simulation.facade.Party.Location;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.UUID;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.port.Transactions;

/** Records the exact heading and optional target-selection grace of a voluntary authored crossing. */
public record OwnEntries(Transactions database) {
    /** @param facing named destination heading, if present
     * @param waitMillis maximum wait for the first usable view
     * @param durationMillis granted protection time or zero during cooldown */
    public record Arrival(Double facing,long waitMillis,long durationMillis) {}

    /** @param connection current journey transaction
     * @param hero verified traveller whose previous landing no longer controls the location
     * @throws SQLException on unavailable storage */
    static void clearHead(Connection connection,UUID hero) throws SQLException {
        try (var sql=connection.prepareStatement("DELETE FROM game_world.own_entry_head WHERE hero_id=?")) {
            sql.setObject(1,hero);
            sql.executeUpdate();
        }
    }

    /** Reserve grace under the same character lock as the location and receipt.
     * @param connection current journey transaction
     * @param hero verified traveller
     * @param request confirmed journey key
     * @param now transaction instant
     * @param facing explicit heading of the destination
     * @param policy destination timing
     * @return the stored result of the policy decision
     * @throws SQLException on unavailable storage */
    static Arrival record(Connection connection,UUID hero,UUID request,long now,Double facing,
                          AuthoredStartup.Quiet policy) throws SQLException {
        Long last=null;
        try (var prior=connection.prepareStatement("""
                SELECT MAX(j.at_ms)
                FROM game_world.own_entry e
                JOIN game_world.journey j ON j.hero_id=e.hero_id AND j.request_id=e.request_id
                WHERE e.hero_id=? AND e.duration_ms>0
                """)) {
            prior.setObject(1,hero);
            try (var row=prior.executeQuery()) {
                if (row.next()) last=row.getObject(1,Long.class);
            }
        }
        boolean eligible=last==null || now-last>=policy.cooldownMillis();
        long wait=eligible?policy.waitMillis():0;
        long duration=eligible?policy.durationMillis():0;
        try (var insert=connection.prepareStatement("""
                INSERT INTO game_world.own_entry(hero_id,request_id,facing,wait_ms,duration_ms) VALUES(?,?,?,?,?)
                """)) {
            insert.setObject(1,hero);
            insert.setObject(2,request);
            if (facing==null) insert.setNull(3,Types.DOUBLE);
            else insert.setDouble(3,facing);
            insert.setLong(4,wait);
            insert.setLong(5,duration);
            insert.executeUpdate();
        }
        try (var head=connection.prepareStatement(
                "INSERT INTO game_world.own_entry_head(hero_id,request_id) VALUES(?,?)")) {
            head.setObject(1,hero);
            head.setObject(2,request);
            head.executeUpdate();
        }
        return new Arrival(facing,wait,duration);
    }

    /** @param hero verified visitor
     * @param saved current durable position
     * @return heading of the most recent crossing when the visitor is still at its exact landing */
    public Double heading(UUID hero,Location saved) {
        try {
            return database.transaction(connection -> {
                try (var trip=connection.prepareStatement("""
                        SELECT j.target_level,j.x,j.y,e.facing
                        FROM game_world.own_entry_head h
                        JOIN game_world.journey j ON j.hero_id=h.hero_id AND j.request_id=h.request_id
                        JOIN game_world.own_entry e ON e.hero_id=h.hero_id AND e.request_id=h.request_id
                        WHERE h.hero_id=?
                        """)) {
                    trip.setObject(1,hero);
                    try (var row=trip.executeQuery()) {
                        if (!row.next() || !saved.level().equals(row.getString(1))
                                || saved.point().x()!=row.getDouble(2) || saved.point().y()!=row.getDouble(3)) return null;
                        return row.getObject(4,Double.class);
                    }
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Letzte Ankunft nicht lesbar.",failure);
        }
    }
}
