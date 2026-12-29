package org.jadv.server.recovery;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.Targets;
import org.jadv.server.adapter.jdbc.schema.ZoneSchema;
import org.jadv.server.cluster.AreaStore;
import org.jadv.server.cluster.Registry;
import org.jadv.server.cluster.ZoneFence;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.operations.Maintenance;

/** An offline transfer never spans a distributed transaction. A durable barrier excludes all starts.
 * @param booking shared game profile
 * @param registry trusted directory
 * @param source original assignment
 * @param destination requested next placement */
public record ZoneMove(Database booking,Registry registry,AreaStore source,AreaStore destination) {
    /** The recorded direction may advance from OPEN only once. */
    private enum Decision {
        /** Persistent barrier, destination still inactive. */
        OPEN,
        /** Finish the verified transfer. */
        MOVE,
        /** Give the original source a fresh revision. */
        CANCEL;

        /** Encode the still undecided state as SQL null.
         * @return persisted choice */
        String stored() { return this==OPEN?null:name(); }
    }

    /** Execute a validated command before starting Quarkus.
     * @param booking direct booking profile
     * @param command operation, fixed zone, expected revision and target
     * @throws IllegalStateException when authorisation or any safety check fails */
    public static void run(Database booking,String command) {
        var settings=booking.getSettings();
        var env=settings.getValues();
        if (settings.getMode()!=ServerSettings.Mode.CLUSTER || !settings.getRoles().contains(ServerSettings.Role.REGISTRY)
                || !env.containsKey("JADV_MOVE_USER") || booking.pooled()) throw denied();
        booking.verify(true);
        var user=new Accounts(booking).authenticate(env.get("JADV_MOVE_USER"),env.get("JADV_MOVE_PASSWORD"));
        if (!user.admin() || user.change()) throw denied();
        var nodes=NodeSettings.read(settings);
        var fields=command.substring(command.indexOf('=')+1).split(":");
        try (var registry=new Registry(booking,nodes)) {
            registry.getDirectory().maintenance(()->{
                booking.control(c->{ Maintenance.original(c); return null; });
                var move=select(booking,registry,fields[0],Long.parseLong(fields[1]),fields[2]);
                if (command.startsWith("--stage-zone=")) move.stage();
                else if (command.startsWith("--finish-zone=")) move.finish(Decision.MOVE);
                else if (command.startsWith("--cancel-zone=")) move.finish(Decision.CANCEL);
                else throw Registry.stale();
            });
        } catch (SQLException failure) { throw denied(); }
    }

    /** Report a failed transfer without disclosing service addresses.
     * @return an operator diagnostic without identity or database secrets */
    private static IllegalStateException denied() {
        return new IllegalStateException("Umzug gesperrt. Administration, Stillstand, offene Vorgänge und Zuordnung prüfen.");
    }

    /** Resolve both profiles from the directory, never from a command line address.
     * @param booking physical shared profile
     * @param registry trusted directory
     * @param zone assigned level
     * @param revision expected version
     * @param target requested destination
     * @return pinned transfer
     * @throws SQLException on stale or incompatible data */
    private static ZoneMove select(Database booking,Registry registry,String zone,long revision,String target) throws SQLException {
        UUID id=ZoneFence.identify(booking,false);
        var from=registry.getDirectory().control(c->{
            ZoneSchema.REGISTRY.verify(c);
            Registry.checkProfile(c,id);
            try (var q=c.prepareStatement("""
                    SELECT instance FROM zone_registry.zone WHERE zone=? AND revision=? AND target<>?
                    AND content=? AND installed AND phase='STOPPED'
                    """)) {
                q.setString(1,zone);
                q.setLong(2,revision);
                q.setString(3,target);
                q.setString(4,Game.CONTENT);
                try (var r=q.executeQuery()) {
                    if (!r.next()) throw Registry.stale();
                    return r.getObject(1,UUID.class);
                }
            }
        });
        var current=registry.mapping(from);
        if (current.revision()!=revision || target.equals(current.target())) throw Registry.stale();
        var next=registry.getDirectory().control(c->{
            try (var q=c.prepareStatement("SELECT identity FROM zone_registry.profile WHERE name=?")) {
                q.setString(1,target);
                try (var r=q.executeQuery()) {
                    if (!r.next()) throw Registry.stale();
                    return new AreaStore.Mapping(current.destination(),current.run(),revision+1,Targets.stored(target),r.getObject(1,UUID.class));
                }
            }
        });
        return new ZoneMove(booking,registry,registry.area(current),registry.area(next));
    }

