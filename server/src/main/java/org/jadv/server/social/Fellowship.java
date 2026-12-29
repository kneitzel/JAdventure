package org.jadv.server.social;

import java.sql.SQLException;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Consumer;
import org.jadv.server.cluster.ZoneTransactions;
import org.jadv.server.cluster.Registry;

/** Serializes group transitions in the common booking store. The snapshot contains no session credentials.
 * @param db ordinary fenced booking pool
 * @param clock server clock
 * @param limit configured number of seats */
public record Fellowship(ZoneTransactions db,Clock clock,int limit) {
    /** One detached copy. A caller may publish it only after successful commit.
     * @param revision monotone deployment revision
     * @param groups complete state after validation */
    record Snapshot(long revision,Groups groups) {}

    /** Compare only the activation of this exact simulation.
     * @param activation last recorded assignment
     * @return true for a current local visitor */
    boolean local(UUID activation) {
        return db.fence()!=null && db.fence().getOwner().activation().equals(activation);
    }

    /** Reconcile writer deadlines by database time and social deadlines by the server clock.
     * @param revision previous projection
     * @return a confirmed copy or null when nothing changed
     * @throws IllegalStateException if the store cannot confirm the transaction */
    Snapshot read(long revision) { return write(null,revision,null); }

    /** Execute a command after comparing the affected visitor and any displayed revision.
     * @param visitor local character
     * @param expected nonnegative for a social action, ENTER, LIFECYCLE or REPLAY otherwise
     * @param action validated local group transition
     * @return committed state
     * @throws IllegalArgumentException on a stale basis or invalid operation
     * @throws IllegalStateException if the store cannot confirm the transaction */
    Snapshot change(UUID visitor,long expected,Consumer<Groups> action) {
        return write(visitor,expected,action);
    }

    /** Acquire a fresh seat identity. */
    static final long ENTER=-1;
    /** Require a matching activation on resumption or travel. */
    static final long LIFECYCLE=-2;
    /** Skip delayed disconnects, withdrawals and combat changes once the activation no longer owns the actor. */
    static final long REPLAY=-3;

    /** Load only current per-character preferences. Keep ignored names out of the roster and peer payloads.
     * @param c booking transaction
     * @param board detached social state
     * @throws SQLException on unavailable preferences */
    private static void preferences(java.sql.Connection c,Groups board) throws SQLException {
        var ids=board.visitors();
        if (ids.length==0) return;
        var array=c.createArrayOf("uuid",ids);
        try (var q=c.prepareStatement("SELECT hero,name_key FROM accounts.silence WHERE hero=ANY(?)")) {
            q.setArray(1,array);
            try (var r=q.executeQuery()) {
                while (r.next()) board.ignored.computeIfAbsent(r.getObject(1,UUID.class),k->new java.util.HashSet<>())
                        .add(r.getString(2));
            }
        } finally { array.free(); }
    }

    /** Replace one bounded list within its revision change.
     * @param c booking transaction
     * @param id verified owner
     * @param names normalized keys
     * @throws SQLException on unavailable preferences */
    private static void store(java.sql.Connection c,UUID id,java.util.Set<String> names) throws SQLException {
        try (var clear=c.prepareStatement("DELETE FROM accounts.silence WHERE hero=?");
             var add=c.prepareStatement("INSERT INTO accounts.silence VALUES(?,?)")) {
            clear.setObject(1,id);
            clear.executeUpdate();
            for (var name:names) {
                add.setObject(1,id);
                add.setString(2,name);
                add.addBatch();
            }
            if (!names.isEmpty()) add.executeBatch();
        }
    }

    /** Run only the detached roster mutation under the lock. Never read a second database or call an external service.
     * @param visitor controlled character or null to refresh
     * @param expected caller's observed state
     * @param action optional mutation
     * @return committed snapshot or null on an unchanged read
     * @throws IllegalArgumentException on a stale basis or invalid operation
     * @throws IllegalStateException if the store cannot confirm the transaction */
    private Snapshot write(UUID visitor,long expected,Consumer<Groups> action) {
        try {
            return db.transaction(c->update(c,visitor,expected,action));
        } catch (SQLException failure) {
            throw new IllegalStateException("Gruppenstand nicht bestätigt.",failure);
        }
    }

