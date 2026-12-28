package org.jadv.server;

import de.jadventure.world.Party.Location;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.Point;

/** Durable admissions independent of a particular loaded simulation or map revision. */
final class PrivateRuns {
    /** Installed after authored map releases. The durable run ID also namespaces transient simulations. */
    static final List<String> SCHEMA=List.of("""
            ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS run_capacity INTEGER DEFAULT 0 NOT NULL
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.private_run (
                id UUID PRIMARY KEY, map_key VARCHAR(48) NOT NULL, group_id UUID,
                capacity INTEGER NOT NULL CHECK(capacity>0), opened_ms BIGINT NOT NULL,
                UNIQUE (map_key,group_id), UNIQUE (id,map_key))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.private_binding (
                hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
                map_key VARCHAR(48) NOT NULL, run_id UUID NOT NULL,
                source_level VARCHAR(48) NOT NULL, source_x DOUBLE PRECISION NOT NULL,
                source_y DOUBLE PRECISION NOT NULL, source_run UUID,
                visit UUID, seat_until BIGINT, seen_ms BIGINT NOT NULL,
                PRIMARY KEY (hero_id,map_key),
                FOREIGN KEY (run_id,map_key) REFERENCES game_world.private_run(id,map_key) ON DELETE CASCADE,
                CHECK ((visit IS NULL AND seat_until IS NULL) OR (visit IS NOT NULL AND seat_until IS NOT NULL)))
            ""","""
            CREATE INDEX IF NOT EXISTS private_run_seats ON game_world.private_binding(run_id,seat_until)
            """);

    /** Current transport reservation interval. The same constant controls the regular session. */
    static final long RECONNECT=30_000L;

    /** @param id stable run key
     * @param map stable authored map key
     * @param group original group UUID, null for a solo run
     * @param capacity fixed simultaneous seats
     * @param opened confirmed UTC construction time */
    record Run(UUID id,String map,UUID group,int capacity,long opened) {}

    /** @param run current bound run
     * @param entry exact last successfully confirmed origin
     * @param sourceRun optional private origin
     * @param visit latest occupying visit, null when outside
     * @param seatUntil UTC reservation expiry or Long.MAX_VALUE while connected */
    record Binding(Run run,Location entry,UUID sourceRun,UUID visit,Long seatUntil) {}

    /** @param run candidate run to initialize for landing
     * @param group current membership on the admitting server
     * @param fresh candidate has no durable allocation yet */
    record Plan(Run run,UUID group,boolean fresh) {}

    /** Another confirmed admission selected the same party's run while this landing was prepared. */
    static final class Changed extends IllegalStateException {
        /** Ask the travel coordinator to discard its tentative landing and select again. */
        Changed() { super("Durchlauf wurde gleichzeitig gewählt."); }
    }

    /** Source of durable admissions. */
    private final Database database;
    /** Next scheduled real-time check on the owning coordinator. */
    private long nextSweep;
    /** Pending returns from the latest completed sweep, owned by the session coordinator. */
    private java.util.Map<UUID,RunLifetime.Return> returns=new java.util.HashMap<>();

    /** @param database authoritative account-world store */
    PrivateRuns(Database database) { this.database=database; }

    /** Authoring, binding, admission and later run transitions share the existing realm barrier.
     * @param connection current transaction
     * @throws SQLException if the realm lock cannot be established */
    static void lock(Connection connection) throws SQLException {
        try (var sql=connection.createStatement();
             var rows=sql.executeQuery("SELECT id FROM game_world.realm WHERE id=1 FOR UPDATE")) {
            if (!rows.next()) throw new SQLException("Weltkennung fehlt");
        }
    }

    /** @param hero verified visitor
     * @param map one stable authored map
     * @return durable binding or null */
    Binding bound(UUID hero,String map) {
        try { return database.transaction(c->bound(c,hero,map)); }
        catch (SQLException failure) { throw new IllegalStateException("Instanzbindung nicht bestätigt.",failure); }
    }

    /** @param c current transaction
     * @param hero verified visitor
     * @param map stable map key
     * @return durable binding or null
     * @throws SQLException on failed lookup */
    private static Binding bound(Connection c,UUID hero,String map) throws SQLException {
        try (var sql=c.prepareStatement("""
                SELECT r.id,r.map_key,r.group_id,r.capacity,r.opened_ms,
                       b.source_level,b.source_x,b.source_y,b.source_run,b.visit,b.seat_until
                FROM game_world.private_binding b JOIN game_world.private_run r ON b.run_id=r.id
                WHERE b.hero_id=? AND b.map_key=?
                """)) {
            sql.setObject(1,hero);
            sql.setString(2,map);
            try (var rows=sql.executeQuery()) {
                return !rows.next()?null:new Binding(run(rows),
                        new Location(rows.getString(6),new Point(rows.getDouble(7),rows.getDouble(8))),
                        rows.getObject(9,UUID.class),rows.getObject(10,UUID.class),rows.getObject(11,Long.class));
            }
        }
    }

