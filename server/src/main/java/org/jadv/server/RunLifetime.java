package org.jadv.server;

import de.jadventure.world.Party.Location;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.Point;

/** Durable real-time deadlines and return addresses for private runs. */
final class RunLifetime {
    /** The default vacancy period is one hour. */
    static final long IDLE=3_600_000L;
    /** Successful parties have fifteen minutes to finish their visit. */
    static final long EXIT=900_000L;

    /** Add optional timing to releases and keep pending returns independently of ended runs. */
    static final List<String> SCHEMA=List.of("""
            ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS idle_ms BIGINT DEFAULT 3600000 NOT NULL
            ""","""
            ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS exit_ms BIGINT DEFAULT 900000 NOT NULL
            ""","""
            ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS limit_ms BIGINT DEFAULT 0 NOT NULL
            ""","""
            ALTER TABLE game_world.private_run ADD COLUMN IF NOT EXISTS idle_ms BIGINT DEFAULT 3600000 NOT NULL
            ""","""
            ALTER TABLE game_world.private_run ADD COLUMN IF NOT EXISTS exit_ms BIGINT DEFAULT 900000 NOT NULL
            ""","""
            ALTER TABLE game_world.private_run ADD COLUMN IF NOT EXISTS limit_ms BIGINT DEFAULT 0 NOT NULL
            ""","""
            ALTER TABLE game_world.private_run ADD COLUMN IF NOT EXISTS complete_ms BIGINT
            ""","""
            ALTER TABLE game_world.private_run ADD COLUMN IF NOT EXISTS failed_ms BIGINT
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.private_return (
                hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
                run_id UUID NOT NULL, request_id UUID NOT NULL,
                target_level VARCHAR(48) NOT NULL, target_x DOUBLE PRECISION NOT NULL,
                target_y DOUBLE PRECISION NOT NULL, target_run UUID)
            """);

    /** @param idle vacancy interval in milliseconds
     * @param exit successful exit interval in milliseconds
     * @param limit lifetime from first entry in milliseconds, zero when uncapped */
    record Policy(long idle,long exit,long limit) {
        /** Default private release timings. */
        static final Policy DEFAULT=new Policy(IDLE,EXIT,0);

        /** Validate configured intervals before publishing. */
        Policy {
            if (idle<1 || exit<1 || limit<0 || Math.max(Math.max(idle,exit),limit)>31_536_000_000L)
                throw new IllegalArgumentException("Ungültige Instanzfrist.");
        }
    }

    /** @param owner character authorized to return
     * @param run terminated or voluntarily departed run
     * @param request durable automatic trip identity
     * @param target original entry place or its still available ancestor
     * @param targetRun private target if still open */
    record Return(UUID owner,UUID run,UUID request,Location target,UUID targetRun) {}

    /** @param deadline immediate or scheduled termination, null when active
     * @param complete whether new characters must be refused */
    record State(Long deadline,boolean complete) {}

    /** @param run current private identity
     * @param map stable map of the run
     * @param opened initial UTC booking
     * @param policy frozen intervals selected at creation
     * @param complete successfully confirmed objective, if any
     * @param failed explicitly confirmed failure, if any */
    private record Row(UUID run,String map,long opened,Policy policy,Long complete,Long failed) {}

    /** Static transaction operations. */
    private RunLifetime() {}

    /** @param c accepted booking transaction holding the realm barrier
     * @param run fresh run
     * @param policy released configuration
     * @throws SQLException on failed storage */
    static void configure(Connection c,UUID run,Policy policy) throws SQLException {
        try (var sql=c.prepareStatement("UPDATE game_world.private_run SET idle_ms=?,exit_ms=?,limit_ms=? WHERE id=?")) {
            sql.setLong(1,policy.idle());
            sql.setLong(2,policy.exit());
            sql.setLong(3,policy.limit());
            sql.setObject(4,run);
            sql.executeUpdate();
        }
    }

