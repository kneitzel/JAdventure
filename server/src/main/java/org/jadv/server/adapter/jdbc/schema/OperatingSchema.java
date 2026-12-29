package org.jadv.server.adapter.jdbc.schema;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** Booking database authority for operational configuration, audit and temporary cluster coordination. */
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PRIVATE)
public final class OperatingSchema {
    /** One configuration and one social revision per deployment. No credentials in the operational tables.
     * H2 may commit earlier DDL before the history row. Repeating this step must preserve both revisions. */
    static final List<String> SCHEMA=List.of(
            "ALTER TABLE accounts.account ADD COLUMN IF NOT EXISTS authority BIGINT DEFAULT 0 NOT NULL",
            "ALTER TABLE accounts.account ADD COLUMN IF NOT EXISTS invalidated BIGINT DEFAULT 0 NOT NULL",
            """
            CREATE TABLE IF NOT EXISTS accounts.preferences(
                id INTEGER PRIMARY KEY CHECK(id=1), revision BIGINT NOT NULL, closed BOOLEAN NOT NULL,
                tracing BOOLEAN NOT NULL, warning INTEGER NOT NULL)
            """,
            "INSERT INTO accounts.preferences SELECT 1,0,FALSE,FALSE,35 WHERE NOT EXISTS (SELECT 1 FROM accounts.preferences WHERE id=1)",
            """
            CREATE TABLE IF NOT EXISTS accounts.silence(
                hero UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
                name_key VARCHAR(192) NOT NULL, PRIMARY KEY(hero,name_key))
            """,
            """
            CREATE TABLE IF NOT EXISTS accounts.fellowship(
                id INTEGER PRIMARY KEY CHECK(id=1), revision BIGINT NOT NULL, roster TEXT NOT NULL)
            """,
            "INSERT INTO accounts.fellowship SELECT 1,0,'' WHERE NOT EXISTS (SELECT 1 FROM accounts.fellowship WHERE id=1)",
            """
            CREATE TABLE IF NOT EXISTS accounts.operation(
                id UUID PRIMARY KEY, actor UUID NOT NULL, authority BIGINT NOT NULL, created BIGINT NOT NULL,
                verb VARCHAR(24) NOT NULL, reason VARCHAR(160) NOT NULL, destination VARCHAR(128) NOT NULL,
                activation UUID NOT NULL, ownership BIGINT NOT NULL, revision BIGINT NOT NULL,
                argument VARCHAR(240) NOT NULL, outcome VARCHAR(32) NOT NULL, completed BIGINT)
            """,
            "CREATE INDEX IF NOT EXISTS operation_pending ON accounts.operation(activation,outcome,created)",
            """
            CREATE TABLE IF NOT EXISTS accounts.sample(
                destination VARCHAR(128) NOT NULL, slot INTEGER NOT NULL, observed BIGINT NOT NULL,
                activation UUID NOT NULL, ownership BIGINT NOT NULL, applied BIGINT NOT NULL,
                revision BIGINT NOT NULL, instances TEXT NOT NULL, summary TEXT NOT NULL, details TEXT NOT NULL, PRIMARY KEY(destination,slot))
            """,
            """
            CREATE TABLE IF NOT EXISTS accounts.warning(
                id UUID PRIMARY KEY, destination VARCHAR(128) NOT NULL, activation UUID NOT NULL,
                category VARCHAR(64) NOT NULL, raised BIGINT NOT NULL, acknowledged BIGINT, resolved BIGINT)
            """,
            """
            CREATE TABLE IF NOT EXISTS accounts.cause_tree(
                id UUID PRIMARY KEY, captured BIGINT NOT NULL, details TEXT NOT NULL)
            """);

    /** Reject incomplete deployments even when a migration number is present.
     * @param connection verified booking database
     * @throws SQLException on missing tables, columns or singleton rows */
    public static void verify(Connection connection) throws SQLException {
        try (var sql=connection.createStatement()) {
            for (var table:List.of("preferences","fellowship")) {
                try (var row=sql.executeQuery("SELECT revision FROM accounts."+table+" WHERE id=1")) {
                    if (!row.next() || row.getLong(1)<0) throw new SQLException("Betriebsdaten fehlen.","JA001");
                }
            }
            for (var projection:List.of("authority,invalidated FROM accounts.account","closed,tracing,warning FROM accounts.preferences",
                    "hero,name_key FROM accounts.silence","roster FROM accounts.fellowship","id,actor,authority,created,verb,reason,destination,activation,ownership,revision,argument,outcome,completed FROM accounts.operation",
                    "destination,slot,observed,activation,ownership,applied,revision,instances,summary,details FROM accounts.sample",
                    "id,destination,activation,category,raised,acknowledged,resolved FROM accounts.warning",
                    "id,captured,details FROM accounts.cause_tree"))
                sql.executeQuery("SELECT "+projection+" WHERE 1=0").close();
        }
    }
}