    /** @param c current authoritative transaction
     * @param run durable identity
     * @return whether the run still accepts persisted instance data
     * @throws SQLException on lookup failure */
    static boolean exists(Connection c,UUID run) throws SQLException {
        try (var sql=c.prepareStatement("SELECT id FROM game_world.private_run WHERE id=?")) {
            sql.setObject(1,run);
            try (var rows=sql.executeQuery()) { return rows.next(); }
        }
    }

    /** @param rows positioned run projection
     * @return durable instance identity
     * @throws SQLException if the row is unavailable */
    private static Run run(ResultSet rows) throws SQLException {
        return new Run(rows.getObject(1,UUID.class),rows.getString(2),rows.getObject(3,UUID.class),
                rows.getInt(4),rows.getLong(5));
    }

    /** @param c current transaction
     * @param hero prospective visitor
     * @param map stable map key
     * @param group current authenticated group
     * @return existing personal or current group run, if present
     * @throws SQLException on failed lookup */
    private static Run assigned(Connection c,UUID hero,String map,UUID group) throws SQLException {
        var binding=bound(c,hero,map);
        if (binding!=null) return binding.run();
        if (group==null) return null;
        try (var sql=c.prepareStatement("""
                SELECT id,map_key,group_id,capacity,opened_ms FROM game_world.private_run WHERE map_key=? AND group_id=?
                """)) {
            sql.setString(1,map);
            sql.setObject(2,group);
            try (var rows=sql.executeQuery()) { return rows.next()?run(rows):null; }
        }
    }

    /** Prepare only the identity and capacity for preflight, without allocating a row or seat.
     * @param hero verified visitor
     * @param map stable map regardless of edition or entrance
     * @param group current authenticated membership or null
     * @param capacity configured capacity of a new run
     * @param now UTC preparation time
     * @return candidate admission */
    Plan plan(UUID hero,String map,UUID group,int capacity,long now) {
        try {
            return database.transaction(c->{
                lock(c);
                RunLifetime.sweep(c,now);
                var current=assigned(c,hero,map,group);
                return new Plan(current==null?new Run(UUID.randomUUID(),map,group,capacity,now):current,group,current==null);
            });
        } catch (SQLException failure) { throw new IllegalStateException("Instanz nicht bestätigt.",failure); }
    }

    /** Confirm a staged entry as part of the travel transaction.
     * @param c transaction holding the realm barrier
     * @param hero verified visitor
     * @param plan previously tested landing
     * @param entry exact confirmed source position
     * @param sourceRun private source run or null
     * @param visit newly authoritative destination writer
     * @param now UTC confirmation time
     * @throws SQLException on storage failure */
    static void enter(Connection c,UUID hero,Plan plan,Location entry,UUID sourceRun,UUID visit,long now) throws SQLException {
        RunLifetime.sweep(c,now);
        var run=plan.run();
        var assigned=assigned(c,hero,run.map(),plan.group());
        if (assigned!=null && !assigned.id().equals(run.id())
                || assigned==null && !plan.fresh())
            throw new Changed();
        if (assigned==null) {
            try (var sql=c.prepareStatement("INSERT INTO game_world.private_run(id,map_key,group_id,capacity,opened_ms) VALUES (?,?,?,?,?)")) {
                sql.setObject(1,run.id());
                sql.setString(2,run.map());
                sql.setObject(3,run.group());
                sql.setInt(4,run.capacity());
                sql.setLong(5,now);
                sql.executeUpdate();
            }
        }
        var binding=bound(c,hero,run.map());
        if (binding==null && RunLifetime.state(c,run.id(),now).complete())
            throw new IllegalArgumentException("Instanz bereits abgeschlossen.");
        seat(c,hero,run,now);
        if (binding==null) {
            try (var sql=c.prepareStatement("""
                    INSERT INTO game_world.private_binding
                      (source_level,source_x,source_y,source_run,visit,seat_until,seen_ms,hero_id,map_key,run_id)
                    VALUES (?,?,?,?,?,?,?,?,?,?)
                    """)) {
                entry(sql,entry,sourceRun,visit,now,hero,run);
                sql.setObject(10,run.id());
                sql.executeUpdate();
            }
        } else {
            try (var sql=c.prepareStatement("""
                    UPDATE game_world.private_binding
                    SET source_level=?,source_x=?,source_y=?,source_run=?,visit=?,seat_until=?,seen_ms=?
                    WHERE hero_id=? AND map_key=? AND run_id=?
                    """)) {
                entry(sql,entry,sourceRun,visit,now,hero,run);
                sql.setObject(10,run.id());
                sql.executeUpdate();
            }
        }
    }

