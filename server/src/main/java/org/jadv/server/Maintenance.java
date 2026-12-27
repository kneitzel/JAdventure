package org.jadv.server;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.jadv.server.Orders.*;

/** One durable interruption at a time, independent of the lifetime of the confirming browser.
 * @param revision compare-and-set edition, including releases
 * @param plan administrator receipt, null during normal operation
 * @param scope stopped unit
 * @param route originally selected simulation
 * @param server originally selected host, null in standalone mode
 * @param due UTC milliseconds for the last permitted operation boundary
 * @param origin original database location fingerprint
 * @param restored isolated copy awaiting approval */
record Maintenance(long revision,UUID plan,Scope scope,String route,UUID server,long due,String origin,UUID restored) {
    /** Idempotent even when H2 commits DDL before the schema history row. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS accounts.maintenance(
                id INTEGER PRIMARY KEY CHECK(id=1), revision BIGINT NOT NULL, plan UUID, scope VARCHAR(24) NOT NULL,
                route VARCHAR(128), server UUID, due BIGINT NOT NULL, origin VARCHAR(64), restored UUID)
            """,
            "INSERT INTO accounts.maintenance SELECT 1,0,NULL,'OPEN',NULL,NULL,0,NULL,NULL WHERE NOT EXISTS (SELECT 1 FROM accounts.maintenance WHERE id=1)",
            """
            CREATE TABLE IF NOT EXISTS accounts.standalone(
                id INTEGER PRIMARY KEY CHECK(id=1), boot UUID NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS accounts.starting(
                id UUID PRIMARY KEY, expires TIMESTAMP WITH TIME ZONE NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS accounts.shutdown_record(
                plan UUID NOT NULL, activation UUID NOT NULL, destination VARCHAR(128) NOT NULL,
                state VARCHAR(16) NOT NULL, observed BIGINT NOT NULL, installation VARCHAR(64), PRIMARY KEY(plan,activation))
            ""","""
            CREATE TABLE IF NOT EXISTS accounts.reopen_record(
                plan UUID PRIMARY KEY, actor UUID NOT NULL, approved BIGINT NOT NULL, reconciliation VARCHAR(160) NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS accounts.restore_record(
                generation UUID PRIMARY KEY, plan UUID NOT NULL, manifest VARCHAR(64) NOT NULL, captured BIGINT NOT NULL,
                inspected BIGINT NOT NULL, elapsed BIGINT NOT NULL, approved BIGINT, actor UUID, reconciliation VARCHAR(160))
            """);

    /** Restrict common changes to a deployment-wide stop. */
    enum Scope {
        /** No maintenance scheduled. */ OPEN,
        /** One route including its potential replacements. */ INSTANCE,
        /** One host including its additional simulations. */ SERVER,
        /** All roles and stores. */ DEPLOYMENT
    }

    /** Preview data independent of a later deployment.
     * @param scope affected unit
     * @param seconds warning period
     * @param revision interruption edition
     * @param common incompatible shared change */
    record Request(Scope scope,int seconds,long revision,boolean common) {
        /** Parse the entire argument, rejecting unsupported updates.
         * @param value comma-separated request from the operator form
         * @return fixed decision
         * @throws IllegalArgumentException on unsafe scope or unsupported delay */
        static Request parse(String value) {
            var fields=value.split(",",-1);
            if (fields.length!=4 || !fields[1].matches("[1-9][0-9]{0,4}") || !fields[2].matches("0|[1-9][0-9]{0,17}"))
                throw conflict();
            var scope=Scope.valueOf(fields[0]);
            int seconds=Integer.parseInt(fields[1]);
            boolean common="COMMON".equals(fields[3]);
            if (scope==Scope.OPEN || seconds>86400 || (common?scope!=Scope.DEPLOYMENT:!"COMPATIBLE".equals(fields[3])))
                throw conflict();
            return new Request(scope,seconds,Long.parseLong(fields[2]),common);
        }
    }

