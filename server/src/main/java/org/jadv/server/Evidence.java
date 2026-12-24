package org.jadv.server;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Structured operator evidence, independent of permanent ledger decisions. */
final class Evidence {
    /** Each correction reverses only one original coin award. */
    static final List<String> SCHEMA=List.of("""
            ALTER TABLE game_world.wallet ADD COLUMN IF NOT EXISTS revision BIGINT DEFAULT 0 NOT NULL
            ""","""
            CREATE TABLE IF NOT EXISTS accounts.operation_log (
              id UUID PRIMARY KEY, category VARCHAR(20) NOT NULL, recorded BIGINT NOT NULL,
              operator_id UUID, hero_id UUID, attempt UUID, purpose VARCHAR(160), revision BIGINT, expires BIGINT NOT NULL)
            ""","CREATE INDEX IF NOT EXISTS expiry_log ON accounts.operation_log(expires)","""
            CREATE TABLE IF NOT EXISTS game_world.correction (
              hero_id UUID NOT NULL, attempt UUID NOT NULL, operator_id UUID NOT NULL, cause VARCHAR(160) NOT NULL,
              revision BIGINT NOT NULL, copper BIGINT NOT NULL, posted BIGINT NOT NULL, PRIMARY KEY(hero_id,attempt))
            """);

    /** @param actor operator
     * @param hero affected account character
     * @param attempt source victory
     * @param reason specific justification
     * @param revision wallet version
     * @param until exclusive expiration */
    record Approval(UUID actor,UUID hero,UUID attempt,String reason,long revision,long until) {}
    /** Receipts expire independently of wallet history. */
    final long operations;
    /** Fixed diagnostic codes expire sooner. */
    final long diagnostics;
    /** Local server. */
    private final Database db;

    /** @param db server
     * @param settings process options */
    Evidence(Database db,Map<String,String> settings) {
        this.db=db;
        operations=days(settings,"JADV_OPERATION_DAYS",90);
        diagnostics=days(settings,"JADV_DIAGNOSTIC_DAYS",14);
    }

    /** @param env settings
     * @param key configuration name
     * @param initial default days
     * @return retention in milliseconds */
    private long days(Map<String,String> env,String key,int initial) {
        int count=Integer.parseInt(env.getOrDefault(key,""+initial));
        if (count<1 || count>3650) throw new IllegalArgumentException(key);
        return count*86400000L;
    }

    /** @param c active connection
     * @param code fixed internal category
     * @param record subject or null for a diagnostic
     * @param now audit time
     * @throws SQLException on write failure */
    private void log(Connection c,String code,Approval record,long now) throws SQLException {
        try (var put=c.prepareStatement("INSERT INTO accounts.operation_log VALUES(?,?,?,?,?,?,?,?,?)")) {
            put.setObject(1,UUID.randomUUID());
            put.setString(2,code);
            put.setLong(3,now);
            put.setObject(4,record==null?null:record.actor);
            put.setObject(5,record==null?null:record.hero);
            put.setObject(6,record==null?null:record.attempt);
            put.setString(7,record==null?null:record.reason);
            put.setLong(8,record==null?0:record.revision);
            put.setLong(9,Math.addExact(now,record==null?diagnostics:operations));
            put.executeUpdate();
        }
    }

    /** @param now trusted clock
     * @throws SQLException on cleanup failure */
    void purge(long now) throws SQLException {
        db.transaction(c->{
            try (var delete=c.prepareStatement("DELETE FROM accounts.operation_log WHERE expires<=?")) {
                delete.setLong(1,now);
                delete.executeUpdate();
            }
            log(c,"CLEANUP",null,now);
            return null;
        });
    }