    /** @param sql SQL statement binding the verified origin and visit
     * @param entry most recent origin
     * @param sourceRun durable original run or null
     * @param visit exact destination writer
     * @param now UTC confirmation time
     * @param hero verified traveller
     * @param run durable destination
     * @throws SQLException on parameter failure */
    private static void entry(java.sql.PreparedStatement sql,Location entry,UUID sourceRun,UUID visit,long now,UUID hero,Run run)
            throws SQLException {
        sql.setString(1,entry.level());
        sql.setDouble(2,entry.point().x());
        sql.setDouble(3,entry.point().y());
        sql.setObject(4,sourceRun);
        sql.setObject(5,visit);
        sql.setLong(6,Long.MAX_VALUE);
        sql.setLong(7,now);
        sql.setObject(8,hero);
        sql.setString(9,run.map());
    }

    /** Count other seats only. An existing reservation can be reused by its own visitor.
     * @param c transaction holding the realm barrier
     * @param hero person entering
     * @param run confirmed target
     * @param now UTC operation time
     * @throws SQLException on storage failure */
    private static void seat(Connection c,UUID hero,Run run,long now) throws SQLException {
        try (var sql=c.prepareStatement("""
                SELECT COUNT(*) FROM game_world.private_binding WHERE run_id=? AND hero_id<>? AND seat_until>?
                """)) {
            sql.setObject(1,run.id());
            sql.setObject(2,hero);
            sql.setLong(3,now);
            try (var rows=sql.executeQuery()) {
                if (!rows.next() || rows.getInt(1)>=run.capacity()) throw new IllegalArgumentException("Instanz voll.");
            }
        }
    }

    /** Restore a saved private visit under the same writer fence as all saved positions.
     * @param c transaction holding the realm barrier
     * @param hero returning character
     * @param run saved run
     * @param visit new active writer
     * @param now UTC operation time
     * @throws SQLException on storage failure */
    static void restore(Connection c,UUID hero,Run run,UUID visit,long now) throws SQLException {
        if (RunLifetime.expired(c,run.id(),now)) throw new IllegalArgumentException("Instanz beendet. Erneut anmelden.");
        seat(c,hero,run,now);
        try (var sql=c.prepareStatement("""
                UPDATE game_world.private_binding SET visit=?,seat_until=?,seen_ms=?
                WHERE hero_id=? AND map_key=? AND run_id=?
                """)) {
            sql.setObject(1,visit);
            sql.setLong(2,Long.MAX_VALUE);
            sql.setLong(3,now);
            sql.setObject(4,hero);
            sql.setString(5,run.map());
            sql.setObject(6,run.id());
            if (sql.executeUpdate()!=1) throw new IllegalArgumentException("Instanzbindung nicht mehr gültig.");
        }
    }

    /** Release the currently occupied seat together with a confirmed departure.
     * @param c transaction holding the realm barrier
     * @param hero departing character
     * @param visit previous controlling writer
     * @param now UTC operation time
     * @throws SQLException on storage failure */
    static void release(Connection c,UUID hero,UUID visit,long now) throws SQLException {
        update(c,hero,visit,null,now);
    }

    /** @param next earliest known deadline
     * @param returns disconnected or live characters with a durable return */
    private record Sweep(long next,java.util.Map<UUID,RunLifetime.Return> returns) {}

    /** @param now UTC clock of the owning server */
    void advance(long now) {
        if (now<nextSweep) return;
        try {
            var expiry=database.transaction(c->{
                lock(c);
                return new Sweep(RunLifetime.sweep(c,now),RunLifetime.pending(c));
            });
            returns=expiry.returns();
            nextSweep=Math.min(now+1000,expiry.next());
        } catch (SQLException failure) { throw new IllegalStateException("Instanzende nicht bestätigt.",failure); }
    }

    /** @param hero active character
     * @return pending order delivered by the latest sweep */
    RunLifetime.Return pending(UUID hero) { return returns.get(hero); }

    /** @param order successfully committed return */
    void returned(RunLifetime.Return order) { returns.remove(order.owner(),order); }

