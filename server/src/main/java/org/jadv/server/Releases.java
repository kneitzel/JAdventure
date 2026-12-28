package org.jadv.server;

import com.google.protobuf.Struct;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import static org.jadv.protocol.Wizard.*;

/** Immutable story releases under the session monitor and a database uniqueness constraint. */
final class Releases {
    /** History is independent of the lifetime of the author's account. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.release_history (
              revision INTEGER PRIMARY KEY, author UUID NOT NULL, created BIGINT NOT NULL,
              edition INTEGER NOT NULL, content TEXT NOT NULL)
            """);
    /** Utility operations only. */
    private Releases() {}

    /** @param c active transaction
     * @param version exact revision or -1 for the current one
     * @return checked package
     * @throws SQLException on storage failure */
    static Sandbox.Bundle get(Connection c,int version) throws SQLException {
        if (version!=0) try (var sql=c.prepareStatement("""
                SELECT revision,content FROM game_world.release_history WHERE revision=? OR ?=-1
                ORDER BY revision DESC FETCH FIRST ROW ONLY""")) {
            sql.setInt(1,version);
            sql.setInt(2,version);
            try (var row=sql.executeQuery()) {
                if (row.next()) {
                    var pack=Sandbox.parse(row.getString(2));
                    if (pack.revision()!=row.getInt(1)) throw new SQLException("Paketrevision");
                    return pack;
                }
            }
        }
        if (version!=0 && version!=-1) throw new IllegalArgumentException("Unbekannte Revision");
        return new Sandbox.Bundle(Sandbox.SOURCE,0,Map.of(),new Scenarios(Scenarios.DEFAULTS));
    }

    /** @param c active connection
     * @param run bound story
     * @return whether the finder can share this clue
     * @throws SQLException on missing data */
    static boolean shared(Connection c,Quests.Run run) throws SQLException {
        if (run.definition().edition()<=3) return true;
        try (var sql=c.prepareStatement("SELECT content FROM game_world.release_history WHERE edition=?")) {
            sql.setInt(1,run.definition().edition());
            try (var rows=sql.executeQuery()) {
                if (!rows.next()) throw new SQLException("Fehlende Auftragsfassung");
                return Boolean.parseBoolean(Sandbox.parse(rows.getString(1)).scenario().values().get("quest.shared"));
            }
        }
    }

    /** @param c startup transaction before opening listeners
     * @throws SQLException on read failure */
    static void verify(Connection c) throws SQLException {
        try (var sql=c.createStatement(); var rows=sql.executeQuery("""
                SELECT q.edition,q.content,s.content FROM game_world.quest q
                LEFT JOIN game_world.story s ON q.story=s.story AND q.edition=s.edition
                WHERE q.status IN ('ACTIVE','READY')""")) {
            while (rows.next()) {
                var run=CatalogStore.decode(rows.getString(2),Quests.Run.class);
                if (rows.getString(3)==null || !run.definition().equals(CatalogStore.decode(rows.getString(3),Quests.Definition.class)))
                    throw new IllegalStateException("Gebundene Auftragsversion fehlt oder weicht ab · "+rows.getInt(1));
            }
        }
        try (var sql=c.prepareStatement("""
                SELECT r.revision,r.edition,r.content,s.content FROM game_world.release_history r
                LEFT JOIN game_world.story s ON s.story=? AND s.edition=r.edition ORDER BY r.revision""")) {
            sql.setString(1,Conversations.FARM);
            try (var rows=sql.executeQuery()) {
                int expected=0;
                while (rows.next()) {
                    var pack=Sandbox.parse(rows.getString(3));
                    if (rows.getInt(1)!=++expected || pack.revision()!=expected || rows.getString(4)==null
                            || !pack.scenario().farm(rows.getInt(2)).equals(CatalogStore.decode(rows.getString(4),Quests.Definition.class)))
                        throw new IllegalStateException("Pflichtversion fehlt oder weicht ab · Paket "+expected);
                }
            }
        }
        try (var sql=c.prepareStatement("""
                SELECT s.edition FROM game_world.story s LEFT JOIN game_world.release_history r
                ON r.edition=s.edition WHERE s.story=? AND s.edition>? AND r.revision IS NULL
                FETCH FIRST 1 ROW ONLY""")) {
            sql.setString(1,Conversations.FARM);
            sql.setInt(2,Conversations.farm().edition());
            try (var rows=sql.executeQuery()) {
                if (rows.next()) throw new IllegalStateException("Fehlendes Paket für Auftragsversion "+rows.getInt(1));
            }
        }
    }