    /** @param rows positioned projection
     * @return run timing
     * @throws SQLException on inaccessible row */
    private static Row row(ResultSet rows) throws SQLException {
        return new Row(rows.getObject(1,UUID.class),rows.getString(2),rows.getLong(3),
                new Policy(rows.getLong(4),rows.getLong(5),rows.getLong(6)),rows.getObject(7,Long.class),rows.getObject(8,Long.class));
    }

    /** Columns for the compact lifecycle snapshot. */
    private static final String RUNS="SELECT id,map_key,opened_ms,idle_ms,exit_ms,limit_ms,complete_ms,failed_ms FROM game_world.private_run";

    /** @param c lifecycle transaction
     * @param run durable identity
     * @param now UTC decision time
     * @return current calculated phase, closed when there is no run
     * @throws SQLException on inaccessible state */
    static State state(Connection c,UUID run,long now) throws SQLException {
        try (var sql=c.prepareStatement(RUNS+" WHERE id=?")) {
            sql.setObject(1,run);
            try (var rows=sql.executeQuery()) {
                return rows.next()?state(c,row(rows),now):new State(now,true);
            }
        }
    }

    /** @param c transaction holding the realm lock
     * @param run durable identity
     * @param now UTC decision time
     * @return whether the run is absent or its admission deadline has been reached
     * @throws SQLException on inaccessible lifecycle state */
    static boolean expired(Connection c,UUID run,long now) throws SQLException {
        Long deadline=state(c,run,now).deadline();
        return deadline!=null && deadline<=now;
    }

    /** @param c lifecycle transaction
     * @param run stored run and accepted policies
     * @param now UTC decision time
     * @return phase with exact deadline
     * @throws SQLException on inaccessible seats */
    private static State state(Connection c,Row run,long now) throws SQLException {
        Long deadline=run.failed();
        if (run.policy().limit()>0) deadline=earlier(deadline,Math.addExact(run.opened(),run.policy().limit()));
        if (run.complete()!=null) deadline=earlier(deadline,Math.addExact(run.complete(),run.policy().exit()));
        long latest=run.opened();
        boolean occupied=false;
        try (var sql=c.prepareStatement("SELECT seat_until,seen_ms FROM game_world.private_binding WHERE run_id=?")) {
            sql.setObject(1,run.run());
            try (var rows=sql.executeQuery()) {
                while (rows.next()) {
                    Long until=rows.getObject(1,Long.class);
                    if (until!=null && until==Long.MAX_VALUE) occupied=true;
                    else latest=Math.max(latest,until==null?rows.getLong(2):until);
                }
            }
        }
        if (!occupied) deadline=earlier(deadline,run.complete()==null?Math.addExact(latest,run.policy().idle()):latest);
        return new State(deadline,run.complete()!=null);
    }

    /** @param first an existing optional deadline
     * @param second newly known deadline
     * @return the first applicable deadline */
    private static Long earlier(Long first,long second) { return first==null?second:Math.min(first,second); }

    /** @param c transaction holding the private run barrier
     * @param run active durable identity
     * @param now UTC time of success
     * @throws SQLException on unavailable storage */
    static void complete(Connection c,UUID run,long now) throws SQLException {
        mark(c,run,now,false);
    }

    /** @param c transaction holding the private run barrier
     * @param run active durable identity
     * @param now UTC time of explicit failure
     * @throws SQLException on unavailable storage */
    static void fail(Connection c,UUID run,long now) throws SQLException { mark(c,run,now,true); }

    /** @param c existing run transaction
     * @param run durable identity
     * @param now UTC transition time
     * @param failure whether this transition terminates immediately
     * @throws SQLException on unavailable storage */
    private static void mark(Connection c,UUID run,long now,boolean failure) throws SQLException {
        var phase=state(c,run,now);
        if (phase.deadline()!=null && phase.deadline()<=now) return;
        String column=failure?"failed_ms":"complete_ms";
        try (var sql=c.prepareStatement("UPDATE game_world.private_run SET "+column+"=? WHERE id=? AND "+column+" IS NULL")) {
            sql.setLong(1,now);
            sql.setObject(2,run);
            sql.executeUpdate();
        }
    }

