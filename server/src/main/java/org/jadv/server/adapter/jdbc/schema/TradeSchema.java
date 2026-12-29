package org.jadv.server.adapter.jdbc.schema;

import java.util.List;

/** Append-only SQL fragments in the order selected by Migrations. */
final class TradeSchema {
    private TradeSchema() {}

    /** Excludes a second owner by original piece UUID. */
    static final List<String> BUYBACK=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.buyback (
              piece UUID PRIMARY KEY, hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              shop VARCHAR(80) NOT NULL, until_ms BIGINT NOT NULL, content TEXT NOT NULL)
            ""","CREATE INDEX IF NOT EXISTS repurchase ON game_world.buyback(hero_id,shop,until_ms)");

    /** One permanent introduction per character, independent of NPC lifetimes. */
    static final List<String> DIALOGUE = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.smith_contact (
                hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
                first_contact BIGINT NOT NULL)
            """);

    /** Shared capacity, immutable allocation terms, sender and independent receiver evidence. */
    static final List<String> FOLLOWUPS=List.of("""
            ALTER TABLE game_world.merchant_stock ADD COLUMN IF NOT EXISTS held INTEGER DEFAULT 0 NOT NULL CHECK(held>=0)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.cart_terms (
                hero_id UUID NOT NULL, request_id UUID NOT NULL, payload TEXT NOT NULL,
                PRIMARY KEY(hero_id,request_id))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.cart_delivery (
                hero_id UUID NOT NULL, request_id UUID NOT NULL, payload TEXT NOT NULL,
                at_ms BIGINT NOT NULL, state VARCHAR(10) NOT NULL CHECK(state IN ('PENDING','DONE','REVIEW')),
                PRIMARY KEY(hero_id,request_id),
                FOREIGN KEY(hero_id,request_id) REFERENCES game_world.cart_terms(hero_id,request_id))
            ""","""
            CREATE INDEX IF NOT EXISTS delivery_queue ON game_world.cart_delivery(state,at_ms)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.cart_received (
                hero_id UUID NOT NULL, request_id UUID NOT NULL, payload TEXT NOT NULL,
                PRIMARY KEY(hero_id,request_id),
                FOREIGN KEY(hero_id,request_id) REFERENCES game_world.cart_terms(hero_id,request_id))
            """);

    /** One stock row per merchant pool or character and offer. */
    static final List<String> MARKET=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.merchant_stock (
                pool VARCHAR(120) PRIMARY KEY, units INTEGER NOT NULL CHECK(units>=0), at_ms BIGINT NOT NULL)
            """);
}