    /** Read the scheduling barrier on the booking store.
     * @param c current transaction
     * @param lock serialize with activation or release
     * @return current confirmed plan
     * @throws SQLException on missing or inconsistent state */
    static Maintenance read(Connection c,boolean lock) throws SQLException {
        try (var sql=c.createStatement();var row=sql.executeQuery(
                "SELECT revision,plan,scope,route,server,due,origin,restored FROM accounts.maintenance WHERE id=1"+(lock?" FOR UPDATE":""))) {
            if (!row.next()) throw Registry.stale();
            var result=new Maintenance(row.getLong(1),row.getObject(2,UUID.class),Scope.valueOf(row.getString(3)),
                    row.getString(4),row.getObject(5,UUID.class),row.getLong(6),row.getString(7),row.getObject(8,UUID.class));
            if ((result.plan==null)!=(result.scope==Scope.OPEN) || result.restored!=null && result.scope!=Scope.DEPLOYMENT)
                throw Registry.stale();
            return result;
        }
    }

    /** Verify all new contracts without modifying the inspected database.
     * @param c inspected deployment
     * @throws SQLException on incomplete installation */
    static void verify(Connection c) throws SQLException {
        read(c,false);
        try (var sql=c.createStatement()) {
            sql.executeQuery("SELECT id,boot FROM accounts.standalone WHERE 1=0").close();
            sql.executeQuery("SELECT id,expires FROM accounts.starting WHERE 1=0").close();
            sql.executeQuery("SELECT plan,activation,destination,state,observed,installation FROM accounts.shutdown_record WHERE 1=0").close();
            sql.executeQuery("SELECT plan,actor,approved,reconciliation FROM accounts.reopen_record WHERE 1=0").close();
            sql.executeQuery("SELECT generation,plan,manifest,captured,inspected,elapsed,approved,actor,reconciliation FROM accounts.restore_record WHERE 1=0").close();
        }
    }

    /** Evaluate ownership against the original scope even after a process was replaced.
     * @param name route
     * @param host reviewed server or null on standalone
     * @return whether the barrier applies */
    boolean covers(String name,UUID host) {
        return switch (scope) {
            case OPEN -> false;
            case INSTANCE -> route.equals(name);
            case SERVER -> java.util.Objects.equals(server,host);
            case DEPLOYMENT -> true;
        };
    }

    /** Never bootstrap, migrate or move a generation awaiting a decision.
     * @param c booking transaction on an enrolled installation
     * @throws SQLException on isolation or a copy still carrying the old barrier */
    static void original(Connection c) throws SQLException {
        var current=read(c,false);
        if (current.restored!=null || current.plan!=null && !location(c).equals(current.origin)) throw Registry.stale();
    }

    /** Decide a new admission before committing a login or starting a local journey.
     * @param db responsible activation
     * @param c booking transaction
     * @throws SQLException on unavailable maintenance state
     * @throws IllegalStateException on a closed destination */
    static void requireEntry(Database db,Connection c) throws SQLException {
        var fence=db.fence;
        var current=read(c,false);
        if (current.covers(fence==null?"Einzelserver":fence.zone,fence==null?null:fence.owner.server()))
            throw new IllegalStateException("Wartung angekündigt. Keine neuen Eintritte.");
    }

    /** Recheck a new writer inside the same transaction that will install it.
     * @param c booking transaction
     * @param zone assigned route
     * @param host current process identity
     * @throws SQLException if an announcement excludes this start */
    static void permit(Connection c,String zone,UUID host) throws SQLException {
        var current=read(c,true);
        if (current.covers(zone,host) || current.scope==Scope.INSTANCE && !current.route.contains("/")
                && java.util.Objects.equals(host,current.server)) throw Registry.stale();
    }

    /** Bridge the short interval between reserving a directory slot and installing the booking fence.
     * An interrupted startup can defer a new plan for at most one start window.
     * @param database common booking storage
     * @param id transient attempt */
    record Startup(Database database,UUID id) implements AutoCloseable {
        /** Leave no transaction or pool loan open while loading.
         * @param db booking database
         * @param route proposed assignment
         * @param host proposed server
         * @return bounded exclusion
         * @throws SQLException on conflicting maintenance */
        static Startup begin(Database db,String route,UUID host) throws SQLException {
            var id=UUID.randomUUID();
            return db.control(c->{
                permit(c,route,host);
                try (var sql=c.createStatement()) {
                    sql.executeUpdate("DELETE FROM accounts.starting WHERE expires<=clock_timestamp()");
                }
                try (var q=c.prepareStatement("INSERT INTO accounts.starting VALUES(?,clock_timestamp()+interval '60 seconds')")) {
                    q.setObject(1,id);
                    q.executeUpdate();
                }
                return new Startup(db,id);
            });
        }

