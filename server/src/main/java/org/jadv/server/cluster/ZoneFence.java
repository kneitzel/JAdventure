package org.jadv.server.cluster;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.adapter.jdbc.schema.ZoneSchema;
import org.jadv.server.operations.Maintenance;
import org.jadv.server.travel.Passages;

/** Authority in the physical booking or content store. A writer change takes the same row exclusively that gameplay holds until commit. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class ZoneFence {
    /** Physical write target. */
    private final Database target;
    /** Fixed assignment including activation. */
    @lombok.Getter
    private final Registry.Owner owner;
    /** Confirmed authority, checked independently of remote wall time. */
    @lombok.Getter
    private final LeaseClock clock;
    /** Stable local level name. */
    @lombok.Getter
    private final String zone;

    /** Only the two internal factories select an SQL relation. */
    private final String relation;

    /** Bind an activation to its booking authority.
     * @param target booking store
     * @param owner fixed activation
     * @param clock common cut-off
     * @param zone assigned level */
    ZoneFence(Database target,Registry.Owner owner,LeaseClock clock,String zone) {
        this(target,owner,clock,zone,"zone_store.writer");
    }

    /** Protect a separate write target with the same activation.
     * @param data physical instance store
     * @return the same authority enforced at the content row */
    ZoneFence content(Database data) { return new ZoneFence(data,owner,clock,zone,"zone_data.area"); }

    /** Give the physical deployment a durable identity before registering any fixed routes.
     * @param target booking store
     * @param install true only during explicit offline enrollment
     * @return durable database identity
     * @throws SQLException when uninitialized or inaccessible */
    public static UUID identify(Database target,boolean install) throws SQLException {
        return target.control(c->{
            if (!install) c.setReadOnly(true);
            try (var sql=c.createStatement()) {
                if (install) {
                    ZoneSchema.STORE.apply(c);
                    try (var q=c.prepareStatement("INSERT INTO zone_store.deployment VALUES (1,?) ON CONFLICT(id) DO NOTHING")) {
                        q.setObject(1,UUID.randomUUID());
                        q.executeUpdate();
                    }
                }
                ZoneSchema.STORE.verify(c);
                try (var r=sql.executeQuery("SELECT identity FROM zone_store.deployment WHERE id=1")) {
                    if (!r.next()) throw Registry.stale();
                    return r.getObject(1,UUID.class);
                }
            }
        });
    }

    /** Install fixed routes offline. Never rewrite a pre-existing ownership row.
     * @param target common booking database
     * @param routes verified assignment by level
     * @throws SQLException on conflicting identity or unavailable database */
    static void install(Database target,Map<String,UUID> routes) throws SQLException {
        target.control(c->{
            for (var entry:routes.entrySet()) {
                try (var q=c.prepareStatement("""
                        INSERT INTO zone_store.writer(zone,instance,revision) VALUES(?,?,1)
                        ON CONFLICT(zone) DO NOTHING
                        """)) {
                    q.setString(1,entry.getKey());
                    q.setObject(2,entry.getValue());
                    q.executeUpdate();
                }
            }
            verify(c,routes);
            return null;
        });
    }

    /** Reject a missing, foreign or extra assignment before starting.
     * @param c booking transaction
     * @param routes registry mapping
     * @throws SQLException when the deployment is inconsistent */
    public static void verify(Connection c,Map<String,UUID> routes) throws SQLException {
        int count=0;
        try (var sql=c.createStatement();var rows=sql.executeQuery("SELECT * FROM zone_store.writer")) {
            while (rows.next()) {
                if (!rows.getObject("instance",UUID.class).equals(routes.get(rows.getString("zone")))
                        || rows.getLong("revision")<1) throw Registry.stale();
                count++;
            }
        }
        if (count!=routes.size()) throw Registry.stale();
    }

    /** Fence an older, expired writer before loading. Taking over never resurrects its account claims.
     * @throws SQLException on conflicting authority */
    void acquire() throws SQLException { acquire(0); }

    /** Allow an earlier confirmed grant to expire in this store before locking it for replacement.
     * Never hold a connection during the wait or accept a physical rollback.
     * @param minimum last confirmed term in this store
     * @throws SQLException on an older copy, a lost reservation or a conflicting replacement */
    void acquire(long minimum) throws SQLException {
        while (!replace(minimum)) {
            if (clock.remaining()==0) throw Registry.stale();
            try { Thread.sleep(100); }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw Registry.stale();
            }
        }
    }

    /** Try a single conditional ownership change.
     * @param minimum lowest previously confirmed term
     * @return false while the preceding lease is still valid
     * @throws SQLException on lost authority or storage failure */
    private boolean replace(long minimum) throws SQLException {
        return target.control(c->{
            if (clock.remaining()==0) throw Registry.stale();
            if (relation.equals("zone_store.writer")) Maintenance.permit(c,zone,owner.server());
            try (var lock=c.prepareStatement("SELECT term,deadline>clock_timestamp() FROM "+relation+" WHERE instance=? FOR UPDATE")) {
                lock.setObject(1,owner.instance());
                try (var r=lock.executeQuery()) {
                    if (!r.next() || r.getLong(1)<minimum || r.getLong(1)>=owner.term()) throw Registry.stale();
                    if (r.getBoolean(2)) return false;
                }
            }
            try (var q=c.prepareStatement("""
                    UPDATE %s SET server=?,boot=?,activation=?,term=?,
                    deadline=clock_timestamp()+?*interval '1 millisecond'
                    WHERE instance=? AND revision=? AND zone=? AND term<? AND deadline<=clock_timestamp()
                    """.formatted(relation))) {
                q.setObject(1,owner.server());
                q.setObject(2,owner.boot());
                q.setObject(3,owner.activation());
                q.setLong(4,owner.term());
                q.setLong(5,clock.remaining());
                q.setObject(6,owner.instance());
                q.setLong(7,owner.revision());
                q.setString(8,zone);
                q.setLong(9,owner.term());
                if (q.executeUpdate()!=1 || clock.remaining()==0) throw Registry.stale();
            }
            return true;
        });
    }

    /** Renew a live term or end it permanently.
     * @param release expire instead of renewing
     * @throws SQLException if the current term is no longer available */
    void update(boolean release) throws SQLException {
        target.control(c->{
            try (var lock=c.prepareStatement("SELECT 1 FROM "+relation+" WHERE "+Registry.MATCH+" FOR UPDATE")) {
                Registry.bind(lock,1,owner);
                try (var r=lock.executeQuery()) { if (!r.next()) throw Registry.stale(); }
            }
            try (var q=c.prepareStatement("UPDATE "+relation+" SET deadline=clock_timestamp()"
                    +(release?"":"+interval '30 seconds'")+" WHERE "+Registry.MATCH+" AND deadline>clock_timestamp()")) {
                Registry.bind(q,1,owner);
                if (q.executeUpdate()!=1) throw Registry.stale();
            }
            return null;
        });
    }

    /** Check execution authority on the connection that performs the work and commits it.
     * @param c booking transaction
     * @throws SQLException if local or target authority has expired */
    public void check(Connection c) throws SQLException {
        if (!clock.valid()) throw Registry.stale();
        try (var q=c.prepareStatement("SELECT 1 FROM "+relation+" WHERE "+Registry.MATCH+
                " AND deadline>clock_timestamp() FOR SHARE")) {
            Registry.bind(q,1,owner);
            try (var rows=q.executeQuery()) {
                if (!rows.next() || !clock.valid()) {
                    clock.stop();
                    throw Registry.stale();
                }
            }
        }
    }

    /** Check the bound database independently of the booking connection.
     * @throws SQLException on unavailability or lost ownership */
    void probe() throws SQLException { target.execute(c->null,this); }

    /** Serialize credential changes and logins with the same account row. Keep password changes
     * on the serving node. Global flag changes use the separate account revision.
     * @param c booking transaction
     * @param id verified account
     * @param claim acquire local authority for a new session
     * @return the pending passage instead of granting control, otherwise null
     * @throws SQLException on store failure
     * @throws IllegalArgumentException on unknown account
     * @throws IllegalStateException if another server still holds this account */
    public Passages.Pending account(Connection c,UUID id,boolean claim) throws SQLException {
        try (var q=c.prepareStatement("SELECT 1 FROM accounts.account WHERE id=? FOR UPDATE")) {
            q.setObject(1,id);
            try (var r=q.executeQuery()) {
                if (!r.next()) throw new IllegalArgumentException("Unbekanntes Konto.");
            }
        }
        try (var q=c.prepareStatement("""
                SELECT 1 FROM zone_store.account_owner a JOIN zone_store.writer w USING(instance,boot)
                WHERE a.account=? AND a.boot<>? AND w.deadline>clock_timestamp()
                """)) {
            q.setObject(1,id);
            q.setObject(2,owner.boot());
            try (var r=q.executeQuery()) {
                if (r.next()) throw new IllegalStateException("Konto auf anderem Server aktiv.");
            }
        }
        if (claim) {
            var trip=Passages.pending(c,id);
            if (trip!=null) return trip;
            try (var q=c.prepareStatement("""
                    INSERT INTO zone_store.account_owner(account,instance,boot) VALUES(?,?,?)
                    ON CONFLICT(account) DO UPDATE SET instance=excluded.instance,boot=excluded.boot
                    """)) {
                q.setObject(1,id);
                q.setObject(2,owner.instance());
                q.setObject(3,owner.boot());
                q.executeUpdate();
            }
        } else Passages.invalidate(c,id);
        return null;
    }

    /** Release the last game or web session for this account.
     * @param id account leaving this process
     * @throws IllegalStateException when the release must be retried */
    public void leave(UUID id) {
        try {
            target.transaction(c->{
                try (var q=c.prepareStatement("DELETE FROM zone_store.account_owner WHERE account=? AND boot=?")) {
                    q.setObject(1,id);
                    q.setObject(2,owner.boot());
                    q.executeUpdate();
                }
                return null;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Kontofreigabe fehlgeschlagen."); }
    }
}
