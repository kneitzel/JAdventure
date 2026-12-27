package org.jadv.server;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Optional operator evidence. Independent of delivery queues and inaccessible from the chat protocol. */
final class ChatAudit {
    /** Server-only ledger and separately expiring access records. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS accounts.chat_record (
                id UUID PRIMARY KEY, sent BIGINT NOT NULL, channel VARCHAR(12) NOT NULL,
                sender UUID NOT NULL, recipients INTEGER NOT NULL, body TEXT,
                erase_body BIGINT NOT NULL, erase_row BIGINT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS accounts.chat_access (
                id UUID PRIMARY KEY, operator_id UUID NOT NULL, at_ms BIGINT NOT NULL,
                start_ms BIGINT NOT NULL, end_ms BIGINT NOT NULL, reason VARCHAR(240) NOT NULL, erase_row BIGINT NOT NULL)
            """);
    /** Operator modes. */
    enum Mode {
        /** Disable audit logging. */
        OFF,
        /** Record envelope data. */
        META,
        /** Include message text. */
        CONTENT
    }
    /** @param at event instant
     * @param channel fixed channel
     * @param sender character
     * @param count destination count
     * @param body unexpired optional text
     * @param id stable tie breaker within one millisecond */
    record Entry(long at,String channel,UUID sender,int count,String body,UUID id) {}
    /** Storage boundary. */
    private final Database db;
    /** Per-channel opt-in. */
    private final Map<Chat.Channel,Mode> modes=new EnumMap<>(Chat.Channel.class);
    /** Maximum text lifetime. */
    private final long content;
    /** Metadata and access lifetime. */
    private final long metadata;

    /**
     * Preflight policy measured in milliseconds.
     * @param modes per-channel opt-in
     * @param metadata lifetime of message metadata
     * @param content lifetime of message bodies
     */
    record Policy(Map<Chat.Channel,Mode> modes,long metadata,long content) {}

    /**
     * Applies the same policy for isolated tests and service startup.
     * @param db server database
     * @param env operator configuration
     * @throws IllegalArgumentException on invalid policy
     */
    ChatAudit(Database db,Map<String,String> env) {
        this(db,policy(env));
    }

    /**
     * Uses the prevalidated policy without accessing deployment credentials.
     * @param db shared store
     * @param policy channel modes and retention
     */
    ChatAudit(Database db,Policy policy) {
        this.db=db;
        modes.putAll(policy.modes());
        metadata=policy.metadata();
        content=policy.content();
    }

    /**
     * Checks all channels without opening storage or disclosing values.
     * @param env operator configuration
     * @return immutable policy
     * @throws IllegalArgumentException on an invalid channel mode or period
     */
    static Policy policy(Map<String,String> env) {
        var modes=new EnumMap<Chat.Channel,Mode>(Chat.Channel.class);
        for (var channel:Chat.Channel.values()) {
            String key="JADV_CHAT_"+channel;
            try {
                modes.put(channel,Mode.valueOf(env.getOrDefault(key,"OFF")));
            } catch (IllegalArgumentException failure) {
                throw new IllegalArgumentException("Konfiguration prüfen · "+key);
            }
        }
        long metadata=period(env,"META",14);
        long content=period(env,"CONTENT",7);
        if (modes.containsValue(Mode.CONTENT) && content>metadata)
            throw new IllegalArgumentException("JADV_CHAT_CONTENT_DAYS überschreitet JADV_CHAT_META_DAYS");
        return new Policy(Map.copyOf(modes),metadata,content);
    }

    /**
     * Reads a retention period in whole days.
     * @param env startup options
     * @param key retention category
     * @param days default
     * @return bounded duration in milliseconds
     * @throws IllegalArgumentException outside the supported range
     */
    private static long period(Map<String,String> env,String key,int days) {
        String name="JADV_CHAT_"+key+"_DAYS";
        try {
            int value=Integer.parseInt(env.getOrDefault(name,""+days));
            if (value>=1 && value<=365) return value*86_400_000L;
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException(name);
        }
        throw new IllegalArgumentException(name);
    }

    /** @return disclosure for the client before first submission */
    String notice() {
        var labels=new ArrayList<String>();
        modes.forEach((key,value)->{
            if (value!=Mode.OFF) labels.add(key+" · Metadaten "+metadata/86_400_000+" Tage"
                    +(value==Mode.CONTENT?", Text "+content/86_400_000+" Tage":""));
        });
        return labels.isEmpty()?"Chatprotokoll aus":"Protokoll · "+String.join(" / ",labels);
    }

