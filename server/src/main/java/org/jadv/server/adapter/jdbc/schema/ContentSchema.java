package org.jadv.server.adapter.jdbc.schema;

import java.util.List;

/** Append-only SQL fragments in the order selected by Migrations. */
final class ContentSchema {
    private ContentSchema() {}

    /** Schema shared by both database profiles. */
    static final List<String> CATALOG_STORE = List.of(
            "CREATE TABLE IF NOT EXISTS game_world.catalog (edition BIGINT PRIMARY KEY, content TEXT NOT NULL)",
            """
            CREATE TABLE IF NOT EXISTS game_world.property_definition (
              edition BIGINT REFERENCES game_world.catalog(edition), key_id VARCHAR(160) NOT NULL,
              content TEXT NOT NULL, PRIMARY KEY(edition,key_id))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.catalog_head (
              id INTEGER PRIMARY KEY CHECK(id=1), edition BIGINT NOT NULL REFERENCES game_world.catalog(edition))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.binding (
              id UUID PRIMARY KEY, edition BIGINT NOT NULL REFERENCES game_world.catalog(edition),
              template VARCHAR(160) NOT NULL, patch TEXT NOT NULL, revision BIGINT NOT NULL)
            """);

    /** History is independent of the lifetime of the author's account. */
    static final List<String> RELEASES=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.release_history (
              revision INTEGER PRIMARY KEY, author UUID NOT NULL, created BIGINT NOT NULL,
              edition INTEGER NOT NULL, content TEXT NOT NULL)
            """);

    /** Add one optional independently authorised entry point to private map releases. */
    static final List<String> MAP_RELEASES_ALTERNATE_ENTRY=List.of(
            "ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS alternate_level VARCHAR(48)",
            "ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS alternate_x DOUBLE PRECISION",
            "ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS alternate_y DOUBLE PRECISION");

    /** New editions reference shared immutable file bytes; earlier inline editions remain readable. */
    static final List<String> WORLD_CONTENT_STORE_SHARED_FILES = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.world_content_blob (
                fingerprint VARCHAR(64) PRIMARY KEY, payload BYTEA NOT NULL)
            """, """
            CREATE TABLE IF NOT EXISTS game_world.world_content_file_ref (
                world_id UUID NOT NULL, revision BIGINT NOT NULL, path VARCHAR(512) NOT NULL,
                fingerprint VARCHAR(64) NOT NULL REFERENCES game_world.world_content_blob(fingerprint),
                PRIMARY KEY (world_id, revision, path),
                FOREIGN KEY (world_id, revision) REFERENCES game_world.world_content_edition(world_id, revision))
            """);

    /** SQL migration for immutable editions, exact package files and the active edition pointer. */
    static final List<String> WORLD_CONTENT_STORE = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.world_content_edition (
                world_id UUID NOT NULL, revision BIGINT NOT NULL CHECK (revision > 0),
                fingerprint VARCHAR(64) NOT NULL UNIQUE CHECK (CHAR_LENGTH(fingerprint) = 64),
                PRIMARY KEY (world_id, revision))
            """, """
            CREATE TABLE IF NOT EXISTS game_world.world_content_file (
                world_id UUID NOT NULL, revision BIGINT NOT NULL,
                path VARCHAR(512) NOT NULL, payload BYTEA NOT NULL,
                PRIMARY KEY (world_id, revision, path),
                FOREIGN KEY (world_id, revision) REFERENCES game_world.world_content_edition (world_id, revision))
            """, """
            CREATE TABLE IF NOT EXISTS game_world.world_content_head (
                id INTEGER PRIMARY KEY CHECK (id = 1), world_id UUID NOT NULL, revision BIGINT NOT NULL,
                FOREIGN KEY (world_id, revision) REFERENCES game_world.world_content_edition (world_id, revision))
            """);

    /** Durable source shared by a public map and its future private runs. */
    static final List<String> MAP_RELEASES = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.map_release (
                map_key VARCHAR(48) NOT NULL,
                revision INTEGER NOT NULL CHECK(revision>0),
                level_key VARCHAR(48) NOT NULL,
                source_level VARCHAR(48) NOT NULL,
                source_x DOUBLE PRECISION NOT NULL,
                source_y DOUBLE PRECISION NOT NULL,
                content TEXT NOT NULL,
                author UUID NOT NULL,
                published_ms BIGINT NOT NULL,
                PRIMARY KEY(map_key,revision))
            """, """
            CREATE TABLE IF NOT EXISTS game_world.map_stock (
                map_key VARCHAR(48) PRIMARY KEY,
                revision INTEGER NOT NULL,
                FOREIGN KEY(map_key,revision) REFERENCES game_world.map_release(map_key,revision))
            """);

    /** Release requests and the progress of their atomic groups. */
    static final List<String> WORLD_RELEASES = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.world_release (
                revision BIGINT PRIMARY KEY, world_id UUID NOT NULL, author UUID NOT NULL,
                base_fingerprint VARCHAR(64) NOT NULL,
                FOREIGN KEY (world_id, revision) REFERENCES game_world.world_content_edition (world_id, revision))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.world_release_group (
                release BIGINT NOT NULL REFERENCES game_world.world_release(revision),
                ordinal INTEGER NOT NULL, point VARCHAR(24) NOT NULL, definitions TEXT NOT NULL,
                status VARCHAR(16) NOT NULL, reason TEXT NOT NULL, effective_revision BIGINT,
                PRIMARY KEY (release, ordinal))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.world_definition_version (
                world_id UUID NOT NULL, definition_id UUID NOT NULL, revision BIGINT NOT NULL,
                contents TEXT NOT NULL, PRIMARY KEY (world_id, definition_id, revision))
            """);
}
