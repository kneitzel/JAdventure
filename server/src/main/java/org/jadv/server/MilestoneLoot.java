package org.jadv.server;

import de.jadventure.world.Gear.Profession;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.Packing;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.jadv.protocol.Game;

/** Personal milestone claims use confirmed world time and retain their award identity independently of the run. */
final class MilestoneLoot {
    /** Each claim can be collected for fifteen minutes of the beneficiary's own play. */
    static final long WINDOW=900_000L;
    /** A stage receipt fixes the whole eligible set even when its original response was lost. */
    static final List<String> SCHEMA=List.of("""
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

    /** A counter without player data. Refresh pending clocks after a milestone transaction may have added claims. */
    private static final AtomicLong AWARDS=new AtomicLong();
    /** Transaction authority for the local realm. */
    private final Database database;
    /** Revision of the local candidate list. */
    private long observed=-1;
    /** Only recipients with an outstanding timed claim need durable clock writes. */
    private Set<UUID> candidates=new HashSet<>();

    /** @param database authoritative game store */
    MilestoneLoot(Database database) { this.database=database; }

    /** Preserve the first confirmed award as part of the already locked milestone transaction.
     * @param c accepted milestone transaction under the realm barrier
     * @param run immutable playthrough identity
     * @param canonicalStage stable stage identity across published aliases
     * @param itemType verified released reward type, absent when there is no reward
     * @param eligible effective participants and their original eligible circles
     * @param now UTC confirmation time for the award receipt
     * @throws SQLException on failed storage */
    static void earn(Connection c,UUID run,String canonicalStage,String itemType,Map<UUID,UUID> eligible,long now) throws SQLException {
        if (itemType==null || itemType.isBlank()) return;
        if (!Game.ACCOUNT_TYPES.containsKey(itemType) || canonicalStage==null || canonicalStage.isBlank()
                || canonicalStage.length()>240 || now<0) throw new IllegalArgumentException("Ungültige Etappenbeute.");
        try (var check=c.prepareStatement("SELECT 1 FROM game_world.milestone_award WHERE run_id=? AND stage_key=?")) {
            check.setObject(1,run);
            check.setString(2,canonicalStage);
            try (var rows=check.executeQuery()) { if (rows.next()) return; }
        }
        try (var sql=c.prepareStatement("INSERT INTO game_world.milestone_award VALUES(?,?,?,?)")) {
            sql.setObject(1,run);
            sql.setString(2,canonicalStage);
            sql.setString(3,itemType);
            sql.setLong(4,now);
            sql.executeUpdate();
        }
        var option=Loot.milestone(itemType);
        var recipients=new ArrayList<UUID>();
        var filters=new HashMap<UUID,Map<UUID,Integer>>();
        for (var hero:eligible.keySet().stream().sorted().toList()) {
            if (!recipient(c,hero)) continue;
            recipients.add(hero);
            if (option!=null) filters.computeIfAbsent(eligible.get(hero),ignored->new HashMap<>()).put(hero,Rewards.filter(c,hero));
        }
        for (var hero:recipients) {
            var id=UUID.randomUUID();
            var piece=new ItemInstance(id.toString(),itemType,null,null,hero.toString(),false,
                    Packing.stackable(itemType)?new Packing.Lot(CatalogStore.current(c),1,"standard"):null);
            if (option!=null) {
                var progress=Progress.read(c,hero);
                var job=progress==null?Profession.MAGE:progress.job();
                var drop=Loot.BOSS.roll(hero,job,filters.get(eligible.get(hero)),ThreadLocalRandom.current(),List.of(option));
                if (drop==null) continue;
                piece=piece.crafted(drop.craft());
            }
            long until=Math.addExact(clock(c,hero),WINDOW);
            Rewards.reserve(c,hero,new Rewards.Claim(piece,0));
            try (var sql=c.prepareStatement("INSERT INTO game_world.milestone_claim VALUES(?,?,?,?,?)")) {
                sql.setObject(1,id);
                sql.setObject(2,run);
                sql.setString(3,canonicalStage);
                sql.setObject(4,hero);
                sql.setLong(5,until);
                sql.executeUpdate();
            }
        }
        if (!eligible.isEmpty()) AWARDS.incrementAndGet();
    }

    /** @param connection stage transaction
     * @param hero original contributor who may have been deleted
     * @return whether the character remains eligible to own an item
     * @throws SQLException on failed roster lookup */
    private static boolean recipient(Connection connection,UUID hero) throws SQLException {
        try (var sql=connection.prepareStatement("SELECT id FROM game_world.hero WHERE id=? FOR UPDATE")) {
            sql.setObject(1,hero);
            try (var rows=sql.executeQuery()) { return rows.next(); }
        }
    }

    /** Refresh clock eligibility after the enclosing durable stage transaction is visible. */
    static void published() { AWARDS.incrementAndGet(); }

    /** Get or initialize the recipient's durable play counter.
     * @param c accepted milestone transaction
     * @param hero verified beneficiary
     * @return cumulative accounted play
     * @throws SQLException on unavailable storage */
    private static long clock(Connection c,UUID hero) throws SQLException {
        try (var sql=c.prepareStatement("SELECT elapsed_ms FROM game_world.milestone_play WHERE hero_id=? FOR UPDATE")) {
            sql.setObject(1,hero);
            try (var rows=sql.executeQuery()) { if (rows.next()) return rows.getLong(1); }
        }
        try (var sql=c.prepareStatement("INSERT INTO game_world.milestone_play(hero_id,elapsed_ms) VALUES(?,0)")) {
            sql.setObject(1,hero);
            sql.executeUpdate();
        }
        return 0;
    }

    /** Determine whose time matters from the current committed claim rows.
     * @param c transaction sharing the stage barrier
     * @return recipients requiring accounting
     * @throws SQLException on failed lookup */
    private static Set<UUID> outstanding(Connection c) throws SQLException {
        PrivateRuns.lock(c);
        try (var sql=c.createStatement(); var rows=sql.executeQuery("""
                SELECT DISTINCT clock.hero_id FROM game_world.milestone_play clock
                JOIN game_world.milestone_claim reward ON reward.hero_id=clock.hero_id
                JOIN game_world.claim pending ON pending.piece=reward.piece
                WHERE reward.play_until>clock.elapsed_ms
                """)) {
            var result=new HashSet<UUID>();
            while (rows.next()) result.add(rows.getObject(1,UUID.class));
            return result;
        }
    }

    /** Persist only an executed, authorized play interval for connected world residents.
     * @param connected verified residents and their current checkpoint writers
     * @param step completed local simulation step
     * @param elapsed simulated milliseconds of that completed step */
    synchronized void played(Map<UUID,UUID> connected,long step,long elapsed) {
        if (connected.isEmpty() || elapsed==0) return;
        if (step<1 || elapsed<0) throw new IllegalArgumentException("Ungültige Spielzeit.");
        long revision=AWARDS.get();
        try {
            if (observed!=revision) {
                candidates=database.transaction(MilestoneLoot::outstanding);
                observed=revision;
            }
            if (java.util.Collections.disjoint(candidates,connected.keySet())) return;
            var noLongerTimed=database.transaction(c->{
                var expired=new ArrayList<UUID>();
                try (var sql=c.prepareStatement("""
                        UPDATE game_world.milestone_play SET elapsed_ms=elapsed_ms+?,visit=?,step=?
                        WHERE hero_id=? AND (visit IS NULL OR visit<>? OR step<?) AND EXISTS (
                          SELECT 1 FROM game_world.milestone_claim reward JOIN game_world.claim pending ON pending.piece=reward.piece
                          WHERE reward.hero_id=milestone_play.hero_id AND reward.play_until>milestone_play.elapsed_ms)
                        """)) {
                    sql.setLong(1,elapsed);
                    for (var hero:connected.keySet().stream().filter(candidates::contains).sorted().toList()) {
                        var visit=connected.get(hero);
                        if (!owns(c,hero,visit)) continue;
                        sql.setObject(2,visit);
                        sql.setLong(3,step);
                        sql.setObject(4,hero);
                        sql.setObject(5,visit);
                        sql.setLong(6,step);
                        if (sql.executeUpdate()==0 && !timed(c,hero)) expired.add(hero);
                    }
                }
                return expired;
            });
            candidates.removeAll(noLongerTimed);
        } catch (SQLException failure) { throw new IllegalStateException("Persönliche Spielzeit nicht bestätigt.",failure); }
    }

    /** @param c accepted play transaction
     * @param hero connected visitor
     * @param visit candidate checkpoint writer
     * @return whether the claimed play belongs to the authoritative visit
     * @throws SQLException on failed lookup */
    private static boolean owns(Connection c,UUID hero,UUID visit) throws SQLException {
        try (var sql=c.prepareStatement("""
                SELECT hero_id FROM game_world.checkpoint_head WHERE hero_id=? AND visit=? FOR UPDATE
                """)) {
            sql.setObject(1,hero);
            sql.setObject(2,visit);
            try (var rows=sql.executeQuery()) { return rows.next(); }
        }
    }

    /** @param c accepted play transaction
     * @param hero verified beneficiary
     * @return whether this character still has a timed claim
     * @throws SQLException on failed lookup */
    private static boolean timed(Connection c,UUID hero) throws SQLException {
        try (var sql=c.prepareStatement("""
                SELECT reward.piece FROM game_world.milestone_play clock
                JOIN game_world.milestone_claim reward ON reward.hero_id=clock.hero_id
                JOIN game_world.claim pending ON pending.piece=reward.piece
                WHERE clock.hero_id=? AND reward.play_until>clock.elapsed_ms FETCH FIRST ROW ONLY
                """)) {
            sql.setObject(1,hero);
            try (var rows=sql.executeQuery()) { return rows.next(); }
        }
    }
}