    /** @param actor authenticated operator
     * @param form private web request
     * @param now current instant
     * @return receipt with original amount, revision and consequences
     * @throws SQLException on storage failure */
    String review(UUID actor,Map<String,String> form,long now) throws SQLException {
        var hero=UUID.fromString(form.getOrDefault("hero",""));
        var attempt=UUID.fromString(form.getOrDefault("attempt",""));
        String reason=form.getOrDefault("reason","").strip();
        if (reason.length()<5 || reason.length()>160 || reason.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Konkreten Anlass angeben");
        String reference=form.getOrDefault("approval","").strip();
        return db.transaction(c->{
            try (var check=c.prepareStatement("SELECT id FROM accounts.account WHERE id=? AND active AND admin AND NOT must_change_password FOR UPDATE")) {
                check.setObject(1,actor);
                try (var row=check.executeQuery()) { if (!row.next()) throw new SecurityException("Administrator erforderlich"); }
            }
            var balance=Rewards.money(c,hero,0);
            long version;
            try (var wallet=c.prepareStatement("SELECT revision FROM game_world.wallet WHERE hero_id=?")) {
                wallet.setObject(1,hero);
                try (var row=wallet.executeQuery()) { version=row.next()?row.getLong(1):-1; }
            }
            var record=new Approval(actor,hero,attempt,reason,version,now+120000);
            log(c,"LOOKUP",record,now);
            Rewards.Share award;
            try (var query=c.prepareStatement("""
                    SELECT r.body, b.copper FROM game_world.reward r LEFT JOIN game_world.correction b
                    ON r.hero_id=b.hero_id AND r.attempt=b.attempt WHERE r.hero_id=? AND r.attempt=?""")) {
                query.setObject(1,hero);
                query.setObject(2,attempt);
                try (var row=query.executeQuery()) {
                    if (!row.next()) return "Kein passender Beleg";
                    if (row.getObject(2)!=null) return "Bereits gegengebucht · "+row.getLong(2)+" Kupfer";
                    award=CatalogStore.decode(row.getString(1),Rewards.Share.class);
                }
            }
            if (!hero.equals(award.hero()) || award.copper()<1 || award.copper()>101 || balance<award.copper())
                return "Gesperrt · Betrag manuell prüfen";
            for (var claim:award.claims()) {
                try (var query=c.prepareStatement("SELECT body FROM game_world.claim WHERE hero_id=? AND piece=? FOR UPDATE")) {
                    query.setObject(1,hero);
                    query.setObject(2,UUID.fromString(claim.piece().id()));
                    try (var row=query.executeQuery()) {
                        if (!row.next() || !claim.piece().equals(CatalogStore.decode(row.getString(1),de.jadventure.world.ItemInstance.class)))
                            return "Gesperrt · Besitz manuell prüfen";
                    }
                }
            }
            String impact=balance+" → "+(balance-award.copper())+" Kupfer · Revision "+version+" · Stücke und Erfahrung unverändert";
            if (reference.isEmpty()) {
                var id=UUID.randomUUID();
                try (var insert=c.prepareStatement("INSERT INTO accounts.operation_log VALUES(?,?,?,?,?,?,?,?,?)")) {
                    insert.setObject(1,id);
                    insert.setString(2,"APPROVAL");
                    insert.setLong(3,now);
                    insert.setObject(4,actor);
                    insert.setObject(5,hero);
                    insert.setObject(6,attempt);
                    insert.setString(7,reason);
                    insert.setLong(8,version);
                    insert.setLong(9,record.until);
                    insert.executeUpdate();
                }
                return "Vorschau · "+impact+" · Bestätigung binnen 120 Sekunden · "+id;
            }
            try (var verify=c.prepareStatement("""
                    DELETE FROM accounts.operation_log WHERE id=? AND category='APPROVAL' AND operator_id=? AND hero_id=?
                    AND attempt=? AND purpose=? AND revision=? AND expires>?""")) {
                verify.setObject(1,UUID.fromString(reference));
                verify.setObject(2,actor);
                verify.setObject(3,hero);
                verify.setObject(4,attempt);
                verify.setString(5,reason);
                verify.setLong(6,version);
                verify.setLong(7,now);
                if (verify.executeUpdate()!=1) return "Veraltete Vorschau · erneut prüfen";
            }
            Rewards.money(c,hero,-award.copper());
            try (var post=c.prepareStatement("INSERT INTO game_world.correction VALUES(?,?,?,?,?,?,?)")) {
                post.setObject(1,hero);
                post.setObject(2,attempt);
                post.setObject(3,actor);
                post.setString(4,reason);
                post.setLong(5,version);
                post.setLong(6,award.copper());
                post.setLong(7,now);
                post.executeUpdate();
            }
            log(c,"REVERSAL",record,now);
            return "Gegengebucht · "+impact;
        });
    }
}
