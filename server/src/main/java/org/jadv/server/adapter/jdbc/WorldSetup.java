package org.jadv.server.adapter.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import org.jadv.server.adapter.jdbc.schema.Migrations;
import org.jadv.server.adapter.jdbc.schema.OperatingSchema;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.Releases;
import org.jadv.server.content.release.MapReleases;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.StockVersions;
import org.jadv.server.operations.Maintenance;
import org.jadv.server.quest.QuestSites;
import org.jadv.server.travel.DoorService;
import org.jadv.server.travel.Milestones;

/** Seeds and verifies domain data after checking the ordered SQL history. */
public final class WorldSetup {
    private WorldSetup() {}

    /** @param connection migration transaction
     * @param target last version to install, inclusive
     * @return installed version before current world initialization
     * @throws SQLException on conflicting history or failed migration */
    public static int install(Connection connection,int target) throws SQLException {
        if (target<1 || target>Migrations.current()) throw new IllegalArgumentException("Schema");
        try (var sql = connection.createStatement()) {
            if ("PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) {
                // Serialise even the first creation of the history table across server processes.
                sql.execute("SELECT pg_advisory_xact_lock(1245996120)");
            }
            sql.execute("CREATE SCHEMA IF NOT EXISTS accounts");
            sql.execute("CREATE TABLE IF NOT EXISTS accounts.schema_history (version INTEGER PRIMARY KEY)");
            int installed=Migrations.history(sql,target);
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
                for (String statement : Migrations.statements(installed+1)) sql.execute(statement);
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
     * Rejects gaps and newer versions before applying missing migrations. H2 commits
     * DDL implicitly, so an unversioned account table requires operator review.
     * @param connection dedicated startup transaction
     * @param level selected account terrain
     * @return installed version
     * @throws SQLException for incompatible history or failed statements
     */
    public static int apply(Connection connection,String level) throws SQLException {
        int installed=install(connection,Migrations.current());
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

    /**
     * Checks mandatory data without entering any migration or repair path.
     * @param connection read-only connection
     * @param level configured deployment
     * @param requireAdmin whether admission requires a usable administrator
     * @throws SQLException on missing or incompatible data
     */
    public static void verify(Connection connection,String level,boolean requireAdmin) throws SQLException {
        Migrations.verify(connection,level,requireAdmin);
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