        /** Finish the attempt. Expiry is the fallback after a connection loss. */
        @Override public void close() {
            try {
                database.control(c->{
                    try (var q=c.prepareStatement("DELETE FROM accounts.starting WHERE id=?")) {
                        q.setObject(1,id);
                        q.executeUpdate();
                    }
                    return null;
                });
            } catch (SQLException failure) { System.err.println("Startfenster bis zum Fristende gesperrt."); }
        }
    }

    /** Check the original activation before queueing work behind an active barrier.
     * @param c booking transaction holding the maintenance lock
     * @param target original preview subject
     * @return whether the owner can still execute this order
     * @throws SQLException on unavailable ownership state */
    boolean allows(Connection c,Target target) throws SQLException {
        if (scope==Scope.OPEN) return true;
        if (scope==Scope.DEPLOYMENT) return false;
        try (var q=c.prepareStatement("SELECT 1 FROM accounts.shutdown_record WHERE plan=? AND activation=?")) {
            q.setObject(1,plan);
            q.setObject(2,target.activation());
            try (var r=q.executeQuery()) { return !r.next(); }
        }
    }

    /** Keep reminders constant within each warning interval to avoid repeated client toasts.
     * @param now UTC milliseconds
     * @return player notice without operational details */
    String notice(long now) {
        if (plan==null) return "";
        long remaining=due-now;
        if (remaining<=0) return "Wartung beginnt. Spielstand wird gesichert.";
        return "Wartung um "+Instant.ofEpochMilli(due)+(remaining<=60_000?" · Höchstens eine Minute.":
                remaining<=300_000?" · Höchstens fünf Minuten.":" · Bitte Spiel beenden.");
    }

    /** Describe the plan separately from the success of each checkpoint.
     * @param c operation read
     * @return dashboard summary
     * @throws SQLException on missing progress */
    String summary(Connection c) throws SQLException {
        if (plan==null) return "Keine Wartung geplant.";
        var text=new StringBuilder("Wartung ").append(plan).append(" · ").append(scope).append(" · ").append(route)
                .append(" · ").append(Instant.ofEpochMilli(due));
        try (var q=c.prepareStatement("SELECT destination,state,observed FROM accounts.shutdown_record WHERE plan=? ORDER BY destination")) {
            q.setObject(1,plan);
            try (var rows=q.executeQuery()) {
                while (rows.next()) text.append('\n').append(rows.getString(1)).append(" · ").append(rows.getString(2))
                        .append(" · ").append(Instant.ofEpochMilli(rows.getLong(3)));
            }
        }
        return text.toString();
    }

