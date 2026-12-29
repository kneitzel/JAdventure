package org.jadv.server.operations;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import org.jadv.server.account.Accounts;

import static org.jadv.server.operations.Orders.*;

/** Detached samples and transitions. Neither a browser nor a metrics reader invokes a simulation. */
@lombok.extern.jbosslog.JBossLog
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class Monitor {
    /** UTC sample period. */
    static final long PERIOD=5000;
    /** Maximum history per physical route. */
    static final int SLOTS=180;
    /** Time horizon for the displayed history. */
    public static final long WINDOW=PERIOD*SLOTS;
    /** Missing and future samples grant no authority. */
    static final long FRESH=15_000;
    /** Diagnostic retention in milliseconds. */
    public static final long KEEP=14*86_400_000L;

    /** Check the bounded report lifetime.
     * @param observed UTC measurement
     * @param now UTC query
     * @return valid observation */
    public static boolean fresh(long observed,long now) { return observed<=now && now-observed<FRESH; }

    /** Opaque identity for one transport, retaining no socket or session. */
    public static final class ConnectionKey {
        /** Each connection owns a fresh identity. */
        public ConnectionKey() {}
    }

    /** Active peer measurements, removed on every close. */
    @lombok.NoArgsConstructor
    public static final class Network {
        /** Unacknowledged sends indexed only while connected. */
        private final java.util.Map<ConnectionKey,Long> outstanding=new java.util.concurrent.ConcurrentHashMap<>();
        /** Retain the worst completed wait until the next sample. */
        private final java.util.concurrent.atomic.LongAccumulator peak=new java.util.concurrent.atomic.LongAccumulator(Long::max,0);
        /** Skipped snapshots. */
        @lombok.Getter
        private final LongAdder coalesced=new LongAdder();
        /** Revoked baselines. */
        @lombok.Getter
        private final LongAdder rebuild=new LongAdder();
        /** Transport interruptions. */
        @lombok.Getter
        private final LongAdder interrupted=new LongAdder();

        /** Record the first unacknowledged output.
         * @param peer owner
         * @param sent monotonic publication or zero after confirmation */
        public void waiting(ConnectionKey peer,long sent) {
            Long old=sent==0?outstanding.remove(peer):outstanding.put(peer,sent);
            if (old!=null) peak.accumulate((System.nanoTime()-old)/1_000_000);
        }

        /** Count current slow consumers without retaining identities.
         * @param alerts active conditions
         * @return detached totals */
        public String report(Set<Alert> alerts) {
            long now=System.nanoTime();
            var lag=outstanding.values().stream().mapToLong(sent->(now-sent)/1_000_000).summaryStatistics();
            long maximum=Math.max(peak.getThenReset(),lag.getMax());
            if (maximum>=1000) alerts.add(Alert.NETWORK);
            return "Netz wartend "+lag.getCount()+" älteste Ausgabe ms "+Math.max(0,lag.getMax())
                    +" Maximum ms "+maximum+" Zusammenfassungen "+coalesced.sum()+" Neuaufbau "+rebuild.sum()+" Abbrüche "+interrupted.sum()+"\n";
        }
    }

    /** Closed warning dimensions. No visitor, event or operation keys. */
    @lombok.RequiredArgsConstructor
    public enum Alert {
        /** A missing observation cannot prove ownership loss. */
        GAP("Warnung · Betriebsprobe fehlt. Prozess, Registry und Datenbankziel prüfen"),
        /** A slow receiver never pauses the simulation. */
        NETWORK("Hinweis · Ausgabe seit mindestens 1 s unbestätigt. Einzelverbindung prüfen"),
        /** A percentile alone does not adjust simulation quality. */
        STEP("Hinweis · Schrittdauer über Warnschwelle. Phasen und Stichprobe prüfen"),
        /** Already shedding optional work. */
        LOAD("Warnung · Anhaltende Last. Takt und Drosselstufe prüfen"),
        /** Shortest outstanding storage obligation. */
        SAVE5("Warnung · db1 seit über 5 s ohne Sicherung. Schreibwarteschlange prüfen"),
        /** Position and terrain share one snapshot. */
        SAVE10("Kritisch · db1 seit über 10 s ohne Positions- und Kartensicherung. Aufnahme prüfen"),
        /** Mandatory storage. */
        STORAGE("Kritisch · Sicherung gestört. Pflichtziel und Ausführungsrecht prüfen"),
        /** Verification stays separate from a second booking. */
        RECEIPT("Warnung · db1 Beleg ungeklärt. Nur Vorgangsprüfung anstoßen"),
        /** A lease can still be valid after admission becomes unsafe. */
        REGISTRY("Warnung · Registry-Meldung fehlt. Verbindung und verbleibende Berechtigung prüfen"),
        /** Pending work. */
        DELIVERY("Hinweis · db1 Folgeauftrag offen. Alter und Klärung prüfen"),
        /** Blocked assignment. */
        EXTENSION("Warnung · Zuordnung gesperrt. Version und Fehlerursache prüfen");

        /** Severity, cause and recommended action. */
        @lombok.Getter
        private final String advice;
    }

    /** Detached observations for an optional local reader.
     * @param observed UTC milliseconds
     * @param target serving activation
     * @param applied runtime edition
     * @param revision control epoch
     * @param instances space-delimited live level generations
     * @param summary deployment row
     * @param details bounded metrics
     * @param alerts active conditions */
    public record Sample(long observed,Target target,long applied,long revision,String instances,String summary,String details,Set<Alert> alerts) {
        /** Copy mutable conditions before releasing the lifecycle boundary. */
        public Sample { alerts=Set.copyOf(alerts); }
    }

    /** Replace a single slot under the current activation's writer fence.
     * @param c booking transaction
     * @param sample detached sample
     * @throws SQLException on unavailable storage */
    public static void publish(Connection c,Sample sample) throws SQLException {
        var target=sample.target;
        int slot=Math.floorMod(sample.observed/PERIOD,SLOTS);
        try (var q=c.prepareStatement("DELETE FROM accounts.sample WHERE destination=? AND slot=?")) {
            q.setString(1,target.route());
            q.setInt(2,slot);
            q.executeUpdate();
        }
        try (var q=c.prepareStatement("INSERT INTO accounts.sample VALUES(?,?,?,?,?,?,?,?,?,?)")) {
            q.setString(1,target.route());
            q.setInt(2,slot);
            q.setLong(3,sample.observed);
            q.setObject(4,target.activation());
            q.setLong(5,target.term());
            q.setLong(6,sample.applied);
            q.setLong(7,sample.revision);
            q.setString(8,sample.instances);
            q.setString(9,sample.summary);
            q.setString(10,sample.details);
            q.executeUpdate();
        }
        transitions(c,sample);
    }

    /** Resolve only on a fresh measurement of the same activation, never from a missing report.
     * @param c booking transaction
     * @param sample current conditions
     * @throws SQLException on unavailable storage */
    private static void transitions(Connection c,Sample sample) throws SQLException {
        var open=new EnumMap<Alert,UUID>(Alert.class);
        try (var q=c.prepareStatement("SELECT id,category FROM accounts.warning WHERE activation=? AND resolved IS NULL FOR UPDATE")) {
            q.setObject(1,sample.target.activation());
            try (var r=q.executeQuery()) {
                while (r.next()) open.put(Alert.valueOf(r.getString(2)),r.getObject(1,UUID.class));
            }
        }
        for (var entry:open.entrySet()) if (!sample.alerts.contains(entry.getKey()))
            resolve(c,sample.target,entry.getKey(),entry.getValue(),sample.observed);
        for (var alert:sample.alerts) if (!open.containsKey(alert)) raise(c,sample.target,alert,sample.observed);
    }

    /** Notice missing reports even if the affected process cannot write its own warning.
     * Serialize the deployment sweep separately from individual sample publication.
     * @param c booking transaction
     * @param routes configured routes
     * @param since beginning of observation by this worker
     * @param now UTC milliseconds
     * @throws SQLException on unavailable shared state */
    static void watch(Connection c,Set<String> routes,long since,long now) throws SQLException {
        desired(c,true);
        try (var latest=c.prepareStatement("SELECT MAX(observed) FROM accounts.sample WHERE destination=?");
             var gap=c.prepareStatement("""
                     SELECT id FROM accounts.warning WHERE destination=? AND category='GAP' AND resolved IS NULL FOR UPDATE
                     """)) {
            for (var route:routes) {
                latest.setString(1,route);
                long observed;
                try (var r=latest.executeQuery()) {
                    r.next();
                    observed=r.getLong(1);
                    if (r.wasNull()) observed=since;
                }
                gap.setString(1,route);
                UUID warning;
                try (var r=gap.executeQuery()) { warning=r.next()?r.getObject(1,UUID.class):null; }
                var target=new Target(route,ALL.activation(),0);
                if (observed>now) continue;
                if (warning==null && !fresh(observed,now)) {
                    raise(c,target,Alert.GAP,observed+FRESH);
                } else if (warning!=null && fresh(observed,now) && observed!=since) {
                    resolve(c,target,Alert.GAP,warning,now);
                }
            }
        }
    }

    /** Open one incident.
     * @param c booking transaction
     * @param target affected activation or route
     * @param alert cause
     * @param now UTC milliseconds
     * @throws SQLException on storage failure */
    private static void raise(Connection c,Target target,Alert alert,long now) throws SQLException {
        try (var q=c.prepareStatement("INSERT INTO accounts.warning VALUES(?,?,?,?,?,NULL,NULL)")) {
            q.setObject(1,UUID.randomUUID());
            q.setString(2,target.route());
            q.setObject(3,target.activation());
            q.setString(4,alert.name());
            q.setLong(5,now);
            q.executeUpdate();
        }
        log(target,alert,"raised",now);
    }

    /** Record observed recovery, preserving acknowledgement.
     * @param c booking transaction
     * @param target affected activation or route
     * @param alert cause
     * @param id open incident
     * @param now UTC milliseconds
     * @throws SQLException on storage failure */
    private static void resolve(Connection c,Target target,Alert alert,UUID id,long now) throws SQLException {
        try (var q=c.prepareStatement("UPDATE accounts.warning SET resolved=? WHERE id=?")) {
            q.setLong(1,now);
            q.setObject(2,id);
            q.executeUpdate();
        }
        log(target,alert,"resolved",now);
    }

    /** An administrator can acknowledge an outage from another process. The warning ID and onset
     * identify the incident independently of any later assignment on that route.
     * @param c booking transaction
     * @param actor signed-in operator
     * @param id incident key
     * @param reason purpose
     * @param now UTC milliseconds
     * @return preview for the exact open incident
     * @throws SQLException on unavailable storage
     * @throws IllegalArgumentException on a closed or already acknowledged warning
     * @throws SecurityException on revoked or missing authority */
    public static Order notice(Connection c,Accounts.User actor,UUID id,String reason,long now) throws SQLException {
        try (var q=c.prepareStatement("""
                SELECT destination,activation,raised FROM accounts.warning
                WHERE id=? AND acknowledged IS NULL AND resolved IS NULL
                """)) {
            q.setObject(1,id);
            try (var r=q.executeQuery()) {
                if (!r.next()) throw conflict();
                var target=new Target(r.getString(1),r.getObject(2,UUID.class),0);
                return create(c,actor,now,Verb.ACK,reason,target,r.getLong(3),id.toString());
            }
        }
    }

    /** Confirm awareness independently of recovery.
     * @param c booking transaction
     * @param order authorized command
     * @param now UTC milliseconds
     * @throws SQLException on unavailable storage
     * @throws IllegalArgumentException when the warning has changed or is already acknowledged */
    static void acknowledge(Connection c,Order order,long now) throws SQLException {
        try (var q=c.prepareStatement("""
                UPDATE accounts.warning SET acknowledged=? WHERE activation=? AND id=?
                AND acknowledged IS NULL AND resolved IS NULL AND destination=? AND raised=?
                """)) {
            q.setLong(1,now);
            q.setObject(2,order.target().activation());
            q.setObject(3,UUID.fromString(order.argument()));
            q.setString(4,order.target().route());
            q.setLong(5,order.revision());
            if (q.executeUpdate()!=1) throw conflict();
        }
        try (var q=c.prepareStatement("SELECT category FROM accounts.warning WHERE id=?")) {
            q.setObject(1,UUID.fromString(order.argument()));
            try (var r=q.executeQuery()) {
                if (r.next()) log(order.target(),Alert.valueOf(r.getString(1)),"acknowledged",now);
            }
        }
    }

    /** Emit bounded fields only.
     * @param target affected activation
     * @param alert cause
     * @param state transition
     * @param now UTC milliseconds */
    private static void log(Target target,Alert alert,String state,long now) {
        log.infof(
                "operation_time=%d route=%s activation=%s alert=%s state=%s",now,target.route(),target.activation(),alert,state);
    }

    /** Enforce independent retention and close expired proposals without claiming execution.
     * @param c booking transaction
     * @param now UTC milliseconds
     * @throws SQLException on unavailable storage */
    static void purge(Connection c,long now) throws SQLException {
        long day=86_400_000;
        for (String table:java.util.List.of("sample","cause_tree","warning","operation")) {
            String condition=switch (table) {
                case "sample" -> "observed<?";
                case "cause_tree" -> "captured<?";
                case "warning" -> "COALESCE(resolved,raised)<?";
                default -> "created<?";
            };
            long horizon=table.equals("sample")?WINDOW:table.equals("operation")?90*day:KEEP;
            try (var q=c.prepareStatement("DELETE FROM accounts."+table+" WHERE "+condition)) {
                q.setLong(1,now-horizon);
                q.executeUpdate();
            }
        }
        try (var q=c.prepareStatement("""
                UPDATE accounts.operation SET outcome='ABGELAUFEN',completed=?
                WHERE outcome='VORSCHAU' AND created<=?
                """)) {
            q.setLong(1,now);
            q.setLong(2,now-LIFETIME);
            q.executeUpdate();
        }
    }
}
