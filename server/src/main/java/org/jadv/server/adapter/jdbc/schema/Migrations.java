package org.jadv.server.adapter.jdbc.schema;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** Ordered, append-only schema changes shared by PostgreSQL and H2. */
public final class Migrations {
    /** Schema marker for a fully prepared test database. */
    private static final List<String> TEST_STORE = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.local_test (
                id INTEGER PRIMARY KEY CHECK (id=1))
            """);
    /** The one-based list position is the persisted version. */
    private static final List<List<String>> VERSIONS = List.of(
            List.of("CREATE SCHEMA IF NOT EXISTS game_world", """
                    CREATE TABLE accounts.account (
                        id UUID PRIMARY KEY,
                        login VARCHAR(128) NOT NULL UNIQUE,
                        password_hash VARCHAR(512) NOT NULL,
                        must_change_password BOOLEAN NOT NULL DEFAULT TRUE,
                        active BOOLEAN NOT NULL DEFAULT TRUE,
                        admin BOOLEAN NOT NULL DEFAULT FALSE,
                        wizard BOOLEAN NOT NULL DEFAULT FALSE
                    )
                    """),
            List.of("CREATE TABLE IF NOT EXISTS accounts.policy (id INTEGER PRIMARY KEY, registrations BOOLEAN NOT NULL)",
                    "INSERT INTO accounts.policy (id, registrations) VALUES (1, TRUE)"),
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.race (
                        id VARCHAR(32) PRIMARY KEY, label VARCHAR(64) NOT NULL, description VARCHAR(256) NOT NULL,
                        height_cm INTEGER NOT NULL, radius_cm INTEGER NOT NULL, vision INTEGER NOT NULL,
                        visibility INTEGER NOT NULL, model VARCHAR(64) NOT NULL, playable BOOLEAN NOT NULL)
                    ""","""
                    CREATE TABLE IF NOT EXISTS game_world.hero (
                        id UUID PRIMARY KEY, owner_id UUID NOT NULL REFERENCES accounts.account(id),
                        name VARCHAR(64) NOT NULL, name_key VARCHAR(192) UNIQUE NOT NULL,
                        race_id VARCHAR(32) NOT NULL REFERENCES game_world.race(id))
                    ""","CREATE INDEX IF NOT EXISTS hero_owner ON game_world.hero(owner_id)","""
                    INSERT INTO game_world.race VALUES
                        ('human','Mensch','Menschen erkunden die Welt zu Fuß.',180,43,100,100,'human',TRUE)
                    """),
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.location (
                        hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
                        level_id VARCHAR(48) NOT NULL, x DOUBLE PRECISION NOT NULL, y DOUBLE PRECISION NOT NULL)
                    """),
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.stock (
                        id INTEGER PRIMARY KEY, version BIGINT NOT NULL, content TEXT NOT NULL)
                    ""","""
                    CREATE TABLE IF NOT EXISTS game_world.item_action (
                        hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE,
                        request_id VARCHAR(240) NOT NULL, PRIMARY KEY(hero_id,request_id))
                    """),
            List.of("CREATE TABLE IF NOT EXISTS game_world.realm (id INTEGER PRIMARY KEY, level_id VARCHAR(48) NOT NULL)"),
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.knowledge (
                        hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE,
                        level_id VARCHAR(48) NOT NULL, page_id INTEGER NOT NULL, cells TEXT NOT NULL,
                        PRIMARY KEY(hero_id,level_id,page_id))
                    """),
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.intervention (
                        event_id UUID PRIMARY KEY, account_id UUID NOT NULL REFERENCES accounts.account(id),
                        at_ms BIGINT NOT NULL, operation VARCHAR(48) NOT NULL, subject VARCHAR(240) NOT NULL,
                        old_x DOUBLE PRECISION, old_y DOUBLE PRECISION, new_x DOUBLE PRECISION, new_y DOUBLE PRECISION,
                        old_type VARCHAR(128) NOT NULL, new_type VARCHAR(128) NOT NULL)
                    ""","CREATE TABLE IF NOT EXISTS game_world.patrol (id INTEGER PRIMARY KEY, x DOUBLE PRECISION NOT NULL, y DOUBLE PRECISION NOT NULL)"),
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.revision (
                        version INTEGER PRIMARY KEY, author UUID NOT NULL REFERENCES accounts.account(id),
                        content TEXT NOT NULL)
                    """),
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.surface (
                        code INTEGER PRIMARY KEY, family VARCHAR(32) NOT NULL, edition INTEGER NOT NULL,
                        author UUID NOT NULL REFERENCES accounts.account(id), at_ms BIGINT NOT NULL,
                        content TEXT NOT NULL, UNIQUE(family,edition))
                    """),
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.texture (
                        digest VARCHAR(64) PRIMARY KEY, author UUID NOT NULL REFERENCES accounts.account(id),
                        at_ms BIGINT NOT NULL, origin VARCHAR(240) NOT NULL, rights VARCHAR(60) NOT NULL,
                        width INTEGER NOT NULL, height INTEGER NOT NULL, content TEXT NOT NULL)
                    """), ContentSchema.CATALOG_STORE, ItemSchema.ITEM_LEDGER, ItemSchema.ITEM_ACTIONS, TradeSchema.DIALOGUE,
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.item_lot (
                      id UUID PRIMARY KEY REFERENCES game_world.item_location(id) ON DELETE CASCADE,
                      units INTEGER NOT NULL CHECK(units>0), traits VARCHAR(1024) NOT NULL)
                    """),
            ItemSchema.EQUIPMENT,
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.item_craft (
                      id UUID PRIMARY KEY REFERENCES game_world.item_location(id) ON DELETE CASCADE,
                      attributes TEXT NOT NULL)
                    """),
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.item_guard (
                      id UUID PRIMARY KEY REFERENCES game_world.item_location(id) ON DELETE CASCADE,
                      policy TEXT NOT NULL)
                    """),
            CommunitySchema.CHAT_AUDIT,
            TravelSchema.JOURNEYS,
            CharacterSchema.SKILLS,
            CharacterSchema.PROGRESS,
            QuestSchema.REWARDS,
            CharacterSchema.CLASSES,
            TradeSchema.MARKET,
            TradeSchema.BUYBACK,
            ItemSchema.TRADES,
            CommunitySchema.FACTIONS,
            QuestSchema.QUESTS,
            QuestSchema.CONVERSATIONS,
            List.of("CREATE INDEX IF NOT EXISTS quest_deadline ON game_world.quest(status,deadline)"),
            CommunitySchema.JUSTICE,
            ContentSchema.RELEASES,
            CommunitySchema.EVIDENCE,
            List.of("CREATE INDEX IF NOT EXISTS chat_record_sent_id ON accounts.chat_record(sent,id)"),
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.checkpoint_head (
                        hero_id UUID PRIMARY KEY REFERENCES game_world.hero(id) ON DELETE CASCADE,
                        visit UUID NOT NULL, revision BIGINT NOT NULL, motion BIGINT NOT NULL, effects TEXT)
                    ""","""
                    CREATE TABLE IF NOT EXISTS game_world.cart_allocation (
                        hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE,
                        request_id UUID NOT NULL, shop VARCHAR(120) NOT NULL,
                        PRIMARY KEY(hero_id,request_id))
                    """),TradeSchema.FOLLOWUPS,ItemSchema.STOCK_VERSIONS,OperatingSchema.SCHEMA,CommunitySchema.MAINTENANCE,ContentSchema.MAP_RELEASES,
            List.of("""
                    ALTER TABLE game_world.hero ADD COLUMN IF NOT EXISTS body_form VARCHAR(24)
                        NOT NULL DEFAULT 'human-male'
                        CHECK (body_form IN ('human-male','human-female','orc-male','orc-female'))
                    ""","""
                    INSERT INTO game_world.race
                        (id,label,description,height_cm,radius_cm,vision,visibility,model,playable)
                    SELECT 'orc','Ork','Orks erkunden die Welt zu Fuß.',height_cm,radius_cm,vision,visibility,'orc',TRUE
                    FROM game_world.race WHERE id='human'
                        AND NOT EXISTS (SELECT 1 FROM game_world.race WHERE id='orc')
                    """),
            TravelSchema.PRIVATE_RUNS,
            TravelSchema.DOOR_SERVICE,
            TravelSchema.RUN_LIFETIME,
            TravelSchema.MILESTONES,
            QuestSchema.MILESTONE_LOOT,
            TravelSchema.DOOR_MEMORIES,
            ContentSchema.MAP_RELEASES_ALTERNATE_ENTRY,
            ContentSchema.WORLD_CONTENT_STORE,
            TEST_STORE,
            ContentSchema.WORLD_RELEASES,
            ContentSchema.WORLD_CONTENT_STORE_SHARED_FILES,
            TravelSchema.POSITIONS_AUTHORED_MEMORY,
            CharacterSchema.HERO_STARTS,
            TravelSchema.OWN_ENTRIES,
            TravelSchema.JOURNEYS_AFTERMATH,
            QuestSchema.REWARDS_AUTHORED,
            QuestSchema.COOK_DIALOGUE,
            QuestSchema.QUEST_LOOT,
            QuestSchema.QUEST_CONCLUSION,
            QuestSchema.QUESTS_PINS,
            TravelSchema.POSITIONS_PERSONAL_EXPLORATION);

    /** @return most recent schema supported by this binary */
    public static int current() { return VERSIONS.size(); }

    /** No state outside the database. */
    private Migrations() {}

    /** @param version persisted one-based version
     * @return immutable statements in execution order */
    public static List<String> statements(int version) { return VERSIONS.get(version-1); }

    /**
     * Reads the exact contiguous schema prefix, rejecting gaps and newer stores.
     * @param sql current transaction
     * @param target highest supported version
     * @return installed version
     * @throws SQLException on invalid history or read failure
     */
    public static int history(java.sql.Statement sql,int target) throws SQLException {
        int installed = 0;
        try (var rows = sql.executeQuery("SELECT version FROM accounts.schema_history ORDER BY version")) {
            while (rows.next()) {
                if (rows.getInt(1) != ++installed || installed > target) {
                    throw new SQLException("Incompatible schema history", "JA001");
                }
            }
        }
        return installed;
    }

    /**
     * Checks mandatory data without entering any migration or repair path.
     * @param connection read-only connection
     * @param level configured deployment
     * @param requireAdmin whether admission requires a usable administrator
     * @throws SQLException on missing or incompatible data
     */
    public static void verify(Connection connection,String level,boolean requireAdmin) throws SQLException {
        try (var sql=connection.createStatement()) {
            if (history(sql,VERSIONS.size())!=VERSIONS.size()) throw new SQLException("Schema","JA001");
            try (var rows=sql.executeQuery("SELECT level_id FROM game_world.realm WHERE id=1")) {
                if (!rows.next() || !level.equals(rows.getString(1))) throw new SQLException("Level","JA002");
            }
            try (var rows=sql.executeQuery("SELECT registrations FROM accounts.policy WHERE id=1")) {
                if (!rows.next()) throw new SQLException("Policy","JA001");
            }
            try (var rows=sql.executeQuery("SELECT id,login,password_hash,must_change_password,wizard FROM accounts.account "
                    +"WHERE active AND admin FETCH FIRST ROW ONLY")) {
                if (!rows.next() && requireAdmin) throw new SQLException("Admin","JA016");
            }
        }
    }
}