    /** Require every assigned server to have relinquished its lease.
     * @param c registry transaction
     * @return all ownership terms, including any intervening clean restarts
     * @throws SQLException unless the entire deployment stopped cleanly */
    static java.util.Map<UUID,Long> stopped(Connection c) throws SQLException {
        try (var sql=c.createStatement();var r=sql.executeQuery("""
                SELECT instance,term,phase='STOPPED' AND installed AND deadline<=clock_timestamp()
                FROM zone_registry.zone FOR SHARE
                """)) {
            var terms=new java.util.HashMap<UUID,Long>();
            while (r.next()) {
                if (!r.getBoolean(3)) throw Registry.stale();
                terms.put(r.getObject(1,UUID.class),r.getLong(2));
            }
            return terms;
        }
    }

    /** Exclude old writers and unfinished paid transfers before any change of placement.
     * @param decided recovery after an irrevocable decision may observe the new revision
     * @throws SQLException if an owner or pending booking remains or a physical writer is behind */
    private void settled(boolean decided) throws SQLException {
        var markers=registry.getDirectory().control(c->{
            try (var q=c.prepareStatement("SELECT booking_term,data_term FROM zone_registry.zone WHERE instance=? AND phase='STOPPED'")) {
                q.setObject(1,source.mapping().instance());
                try (var r=q.executeQuery()) {
                    if (!r.next()) throw Registry.stale();
                    return new Registry.Markers(r.getLong(1),r.getLong(2));
                }
            }
        });
        markers.verify(booking,source);
        booking.control(c->{
            var expected=source.mapping();
            try (var q=c.prepareStatement("SELECT revision FROM zone_store.writer WHERE instance=? AND zone=? FOR SHARE")) {
                q.setObject(1,expected.instance());
                q.setString(2,expected.zone());
                try (var row=q.executeQuery()) {
                    if (!row.next() || row.getLong(1)!=expected.revision()
                            && !(decided && row.getLong(1)==destination.mapping().revision())) throw Registry.stale();
                }
            }
            try (var sql=c.createStatement();var r=sql.executeQuery("""
                    SELECT 1 FROM zone_store.writer WHERE deadline>clock_timestamp()
                    UNION ALL SELECT 1 FROM zone_store.passage WHERE status='PENDING'
                    """)) {
                if (r.next()) throw Registry.stale();
            }
            return null;
        });
    }

    /** Install a persistent stop before touching a second profile. Preserve a checked rollback image.
     * @throws SQLException on conflict, incomplete data or unavailable destination */
    private void stage() throws SQLException {
        var original=source.mapping();
        var next=destination.mapping();
        var terms=registry.getDirectory().control(ZoneMove::stopped);
        settled(false);
        var backup=source.db().control(source::read);
        registry.getDirectory().control(c->{
            try (var sql=c.createStatement();var r=sql.executeQuery("""
                    SELECT instance,revision,target,decision FROM zone_registry.maintenance WHERE id=1 FOR UPDATE
                    """)) {
                if (!r.next()) throw Registry.stale();
                if (r.getObject(1)!=null) {
                    if (!original.instance().equals(r.getObject(1)) || r.getLong(2)!=original.revision()
                            || !next.target().equals(r.getString(3)) || r.getString(4)!=null) throw Registry.stale();
                    return null;
                }
            }
            // The start gate is now exclusive. Reject even a complete start/stop during the snapshot.
            if (!terms.equals(stopped(c))) throw Registry.stale();
            try (var q=c.prepareStatement("""
                    UPDATE zone_registry.maintenance SET instance=?,revision=?,target=?,payload=?,loads=?,digest=?
                    WHERE id=1 AND instance IS NULL
                    """)) {
                q.setObject(1,original.instance());
                q.setLong(2,original.revision());
                q.setString(3,next.target());
                q.setString(4,backup.payload());
                q.setLong(5,backup.loads());
                q.setString(6,backup.digest());
                changed(q);
            }
            return null;
        });
        settled(false);
        if (!backup.equals(image(Decision.OPEN)) || !backup.equals(source.db().control(source::read))) throw Registry.stale();
        var staged=destination.atRevision(-next.revision());
        staged.db().control(c->{
            staged.verify(c);
            try (var q=c.prepareStatement("""
                    DELETE FROM zone_data.area WHERE instance=? AND revision<0
                    AND revision>=? AND deadline<=clock_timestamp()
                    """)) {
                q.setObject(1,next.instance());
                q.setLong(2,-next.revision());
                q.executeUpdate();
            }
            staged.insert(c,backup,-next.revision());
            if (!backup.equals(staged.read(c))) throw Registry.stale();
            return null;
        });
    }

    /** Reject a lost comparison before advancing to the next database.
     * @param statement conditional mutation
     * @throws SQLException on a lost comparison */
    private static void changed(java.sql.PreparedStatement statement) throws SQLException {
        if (statement.executeUpdate()!=1) throw Registry.stale();
    }

