package org.jadv.server.adapter.jdbc.schema;

import java.util.List;

/** Append-only SQL fragments in the order selected by Migrations. */
final class QuestSchema {
    private QuestSchema() {}

    /** Durable response for a lost approval reply. */
    static final List<String> CONVERSATIONS=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.answer (
              hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE, ticket UUID, message TEXT NOT NULL,
              PRIMARY KEY(hero_id,ticket))
            """);

    /** Historical reply independent of location, active publication or current progress. */
    static final List<String> COOK_DIALOGUE=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.cook_answer (
              hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE,
              ticket UUID NOT NULL, content TEXT NOT NULL, PRIMARY KEY(hero_id,ticket))
            """);

    /** Personal abandonment receipts survive reconnects and subsequent runs. */
    static final List<String> QUEST_CONCLUSION=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.quest_abandon (
              hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              ticket UUID NOT NULL, run_id UUID NOT NULL REFERENCES game_world.quest(id) ON DELETE CASCADE,
              revision BIGINT NOT NULL CHECK(revision>0), message TEXT NOT NULL, PRIMARY KEY(hero_id,ticket))
            """);

    /** Finds exist only while pending. Held quest items are keyed by their exact run and target. */
    static final List<String> QUEST_LOOT=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.quest_find (
              id UUID PRIMARY KEY, hero_id UUID NOT NULL, attempt UUID NOT NULL,
              run_id UUID NOT NULL REFERENCES game_world.quest(id) ON DELETE CASCADE,
              objective TEXT NOT NULL, item_id UUID NOT NULL, units INTEGER NOT NULL CHECK(units>0), label TEXT NOT NULL,
              UNIQUE(hero_id,attempt,run_id,objective),
              FOREIGN KEY(hero_id,attempt) REFERENCES game_world.reward(hero_id,attempt) ON DELETE CASCADE)
            ""","CREATE INDEX IF NOT EXISTS quest_find_goal ON game_world.quest_find(run_id,objective)","""
            CREATE TABLE IF NOT EXISTS game_world.quest_piece (
              run_id UUID NOT NULL REFERENCES game_world.quest(id) ON DELETE CASCADE,
              objective TEXT NOT NULL, item_id UUID NOT NULL, units INTEGER NOT NULL CHECK(units>0),
              PRIMARY KEY(run_id,objective))
            """);

    /** View preferences live beside the sealed run and leave its revision untouched. */
    static final List<String> QUESTS_PINS=List.of("ALTER TABLE game_world.quest ADD COLUMN IF NOT EXISTS pinned BOOLEAN NOT NULL DEFAULT FALSE");

    /** Explicit versions, searchable run state and independent event receipts. */
    static final List<String> QUESTS=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.story (
              story VARCHAR(100), edition INTEGER, content TEXT NOT NULL, PRIMARY KEY(story,edition))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.quest (
              id UUID PRIMARY KEY, hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              story VARCHAR(100) NOT NULL, edition INTEGER NOT NULL, phase VARCHAR(100) NOT NULL,
              status VARCHAR(16) NOT NULL, revision BIGINT NOT NULL, deadline BIGINT NOT NULL, content TEXT NOT NULL,
              FOREIGN KEY(story,edition) REFERENCES game_world.story(story,edition))
            ""","CREATE INDEX IF NOT EXISTS quest_owner ON game_world.quest(hero_id,story,status)","""
            CREATE TABLE IF NOT EXISTS game_world.quest_event (
              run_id UUID REFERENCES game_world.quest(id) ON DELETE CASCADE, cause UUID, content TEXT NOT NULL,
              PRIMARY KEY(run_id,cause))
            """);

    /** A stage receipt fixes the whole eligible set even when its original response was lost. */
    static final List<String> MILESTONE_LOOT=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.milestone_award (
              run_id UUID NOT NULL, stage_key VARCHAR(240) NOT NULL, item_type VARCHAR(80) NOT NULL,
              earned_ms BIGINT NOT NULL, PRIMARY KEY(run_id,stage_key))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.milestone_play (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
              elapsed_ms BIGINT NOT NULL CHECK(elapsed_ms>=0), visit UUID, step BIGINT NOT NULL DEFAULT 0)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.milestone_claim (
              piece UUID PRIMARY KEY, run_id UUID NOT NULL, stage_key VARCHAR(240) NOT NULL,
              hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE, play_until BIGINT NOT NULL,
              UNIQUE(run_id,stage_key,hero_id),
              FOREIGN KEY(run_id,stage_key) REFERENCES game_world.milestone_award(run_id,stage_key))
            ""","""
            CREATE INDEX IF NOT EXISTS milestone_claim_recipient ON game_world.milestone_claim(hero_id,play_until)
            """);

    /** Existing personal claims can optionally retain the ordinary attempt that issued them. */
    static final List<String> REWARDS_AUTHORED=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.victory_claim (
                piece UUID PRIMARY KEY REFERENCES game_world.claim(piece) ON DELETE CASCADE,
                attempt UUID NOT NULL REFERENCES game_world.victory(attempt))
            ""","CREATE INDEX IF NOT EXISTS victory_claim_attempt ON game_world.victory_claim(attempt)","""
            CREATE TABLE IF NOT EXISTS game_world.authored_loot_preference (
                hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE, automatic BOOLEAN NOT NULL)
            """);

    /** Original result and mutable delivery status are deliberately separate. */
    static final List<String> REWARDS=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.victory (
              attempt UUID PRIMARY KEY, at_ms BIGINT NOT NULL, body TEXT NOT NULL)
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.loot_filter (
              hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
              minimum_grade INTEGER NOT NULL CHECK(minimum_grade BETWEEN 0 AND 6))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.reward (
              hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              attempt UUID NOT NULL REFERENCES game_world.victory(attempt),at_ms BIGINT NOT NULL,
              body TEXT NOT NULL,PRIMARY KEY(hero_id,attempt))
            ""","""
            CREATE TABLE IF NOT EXISTS game_world.claim (
              hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              piece UUID PRIMARY KEY,expires BIGINT NOT NULL,body TEXT NOT NULL)
            ""","CREATE INDEX IF NOT EXISTS by_recipient ON game_world.claim(hero_id,expires)");
}
