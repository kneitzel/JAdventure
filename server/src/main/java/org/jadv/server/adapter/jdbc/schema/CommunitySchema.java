package org.jadv.server.adapter.jdbc.schema;

import java.util.List;

/** Append-only SQL fragments in the order selected by Migrations. */
final class CommunitySchema {
    private CommunitySchema() {}

    /** Each correction reverses only one original coin award. */
    static final List<String> EVIDENCE=List.of("""
            ALTER TABLE game_world.wallet ADD COLUMN IF NOT EXISTS revision BIGINT DEFAULT 0 NOT NULL
            ""","""
            CREATE TABLE IF NOT EXISTS accounts.operation_log (
              id UUID PRIMARY KEY, category VARCHAR(20) NOT NULL, recorded BIGINT NOT NULL,
              operator_id UUID, hero_id UUID, attempt UUID, purpose VARCHAR(160), revision BIGINT, expires BIGINT NOT NULL)
            ""","CREATE INDEX IF NOT EXISTS expiry_log ON accounts.operation_log(expires)","""
            CREATE TABLE IF NOT EXISTS game_world.correction (
              hero_id UUID NOT NULL, attempt UUID NOT NULL, operator_id UUID NOT NULL, cause VARCHAR(160) NOT NULL,
              revision BIGINT NOT NULL, copper BIGINT NOT NULL, posted BIGINT NOT NULL, PRIMARY KEY(hero_id,attempt))
            """);

    /** Idempotent even when H2 commits DDL before the schema history row. */
    static final List<String> MAINTENANCE=List.of("""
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

    /** Server-only ledger and separately expiring access records. */
    static final List<String> CHAT_AUDIT=List.of("""
            CREATE TABLE IF NOT EXISTS accounts.chat_record (
                id UUID PRIMARY KEY, sent BIGINT NOT NULL, channel VARCHAR(12) NOT NULL,
                sender UUID NOT NULL, recipients INTEGER NOT NULL, body TEXT,
                erase_body BIGINT NOT NULL, erase_row BIGINT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS accounts.chat_access (
                id UUID PRIMARY KEY, operator_id UUID NOT NULL, at_ms BIGINT NOT NULL,
                start_ms BIGINT NOT NULL, end_ms BIGINT NOT NULL, reason VARCHAR(240) NOT NULL, erase_row BIGINT NOT NULL)
            """);

    /** Each receipt covers all direct consequences. */
    static final List<String> FACTIONS=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.allegiance (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE, content TEXT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.reputation (
              hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE, cause UUID, content TEXT NOT NULL,
              PRIMARY KEY(hero_id,cause))
            """);

    /** One record per offence. A deed can clear at most one warrant. */
    static final List<String> JUSTICE=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.incident (
              id UUID PRIMARY KEY, hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE,
              victim VARCHAR(80) NOT NULL, kind VARCHAR(40) NOT NULL, encounter UUID NOT NULL,
              opened BIGINT NOT NULL, expires BIGINT NOT NULL, remedy VARCHAR(40), settled BIGINT)
            ""","CREATE INDEX IF NOT EXISTS wanted ON game_world.incident(hero_id,expires)","""
            CREATE TABLE IF NOT EXISTS game_world.reparation (
              run_id UUID PRIMARY KEY REFERENCES game_world.quest(id) ON DELETE CASCADE,
              earned BIGINT NOT NULL, incident UUID UNIQUE REFERENCES game_world.incident(id) ON DELETE CASCADE)
            """);
}