    /** Read the backup and optionally make the direction irreversible before changing any authority.
     * @param decision proposed or repeated choice
     * @return verified persisted image
     * @throws SQLException on conflict or missing barrier */
    private AreaStore.Snapshot image(Decision decision) throws SQLException {
        return registry.getDirectory().control(c->{
            stopped(c);
            try (var q=c.prepareStatement("""
                    UPDATE zone_registry.maintenance SET decision=coalesce(?,decision)
                    WHERE id=1 AND instance=? AND revision=? AND target=? AND (decision IS NULL OR decision=?)
                    RETURNING payload,loads,digest
                    """)) {
                q.setString(1,decision.stored());
                q.setObject(2,source.mapping().instance());
                q.setLong(3,source.mapping().revision());
                q.setString(4,destination.mapping().target());
                q.setString(5,decision.stored());
                try (var r=q.executeQuery()) {
                    if (!r.next()) throw Registry.stale();
                    var state=new AreaStore.Snapshot(r.getString(1),r.getLong(2),r.getString(3));
                    state.verify(source.mapping());
                    return state;
                }
            }
        });
    }

    /** Validate a local copy and advance its authority once. A repeated command verifies the same result.
     * @param area original local placement
     * @param revision desired placement
     * @param state validated backup
     * @throws SQLException on a foreign, modified, active or missing copy */
    private static void advance(AreaStore area,long revision,AreaStore.Snapshot state) throws SQLException {
        area.db().control(c->{
            area.verify(c);
            try (var q=c.prepareStatement("""
                    UPDATE zone_data.area SET revision=? WHERE instance=? AND revision IN (?,?)
                    AND deadline<=clock_timestamp() AND digest=?
                    """)) {
                q.setLong(1,revision);
                q.setObject(2,area.mapping().instance());
                q.setLong(3,area.mapping().revision());
                q.setLong(4,revision);
                q.setString(5,state.digest());
                changed(q);
            }
            if (!state.equals(area.atRevision(revision).read(c))) throw Registry.stale();
            return null;
        });
    }

    /** Commit only the previously selected direction. Never reactivate an old copy after publication.
     * @param decision MOVE to publish or CANCEL to restore source authority
     * @throws SQLException on any inconsistent step, retaining the barrier */
    private void finish(Decision decision) throws SQLException {
        var original=source.mapping();
        var next=destination.mapping();
        var staged=destination.atRevision(-next.revision());
        boolean move=decision==Decision.MOVE;
        var pending=registry.getDirectory().control(c->{
                try (var sql=c.createStatement();var row=sql.executeQuery(
                        "SELECT decision IS NULL FROM zone_registry.maintenance WHERE id=1")) {
                    if (!row.next()) throw Registry.stale();
                    return row.getBoolean(1);
                }
            });
        settled(!pending);
        if (pending) {
            var state=image(Decision.OPEN);
            if (!state.equals(source.db().control(source::read)) || move && !state.equals(staged.db().control(staged::read)))
                throw Registry.stale();
        }
        var backup=image(decision);
        advance(source,move?-original.revision():next.revision(),backup);
        if (move) advance(staged,next.revision(),backup);
        booking.control(c->{
            try (var q=c.prepareStatement("""
                    UPDATE zone_store.writer SET revision=? WHERE instance=? AND zone=? AND revision IN (?,?)
                    AND deadline<=clock_timestamp()
                    """)) {
                q.setLong(1,next.revision());
                q.setObject(2,original.instance());
                q.setString(3,original.zone());
                q.setLong(4,original.revision());
                q.setLong(5,next.revision());
                changed(q);
            }
            return null;
        });
        registry.getDirectory().control(c->{
            stopped(c);
            try (var q=c.prepareStatement("""
                    UPDATE zone_registry.zone SET target=?,revision=?,
                        data_term=CASE WHEN target<>? THEN 0 ELSE data_term END
                    WHERE instance=? AND revision=? AND target=? AND phase='STOPPED'
                    """)) {
                q.setString(1,move?next.target():original.target());
                q.setLong(2,next.revision());
                // Only a verified move publishes a fresh content row. Cancellation retains the original fence.
                q.setString(3,move?next.target():original.target());
                q.setObject(4,original.instance());
                q.setLong(5,original.revision());
                q.setString(6,original.target());
                changed(q);
            }
            try (var q=c.prepareStatement("""
                    UPDATE zone_registry.maintenance SET instance=NULL,revision=NULL,target=NULL,decision=NULL,
                    payload=NULL,loads=NULL,digest=NULL WHERE id=1 AND instance=? AND revision=? AND target=? AND decision=?
                    """)) {
                q.setObject(1,original.instance());
                q.setLong(2,original.revision());
                q.setString(3,next.target());
                q.setString(4,decision.stored());
                changed(q);
            }
            return null;
        });
    }
}
