package org.jadv.server.adapter.jdbc.schema;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** Ordered PostgreSQL migrations for the two optional profiles, independent of the shared H2 schema. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public enum ZoneSchema {
    /** Server and placement metadata. */
    REGISTRY("zone_registry",List.of(List.of(
            "CREATE TABLE zone_registry.profile(name text PRIMARY KEY,identity uuid UNIQUE NOT NULL)",
            """
                    CREATE TABLE zone_registry.zone(
                        zone varchar(64) PRIMARY KEY,instance uuid UNIQUE NOT NULL,server uuid UNIQUE NOT NULL,
                        game text UNIQUE NOT NULL,internal text UNIQUE NOT NULL,target varchar(40) NOT NULL,
                        revision bigint NOT NULL,content text NOT NULL,protocol integer NOT NULL,
                        boot uuid,activation uuid,term bigint NOT NULL DEFAULT 0,phase text NOT NULL DEFAULT 'STOPPED',
                        deadline timestamptz NOT NULL DEFAULT '-infinity',reported timestamptz,
                        label text,roles text,capacity integer,players integer,reserved integer,
                        heap bigint,cpu double precision,step_ns bigint,behind integer)
                    """),List.of(
                    "ALTER TABLE zone_registry.zone ADD installed boolean NOT NULL DEFAULT false",
                    "ALTER TABLE zone_registry.zone DROP CONSTRAINT zone_server_key, DROP CONSTRAINT zone_game_key, DROP CONSTRAINT zone_internal_key",
                    "CREATE UNIQUE INDEX one_public_zone ON zone_registry.zone(server) WHERE position('/' in zone)=0",
                    """
                    CREATE TABLE zone_registry.maintenance(
                        id integer PRIMARY KEY CHECK(id=1),instance uuid REFERENCES zone_registry.zone(instance),
                        revision bigint,target text,decision text CHECK(decision IN ('MOVE','CANCEL')),
                        payload text,loads bigint,digest text)
                    """,
                    "INSERT INTO zone_registry.maintenance(id) VALUES(1)"),List.of(
                    "ALTER TABLE zone_registry.zone ADD policy text, ADD booking_term bigint NOT NULL DEFAULT 0,"
                    +" ADD data_term bigint NOT NULL DEFAULT 0, ADD turn_cost bigint NOT NULL DEFAULT 0, ADD extended timestamptz, ADD renewed timestamptz, ADD automatic boolean NOT NULL DEFAULT false",
                    """
                    CREATE TABLE zone_registry.offer(
                        instance uuid REFERENCES zone_registry.zone(instance),server uuid,boot uuid NOT NULL,
                        revision bigint NOT NULL,reported timestamptz NOT NULL,protocol integer NOT NULL,
                        content text NOT NULL,policy text NOT NULL,heap bigint NOT NULL,ceiling bigint NOT NULL,
                        cpu double precision NOT NULL,step_ns bigint NOT NULL,behind integer NOT NULL,
                        players integer NOT NULL,reserved integer NOT NULL,capacity integer NOT NULL,
                        PRIMARY KEY(instance,server))
                    """)),
            List.of("SELECT id,instance,revision,target,decision,payload,loads,digest FROM zone_registry.maintenance",
                    "SELECT instance,server,boot,revision,reported,protocol,content,policy,heap,ceiling,cpu,step_ns,behind,players,reserved,capacity FROM zone_registry.offer",
                    "SELECT name,identity FROM zone_registry.profile",
                    "SELECT zone,instance,server,game,internal,target,revision,content,protocol,installed,boot,activation,term,"
                    +"phase,deadline,reported,label,roles,capacity,players,reserved,heap,cpu,step_ns,behind,policy,booking_term,data_term,turn_cost,extended,renewed,automatic FROM zone_registry.zone")),
    /** Versioned non-economic content and its own writer at the physical destination. */
    DATA("zone_data",List.of(List.of(
            "CREATE TABLE zone_data.deployment(id integer PRIMARY KEY CHECK(id=1),identity uuid NOT NULL)",
            """
                    CREATE TABLE zone_data.area(
                        instance uuid PRIMARY KEY,zone varchar(64) NOT NULL,revision bigint NOT NULL,
                        server uuid,boot uuid,activation uuid,term bigint NOT NULL DEFAULT 0,
                        deadline timestamptz NOT NULL DEFAULT '-infinity',
                        payload text NOT NULL,loads bigint NOT NULL CHECK(loads>=0),digest text NOT NULL)
                    """)),
            List.of("SELECT id,identity FROM zone_data.deployment",
                    "SELECT instance,zone,revision,server,boot,activation,term,deadline,payload,loads,digest FROM zone_data.area")),
    /** Physical booking deployment and execution authority. */
    STORE("zone_store",List.of(List.of(
            "CREATE TABLE zone_store.deployment(id integer PRIMARY KEY CHECK(id=1),identity uuid NOT NULL)",
            """
                    CREATE TABLE zone_store.writer(
                        zone varchar(64) PRIMARY KEY,instance uuid UNIQUE NOT NULL,revision bigint NOT NULL,
                        server uuid,boot uuid,activation uuid,term bigint NOT NULL DEFAULT 0,
                        deadline timestamptz NOT NULL DEFAULT '-infinity')
                    """,
                """
                    CREATE TABLE zone_store.account_owner(
                        account uuid PRIMARY KEY REFERENCES accounts.account(id),
                        instance uuid NOT NULL REFERENCES zone_store.writer(instance),boot uuid NOT NULL)
                    """),TravelSchema.PASSAGES),
            List.of("SELECT id,identity FROM zone_store.deployment",
                    "SELECT zone,instance,revision,server,boot,activation,term,deadline FROM zone_store.writer",
                    "SELECT account,instance,boot FROM zone_store.account_owner",TravelSchema.PASSAGE_CHECK));

    /** Constant namespace, never operator input. */
    private final String schema;
    /** Append-only groups indexed by persistent version minus one. */
    private final List<List<String>> versions;
    /** Required projections, including relations that can legitimately be empty. */
    private final List<String> checks;

    /** Apply only after explicit offline migration, recording each group in the same transaction.
     * @param c installation connection
     * @throws SQLException on conflicting history or DDL failure */
    public void apply(Connection c) throws SQLException {
        try (var sql=c.createStatement()) {
            sql.execute("SELECT pg_advisory_xact_lock(1245996120)");
            sql.execute("CREATE SCHEMA IF NOT EXISTS "+schema);
            sql.execute("CREATE TABLE IF NOT EXISTS "+schema+".schema_history(version integer PRIMARY KEY)");
            sql.execute("LOCK TABLE "+schema+".schema_history IN EXCLUSIVE MODE");
            for (int i=version(c);i<versions.size();i++) {
                for (var statement:versions.get(i)) sql.execute(statement);
                sql.executeUpdate("INSERT INTO "+schema+".schema_history VALUES("+(i+1)+")");
            }
        }
        verify(c);
    }

    /** Verify a contiguous history without accepting unknown later versions.
     * @param c profile connection
     * @return installed version
     * @throws SQLException on absent or inconsistent history */
    private int version(Connection c) throws SQLException {
        int current=0;
        try (var sql=c.createStatement();var rows=sql.executeQuery("SELECT version FROM "+schema+".schema_history ORDER BY version")) {
            while (rows.next()) if (rows.getInt(1)!=++current || current>versions.size()) throw stale();
        }
        return current;
    }

    /** Check an existing deployment without creating missing tables.
     * @param c profile connection
     * @throws SQLException on missing relations, columns or incompatible history */
    public void verify(Connection c) throws SQLException {
        if (version(c)!=versions.size()) throw stale();
        try (var sql=c.createStatement()) {
            for (var projection:checks) sql.executeQuery(projection+" LIMIT 0").close();
        }
    }

    /** @return standard database failure for a missing or expired assignment */
    public static SQLException stale() { return new SQLException("Zuständigkeit fehlt oder abgelaufen.","JA207"); }
}
