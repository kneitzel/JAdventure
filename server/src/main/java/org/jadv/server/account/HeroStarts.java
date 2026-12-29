package org.jadv.server.account;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.content.release.WorldReleases;
import org.jadv.server.port.Transactions;

/** Durable first-entry entitlement, independent of changing checkpoints and travel receipts. */
public record HeroStarts(Transactions database) {
    /**
     * @param level stable public authored level key
     * @param point exact horizontal arrival in metres
     * @param facing optional heading in degrees
     */
    public record Start(String level, Point point, Double facing) {}

    /**
     * @param hero verified character
     * @return the original authored start, or null in a legacy world
     * @throws IllegalStateException when the durable read cannot be confirmed
     */
    public Start load(UUID hero) {
        try {
            return database.transaction(connection -> {
                try (var sql=connection.prepareStatement("""
                        SELECT level_id,x,y,facing FROM game_world.hero_start WHERE hero_id=?
                        """)) {
                    sql.setObject(1,hero);
                    try (var row=sql.executeQuery()) {
                        if (!row.next()) return null;
                        var point=new Point(row.getDouble("x"),row.getDouble("y"));
                        double heading=row.getDouble("facing");
                        Double facing=row.wasNull() ? null : heading;
                        return new Start(row.getString("level_id"),point,facing);
                    }
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Ursprünglicher Startpunkt nicht lesbar.",failure);
        }
    }

    /**
     * @param hero verified character with a checkpoint outside its birth level
     * @return the one previous authored route retained at migration, or null
     * @throws IllegalStateException when the durable read cannot be confirmed
     */
    public String previousLevel(UUID hero) {
        try {
            return database.transaction(connection -> {
                try (var sql=connection.prepareStatement("""
                        SELECT previous_level_id FROM game_world.hero_start WHERE hero_id=?
                        """)) {
                    sql.setObject(1,hero);
                    try (var row=sql.executeQuery()) {
                        return row.next() ? row.getString(1) : null;
                    }
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Früheres Startgebiet nicht lesbar.",failure);
        }
    }

    /**
     * Shares the lock order of world release confirmation. Obtain this before locking the account.
     * @param connection character write transaction
     * @param startup projection used for the selected start
     * @throws SQLException if the realm or its active edition changed
     */
    static void lockAndCheck(Connection connection,AuthoredStartup startup) throws SQLException {
        WorldReleases.lockRealm(connection);
        try (var sql=connection.createStatement(); var row=sql.executeQuery("""
                SELECT edition.fingerprint
                FROM game_world.world_content_head AS head
                JOIN game_world.world_content_edition AS edition
                  ON edition.world_id=head.world_id AND edition.revision=head.revision
                WHERE head.id=1
                """)) {
            if (!row.next() || !row.getString(1).equals(startup.fingerprint())) {
                throw new SQLException("Die aktive Weltfassung hat sich geändert.",WorldContentStore.CONFLICT);
            }
        }
    }

    /**
     * @param connection the same transaction that creates the owner’s character and career
     * @param hero newly inserted hero
     * @param startup verified current projection, under the realm lock
     * @param race server race identifier
     * @param vocation validated permanent class
     * @throws SQLException on an unconfirmed entitlement write
     */
    static void assign(Connection connection,UUID hero,AuthoredStartup startup,String race,String vocation)
            throws SQLException {
        var level=startup.start(race,vocation);
        if (level==null) throw new IllegalArgumentException("Für diese Rasse ist kein Start verfügbar.");
        try (var sql=connection.prepareStatement("""
                INSERT INTO game_world.hero_start (level_id,x,y,facing,fingerprint,hero_id) VALUES (?,?,?,?,?,?)
                """)) {
            fields(sql,level,startup.fingerprint());
            sql.setObject(6,hero);
            sql.executeUpdate();
        }
    }

    /**
     * Captures the active defaults used by figures from before durable assignment, including those never entered.
     * A checkpoint in an earlier authored default retains its route even without a recorded journey.
     * @param connection transaction kept open until the migration is done
     * @param startup pre-activation authored edition
     * @throws SQLException if the prior edition or writes cannot be confirmed
     */
    public static void backfill(Connection connection,AuthoredStartup startup) throws SQLException {
        lockAndCheck(connection,startup);
        try (var sql=connection.prepareStatement("""
                INSERT INTO game_world.hero_start (level_id,x,y,facing,fingerprint,hero_id,previous_level_id)
                SELECT ?,?,?,?,?,hero.id,checkpoint.level_id FROM game_world.hero AS hero
                LEFT JOIN game_world.location AS checkpoint
                  ON checkpoint.hero_id=hero.id AND checkpoint.level_id LIKE 'authored-%'
                WHERE hero.race_id=? AND NOT EXISTS (
                    SELECT 1 FROM game_world.hero_start AS assigned WHERE assigned.hero_id=hero.id)
                """)) {
            for (String race:List.of("human","orc")) {
                fields(sql,startup.start(race),startup.fingerprint());
                sql.setString(6,race);
                sql.executeUpdate();
            }
        }
    }

    /**
     * @param sql insertion statement with start values first
     * @param level runtime level with its resolved position
     * @param fingerprint active edition that granted the start
     * @throws SQLException when a value cannot be bound
     */
    private static void fields(PreparedStatement sql,AuthoredStartup.Level level,String fingerprint)
            throws SQLException {
        sql.setString(1,level.key());
        sql.setDouble(2,level.start().x());
        sql.setDouble(3,level.start().y());
        if (level.facing()==null) sql.setNull(4,Types.DOUBLE);
        else sql.setDouble(4,level.facing());
        sql.setString(5,fingerprint);
    }
}
