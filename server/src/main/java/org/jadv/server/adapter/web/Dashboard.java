package org.jadv.server.adapter.web;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.config.NodeSettings;
import org.jadv.server.config.ServerSettings;
import org.jadv.server.operations.Maintenance;
import org.jadv.server.operations.Monitor;
import org.jadv.server.operations.Operations;

import static org.jadv.server.operations.Orders.*;

/** Account web adapter for the durable operations inbox and bounded measurements.
 * @param operations local access to the shared booking store */
record Dashboard(Operations operations) {
    /** Prepare a detached view. No simulation references escape this method.
     * @param user authenticated web operator
     * @param form submitted fields or empty for the overview
     * @return data for the escaped template or one explicit export
     * @throws IllegalArgumentException on a stale basis or invalid operation
     * @throws SecurityException on revoked or missing authority
     * @throws IllegalStateException if the store cannot confirm the transaction */
    Map<String,Object> request(Accounts.User user,Map<String,String> form) {
        try {
            return operations.getDb().transaction(c->{
                String action=form.getOrDefault("action","overview");
                long now=System.currentTimeMillis();
                var request=new Request(c,user,form,now);
                if (action.equals("export")) return Map.of("file",request.export());
                var model=new HashMap<String,Object>();
                Order order=null;
                switch (action) {
                    case "preview" -> order=request.preview();
                    case "confirm" -> {
                        if (!"yes".equals(form.get("confirm"))) throw conflict();
                        order=confirm(c,user,id(form),now,operations.target());
                    }
                    case "status" -> order=find(c,id(form));
                    case "detail" -> model.put("details",request.detail());
                    case "overview" -> { }
                    default -> throw conflict();
                }
                Accounts.operator(c,user.id(),user.authority());
                var wanted=desired(c,false);
                var routes=routes(c,wanted,now);
                var barrier=Maintenance.read(c,false);
                model.put("maintenance",barrier.summary(c));
                model.put("schedule",barrier.plan()==null);
                model.put("edition",barrier.revision());
                model.put("routes",routes);
                model.put("time",Instant.ofEpochMilli(now));
                model.put("settings",wanted.value());
                model.put("revision",wanted.revision());
                model.put("warnings",warnings(c,now));
                model.put("trace",captures(c,now));
                model.putIfAbsent("details","");
                model.put("receipt",order==null?"":describe(order,now));
                model.put("id",order==null?"":order.id());
                model.put("confirm",order!=null && order.actor().equals(user.id()) && order.outcome()==Outcome.VORSCHAU && order.valid(now));
                return model;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Betriebsdaten nicht bestätigt.",failure); }
    }

    /** Parse one operation key.
     * @param form posted fields
     * @return UUID
     * @throws IllegalArgumentException on a missing or malformed key */
    private static UUID id(Map<String,String> form) { return UUID.fromString(form.getOrDefault("id","")); }

    /** Display the exact saved scope, never any authentication material.
     * @param order stored command
     * @param now UTC milliseconds
     * @return summary suitable for HTML escaping */
    private static String describe(Order order,long now) {
        String state=order.outcome().name();
        if (order.outcome()==Outcome.VORSCHAU && !order.valid(now)) state="ABGELAUFEN";
        if (order.outcome()==Outcome.AUSSTEHEND && !order.valid(now)) state="UNGEKLÄRT · Beleg abgleichen";
        var target=order.target();
        String ownership=target.activation().equals(ALL.activation())?"":" · "+target.activation()
                +(order.verb()==Verb.ACK?"":" Besitz "+target.term());
        String basis=switch (order.verb()) {
            case MAINTAIN -> "Steuerung "+order.revision()+" · Bereich, Vorlauf in Sekunden, Wartungsfassung, Aktualisierung";
            case ACK -> "Warnungsbeginn "+Instant.ofEpochMilli(order.revision());
            case DETAIL -> "Probe "+Instant.ofEpochMilli(Long.parseLong(order.argument()));
            default -> "Basis "+order.revision();
        };
        return state+" · "+order.id()+"\n"+order.verb().getEffect()+" · "+target.route()+ownership
                +"\n"+basis+" · "+order.argument()+"\nAnlass · "+order.reason()
                +"\nErstellt "+Instant.ofEpochMilli(order.created())+" · Ausführung binnen 60 s";
    }

    /** Resolve present and missing reports per configured route. No across-server percentile arithmetic.
     * @param c booking transaction
     * @param wanted current desired edition
     * @param now UTC milliseconds
     * @return per-activation projections
     * @throws SQLException on unavailable reports */
    private List<Map<String,Object>> routes(Connection c,Settings wanted,long now) throws SQLException {
        var settings=operations.getDb().getSettings();
        var routes=settings.getMode()==ServerSettings.Mode.CLUSTER?new java.util.TreeSet<>(NodeSettings.read(settings).routes().keySet()):
                java.util.Set.of(operations.target().route());
        var results=new ArrayList<Map<String,Object>>();
        try (var q=c.prepareStatement("""
                SELECT activation,ownership,revision,applied,observed,summary,COUNT(*) OVER()
                FROM accounts.sample WHERE destination=? AND observed>? ORDER BY observed DESC FETCH FIRST ROW ONLY
                """)) {
            for (var route:routes) {
                q.setString(1,route);
                q.setLong(2,now-Monitor.WINDOW);
                var view=new HashMap<String,Object>();
                view.put("route",route);
                view.put("known",false);
                view.put("state","unbekannt · ausstehend · keine Probe");
                try (var r=q.executeQuery()) {
                    if (r.next()) {
                        long age=now-r.getLong(5);
                        boolean fresh=Monitor.fresh(r.getLong(5),now);
                        String status=!fresh?"unbekannt · ausstehend":"Ist "+r.getLong(4)
                                +(r.getLong(4)==wanted.revision()?" · bestätigt":" · ausstehend");
                        view.put("known",fresh);
                        view.put("state",status+" · "+Instant.ofEpochMilli(r.getLong(5))+" · Alter "+age+" ms · Proben "+r.getInt(7));
                        view.put("activation",r.getObject(1,UUID.class));
                        view.put("term",r.getLong(2));
                        view.put("revision",r.getLong(3));
                        view.put("summary",r.getString(6));
                    }
                }
                results.add(view);
            }
        }
        return results;
    }

    /** Fetch the most recent incidents, open conditions first.
     * @param c booking transaction
     * @param now UTC milliseconds
     * @return severity, cause, action and separate timestamps
     * @throws SQLException on unavailable warnings */
    private static List<String> warnings(Connection c,long now) throws SQLException {
        var lines=new ArrayList<String>();
        try (var q=c.prepareStatement("""
                SELECT * FROM accounts.warning WHERE COALESCE(resolved,raised)>=?
                ORDER BY CASE WHEN resolved IS NULL THEN 0 ELSE 1 END,raised DESC FETCH FIRST 100 ROWS ONLY
                """)) {
            q.setLong(1,now-Monitor.KEEP);
            try (var r=q.executeQuery()) {
                while (r.next()) lines.add(r.getString("destination")+" · "+r.getString("activation")+" · "
                        +Monitor.Alert.valueOf(r.getString("category")).getAdvice()+" · Beginn "+Instant.ofEpochMilli(r.getLong("raised"))
                        +(r.getObject("acknowledged")==null?" · unbestätigt":" · bestätigt "+Instant.ofEpochMilli(r.getLong("acknowledged")))
                        +(r.getObject("resolved")==null?" · offen":" · behoben "+Instant.ofEpochMilli(r.getLong("resolved")))
                        +" · "+r.getString("id"));
            }
        }
        return lines;
    }

    /** List completed captures without content.
     * @param c booking transaction
     * @param now UTC milliseconds
     * @return recent operation keys
     * @throws SQLException on unavailable storage */
    private static List<String> captures(Connection c,long now) throws SQLException {
        var lines=new ArrayList<String>();
        try (var q=c.prepareStatement("SELECT id,captured FROM accounts.cause_tree WHERE captured>? ORDER BY captured DESC FETCH FIRST 25 ROWS ONLY")) {
            q.setLong(1,now-Monitor.KEEP);
            try (var r=q.executeQuery()) {
                while (r.next()) lines.add(Instant.ofEpochMilli(r.getLong(2))+" · "+r.getString(1));
            }
        }
        return lines;
    }

    /** Shared transaction for one protected read or preview.
     * @param c booking transaction
     * @param user authenticated operator
     * @param form submitted fields
     * @param now UTC milliseconds */
    private record Request(Connection c,Accounts.User user,Map<String,String> form,long now) {
        /** Create a preview with no side effect on simulation state.
         * @return stored request
         * @throws SQLException on unavailable audit
         * @throws IllegalArgumentException on a stale basis or invalid operation
         * @throws SecurityException on revoked or missing authority */
        private Order preview() throws SQLException {
            var verb=Verb.valueOf(form.getOrDefault("verb",""));
            if (verb==Verb.EXPORT || verb==Verb.DETAIL) throw conflict();
            if (verb==Verb.ACK) return Monitor.notice(c,user,UUID.fromString(form.getOrDefault("argument","")),
                    form.getOrDefault("reason",""),now);
            var target=verb==Verb.SETTINGS?ALL:new Target(form.getOrDefault("route",""),
                    UUID.fromString(form.getOrDefault("activation","")),Long.parseLong(form.getOrDefault("term","")));
            long rev=Long.parseLong(form.getOrDefault("revision",""));
            String arg=form.getOrDefault("argument","").strip();
            if (verb==Verb.MAINTAIN) {
                if (!arg.isEmpty()) throw conflict();
                arg=String.join(",",form.getOrDefault("unit",""),form.getOrDefault("lead","600"),
                        form.getOrDefault("edition",""),form.getOrDefault("upgrade",""));
            }
            return create(c,user,now,verb,form.getOrDefault("reason",""),target,rev,arg);
        }

        /** Read a single bounded series and one metrics snapshot.
         * @return time series with sample coordinates
         * @throws SQLException on audit or read failure
         * @throws IllegalArgumentException on a stale basis or invalid operation
         * @throws SecurityException on revoked or missing authority */
        private String detail() throws SQLException {
            try (var q=c.prepareStatement("""
                    SELECT observed,activation,ownership,revision,summary,details FROM accounts.sample
                    WHERE destination=? AND observed>? ORDER BY observed DESC FETCH FIRST 180 ROWS ONLY
                    """)) {
                String route=form.getOrDefault("route","");
                q.setString(1,route);
                q.setLong(2,now-Monitor.WINDOW);
                String selected=form.getOrDefault("sample","").strip();
                long wanted=selected.isEmpty()?0:Long.parseLong(selected);
                if (!selected.isEmpty() && wanted<=0) throw conflict();
                var text=new StringBuilder();
                String header=null;
                try (var rows=q.executeQuery()) {
                    long previous=now;
                    while (rows.next()) {
                        long at=rows.getLong(1);
                        boolean chosen=header==null && (wanted==0 || wanted==at);
                        if (chosen) {
                            create(c,user,now,Verb.DETAIL,form.getOrDefault("reason",""),
                                    new Target(route,rows.getObject(2,UUID.class),rows.getLong(3)),rows.getLong(4),Long.toString(at));
                            header=new StringBuilder(route).append(" · ").append(Instant.ofEpochMilli(at)).append(" · Alter ms ").append(now-at)
                                    .append(!Monitor.fresh(at,now)?" · historische Probe":"").append("\n")
                                    .append(rows.getString(6)).append("\nVerlauf · höchstens 15 Minuten, neueste zuerst\n").toString();
                        }
                        if (previous-at>=10_000) text.append("Lücke\n");
                        previous=at;
                        text.append("Probe ").append(at).append(" · ").append(Instant.ofEpochMilli(at)).append(" · ").append(rows.getString(2)).append(" · ")
                                .append(rows.getString(5)).append('\n');
                        if (!chosen) {
                            for (var line:rows.getString(6).split("\\n"))
                                if (line.startsWith("Schrittdauer15s ") || line.startsWith("Netz wartend ")
                                        || line.startsWith("db1 Sicherungsalter ") || line.startsWith("Level ")
                                        || line.startsWith("Taktabstand15s ") || line.startsWith("Pool "))
                                    text.append(line).append('\n');
                        }
                    }
                }
                if (header==null && wanted!=0) throw conflict();
                return header==null?"Keine Proben · unbekannt":header+text;
            }
        }

        /** Access only explicitly requested, previously sanitized diagnostics.
         * @return redacted text
         * @throws SQLException on audit or read failure
         * @throws IllegalArgumentException on a stale basis or invalid operation
         * @throws SecurityException on revoked or missing authority */
        private String export() throws SQLException {
            var order=find(c,id(form));
            if (order.verb()!=Verb.TRACE) throw conflict();
            create(c,user,now,Verb.EXPORT,form.getOrDefault("reason",""),order.target(),order.revision(),order.id().toString());
            try (var q=c.prepareStatement("SELECT details FROM accounts.cause_tree WHERE id=? AND captured>?")) {
                q.setObject(1,order.id());
                q.setLong(2,now-Monitor.KEEP);
                try (var r=q.executeQuery()) {
                    if (!r.next()) throw conflict();
                    return r.getString(1);
                }
            }
        }
    }
}