    /** Serialize the announcement with all new booking grants. Never silently stop other instances for one public route.
     * @param c booking transaction holding the administrator lock
     * @param order confirmed preview
     * @param local actual process for a standalone deployment
     * @throws SQLException on unavailable storage
     * @throws IllegalArgumentException on changed activation, revision or scope */
    static void schedule(Connection c,Order order,Target local) throws SQLException {
        var request=Request.parse(order.argument());
        var previous=read(c,true);
        if (previous.plan!=null || previous.revision!=request.revision) throw conflict();
        var target=order.target();
        boolean single="Einzelserver".equals(target.route());
        UUID host=null;
        if (single) {
            if (!target.equals(local)) throw conflict();
        } else try (var q=c.prepareStatement("""
                SELECT server FROM zone_store.writer WHERE zone=? AND activation=? AND term=? AND deadline>clock_timestamp() FOR UPDATE
                """)) {
            q.setString(1,target.route());
            q.setObject(2,target.activation());
            q.setLong(3,target.term());
            try (var rows=q.executeQuery()) {
                if (!rows.next()) throw conflict();
                host=rows.getObject(1,UUID.class);
            }
        }
        if (!single) try (var sql=c.createStatement();var row=sql.executeQuery(
                "SELECT 1 FROM accounts.starting WHERE expires>clock_timestamp()")) {
            if (row.next()) throw conflict();
        }
        long now=System.currentTimeMillis();
        if (!order.valid(now)) throw conflict();
        var plan=new Maintenance(previous.revision+1,order.id(),request.scope,target.route(),host,
                now+request.seconds*1000L,location(c),null);
        try (var q=c.prepareStatement("UPDATE accounts.maintenance SET revision=?,plan=?,scope=?,route=?,server=?,due=?,origin=? WHERE id=1")) {
            q.setLong(1,plan.revision);
            q.setObject(2,plan.plan);
            q.setString(3,plan.scope.name());
            q.setString(4,plan.route);
            q.setObject(5,host);
            q.setLong(6,plan.due);
            q.setString(7,plan.origin);
            q.executeUpdate();
        }
        if (single) plan.add(c,target.route(),target.activation(),now);
        else try (var sql=c.createStatement();var rows=sql.executeQuery(
                "SELECT zone,server,activation FROM zone_store.writer WHERE deadline>clock_timestamp()")) {
            while (rows.next()) {
                String name=rows.getString(1);
                var server=rows.getObject(2,UUID.class);
                if (plan.covers(name,server)) plan.add(c,name,rows.getObject(3,UUID.class),now);
                else if (plan.scope==Scope.INSTANCE && !plan.route.contains("/") && server.equals(host)) throw conflict();
            }
        }
        if (plan.scope==Scope.DEPLOYMENT) {
            // Earlier activations cannot confirm transient actions or execute them again.
            try (var q=c.prepareStatement("""
                    UPDATE accounts.operation SET outcome='BEENDET',completed=? WHERE outcome='AUSSTEHEND'
                    AND activation NOT IN (SELECT activation FROM accounts.shutdown_record WHERE plan=?)
                    """)) {
                q.setLong(1,now);
                q.setObject(2,plan.plan);
                q.executeUpdate();
            }
        }
    }

    /** Bind release to the original database, independently of copied logical identities.
     * @param c original or isolated booking store
     * @return fingerprint without an address in clear text
     * @throws SQLException on missing location */
    static String location(Connection c) throws SQLException {
        boolean h2=c.getMetaData().getDatabaseProductName().equals("H2");
        try (var sql=c.createStatement();var row=sql.executeQuery(h2?"SELECT DATABASE_PATH()":
                "SELECT current_database() || ':' || oid::text || ':' || inet_server_addr() || ':' || inet_server_port() FROM pg_database WHERE datname=current_database()")) {
            if (!row.next() || row.getString(1)==null) throw Registry.stale();
            try {
                var sha=java.security.MessageDigest.getInstance("SHA-256");
                return java.util.HexFormat.of().formatHex(sha.digest(row.getString(1).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            } catch (java.security.NoSuchAlgorithmException missing) { throw new IllegalStateException(missing); }
        }
    }

    /** Require positive evidence for each activation at confirmation time.
     * @param c booking transaction
     * @param name route
     * @param activation current generation
     * @param now announcement time
     * @throws SQLException on missing proof slot */
    private void add(Connection c,String name,UUID activation,long now) throws SQLException {
        try (var q=c.prepareStatement("INSERT INTO accounts.shutdown_record VALUES(?,?,?,'ANGEKÜNDIGT',?,NULL)")) {
            q.setObject(1,plan);
            q.setObject(2,activation);
            q.setString(3,name);
            q.setLong(4,now);
            q.executeUpdate();
        }
    }

    /** Persist only a bounded status, never an exception or secret.
     * @param c local transaction under the original writer
     * @param activation assigned generation
     * @param installation writer settings and runtime digest
     * @param saved successful checkpoint
     * @throws SQLException on missing assignment */
    void record(Connection c,UUID activation,String installation,boolean saved) throws SQLException {
        try (var q=c.prepareStatement("UPDATE accounts.shutdown_record SET state=?,observed=?,installation=? WHERE plan=? AND activation=?")) {
            q.setString(1,saved?"GESICHERT":"FEHLGESCHLAGEN");
            q.setLong(2,System.currentTimeMillis());
            q.setString(3,installation);
            q.setObject(4,plan);
            q.setObject(5,activation);
            if (q.executeUpdate()!=1) throw Registry.stale();
        }
    }
}
