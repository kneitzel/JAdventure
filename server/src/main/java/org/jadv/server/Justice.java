package org.jadv.server;

import de.jadventure.world.Party;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Local consequences of verified incidents. Neither witnesses nor locations enter public packets. */
final class Justice {
    /** One record per offence. A deed can clear at most one warrant. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.incident (
              id UUID PRIMARY KEY, hero_id UUID REFERENCES game_world.hero(id) ON DELETE CASCADE,
              victim VARCHAR(80) NOT NULL, kind VARCHAR(40) NOT NULL, encounter UUID NOT NULL,
              opened BIGINT NOT NULL, expires BIGINT NOT NULL, remedy VARCHAR(40), settled BIGINT)
            ""","CREATE INDEX IF NOT EXISTS wanted ON game_world.incident(hero_id,expires)","""
            CREATE TABLE IF NOT EXISTS game_world.reparation (
              run_id UUID PRIMARY KEY REFERENCES game_world.quest(id) ON DELETE CASCADE,
              earned BIGINT NOT NULL, incident UUID UNIQUE REFERENCES game_world.incident(id) ON DELETE CASCADE)
            """);
    /** Fifteen real minutes. */
    static final long PERIOD=900000;
    /** Fixed mediator payment in copper. */
    static final int FEE=50;
    /** @param id stable incident
     * @param until exclusive expiry */
    record Warrant(UUID id,long until) {}

    /** Local server operations only. */
    private Justice() {}

    /** @param c event transaction
     * @param report positive identified evidence
     * @return existing or created identity, null for unverified acts or a permanently removed offender
     * @throws SQLException on write failure */
    static UUID report(Connection c,Party.Offence report) throws SQLException {
        if (!report.effective() || report.authorized() || report.witnesses()<1 || report.actor()==null
                || !report.target().equals("smith") || !List.of("attack","theft").contains(report.kind())) return null;
        var id=UUID.nameUUIDFromBytes((report.actor()+"/"+report.target()+"/"+report.kind()+"/"+report.encounter())
                .getBytes(StandardCharsets.UTF_8));
        try (var lock=c.prepareStatement("SELECT id FROM game_world.hero WHERE id=? FOR UPDATE")) {
            lock.setObject(1,report.actor());
            // The incident may outlive its owner after a failed write. SQL errors still abort the retry.
            try (var row=lock.executeQuery()) { if (!row.next()) return null; }
        }
        try (var find=c.prepareStatement("SELECT id FROM game_world.incident WHERE id=?")) {
            find.setObject(1,id);
            try (var row=find.executeQuery()) { if (row.next()) return id; }
        }
        Factions.apply(c,report.actor(),id,new Factions.Action("offence",Map.of("dorf",-100),"",""),report.when());
        try (var put=c.prepareStatement("INSERT INTO game_world.incident VALUES(?,?,?,?,?,?,?,NULL,NULL)")) {
            put.setObject(1,id);
            put.setObject(2,report.actor());
            put.setString(3,report.target());
            put.setString(4,report.kind());
            put.setObject(5,report.encounter());
            put.setLong(6,report.when());
            put.setLong(7,Math.addExact(report.when(),PERIOD));
            put.executeUpdate();
        }
        return id;
    }

    /** @param c current transaction
     * @param hero visitor
     * @param now real milliseconds
     * @return only the visitor's outstanding incidents
     * @throws SQLException on read failure */
    static List<Warrant> active(Connection c,UUID hero,long now) throws SQLException {
        var result=new ArrayList<Warrant>();
        try (var find=c.prepareStatement("""
                SELECT id,expires FROM game_world.incident
                WHERE hero_id=? AND remedy IS NULL AND expires>? ORDER BY opened,id
                """)) {
            find.setObject(1,hero);
            find.setLong(2,now);
            try (var rows=find.executeQuery()) {
                while (rows.next()) result.add(new Warrant(rows.getObject(1,UUID.class),rows.getLong(2)));
            }
        }
        return result;
    }

    /** @param c quest settlement
     * @param run verified daily assignment
     * @param now completion instant
     * @throws SQLException on duplicate */
    static void earn(Connection c,UUID run,long now) throws SQLException {
        try (var put=c.prepareStatement("INSERT INTO game_world.reparation VALUES(?,?,NULL)")) {
            put.setObject(1,run);
            put.setLong(2,now);
            put.executeUpdate();
        }
    }

    /** @param c settlement transaction
     * @param hero verified visitor
     * @param id selected warrant
     * @param mode coins or deed
     * @param now authoritative instant
     * @return personal confirmation
     * @throws SQLException on persistence failure */
    static String settle(Connection c,UUID hero,UUID id,String mode,long now) throws SQLException {
        if (!List.of("coins","deed").contains(mode)) throw new IllegalArgumentException("Ausgleich");
        try (var lock=c.prepareStatement("""
                SELECT opened,expires,remedy FROM game_world.incident WHERE id=? AND hero_id=? FOR UPDATE
                """)) {
            lock.setObject(1,id);
            lock.setObject(2,hero);
            try (var row=lock.executeQuery()) {
                if (!row.next()) throw new IllegalArgumentException("Vorfall");
                if (row.getString(3)!=null) return "Bereits ausgeglichen";
                if (row.getLong(2)<=now) return "Abgelaufen";
                if (mode.equals("coins")) Rewards.money(c,hero,-FEE);
                else use(c,hero,id,row.getLong(1));
            }
        }
        try (var put=c.prepareStatement("UPDATE game_world.incident SET remedy=?,settled=? WHERE id=?")) {
            put.setString(1,mode);
            put.setLong(2,now);
            put.setObject(3,id);
            put.executeUpdate();
        }
        return "Fahndung beendet. Ruf bleibt unverändert.";
    }

    /** Read the settlement of a specific incident and remedy without charging or consuming a deed.
     * @param c active transaction
     * @param hero authenticated visitor
     * @param id original incident
     * @param mode exact original remedy
     * @return whether that remedy was committed for this owner
     * @throws SQLException on read failure
     */
    static boolean receipt(Connection c,UUID hero,UUID id,String mode) throws SQLException {
        try (var read=c.prepareStatement("SELECT remedy FROM game_world.incident WHERE id=? AND hero_id=?")) {
            read.setObject(1,id);
            read.setObject(2,hero);
            try (var row=read.executeQuery()) { return row.next() && mode.equals(row.getString(1)); }
        }
    }

    /** @param c active transaction
     * @param hero beneficiary
     * @param id incident
     * @param start earliest qualifying completion
     * @throws SQLException on storage failure */
    private static void use(Connection c,UUID hero,UUID id,long start) throws SQLException {
        try (var proof=c.prepareStatement("""
                SELECT r.run_id FROM game_world.reparation r JOIN game_world.quest q ON q.id=r.run_id
                WHERE q.hero_id=? AND q.status='DONE' AND r.incident IS NULL AND r.earned>=?
                ORDER BY r.earned,r.run_id FETCH FIRST 1 ROW ONLY
                """);
             var put=c.prepareStatement("UPDATE game_world.reparation SET incident=? WHERE run_id=? AND incident IS NULL")) {
            proof.setObject(1,hero);
            proof.setLong(2,start);
            try (var row=proof.executeQuery()) {
                if (!row.next()) throw new IllegalArgumentException("Tagesauftrag erforderlich");
                put.setObject(1,id);
                put.setObject(2,row.getObject(1));
                if (put.executeUpdate()!=1) throw new IllegalArgumentException("Bereits verwendet");
            }
        }
    }
}