    /** @param c transaction holding the realm barrier
     * @param now UTC clock of the current admission service
     * @return earliest known future lifecycle deadline
     * @throws SQLException on failed expiry or durable return creation */
    static long sweep(Connection c,long now) throws SQLException {
        var all=new ArrayList<Row>();
        try (var sql=c.createStatement(); var rows=sql.executeQuery(RUNS+" ORDER BY opened_ms,id")) {
            while (rows.next()) all.add(row(rows));
        }
        long next=Long.MAX_VALUE;
        for (var run:all) {
            var phase=state(c,run,now);
            if (phase.deadline()==null) continue;
            if (phase.deadline()<=now) end(c,run);
            else next=Math.min(next,phase.deadline());
        }
        return next;
    }

    /** @param c transaction holding the realm barrier
     * @param run terminal run
     * @throws SQLException if an individual return cannot be preserved */
    private static void end(Connection c,Row run) throws SQLException {
        var origins=new ArrayList<Return>();
        try (var sql=c.prepareStatement("""
                SELECT hero_id,source_level,source_x,source_y,source_run FROM game_world.private_binding WHERE run_id=?
                """)) {
            sql.setObject(1,run.run());
            try (var rows=sql.executeQuery()) {
                while (rows.next()) origins.add(new Return(rows.getObject(1,UUID.class),run.run(),UUID.randomUUID(),
                        new Location(rows.getString(2),new Point(rows.getDouble(3),rows.getDouble(4))),rows.getObject(5,UUID.class)));
            }
        }
        for (var saved:origins) {
            var origin=run.run().equals(saved.targetRun())?publicAncestor(c,saved,run.map()):saved;
            redirectOrigins(c,origin);
            try (var sql=c.prepareStatement("""
                    INSERT INTO game_world.private_return(hero_id,run_id,request_id,target_level,target_x,target_y,target_run)
                    SELECT ?,?,?,?,?,?,? FROM game_world.location
                    WHERE hero_id=? AND level_id=?
                    """)) {
                sql.setObject(1,origin.owner());
                sql.setObject(2,origin.run());
                sql.setObject(3,origin.request());
                address(sql,4,origin);
                sql.setObject(8,origin.owner());
                sql.setString(9,run.map());
                sql.executeUpdate();
            }
        }
        MapReleases.retirePrivateStock(c,run.run());
        try (var sql=c.prepareStatement("DELETE FROM game_world.knowledge WHERE level_id=?")) {
            sql.setString(1,"@"+run.run());
            sql.executeUpdate();
        }
        DoorMemories.retire(c,"@"+run.run());
        try (var sql=c.prepareStatement("DELETE FROM game_world.private_run WHERE id=?")) {
            sql.setObject(1,run.run());
            sql.executeUpdate();
        }
    }

    /** Use the last published public entrance if ended private origins point back to each other.
     * @param c accepted lifetime transaction
     * @param saved closed return chain
     * @param map authored map where the chain closed
     * @return the first still usable public entry
     * @throws SQLException if an authored ancestor cannot be established */
    private static Return publicAncestor(Connection c,Return saved,String map) throws SQLException {
        var current=MapReleases.latest(c,map);
        while (current!=null) {
            var parent=MapReleases.latest(c,current.source());
            if (parent==null || !parent.privateMap())
                return new Return(saved.owner(),saved.run(),saved.request(),new Location(current.source(),current.entrance()),null);
            current=parent;
        }
        throw new SQLException("Ursprünglicher Rückkehrort fehlt");
    }

