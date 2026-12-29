package org.jadv.server.adapter.jdbc.schema;

import java.util.List;

/** Append-only SQL fragments in the order selected by Migrations. */
final class CharacterSchema {
    private CharacterSchema() {}

    /** A removed character cannot retain a start entitlement. */
    static final List<String> HERO_STARTS=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.hero_start (
                hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
                level_id VARCHAR(48) NOT NULL, x DOUBLE PRECISION NOT NULL, y DOUBLE PRECISION NOT NULL,
                facing DOUBLE PRECISION, fingerprint VARCHAR(64) NOT NULL, previous_level_id VARCHAR(48))
            """);

    /** Identity is a release key, separate from the training family. */
    static final List<String> CLASSES=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.career (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
              vocation VARCHAR(64) NOT NULL, edition INTEGER NOT NULL,
              chosen VARCHAR(64) NOT NULL, learned TEXT NOT NULL)
            """);

    /** Append-only receipts and current character state. */
    static final List<String> PROGRESS=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.progress (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
              body TEXT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.advancement (
              hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              cause UUID NOT NULL, result TEXT NOT NULL, PRIMARY KEY(hero_id,cause))
            """);

    /** Definitions are server-owned. Lending never writes a learned rank. */
    static final List<String> SKILLS=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.skill_state (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
              body TEXT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.skill_use (
              hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              request_id UUID NOT NULL, selection VARCHAR(180) NOT NULL,
              PRIMARY KEY(hero_id,request_id))
            """);
}
