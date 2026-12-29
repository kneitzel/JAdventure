package org.jadv.server.operations;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.cluster.Registry;

/** Booking-store admission, confirmation and replay for the finite web operations vocabulary. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class Orders {
    /** One minute from preview through execution, including lock waits. */
    static final long LIFETIME=60_000;

    /** One immutable, deployment-wide settings edition.
     * @param revision monotone compare-and-set number
     * @param closed no new game admissions
     * @param tracing operator may arm a temporary trace
     * @param warning short-window step alert in milliseconds */
    public record Settings(long revision,boolean closed,boolean tracing,int warning) {
        /** Keep the fixed simulation budget independent of configurable notifications.
         * @throws IllegalArgumentException on a negative revision or warning outside 5 to 100 ms */
        public Settings {
            if (revision<0 || warning<5 || warning>100) throw conflict();
        }

        /** Encode the complete allowed runtime surface.
         * @return canonical command argument */
        public String value() { return closed+","+tracing+","+warning; }

        /** Reject partial editions and unknown settings.
         * @param revision assigned next number
         * @param value complete settings
         * @return validated edition
         * @throws IllegalArgumentException on an incomplete, noncanonical or out-of-range edition */
        static Settings parse(long revision,String value) {
            var fields=value.split(",",-1);
            if (fields.length!=3) throw conflict();
            var next=new Settings(revision,Boolean.parseBoolean(fields[0]),Boolean.parseBoolean(fields[1]),Integer.parseInt(fields[2]));
            if (!next.value().equals(value)) throw conflict();
            return next;
        }
    }

    /** Stable route and non-reusable ownership coordinates.
     * @param route destination or deployment
     * @param activation running scope or zero UUID for global settings and missing reports
     * @param term ownership number or zero for settings and warning acknowledgements */
    public record Target(String route,UUID activation,long term) {}

    /** Global setting changes have no individual target. */
    public static final Target ALL=new Target("Verbund",new UUID(0,0),0);

    /** Closed actions and preview descriptions. */
    @lombok.RequiredArgsConstructor
    public enum Verb {
        /** Scheduled checkpoint. */ MAINTAIN("Wartung ankündigen, Aufnahme sperren und zum Termin sichern"),
        /** Full edition. */ SETTINGS("Laufzeitwerte auf allen Servern ersetzen"),
        /** Freeze. */ PAUSE("Schritte und Eingaben der Instanz aussetzen"),
        /** Continue. */ RESUME("Betriebspause aufheben, Schutzsperren bleiben aktiv"),
        /** Proof only. */ RECHECK("Offene Belege früher prüfen, keine neue Buchung"),
        /** Mandatory predicates remain closed. */ BLOCK("Zuordnung sperren und Timer entfernen"),
        /** Operator review. */ RELEASE("Zuordnung nach Prüfung wieder freigeben"),
        /** Time and count limited. */ TRACE("Diagnose für höchstens fünf Minuten oder 10.000 Einträge starten"),
        /** Early close. */ FINISH("Laufende Diagnose beenden"),
        /** No recovery transition. */ ACK("Warnung bestätigen, Ursache bleibt offen"),
        /** Audited read. */ EXPORT("Bereinigten Ursachenbaum herunterladen"),
        /** Audited read. */ DETAIL("Messdetails anzeigen");

        /** Effect in the operator's language. */
        @lombok.Getter
        private final String effect;
    }

    /** Validated scope, shared by preview, confirmation and execution.
     * @param level observed level generation or empty
     * @param filter assignment, receipt or operation key */
    record Scope(String level,String filter) {
        /** Reject an ambiguous target instead of silently ignoring suffixes.
         * @param verb selected command
         * @param value submitted argument
         * @return validated selector
         * @throws IllegalArgumentException on unknown shape */
        static Scope parse(Verb verb,String value) {
            var fields=value.split("/",-1);
            String filter=fields.length==2?fields[1]:"";
            switch (verb) {
                case TRACE,BLOCK,RELEASE,PAUSE,RESUME -> {
                    if (fields.length>2 || !fields[0].matches("(grenzland|drachenwiese)@[1-9][0-9]*")
                            || fields.length==2 && (filter.isEmpty() || verb==Verb.PAUSE || verb==Verb.RESUME)
                            || (verb==Verb.BLOCK || verb==Verb.RELEASE) && filter.isEmpty()) throw conflict();
                    if (verb==Verb.TRACE && filter.startsWith("#")) UUID.fromString(filter.substring(1));
                    else if (!filter.matches("[a-zA-Z0-9_.-]{0,64}")) throw conflict();
                    return new Scope(fields[0],filter);
                }
                case ACK,FINISH,EXPORT -> UUID.fromString(value);
                case DETAIL -> { if (Long.parseLong(value)<=0) throw conflict(); }
                case RECHECK -> { if (!value.isEmpty()) throw conflict(); }
                case MAINTAIN -> Maintenance.Request.parse(value);
                case SETTINGS -> Settings.parse(0,value);
            }
            return new Scope("",value);
        }
    }

    /** Stable receipt values shared by database and UI. */
    public enum Outcome {
        /** Authorized read. */ GELESEN,
        /** Unconfirmed preview. */ VORSCHAU,
        /** Superseded target or basis. */ VERALTET,
        /** Expired preview. */ ABGELAUFEN,
        /** Edition committed. */ SOLL,
        /** Execution not yet acknowledged. */ AUSSTEHEND,
        /** Owner stopped before confirmation. No continuing local effect or automatic replay. */ BEENDET,
        /** Confirmed by the owner. */ AUSGEFÜHRT,
        /** Grant revoked. */ RECHT_ENTZOGEN
    }

    /** Immutable request and receipt returned after commit.
     * @param id idempotency key
     * @param actor operator identity
     * @param authority observed account epoch
     * @param created preview time
     * @param verb selected action
     * @param reason purpose, never exported
     * @param target original scope
     * @param revision expected control or settings edition, or warning start in UTC milliseconds for ACK
     * @param argument typed per verb
     * @param outcome durable progress */
    public record Order(UUID id,UUID actor,long authority,long created,Verb verb,String reason,Target target,
                 long revision,String argument,Outcome outcome) {
        /** Reject silent actions and avoid storing control characters.
         * @throws IllegalArgumentException on a missing reason, unsafe text or invalid scope */
        public Order {
            Scope.parse(verb,argument);
            reason=reason.strip();
            if (reason.isEmpty() || reason.length()>160 || reason.chars().anyMatch(Character::isISOControl)
                    || argument.length()>240 || argument.chars().anyMatch(Character::isISOControl)) throw conflict();
        }

        /** Bound consent and remote execution by the same deadline.
         * @param now UTC milliseconds
         * @return valid interval */
        public boolean valid(long now) { return created<=now && now-created<LIFETIME; }
    }

    /** Report an outdated form without echoing any submitted text.
     * @return operator-facing conflict */
    public static IllegalArgumentException conflict() {
        return new IllegalArgumentException("Angaben, Ziel oder Basis geändert. Übersicht neu laden.");
    }

    /** Read a single complete deployment edition.
     * @param c booking transaction
     * @param lock serialize an update
     * @return desired settings
     * @throws SQLException on unavailable configuration */
    public static Settings desired(Connection c,boolean lock) throws SQLException {
        try (var q=c.createStatement();var row=q.executeQuery(
                "SELECT revision,closed,tracing,warning FROM accounts.preferences WHERE id=1"+(lock?" FOR UPDATE":""))) {
            if (!row.next()) throw Registry.stale();
            return new Settings(row.getLong(1),row.getBoolean(2),row.getBoolean(3),row.getInt(4));
        }
    }

    /** Read an immutable receipt from a query.
     * @param r current operation
     * @return stored request
     * @throws SQLException on storage failure */
    static Order read(ResultSet r) throws SQLException {
        return new Order(r.getObject("id",UUID.class),r.getObject("actor",UUID.class),r.getLong("authority"),
                r.getLong("created"),Verb.valueOf(r.getString("verb")),r.getString("reason"),
                new Target(r.getString("destination"),r.getObject("activation",UUID.class),r.getLong("ownership")),
                r.getLong("revision"),r.getString("argument"),Outcome.valueOf(r.getString("outcome")));
    }

    /** Resolve the original immutable arguments, ignoring anything reposted with a confirmation.
     * @param c booking transaction
     * @param id operation key
     * @return original command
     * @throws SQLException on storage failure
     * @throws IllegalArgumentException when no receipt exists */
    public static Order find(Connection c,UUID id) throws SQLException {
        try (var q=c.prepareStatement("SELECT * FROM accounts.operation WHERE id=? FOR UPDATE")) {
            q.setObject(1,id);
            try (var r=q.executeQuery()) {
                if (!r.next()) throw conflict();
                return read(r);
            }
        }
    }

    /** Record a preview or an audited access atomically with the protected read.
     * @param c booking transaction
     * @param user authenticated operator
     * @param now UTC milliseconds
     * @param verb operation
     * @param reason purpose
     * @param target exact activation, missing route or deployment
     * @param revision displayed edition or warning start in UTC milliseconds for ACK
     * @param argument checked scope
     * @return operation
     * @throws SQLException on unavailable audit
     * @throws IllegalArgumentException on a stale basis or invalid operation
     * @throws SecurityException on revoked or missing authority */
    public static Order create(Connection c,Accounts.User user,long now,Verb verb,String reason,Target target,long revision,
                        String argument) throws SQLException {
        Accounts.operator(c,user.id(),user.authority());
        boolean access=verb==Verb.DETAIL || verb==Verb.EXPORT;
        var order=new Order(UUID.randomUUID(),user.id(),user.authority(),now,verb,reason,target,revision,argument,
                access?Outcome.GELESEN:Outcome.VORSCHAU);
        if (verb==Verb.SETTINGS) {
            if (!target.equals(ALL) || desired(c,false).revision!=revision) throw conflict();
            Settings.parse(revision+1,argument);
        } else if (!access && verb!=Verb.ACK && !current(c,order,now)) throw conflict();
        if (verb==Verb.MAINTAIN) {
            var barrier=Maintenance.read(c,false);
            if (barrier.plan()!=null || barrier.revision()!=Maintenance.Request.parse(argument).revision()) throw conflict();
        }
        try (var q=c.prepareStatement("INSERT INTO accounts.operation VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            q.setObject(1,order.id);
            q.setObject(2,user.id());
            q.setLong(3,user.authority());
            q.setLong(4,now);
            q.setString(5,verb.name());
            q.setString(6,order.reason);
            q.setString(7,target.route);
            q.setObject(8,target.activation);
            q.setLong(9,target.term);
            q.setLong(10,revision);
            q.setString(11,argument);
            q.setString(12,order.outcome.name());
            q.setObject(13,access?now:null);
            q.executeUpdate();
        }
        return order;
    }

    /** Compare against the newest report, then independently fence any actual execution.
     * @param c booking transaction
     * @param order stored command
     * @param now UTC milliseconds
     * @return still matches a recent observation
     * @throws SQLException on missing storage */
    private static boolean current(Connection c,Order order,long now) throws SQLException {
        try (var q=c.prepareStatement("""
                SELECT activation,ownership,revision,observed,instances FROM accounts.sample
                WHERE destination=? ORDER BY observed DESC FETCH FIRST ROW ONLY
                """)) {
            q.setString(1,order.target.route);
            try (var r=q.executeQuery()) {
                var scope=Scope.parse(order.verb,order.argument);
                return r.next() && (scope.level.isEmpty() || java.util.List.of(r.getString(5).split(" ")).contains(scope.level))
                        && order.target.activation.equals(r.getObject(1,UUID.class)) && order.target.term==r.getLong(2)
                        && order.revision==r.getLong(3) && Monitor.fresh(r.getLong(4),now);
            }
        }
    }

    /** Recheck the actor under lock. Never re-enqueue on a second confirmation.
     * @param c booking transaction
     * @param user current administrator
     * @param id operation
     * @param now UTC milliseconds
     * @param local activation serving the web form
     * @return authoritative receipt
     * @throws SQLException on missing storage
     * @throws IllegalArgumentException on a stale basis or invalid operation
     * @throws SecurityException on a different operator or authority revision */
    public static Order confirm(Connection c,Accounts.User user,UUID id,long now,Target local) throws SQLException {
        var order=find(c,id);
        if (!order.actor.equals(user.id())) throw new SecurityException();
        Accounts.operator(c,user.id(),order.authority);
        if (order.outcome!=Outcome.VORSCHAU) return order;
        Outcome state=Outcome.VERALTET;
        now=Math.max(now,System.currentTimeMillis());
        if (order.valid(now)) {
            if (order.verb==Verb.SETTINGS) {
                if (Maintenance.read(c,true).plan()==null && desired(c,true).revision==order.revision
                        && order.valid(System.currentTimeMillis())) {
                    var next=Settings.parse(order.revision+1,order.argument);
                    try (var q=c.prepareStatement("""
                            UPDATE accounts.preferences SET revision=?,closed=?,tracing=?,warning=? WHERE id=1 AND revision=?
                            """)) {
                        q.setLong(1,next.revision);
                        q.setBoolean(2,next.closed);
                        q.setBoolean(3,next.tracing);
                        q.setInt(4,next.warning);
                        q.setLong(5,order.revision);
                        if (q.executeUpdate()!=1) throw conflict();
                        state=Outcome.SOLL;
                    }
                }
            } else if (order.verb==Verb.ACK) {
                Monitor.acknowledge(c,order,now);
                state=Outcome.AUSGEFÜHRT;
            } else if (current(c,order,now)) {
                if (order.verb==Verb.MAINTAIN) {
                    Maintenance.schedule(c,order,local);
                    state=Outcome.SOLL;
                } else if (Maintenance.read(c,true).allows(c,order.target)) state=Outcome.AUSSTEHEND;
            }
        }
        finish(c,id,state,now);
        return find(c,id);
    }

    /** Publish the receipt within its transaction.
     * @param c booking transaction
     * @param id command
     * @param outcome closed state
     * @param now UTC milliseconds
     * @throws SQLException on a lost command */
    static void finish(Connection c,UUID id,Outcome outcome,long now) throws SQLException {
        try (var q=c.prepareStatement("UPDATE accounts.operation SET outcome=?,completed=? WHERE id=?")) {
            q.setString(1,outcome.name());
            q.setObject(2,outcome==Outcome.AUSSTEHEND?null:now);
            q.setObject(3,id);
            if (q.executeUpdate()!=1) throw Registry.stale();
        }
    }
}