    /** Redirect return chains from another run if their original destination has ended.
     * @param c transaction holding the realm barrier
     * @param origin successor to the deleted private destination
     * @throws SQLException on unavailable storage */
    private static void redirectOrigins(Connection c,Return origin) throws SQLException {
        try (var sql=c.prepareStatement("""
                UPDATE game_world.private_binding
                SET source_level=?,source_x=?,source_y=?,source_run=?
                WHERE hero_id=? AND source_run=? AND run_id<>?
                """)) {
            address(sql,1,origin);
            sql.setObject(5,origin.owner());
            sql.setObject(6,origin.run());
            sql.setObject(7,origin.run());
            sql.executeUpdate();
        }
        try (var sql=c.prepareStatement("""
                UPDATE game_world.private_return
                SET target_level=?,target_x=?,target_y=?,target_run=? WHERE hero_id=? AND target_run=?
                """)) {
            address(sql,1,origin);
            sql.setObject(5,origin.owner());
            sql.setObject(6,origin.run());
            sql.executeUpdate();
        }
    }

    /** @param sql SQL binding the authoritative return
     * @param offset first address parameter
     * @param origin return address
     * @throws SQLException on binding failure */
    private static void address(java.sql.PreparedStatement sql,int offset,Return origin) throws SQLException {
        sql.setString(offset,origin.target().level());
        sql.setDouble(offset+1,origin.target().point().x());
        sql.setDouble(offset+2,origin.target().point().y());
        sql.setObject(offset+3,origin.targetRun());
    }

    /** @param c current lifecycle transaction
     * @return mutable cache owned by the session coordinator
     * @throws SQLException on failed lookup */
    static java.util.Map<UUID,Return> pending(Connection c) throws SQLException {
        var result=new java.util.HashMap<UUID,Return>();
        try (var sql=c.createStatement(); var rows=sql.executeQuery("""
                SELECT hero_id,run_id,request_id,target_level,target_x,target_y,target_run FROM game_world.private_return
                """)) {
            while (rows.next()) {
                UUID owner=rows.getObject(1,UUID.class);
                result.put(owner,new Return(owner,rows.getObject(2,UUID.class),rows.getObject(3,UUID.class),
                        new Location(rows.getString(4),new Point(rows.getDouble(5),rows.getDouble(6))),rows.getObject(7,UUID.class)));
            }
        }
        return result;
    }

    /** @param c lifecycle transaction
     * @param hero verified character
     * @return outstanding automatic return or null
     * @throws SQLException on unavailable storage */
    static Return pending(Connection c,UUID hero) throws SQLException {
        try (var sql=c.prepareStatement("""
                SELECT run_id,request_id,target_level,target_x,target_y,target_run
                FROM game_world.private_return WHERE hero_id=?
                """)) {
            sql.setObject(1,hero);
            try (var rows=sql.executeQuery()) {
                return !rows.next()?null:new Return(hero,rows.getObject(1,UUID.class),rows.getObject(2,UUID.class),
                        new Location(rows.getString(3),new Point(rows.getDouble(4),rows.getDouble(5))),rows.getObject(6,UUID.class));
            }
        }
    }

    /** @param c durable travel transaction
     * @param hero verified traveller
     * @param run ended source identity
     * @throws SQLException on unavailable storage */
    static void clearReturn(Connection c,UUID hero,UUID run) throws SQLException {
        try (var sql=c.prepareStatement("DELETE FROM game_world.private_return WHERE hero_id=? AND run_id=?")) {
            sql.setObject(1,hero);
            sql.setObject(2,run);
            sql.executeUpdate();
        }
    }

    /** Complete the authoritative return of a character with no attached body.
     * @param c transaction holding the realm barrier
     * @param order durable return
     * @throws SQLException on failed location write */
    static void offline(Connection c,Return order) throws SQLException {
        Positions.supersede(c,order.owner());
        try (var sql=c.prepareStatement("UPDATE game_world.location SET level_id=?,x=?,y=? WHERE hero_id=?")) {
            sql.setString(1,order.target().level());
            sql.setDouble(2,order.target().point().x());
            sql.setDouble(3,order.target().point().y());
            sql.setObject(4,order.owner());
            if (sql.executeUpdate()!=1) throw new SQLException("Rückkehrort fehlt");
        }
        clearReturn(c,order.owner(),order.run());
    }
}
