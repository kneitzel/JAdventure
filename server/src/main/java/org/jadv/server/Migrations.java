package org.jadv.server;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** Ordered, append-only schema changes shared by PostgreSQL and H2. */
final class Migrations {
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
                    """), CatalogStore.SCHEMA, ItemLedger.SCHEMA, ItemActions.SCHEMA, Dialogue.SCHEMA,
            List.of("""
                    CREATE TABLE IF NOT EXISTS game_world.item_lot (
                      id UUID PRIMARY KEY REFERENCES game_world.item_location(id) ON DELETE CASCADE,
                      units INTEGER NOT NULL CHECK(units>0), traits VARCHAR(1024) NOT NULL)
                    """),
            Equipment.SCHEMA,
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
            ChatAudit.SCHEMA,
            Journeys.SCHEMA,
            Skills.SCHEMA,
            Progress.SCHEMA,
            Rewards.SCHEMA,
            Classes.SCHEMA,
            Market.SCHEMA,
            Buyback.SCHEMA,
            Trades.SCHEMA,
            Factions.SCHEMA,
            Quests.SCHEMA,
            Conversations.SCHEMA,
            List.of("CREATE INDEX IF NOT EXISTS quest_deadline ON game_world.quest(status,deadline)"),
            Justice.SCHEMA,
            Releases.SCHEMA,
            Evidence.SCHEMA,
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
                    """),Followups.SCHEMA,StockVersions.SCHEMA,OperatingSchema.SCHEMA,Maintenance.SCHEMA,MapReleases.SCHEMA,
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
                    """),PrivateRuns.SCHEMA,DoorService.SCHEMA,RunLifetime.SCHEMA,Milestones.SCHEMA,MilestoneLoot.SCHEMA,DoorMemories.SCHEMA,MapReleases.ALTERNATE_ENTRY);

    /** @return most recent schema supported by this binary */
    static int current() { return VERSIONS.size(); }

    /** No state outside the database. */
    private Migrations() {}

    /**
     * Rejects gaps and newer versions before applying missing migrations. H2 commits
     * DDL implicitly, so an unversioned account table requires operator review.
     * @param connection dedicated startup transaction
     * @param level selected account terrain
     * @return installed version
     * @throws SQLException for incompatible history or failed statements
     */
    static int apply(Connection connection,String level) throws SQLException {
        int installed=install(connection,VERSIONS.size());
        try (var sql=connection.createStatement()) {
            CatalogStore.initialize(connection);
            CatalogStore.includeDefaults(connection, java.util.Set.of("travel-coat","robe","plain-key","ornate-key"));
            ItemLedger.initialize(connection, false);
            StockVersions.verify(connection);
            OperatingSchema.verify(connection);
            Maintenance.verify(connection);
            MapReleases.verify(connection);
            QuestSites.initialize(connection);
            DoorService.verify(connection);
            Milestones.verify(connection);
            sql.executeQuery("SELECT id, login, password_hash, must_change_password, active, admin, wizard "
                    + "FROM accounts.account WHERE 1=0").close();
            bind(sql,level);
            return installed;
        }
    }

    /** @param connection migration transaction
     * @param target last version to install, inclusive
     * @return installed version before current world initialization
     * @throws SQLException on conflicting history or failed migration */
    static int install(Connection connection,int target) throws SQLException {
        if (target<1 || target>VERSIONS.size()) throw new IllegalArgumentException("Schema");
        try (var sql = connection.createStatement()) {
            if ("PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) {
                // Serialise even the first creation of the history table across server processes.
                sql.execute("SELECT pg_advisory_xact_lock(1245996120)");
            }
            sql.execute("CREATE SCHEMA IF NOT EXISTS accounts");
            sql.execute("CREATE TABLE IF NOT EXISTS accounts.schema_history (version INTEGER PRIMARY KEY)");
            int installed=history(sql,target);
            if (installed>=41) Maintenance.original(connection);
            if (installed==0 && "H2".equals(connection.getMetaData().getDatabaseProductName())) {
                try (var present=sql.executeQuery("""
                        SELECT 1 FROM information_schema.tables
                        WHERE LOWER(table_schema)='accounts' AND LOWER(table_name)='account'
                        """)) {
                    if (present.next()) throw new SQLException("Incomplete H2 migration","JA015");
                }
            }
            while (installed < target) {
                for (String statement : VERSIONS.get(installed)) sql.execute(statement);
                // Complete data migration before recording its version. The next H2 DDL can commit that row.
                if (installed == 11) CatalogStore.initialize(connection);
                if (installed == 38) StockVersions.initialize(connection);
                if (installed == 12) ItemLedger.initialize(connection, true);
                if (installed == 15 || installed == 16 || installed == 25 || installed == 27 || installed == 31) ItemLedger.materials(connection);
                sql.executeUpdate("INSERT INTO accounts.schema_history (version) VALUES (" + ++installed + ")");
            }
            return installed;
        }
    }

    /**
     * Reads the exact contiguous schema prefix, rejecting gaps and newer stores.
     * @param sql current transaction
     * @param target highest supported version
     * @return installed version
     * @throws SQLException on invalid history or read failure
     */
    private static int history(java.sql.Statement sql,int target) throws SQLException {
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
    static void verify(Connection connection,String level,boolean requireAdmin) throws SQLException {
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
        ItemLedger.initialize(connection,false);
        StockVersions.verify(connection);
        OperatingSchema.verify(connection);
        Maintenance.verify(connection);
        MapReleases.verify(connection);
        DoorService.verify(connection);
        Milestones.verify(connection);
        CatalogStore.load(connection,CatalogStore.current(connection));
        Releases.verify(connection);
    }

    /** @param sql migration statement
     * @param level configured starting level
     * @throws SQLException on an incompatible selection */
    private static void bind(java.sql.Statement sql,String level) throws SQLException {
        try (var rows=sql.executeQuery("SELECT level_id FROM game_world.realm WHERE id=1")) {
            if (rows.next()) {
                if (!level.equals(rows.getString(1))) throw new SQLException("Incompatible level","JA002");
                return;
            }
        }
        if (!level.equals("drachenwiese")) {
            try (var rows=sql.executeQuery("SELECT id FROM game_world.stock UNION ALL SELECT 1 FROM game_world.location")) {
                if (rows.next()) throw new SQLException("Existing meadow","JA002");
            }
        }
        try (var insert=sql.getConnection().prepareStatement("INSERT INTO game_world.realm VALUES(1,?)")) {
            insert.setString(1,level);
            insert.executeUpdate();
        }
    }
}
