package org.jadv.server;

import de.jadventure.world.ItemSpawn;
import de.jadventure.world.ItemStock;
import de.jadventure.world.LevelDefinition;
import de.jadventure.world.WorldCatalog;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jadv.protocol.Game;
import org.jadv.protocol.Point;

/** Validates and publishes data-only worlds under an immutable map key and a numbered revision. */
final class MapReleases {
    /** Durable source shared by a public map and its future private runs. */
    static final List<String> SCHEMA = List.of("""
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

    /** Add one optional independently authorised entry point to private map releases. */
    static final List<String> ALTERNATE_ENTRY=List.of(
            "ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS alternate_level VARCHAR(48)",
            "ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS alternate_x DOUBLE PRECISION",
            "ALTER TABLE game_world.map_release ADD COLUMN IF NOT EXISTS alternate_y DOUBLE PRECISION");

    /** @param connection startup connection
     * @throws SQLException on missing release and projection columns */
    static void verify(Connection connection) throws SQLException {
        try (var sql=connection.createStatement()) {
            sql.executeQuery("SELECT map_key,revision,level_key,source_level,source_x,source_y,content,author,published_ms,run_capacity FROM game_world.map_release WHERE 1=0").close();
            sql.executeQuery("SELECT map_key,revision FROM game_world.map_stock WHERE 1=0").close();
            sql.executeQuery("SELECT alternate_level,alternate_x,alternate_y FROM game_world.map_release WHERE 1=0").close();
        }
    }

    /** Maximum uploaded JSON bytes, independent of form encoding overhead. */
    static final int MAX_BYTES = 48_000;
    /** Maximum distance to use a released connection in metres. */
    static final double REACH = 2;

    /** @param map stable published key
     * @param revision immutable selected edition
     * @param definition fully resolved offline level
     * @param source trusted origin level
     * @param entrance location on the origin level
     * @param content original data-only JSON
     * @param runCapacity zero for public, minus one for full group size, or an explicit private capacity
     * @param lifetime private run intervals
     * @param alternate secondary entry configured for a private run, or null */
    record Edition(String map, int revision, LevelDefinition definition, String source, Point entrance, String content,
                   int runCapacity,RunLifetime.Policy lifetime,Origin alternate) {
        /** @return whether the published route requires a bound playthrough */
        boolean privateMap() { return runCapacity != 0; }

        /** @param fullGroup configured full party size
         * @return maximum seats for a newly created private run */
        int capacity(int fullGroup) { return runCapacity < 0 ? fullGroup : runCapacity; }

        /** @return entry and default return doorway within the authored map */
        Point arrival() {
            return definition.starts().get("Robin");
        }
    }

    /** @param id one-time proof shown with the preview
     * @param basis checked revision before publishing
     * @param edition validated proposed revision */
    record Draft(UUID id, int basis, Edition edition) {}

    /** @param level approved departure map
     * @param point approved departure point */
    record Origin(String level,Point point) {
        /** Validate a configured entry before resolving its map. */
        Origin {
            if (!key(level) || point==null) throw new IllegalArgumentException("Ungültiger Sondereingang.");
        }
    }

    /** @param map published destination
     * @param point entrance in the source map */
    record Entrance(String map, Point point) {}

    /** Storage authority for this world. */
    private final Database database;

    /** @param database durable account-world store */
    MapReleases(Database database) {
        this.database = database;
    }

    /** Reserved namespace for published map sites. Legacy demo IDs remain local to the original level. */
    static final String SITE = "@map/";
    /** Namespace reserved for isolated private map stock and routes. */
    static final String RUN = "@run/";
    /** Actual length of the private site prefix including one textual UUID. */
    private static final int RUN_PREFIX_LENGTH = runPrefix(new UUID(0,0)).length();

    /** @param map stable key
     * @return prefix for the ordinary sites of this published map */
    static String sitePrefix(String map) {
        return SITE + map + "/";
    }

    /** @param key candidate map key
     * @return true for a syntactically valid stable map or built-in level key */
    static boolean key(String key) {
        return key != null && key.matches("[a-z0-9-]{1,48}");
    }

    /** @param a one point
     * @param b other point
     * @param metres allowed distance
     * @return true within the inclusive distance */
    static boolean near(Point a, Point b, double metres) {
        return Math.hypot(a.x()-b.x(),a.y()-b.y()) <= metres;
    }

    /** @param level current or legacy source
     * @return true for the two fixed-zone levels */
    static boolean builtIn(String level) {
        return "drachenwiese".equals(level) || Frontier.ID.equals(level);
    }

    /** @param map published key
     * @return latest immutable edition or null
     * @throws IllegalStateException if the published version cannot be confirmed */
    Edition latest(String map) {
        if (!key(map) || builtIn(map)) return null;
        try {
            return database.transaction(c -> latest(c, map));
        } catch (SQLException failure) {
            throw new IllegalStateException("Map-Fassung nicht bestätigt.", failure);
        }
    }

    /** @param c read transaction
     * @param map stable key
     * @return the active edition or null
     * @throws SQLException on unavailable content */
    static Edition latest(Connection c, String map) throws SQLException {
        try (var sql = c.prepareStatement("""
                SELECT revision,level_key,source_level,source_x,source_y,content,run_capacity,idle_ms,exit_ms,limit_ms,
                       alternate_level,alternate_x,alternate_y
                FROM game_world.map_release WHERE map_key=? ORDER BY revision DESC FETCH FIRST ROW ONLY
                """)) {
            sql.setString(1, map);
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) return null;
                String json = rows.getString("content");
                var definition = resolve(json, rows.getString("level_key"));
                String alternateLevel=rows.getString("alternate_level");
                var alternate=alternateLevel==null?null:new Origin(alternateLevel,
                        new Point(rows.getDouble("alternate_x"),rows.getDouble("alternate_y")));
                return new Edition(map, rows.getInt("revision"), definition,
                        rows.getString("source_level"), new Point(rows.getDouble("source_x"), rows.getDouble("source_y")), json, rows.getInt("run_capacity"),
                        new RunLifetime.Policy(rows.getLong("idle_ms"),rows.getLong("exit_ms"),rows.getLong("limit_ms")),alternate);
            }
        }
    }

    /** @param source verified origin level
     * @return currently released entrances, sorted by map key
     * @throws IllegalStateException if a durable entrance cannot be confirmed */
    List<Entrance> entrances(String source) {
        try {
            return database.transaction(c -> entrances(c, source));
        } catch (SQLException failure) {
            throw new IllegalStateException("Eingänge nicht bestätigt.", failure);
        }
    }

    /** @param c current release read or write transaction
     * @param source verified origin level
     * @return available entrances on this level
     * @throws SQLException on storage failure */
    private static List<Entrance> entrances(Connection c, String source) throws SQLException {
        try (var sql = c.prepareStatement("""
                SELECT a.map_key,a.source_x,a.source_y FROM game_world.map_release a
                WHERE a.source_level=? AND a.revision=(SELECT MAX(b.revision) FROM game_world.map_release b
                    WHERE b.map_key=a.map_key)
                UNION ALL
                SELECT a.map_key,a.alternate_x,a.alternate_y FROM game_world.map_release a
                WHERE a.alternate_level=? AND a.revision=(SELECT MAX(b.revision) FROM game_world.map_release b
                    WHERE b.map_key=a.map_key)
                ORDER BY 1
                """)) {
            sql.setString(1, source);
            sql.setString(2, source);
            try (var rows = sql.executeQuery()) {
                var entries = new ArrayList<Entrance>();
                while (rows.next()) entries.add(new Entrance(rows.getString(1), new Point(rows.getDouble(2), rows.getDouble(3))));
                return List.copyOf(entries);
            }
        }
    }

    /** Use the installed authoring format and current portal definitions for a side-effect-free preview.
     * @param map proposed stable key
     * @param level selected level in the world document
     * @param source public origin level
     * @param entrance location in that origin
     * @param json world document from the offline editor
     * @return checked proposal bound to the current revision */
    Draft check(String map, String level, String source, Point entrance, String json) {
        return check(map,level,source,entrance,json,0);
    }

    /** @param map stable authored map key
     * @param level selected level in the world document
     * @param source trusted origin map
     * @param entrance checked origin coordinates
     * @param json portable world data
     * @param capacity routing and occupancy setting for this revision
     * @return checked proposal bound to the current revision */
    Draft check(String map, String level, String source, Point entrance, String json, int capacity) {
        return check(map,level,source,entrance,json,capacity,RunLifetime.Policy.DEFAULT);
    }

    /** @param map stable authored map key
     * @param level selected level in the world document
     * @param source trusted origin map
     * @param entrance checked origin coordinates
     * @param json portable world data
     * @param capacity routing and occupancy setting for this revision
     * @param lifetime selected private deadlines
     * @return checked proposal bound to the current revision */
    Draft check(String map, String level, String source, Point entrance, String json, int capacity,RunLifetime.Policy lifetime) {
        return check(map,level,source,entrance,json,capacity,lifetime,null);
    }

    /** @param map stable authored map key
     * @param level selected level in the world document
     * @param source trusted primary origin
     * @param entrance checked primary origin coordinates
     * @param json portable world data
     * @param capacity routing and occupancy setting for this revision
     * @param lifetime selected private deadlines
     * @param alternate optional additional point for entering the same private map
     * @return checked proposal bound to the current revision */
    Draft check(String map,String level,String source,Point entrance,String json,int capacity,RunLifetime.Policy lifetime,Origin alternate) {
        if (capacity < -1 || capacity > 1000)
            throw new IllegalArgumentException("Ungültige Instanzgröße.");
        if (!key(map) || builtIn(map) || !key(level) || !key(source) || map.equals(source)
                || entrance == null || json == null || json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new IllegalArgumentException("Map-Kennung, Eingang oder Weltdatei ungültig.");
        var definition = resolve(json, level);
        if (definition.spawns().keySet().stream().anyMatch(id -> (capacity == 0 ? sitePrefix(map).length() : RUN_PREFIX_LENGTH) + id.length() > 240))
            throw new IllegalArgumentException("Fundstellen-ID zu lang.");
        try {
            return database.transaction(c -> {
                var current = latest(c, map);
                int revision = current == null ? 0 : current.revision;
                var edition = new Edition(map, Math.incrementExact(revision), definition, source, entrance, json, capacity,lifetime,alternate);
                checkEntrance(c, edition, current);
                QuestSites.validate(c,edition);
                Milestones.check(c,current,edition);
                return new Draft(UUID.randomUUID(), revision, edition);
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Map-Prüfung nicht bestätigt.", failure);
        }
    }

    /** Prevent overlapping paths, dangling origins and changes that strand previously admitted arrivals.
     * @param c confirmed world transaction
     * @param next edition to publish
     * @param current prior edition or null
     * @throws SQLException on storage failure */
    private static void checkEntrance(Connection c, Edition next, Edition current) throws SQLException {
        if (current != null && current.privateMap() != next.privateMap())
            throw new IllegalArgumentException("Öffentliche und private Map benötigen getrennte Kennungen.");
        if (current != null && (!current.source.equals(next.source) || !current.entrance.equals(next.entrance)))
            throw new IllegalArgumentException("Der veröffentlichte Eingang bleibt bei einer neuen Version erhalten.");
        var primary=new Origin(next.source,next.entrance);
        checkOrigin(c,next.map,primary);
        if (current!=null && current.alternate!=null && !current.alternate.equals(next.alternate))
            throw new IllegalArgumentException("Der veröffentlichte Sondereingang bleibt bei einer neuen Version erhalten.");
        if (next.alternate!=null) {
            if (!next.privateMap() || primary.level.equals(next.alternate.level)
                    && near(primary.point,next.alternate.point,2*REACH))
                throw new IllegalArgumentException("Sondereingang braucht eine private Map und einen eigenen Zugang.");
            checkOrigin(c,next.map,next.alternate);
        }
        for (var entry : entrances(c, next.map)) {
            if (!LevelDefinition.permitsArrival(next.definition.collisionMap(), entry.point) || near(entry.point, next.arrival(), 2 * REACH))
                throw new IllegalArgumentException("Ein freigegebener Eingang würde unerreichbar.");
        }
    }

    /** @param c current release read or write transaction
     * @param map destination key
     * @param entry approved origin to be checked
     * @throws SQLException on unavailable map data */
    private static void checkOrigin(Connection c,String map,Origin entry) throws SQLException {
        if (map.equals(entry.level)) throw new IllegalArgumentException("Eingang liegt auf der Zielmap.");
        var origin=switch (entry.level) {
            case "drachenwiese" -> Game.meadow();
            case Frontier.ID -> Frontier.create();
            default -> {
                var published=latest(c,entry.level);
                if (published==null) throw new IllegalArgumentException("Ursprungslevel nicht freigegeben.");
                if (near(entry.point,published.arrival(),2*REACH))
                    throw new IllegalArgumentException("Eingang am vorhandenen Ausgang.");
                yield published.definition.collisionMap();
            }
        };
        if ((builtIn(entry.level) && near(entry.point,Worlds.ROAD,2*REACH))
                || !LevelDefinition.permitsArrival(origin,entry.point))
            throw new IllegalArgumentException("Kein erreichbarer eigener Eingang.");
        for (var already:entrances(c,entry.level)) {
            if (!already.map.equals(map) && near(already.point,entry.point,2*REACH))
                throw new IllegalArgumentException("Eingänge überlappen.");
        }
    }

    /** @param json bounded offline world file
     * @param level selected level in the document
     * @return validated level from the shared parser */
    private static LevelDefinition resolve(String json, String level) {
        try {
            return WorldCatalog.parse(json).resolve().level(level);
        } catch (NullPointerException malformed) {
            throw new IllegalArgumentException("Welt-JSON unvollständig.", malformed);
        }
    }

    /** Install ordinary authored sites before admitting the first visitor to this edition.
     * @param edition the just activated map edition
     * @throws IllegalStateException if the ledger could not install the new view */
    void prepareStock(Edition edition) {
        try {
            database.transaction(c -> {
                var old = ItemLedger.load(c);
                int installed = installedStock(c, edition.map);
                if (installed == edition.revision) return null;
                if (installed > edition.revision) throw new SQLException("Alte Map-Fassung.");
                ItemLedger.update(c, old, installSites(old.stock(), edition, sitePrefix(edition.map)));
                try (var sql = c.prepareStatement(installed == 0
                        ? "INSERT INTO game_world.map_stock(revision,map_key) VALUES (?,?)"
                        : "UPDATE game_world.map_stock SET revision=? WHERE map_key=?")) {
                    sql.setInt(1, edition.revision);
                    sql.setString(2, edition.map);
                    if (sql.executeUpdate() != 1) throw new SQLException("Map-Bestand nicht gespeichert.");
                }
                return null;
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Map-Bestand nicht bestätigt.", failure);
        }
    }

    /** @param c current ledger transaction
     * @param map stable key
     * @return edition whose ordinary sites are installed, or zero
     * @throws SQLException on storage failure */
    private static int installedStock(Connection c, String map) throws SQLException {
        try (var q = c.prepareStatement("SELECT revision FROM game_world.map_stock WHERE map_key=?")) {
            q.setString(1, map);
            try (var rows = q.executeQuery()) {
                return rows.next() ? rows.getInt(1) : 0;
            }
        }
    }

    /** Retain the identity and deadline of unchanged offers while replacing only edited ones.
     * @param current complete stock under the ledger guard
     * @param edition verified source and namespaced definitions
     * @param prefix only the target activation's site namespace
     * @return new stock including previous owners and other maps */
    private static ItemStock installSites(ItemStock current, Edition edition, String prefix) {
        var next = new HashMap<String,ItemSpawn>();
        edition.definition.spawns().forEach((key, site) -> next.put(prefix + key, site));
        var sites = new HashMap<>(current.spawns());
        var pieces = new HashMap<>(current.pieces());
        var vacant = new HashMap<>(current.vacant());
        for (var entry : current.spawns().entrySet()) {
            String id = entry.getKey();
            if (id.startsWith(prefix) && !Objects.equals(entry.getValue(), next.get(id))) {
                sites.remove(id);
                vacant.remove(id);
                pieces.values().removeIf(piece -> id.equals(piece.spawnId()));
            }
        }
        var added = new HashMap<String,ItemSpawn>();
        next.forEach((id, site) -> {
            if (sites.putIfAbsent(id, site) == null) added.put(id, site);
        });
        ItemStock.fresh(added).pieces().forEach((id, piece) -> {
            if (pieces.putIfAbsent(id, piece) != null) throw new IllegalStateException("Doppelte Gegenstandskennung.");
        });
        return new ItemStock(sites, pieces, vacant);
    }

    /** @param run durable private identity
     * @return isolated site namespace */
    static String runPrefix(UUID run) { return RUN + run + "/"; }

    /** Prepare the latest definition for a known private run at activation.
     * @param edition current released map definition
     * @param run durable run identity */
    void preparePrivateStock(Edition edition,UUID run) {
        try {
            database.transaction(c->{
                preparePrivateStock(c,edition,run);
                return null;
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Instanzbestand nicht bestätigt.",failure);
        }
    }

    /** @param c transaction holding the release barrier
     * @param edition prepared private definition
     * @return whether the definition remains the latest published
     * @throws SQLException on lookup failure */
    static boolean current(Connection c,Edition edition) throws SQLException {
        try (var sql=c.prepareStatement("SELECT MAX(revision) FROM game_world.map_release WHERE map_key=?")) {
            sql.setString(1,edition.map());
            try (var rows=sql.executeQuery()) { return rows.next() && rows.getInt(1)==edition.revision(); }
        }
    }

    /** @param c accepted booking transaction
     * @param edition selected and validated map data
     * @param run durable target being admitted
     * @throws SQLException on failed private floor installation */
    static void preparePrivateStock(Connection c, Edition edition, UUID run) throws SQLException {
        var old=ItemLedger.load(c);
        var next=installSites(old.stock(),edition,runPrefix(run));
        if (!next.equals(old.stock())) ItemLedger.update(c,old,next);
    }

    /** Remove unowned transient stock for one terminal private run.
     * @param c accepted lifetime transaction
     * @param run terminated identity
     * @throws SQLException on failed cleanup */
    static void retirePrivateStock(Connection c,UUID run) throws SQLException {
        var old=ItemLedger.load(c);
        String prefix=runPrefix(run);
        String floor="@"+run;
        var sites=new HashMap<>(old.stock().spawns());
        var vacant=new HashMap<>(old.stock().vacant());
        var pieces=new HashMap<>(old.stock().pieces());
        sites.keySet().removeIf(site->site.startsWith(prefix));
        vacant.keySet().removeIf(site->site.startsWith(prefix));
        pieces.values().removeIf(piece->piece.owner()==null && (piece.spawnId()!=null && piece.spawnId().startsWith(prefix)
                || de.jadventure.world.Inventory.locate(piece,"")
                    instanceof de.jadventure.world.Inventory.ItemLocation.Ground ground && floor.equals(ground.level())));
        var next=new ItemStock(sites,pieces,vacant);
        if (!next.equals(old.stock())) ItemLedger.update(c,old,next);
    }

    /** Recheck authority and base under the same transaction that publishes the version.
     * @param user currently authenticated author
     * @param draft exact checked proposal
     * @param now publication time
     * @return newly published edition */
    Edition apply(Accounts.User user, Draft draft, long now) {
        if (!user.wizard()) throw new SecurityException("Magierrecht erforderlich.");
        try {
            return Accounts.authorized(user, true, () -> database.transaction(c -> {
                PrivateRuns.lock(c);
                var edition = draft.edition;
                var current = latest(c, edition.map);
                if ((current == null ? 0 : current.revision) != draft.basis)
                    throw new IllegalArgumentException("Die Map wurde geändert. Erneut prüfen.");
                checkEntrance(c, edition, current);
                QuestSites.validate(c,edition);
                var stageKeys=Milestones.check(c,current,edition);
                try (var sql = c.prepareStatement("""
                        INSERT INTO game_world.map_release
                            (map_key,revision,level_key,source_level,source_x,source_y,content,author,published_ms,
                             run_capacity,idle_ms,exit_ms,limit_ms,alternate_level,alternate_x,alternate_y)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """)) {
                    sql.setString(1, edition.map);
                    sql.setInt(2, edition.revision);
                    sql.setString(3, edition.definition.id());
                    sql.setString(4, edition.source);
                    sql.setDouble(5, edition.entrance.x());
                    sql.setDouble(6, edition.entrance.y());
                    sql.setString(7, edition.content);
                    sql.setObject(8, user.id());
                    sql.setLong(9, now);
                    sql.setInt(10, edition.runCapacity());
                    sql.setLong(11, edition.lifetime().idle());
                    sql.setLong(12, edition.lifetime().exit());
                    sql.setLong(13, edition.lifetime().limit());
                    var alternate=edition.alternate;
                    sql.setString(14,alternate==null?null:alternate.level);
                    sql.setObject(15,alternate==null?null:alternate.point.x(),java.sql.Types.DOUBLE);
                    sql.setObject(16,alternate==null?null:alternate.point.y(),java.sql.Types.DOUBLE);
                    sql.executeUpdate();
                }
                Milestones.publish(c,edition,stageKeys);
                return edition;
            }));
        } catch (SQLException failure) {
            throw new IllegalStateException("Map-Freigabe nicht bestätigt.", failure);
        }
    }
}