    /** @param db server
     * @return single release for loot and workshop bindings
     * @throws IllegalStateException when the active release cannot be loaded */
    static Sandbox.Bundle active(Database db) {
        try { return db.transaction(c->get(c,-1)); }
        catch (SQLException failure) { throw new IllegalStateException("Paketversion fehlt",failure); }
    }

    /** @param <T> one atomic element
     * @param base author's initial snapshot
     * @param draft proposed changes
     * @param live latest release
     * @return union with disjoint edits */
    private static <T> Map<String,T> merge(Map<String,T> base,Map<String,T> draft,Map<String,T> live) {
        var result=new TreeMap<>(live);
        var keys=new java.util.TreeSet<>(base.keySet());
        keys.addAll(draft.keySet());
        for (String id:keys) {
            var next=draft.get(id);
            if (Objects.equals(base.get(id),next)) continue;
            if (!Objects.equals(base.get(id),live.get(id)) && !Objects.equals(next,live.get(id)))
                throw new IllegalArgumentException("Konflikt "+id+" · aktuell "+live.get(id)+" · Entwurf "+next);
            if (next==null) result.remove(id);
            else result.put(id,next);
        }
        return result;
    }

    /** @param c active transaction
     * @param author authenticated account
     * @param draft immutable proposed content
     * @param now audit time
     * @return new release or previous equal receipt
     * @throws SQLException on write failure */
    static Sandbox.Bundle publish(Connection c,UUID author,Sandbox.Bundle draft,long now) throws SQLException {
        try (var check=c.prepareStatement("SELECT id FROM accounts.account WHERE id=? AND active AND wizard AND NOT must_change_password FOR UPDATE")) {
            check.setObject(1,author);
            try (var rows=check.executeQuery()) {
                if (!rows.next()) throw new IllegalArgumentException("Magierzugriff entzogen");
            }
        }
        var base=get(c,draft.revision());
        var live=get(c,-1);
        var entries=merge(base.definitions(),draft.definitions(),live.definitions());
        var scenario=new Scenarios(merge(base.scenario().values(),draft.scenario().values(),live.scenario().values()));
        if (entries.equals(live.definitions()) && scenario.equals(live.scenario())) return live;
        var pack=new Sandbox.Bundle(Sandbox.SOURCE,Math.incrementExact(live.revision()),entries,scenario);
        var body=CatalogStore.encode(pack);
        Sandbox.parse(body);
        var last=Quests.find(c,Conversations.FARM,0);
        int edition=Math.incrementExact(last==null?Conversations.farm().edition():last.edition());
        Quests.publish(c,scenario.farm(edition));
        try (var sql=c.prepareStatement("INSERT INTO game_world.release_history VALUES(?,?,?,?,?)")) {
            sql.setInt(1,pack.revision());
            sql.setObject(2,author);
            sql.setLong(3,now);
            sql.setInt(4,edition);
            sql.setString(5,body);
            sql.executeUpdate();
        }
        return pack;
    }

    /** @param db local storage
     * @param draft authenticated session
     * @param body request
     * @param now audit time
     * @return updated editor state */
    static Struct respond(Database db,Studio draft,Struct body,long now) {
        try {
            String mode=text(body,"mode");
            if (!List.of("publish","restore","reload").contains(mode)) return draft.respond(body);
            var active=db.transaction(c->{
                if (mode.equals("publish")) {
                    if (body.containsFields("base") && index(body,"base") != draft.version)
                        throw new IllegalArgumentException("Entwurfsbasis geändert. Erneut prüfen.");
                    return publish(c,draft.owner,Sandbox.bundle(draft),now);
                }
                if (mode.equals("reload")) return get(c,-1);
                int revision=Integer.parseInt(text(body,"revision"));
                if (revision<0) throw new IllegalArgumentException("Revision");
                return get(c,revision);
            });
            draft.sandbox.clear();
            if (mode.equals("restore")) draft.change(active.definitions(), active.scenario());
            else draft.load(active);
            return draft.view(switch (mode) {
                case "publish" -> "Aktiv · Revision "+draft.version;
                case "reload" -> "Aktuelle Fassung geladen";
                default -> "Wiederherstellung als Entwurf · "+active.revision();
            });
        } catch (SQLException failure) { throw new IllegalStateException("Paket nicht gesichert",failure); }
        catch (IllegalArgumentException error) { return draft.view("Fehler · "+error.getMessage()); }
    }
}
