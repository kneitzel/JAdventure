package org.jadv.server.adapter.jdbc.schema;

import java.util.List;

/** Append-only SQL fragments in the order selected by Migrations. */
final class ItemSchema {
    private ItemSchema() {}

    /** Independent of combat class and level lifetime. */
    static final List<String> TRADES=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.occupation (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE, content TEXT NOT NULL)
            """);

    /** Locations refer to the current piece. Presets survive temporary absence. */
    static final List<String> EQUIPMENT=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.item_place (
              id UUID PRIMARY KEY REFERENCES game_world.item_location(id) ON DELETE CASCADE,
              place_key VARCHAR(64) NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.gear_set (
              hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE,
              title VARCHAR(64) NOT NULL, layout_json TEXT NOT NULL, PRIMARY KEY(hero_id,title))
            """);

    /** Older keys without receipts still prevent double spending. */
    static final List<String> ITEM_ACTIONS = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.item_receipt (
              hero_id UUID NOT NULL, request_id VARCHAR(240) NOT NULL,
              revision BIGINT NOT NULL, at_ms BIGINT NOT NULL, result TEXT NOT NULL,
              PRIMARY KEY(hero_id,request_id), UNIQUE(hero_id,revision),
              FOREIGN KEY(hero_id,request_id) REFERENCES game_world.item_action(hero_id,request_id) ON DELETE CASCADE)
            """);

    /** The header is the commit guard for one authoritative simulation. */
    static final List<String> ITEM_LEDGER = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.item_state (
              id INTEGER PRIMARY KEY CHECK(id=1), version BIGINT NOT NULL CHECK(version>=0), sites TEXT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.item_location (
              id UUID PRIMARY KEY REFERENCES game_world.binding(id),
              owner_id UUID REFERENCES game_world.hero(id), equipped BOOLEAN NOT NULL,
              x DOUBLE PRECISION, y DOUBLE PRECISION, spawn_id VARCHAR(240) UNIQUE,
              CHECK ((owner_id IS NULL AND x IS NOT NULL AND y IS NOT NULL AND NOT equipped)
                 OR (owner_id IS NOT NULL AND x IS NULL AND y IS NULL AND spawn_id IS NULL)))
            ""","CREATE INDEX IF NOT EXISTS item_owner ON game_world.item_location(owner_id)");

    /** One persistent marker per scope, including a removed owner's last transfer. */
    static final List<String> STOCK_VERSIONS=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.stock_version (
                holder VARCHAR(120) PRIMARY KEY, version BIGINT NOT NULL CHECK(version>0))
            ""","CREATE INDEX IF NOT EXISTS changed_stock ON game_world.stock_version(version)",
            "ALTER TABLE game_world.item_guard ADD COLUMN IF NOT EXISTS floor_level VARCHAR(100)",
            "CREATE INDEX IF NOT EXISTS placed_stock ON game_world.item_guard(floor_level)");
}