    /** @param message validated chat event
     * @param recipients recipient count */
    void record(Chat.Line message,int recipients) {
        var mode=modes.get(message.channel());
        if (mode==Mode.OFF) return;
        try {
            db.transaction(c->{
                try (var sql=c.prepareStatement("INSERT INTO accounts.chat_record VALUES(?,?,?,?,?,?,?,?)")) {
                    sql.setObject(1,UUID.randomUUID());
                    sql.setLong(2,message.at());
                    sql.setString(3,message.channel().name());
                    sql.setObject(4,message.sender());
                    sql.setInt(5,recipients);
                    sql.setString(6,mode==Mode.CONTENT?message.body():null);
                    sql.setLong(7,message.at()+content);
                    sql.setLong(8,message.at()+metadata);
                    sql.executeUpdate();
                }
                return null;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Chatprotokoll nicht verfügbar."); }
    }

    /** @param now current UTC
     * @throws SQLException on failed cleanup */
    void purge(long now) throws SQLException {
        db.transaction(c->{
            for (String command:List.of("DELETE FROM accounts.chat_record WHERE erase_row<=?",
                    "UPDATE accounts.chat_record SET body=NULL WHERE body IS NOT NULL AND erase_body<=?",
                    "DELETE FROM accounts.chat_access WHERE erase_row<=?")) {
                try (var sql=c.prepareStatement(command)) { sql.setLong(1,now); sql.executeUpdate(); }
            }
            return null;
        });
    }

    /** @param operator verified administrator
     * @param reason specific purpose
     * @param from inclusive UTC time
     * @param until exclusive UTC time
     * @param now request time
     * @return at most 100 records with an atomic access receipt
     * @throws SQLException on failed access */
    List<Entry> inspect(UUID operator,String reason,long from,long until,long now) throws SQLException {
        return inspect(operator,reason,from,until,now,"");
    }

    /** @param operator verified administrator
     * @param reason specific purpose
     * @param from inclusive UTC time
     * @param until exclusive UTC time
     * @param now request time
     * @param cursor last timestamp and UUID or empty for the first page
     * @return next bounded page with an independent audit receipt
     * @throws SQLException on failed access */
    List<Entry> inspect(UUID operator,String reason,long from,long until,long now,String cursor) throws SQLException {
        var parts=cursor.split("/",-1);
        if (!cursor.isEmpty() && parts.length!=2) throw new IllegalArgumentException("Fortsetzung prüfen");
        long sent=cursor.isEmpty()?-1:Long.parseLong(parts[0]);
        UUID id=cursor.isEmpty()?new UUID(0,0):UUID.fromString(parts[1]);
        if (!cursor.isEmpty() && (sent<from || sent>=until)) throw new IllegalArgumentException("Fortsetzung prüfen");
        if (reason.isBlank() || reason.length()>240 || from<0 || until<=from || until-from>86_400_000L)
            throw new IllegalArgumentException("Anlass und Zeitraum bis 24 Stunden erforderlich");
        return db.transaction(c->{
            try (var log=c.prepareStatement("INSERT INTO accounts.chat_access VALUES(?,?,?,?,?,?,?)")) {
                log.setObject(1,UUID.randomUUID());
                log.setObject(2,operator);
                log.setLong(3,now);
                log.setLong(4,from);
                log.setLong(5,until);
                log.setString(6,reason);
                log.setLong(7,now+metadata);
                log.executeUpdate();
            }
            var result=new ArrayList<Entry>();
            try (var sql=c.prepareStatement("""
                    SELECT sent,channel,sender,recipients,CASE WHEN erase_body>? THEN body ELSE NULL END,id
                    FROM accounts.chat_record WHERE sent>=? AND sent<? AND erase_row>?
                    AND (sent>? OR (sent=? AND id>?))
                    ORDER BY sent,id FETCH FIRST 100 ROWS ONLY
                    """)) {
                sql.setLong(1,now);
                sql.setLong(2,from);
                sql.setLong(3,until);
                sql.setLong(4,now);
                sql.setLong(5,sent);
                sql.setLong(6,sent);
                sql.setObject(7,id);
                try (var rows=sql.executeQuery()) {
                    while (rows.next()) result.add(new Entry(rows.getLong(1),rows.getString(2),
                            rows.getObject(3,UUID.class),rows.getInt(4),rows.getString(5),rows.getObject(6,UUID.class)));
                }
            }
            return List.copyOf(result);
        });
    }
}