    /** Apply terminal deadlines and resolve a disconnected return before loading coordinates.
     * @param hero verified character without a local body
     * @param now UTC admission time */
    void recoverReturn(UUID hero,long now) {
        try {
            database.transaction(c->{
                lock(c);
                RunLifetime.sweep(c,now);
                var pending=RunLifetime.pending(c,hero);
                if (pending!=null) RunLifetime.offline(c,pending);
                return null;
            });
            returns.remove(hero);
        } catch (SQLException failure) { throw new IllegalStateException("Instanzrückkehr nicht bestätigt.",failure); }
    }

    /** Confirm a final objective in the same transaction that persists its evidence.
     * @param c accepted world or milestone transaction under the run barrier
     * @param run durable instance identity
     * @param now UTC completion time
     * @throws SQLException on failed storage */
    static void complete(Connection c,UUID run,long now) throws SQLException { RunLifetime.complete(c,run,now); }

    /** @param run active private identity
     * @param now UTC end time
     * @param failed true on failure or immediate author termination */
    void finish(UUID run,long now,boolean failed) {
        try {
            database.transaction(c->{
                lock(c);
                if (failed) RunLifetime.fail(c,run,now);
                else complete(c,run,now);
                RunLifetime.sweep(c,now);
                return null;
            });
            nextSweep=0;
        } catch (SQLException failure) { throw new IllegalStateException("Instanzende nicht bestätigt.",failure); }
    }

    /** Reconcile connected seats left by the former standalone process against their last checkpoint. */
    void recover() {
        try {
            database.transaction(c->{
                lock(c);
                try (var sql=c.prepareStatement("""
                        UPDATE game_world.private_binding SET seat_until=seen_ms+? WHERE seat_until=?
                        """)) {
                    sql.setLong(1,RECONNECT);
                    sql.setLong(2,Long.MAX_VALUE);
                    sql.executeUpdate();
                }
                return null;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Instanzplätze konnten nicht geladen werden.",failure); }
    }

    /** @param c accepted checkpoint transaction
     * @param hero connected character
     * @param visit current writer
     * @param now UTC time of the capture
     * @throws SQLException on storage failure */
    static void touch(Connection c,UUID hero,UUID visit,long now) throws SQLException {
        try (var sql=c.prepareStatement("""
                UPDATE game_world.private_binding SET seen_ms=? WHERE hero_id=? AND visit=? AND seat_until=? AND seen_ms<?
                """)) {
            sql.setLong(1,now);
            sql.setObject(2,hero);
            sql.setObject(3,visit);
            sql.setLong(4,Long.MAX_VALUE);
            sql.setLong(5,now);
            sql.executeUpdate();
        }
    }

    /** Restore the regular transport without issuing a new private visit.
     * @param hero reconnecting character
     * @param run current private activation
     * @param visit existing controlling writer
     * @param now UTC reconnect time */
    void resume(UUID hero,Run run,UUID visit,long now) {
        try {
            database.transaction(c->{
                lock(c);
                restore(c,hero,run,visit,now);
                return null;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Instanzplatz konnte nicht gesichert werden.",failure); }
    }

    /** Publish the live session's actual reservation or release.
     * @param hero connected or departing character
     * @param visit controlling writer
     * @param until expiry, Long.MAX_VALUE for active, null when leaving
     * @param now UTC time of the transition */
    void presence(UUID hero,UUID visit,Long until,long now) {
        try {
            database.transaction(c->{
                lock(c);
                update(c,hero,visit,until,now);
                if (until==null) RunLifetime.sweep(c,now);
                return null;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Instanzplatz konnte nicht gesichert werden.",failure); }
    }

    /** @param c transaction holding the realm barrier
     * @param hero affected character
     * @param visit currently occupying visit
     * @param until new reservation deadline, null on final release
     * @param now UTC transition time
     * @throws SQLException on storage failure */
    private static void update(Connection c,UUID hero,UUID visit,Long until,long now) throws SQLException {
        try (var sql=c.prepareStatement("""
                UPDATE game_world.private_binding
                SET visit=?,seat_until=?,seen_ms=CASE WHEN seat_until<? THEN seat_until ELSE ? END
                WHERE hero_id=? AND visit=?
                """)) {
            sql.setObject(1,until==null?null:visit);
            sql.setObject(2,until);
            sql.setLong(3,now);
            sql.setLong(4,now);
            sql.setObject(5,hero);
            sql.setObject(6,visit);
            sql.executeUpdate();
        }
    }
}