    /** Serialize the last group decision with the fare and invalidate both directions of open invitations.
     * @param c active booking transaction
     * @param hero departing visitor
     * @throws SQLException on failed roster access
     * @throws IllegalArgumentException on a changed owner or completed admission */
    public void depart(java.sql.Connection c,UUID hero) throws SQLException {
        update(c,hero,LIFECYCLE,board->{
            if (board.identity(hero)!=null)
                throw new IllegalArgumentException("Vor dem Serverwechsel die Gruppe verlassen.");
            board.exit(hero);
        });
    }

    /** Serialize a single roster transition on the supplied connection.
     * @param c active booking transaction
     * @param visitor local actor or null on refresh
     * @param expected displayed revision or lifecycle operation
     * @param action detached mutation or null
     * @return detached snapshot or null for an unchanged read
     * @throws SQLException on failed storage access
     * @throws IllegalArgumentException on a stale or rejected transition */
    private Snapshot update(java.sql.Connection c,UUID visitor,long expected,Consumer<Groups> action) throws SQLException {
        String previous;
        long revision;
        try (var sql=c.createStatement();var row=sql.executeQuery(
                "SELECT revision,roster FROM accounts.fellowship WHERE id=1 FOR UPDATE")) {
            if (!row.next()) throw Registry.stale();
            revision=row.getLong(1);
            previous=row.getString(2);
        }
        if (action!=null && expected>=0 && expected!=revision)
            throw new IllegalArgumentException("Gruppe geändert. Neu laden.");
        var active=new java.util.HashMap<UUID,Registry.Owner>();
        try (var sql=c.createStatement();var rows=sql.executeQuery(
                "SELECT activation,instance,server,boot,term,revision FROM zone_store.writer WHERE deadline>clock_timestamp()")) {
            while (rows.next()) active.put(rows.getObject(1,UUID.class),new Registry.Owner(
                    rows.getObject(2,UUID.class),rows.getObject(3,UUID.class),rows.getObject(4,UUID.class),
                    rows.getObject(1,UUID.class),rows.getLong(5),rows.getLong(6)));
        }
        var board=Groups.Codec.restore(clock,limit,previous,active.keySet());
        board.servers.putAll(active);
        board.reconcile(active.keySet());
        if (action!=null && expected==ENTER) board.checkOwner(visitor,db.fence().getOwner().activation(),true);
        if (expected==ENTER) action.accept(board);
        boolean load=action!=null || revision!=expected;
        if (load) preferences(c,board);
        var former=visitor==null?java.util.Set.<String>of():java.util.Set.copyOf(
                board.ignored.getOrDefault(visitor,java.util.Set.of()));
        if (action!=null && expected!=ENTER && (expected!=REPLAY || board.owned(visitor,db.fence().getOwner().activation()))) {
            board.checkOwner(visitor,db.fence().getOwner().activation(),false);
            action.accept(board);
        }
        String current=Groups.Codec.encode(board);
        if (action==null && previous.equals(current) && revision==expected) return null;
        var names=visitor==null?former:board.ignored.getOrDefault(visitor,java.util.Set.of());
        if (action!=null && !former.equals(names)) store(c,visitor,names);
        if (!load) preferences(c,board);
        if (!previous.equals(current) || !former.equals(names)) {
            try (var q=c.prepareStatement("UPDATE accounts.fellowship SET revision=revision+1,roster=? WHERE id=1 AND revision=?")) {
                q.setString(1,current);
                q.setLong(2,revision);
                if (q.executeUpdate()!=1) throw Registry.stale();
                revision++;
            }
        }
        return new Snapshot(revision,board);
    }
}
