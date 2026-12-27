package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Gear.Profession;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.ItemStock;
import de.jadventure.world.Packing;
import de.jadventure.world.Participation;
import de.jadventure.world.Party;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static org.jadv.protocol.Wizard.*;

/** One atomic decision per victory. No equipped or usable piece exists before collection. */
final class Rewards {
    /** Server-side starting value. Published victories are always read back from their receipt. */
    private static final long SEED=new java.util.Random().nextLong();

    /** Derive the same outcome stream regardless of the database worker that wins the race.
     * @param seed server or test input
     * @param attempt server-assigned encounter
     * @return local stream for the ordered victory transaction */
    static RandomGenerator draws(long seed,UUID attempt) {
        long first=new java.util.SplittableRandom(seed+attempt.getMostSignificantBits()).nextLong();
        return new java.util.SplittableRandom(first+attempt.getLeastSignificantBits());
    }

    /** Real-time collection window. */
    static final long WEEK=604800000L;
    /** Original result and mutable delivery status are deliberately separate. */
    static final List<String> SCHEMA=List.of("""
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

    /** @param piece reserved item
     * @param until real time or zero for mandatory */
    record Claim(ItemInstance piece,long until) {}
    /** @param claim persisted existing claim format
     * @param playRemaining remaining simulated play for a milestone claim, null for traditional claims */
    private record Available(Claim claim,Long playRemaining) {}

    /** @param hero verified beneficiary
     * @param copper direct award
     * @param xp actual experience
     * @param claims generated items */
    record Share(UUID hero,long copper,long xp,List<Claim> claims) {}
    /** @param attempt unique attempt
     * @param enemy placement
     * @param shares fixed individual awards */
    record Result(UUID attempt,String enemy,List<Share> shares) {}
    /** @param result durable decision
     * @param fresh dispatch only once */
    record Booking(Result result,boolean fresh) {}

    /** Storage authority. */
    private final Database db;
    /** Personal inventory authority. */
    private final Possessions repo;

    /** @param db game database
     * @param repo live stock */
    Rewards(Database db,Possessions repo) { this.db=db; this.repo=repo; }

    /** @param c transaction
     * @param id verified hero
     * @return current private minimum
     * @throws SQLException on read failure */
    static int filter(Connection c,UUID id) throws SQLException {
        try (var sql=c.prepareStatement("SELECT minimum_grade FROM game_world.loot_filter WHERE hero_id=?")) {
            sql.setObject(1,id);
            try (var row=sql.executeQuery()) { return row.next()?row.getInt(1):0; }
        }
    }

    /** @param c transaction
     * @param hero owning character
     * @param floor lowest accepted quality or six
     * @throws SQLException on write failure */
    static void filter(Connection c,UUID hero,int floor) throws SQLException {
        if (floor<0 || floor>6) throw new IllegalArgumentException("Beutestufe");
        try (var remove=c.prepareStatement("DELETE FROM game_world.loot_filter WHERE hero_id=?");
             var add=c.prepareStatement("INSERT INTO game_world.loot_filter VALUES(?,?)")) {
            remove.setObject(1,hero);
            remove.executeUpdate();
            add.setObject(1,hero);
            add.setInt(2,floor);
            add.executeUpdate();
        }
    }

    /** @param c enclosing transaction
     * @param id verified hero
     * @param amount signed change in copper
     * @return new wallet balance
     * @throws SQLException on failed save */
    static long money(Connection c,UUID id,long amount) throws SQLException {
        try (var read=c.prepareStatement("SELECT balance FROM game_world.wallet WHERE hero_id=? FOR UPDATE")) {
            read.setObject(1,id);
            try (var row=read.executeQuery()) {
                boolean known=row.next();
                long balance=Math.addExact(known?row.getLong(1):0,amount);
                if (balance<0) throw new IllegalArgumentException("Zu wenig Kupfer");
                if (amount==0) return balance;
                try (var write=c.prepareStatement(known?"UPDATE game_world.wallet SET balance=?,revision=revision+1 WHERE hero_id=?":
                        "INSERT INTO game_world.wallet(balance,hero_id) VALUES(?,?)")) {
                    write.setLong(1,balance);
                    write.setObject(2,id);
                    write.executeUpdate();
                }
                return balance;
            }
        }
    }

    /** @param c active transaction
     * @param id beneficiary
     * @param claim already allocated reward
     * @throws SQLException on duplicate or write failure */
    static void reserve(Connection c,UUID id,Claim claim) throws SQLException {
        try (var insert=c.prepareStatement("INSERT INTO game_world.claim VALUES(?,?,?,?)")) {
            insert.setObject(1,id);
            insert.setObject(2,UUID.fromString(claim.piece.id()));
            insert.setLong(3,claim.until);
            insert.setString(4,CatalogStore.encode(claim.piece));
            insert.executeUpdate();
        }
    }

    /** @param c active transaction
     * @param victory sealed contribution record
     * @param copper total to distribute
     * @param now settlement time
     * @param rng server random stream
     * @return committed or newly proposed result
     * @throws SQLException on database failure */
    static Booking book(Connection c,Participation.Victory victory,long copper,long now,RandomGenerator rng) throws SQLException {
        return book(c,victory,copper,now,rng,Loot.BOSS,true);
    }

    /** @param c transaction
     * @param victory sealed event
     * @param copper pool
     * @param now settlement time
     * @param rng random source
     * @param boss frozen release
     * @param ordinaryClaims whether this encounter supplies ordinary item claims
     * @return committed result
     * @throws SQLException on storage failure */
    private static Booking book(Connection c,Participation.Victory victory,long copper,long now,RandomGenerator rng,Loot.Table boss,boolean ordinaryClaims) throws SQLException {
        // Reserve the attempt before locking participants, including victories with no remaining heroes.
        // On PostgreSQL a duplicate key aborts the statement's transaction until rolled back to a savepoint.
        var reservation=c.setSavepoint();
        try (var insert=c.prepareStatement("INSERT INTO game_world.victory VALUES(?,?,?)")) {
            insert.setObject(1,victory.attempt());
            insert.setLong(2,now);
            insert.setString(3,CatalogStore.encode(new Result(victory.attempt(),victory.enemy(),List.of())));
            insert.executeUpdate();
        } catch (SQLException failure) {
            if (!"23505".equals(failure.getSQLState())) throw failure;
            c.rollback(reservation);
            c.releaseSavepoint(reservation);
            var prior=prior(c,victory.attempt());
            if (prior!=null) return prior;
            throw failure;
        }
        c.releaseSavepoint(reservation);
        if (copper<0) throw new IllegalArgumentException("Kupfer");
        // The attempt outlives sessions and even roster deletions. Lock in UUID order
        // until objectives, shares and the receipt agree on the same roster.
        var remaining=new LinkedHashMap<UUID,Participation.Record>();
        try (var lock=c.prepareStatement("SELECT id FROM game_world.hero WHERE id=? FOR UPDATE")) {
            for (var id:victory.records().keySet().stream().sorted().toList()) {
                lock.setObject(1,id);
                try (var row=lock.executeQuery()) {
                    if (row.next()) remaining.put(id,victory.records().get(id));
                }
            }
        }
        victory=new Participation.Victory(victory.attempt(),victory.enemy(),remaining);
        Objectives.victory(c,victory,now);
        var ids=new ArrayList<>(victory.records().values().stream().filter(Participation.Record::eligible)
                .map(Participation.Record::actor).distinct().sorted().toList());
        var filters=new HashMap<UUID,Map<UUID,Integer>>();
        if (ordinaryClaims) {
            for (var id:ids) filters.computeIfAbsent(victory.records().get(id).circle(),k->new LinkedHashMap<>())
                    .put(id,filter(c,id));
        }
        for (int i=ids.size();i>1;i--) Collections.swap(ids,i-1,rng.nextInt(i));
        var shares=new ArrayList<Share>();
        var source="dragon".equals(victory.enemy())?boss:Loot.ORDINARY;
        for (var id:ids) {
            var progress=Progress.read(c,id);
            // Pre-class saves may only receive universally wearable cloth.
            var job=progress==null?Profession.MAGE:progress.job();
            int level=progress==null?1:progress.level();
            long xp=progress==null?0:Progress.share(100,ids.size(),1-level);
            if (progress!=null) Progress.award(c,id,victory.attempt(),new Progress.Grant(xp,Progress.DEFAULT,"",0));
            var claims=new ArrayList<Claim>();
            if (ordinaryClaims) {
                var selected=source.roll(id,job,filters.get(victory.records().get(id).circle()),rng);
                if (selected!=null) claims.add(new Claim(new ItemInstance(UUID.randomUUID().toString(),selected.type(),
                        null,null,id.toString(),false).crafted(selected.craft()),Math.addExact(now,WEEK)));
                claims.add(new Claim(new ItemInstance(UUID.randomUUID().toString(),"ore",null,null,id.toString(),false,
                        new Packing.Lot(CatalogStore.current(c),1,"standard")),0));
            }
            long coins=copper/ids.size()+(shares.size()<copper%ids.size()?1:0);
            money(c,id,coins);
            shares.add(new Share(id,coins,xp,List.copyOf(claims)));
        }
        var result=new Result(victory.attempt(),victory.enemy(),List.copyOf(shares));
        try (var update=c.prepareStatement("UPDATE game_world.victory SET body=? WHERE attempt=?")) {
            update.setString(1,CatalogStore.encode(result));
            update.setObject(2,victory.attempt());
            if (update.executeUpdate()!=1) throw new SQLException("Sieg nicht reserviert");
        }
        for (var row:shares) {
            try (var insert=c.prepareStatement("INSERT INTO game_world.reward VALUES(?,?,?,?)")) {
                insert.setObject(1,row.hero);
                insert.setObject(2,result.attempt);
                insert.setLong(3,now);
                insert.setString(4,CatalogStore.encode(row));
                insert.executeUpdate();
            }
            for (var claim:row.claims) reserve(c,row.hero,claim);
        }
        return new Booking(result,true);
    }

    /** @param c current transaction
     * @param attempt confirmed encounter identity
     * @return existing victory receipt or null before confirmation
     * @throws SQLException on unavailable evidence */
    static Booking prior(Connection c,UUID attempt) throws SQLException {
        try (var find=c.prepareStatement("SELECT body FROM game_world.victory WHERE attempt=?")) {
            find.setObject(1,attempt);
            try (var row=find.executeQuery()) {
                return row.next()?new Booking(CatalogStore.decode(row.getString(1),Result.class),false):null;
            }
        }
    }

    /** Settle victory progress while the owning milestone books its own item claims.
     * @param c same transaction as the milestone
     * @param victory sealed contribution
     * @param now settlement time
     * @return durable experience, quest and copper receipt
     * @throws SQLException on unavailable storage */
    static Booking stagedVictory(Connection c,Participation.Victory victory,long now) throws SQLException {
        return book(c,victory,101,now,draws(SEED,victory.attempt()),Loot.BOSS,false);
    }

    /** @param victory pending simulation result
     * @param now real time
     * @return receipt safe to announce */
    Booking book(Participation.Victory victory,long now) {
        return book(victory,now,Loot.BOSS);
    }

    /** @param victory sealed event
     * @param now settlement time
     * @param boss encounter release
     * @return idempotent receipt */
    Booking book(Participation.Victory victory,long now,Loot.Table boss) {
        try { return db.transaction(c->book(c,victory,101,now,draws(SEED,victory.attempt()),boss,true)); }
        catch (SQLException failure) { throw new IllegalStateException("Sieg ausstehend",failure); }
    }

    /** @param c transaction
     * @param id verified hero
     * @param now current time
     * @param item null for display, all or a specific claim for collection
     * @return current pending items only
     * @throws SQLException on failure */
    private static List<Available> claims(Connection c,UUID id,long now,String item) throws SQLException {
        var list=new ArrayList<Available>();
        boolean single=item!=null && !item.equals("all");
        String query="""
                SELECT pending.body,pending.expires,earned.play_until-clock.elapsed_ms
                FROM game_world.claim pending
                LEFT JOIN game_world.milestone_claim earned ON earned.piece=pending.piece
                LEFT JOIN game_world.milestone_play clock ON clock.hero_id=earned.hero_id
                WHERE pending.hero_id=? AND (
                    earned.piece IS NULL AND (pending.expires=0 OR pending.expires>?)
                    OR earned.piece IS NOT NULL AND earned.play_until>clock.elapsed_ms)
                """+(single?" AND pending.piece=?":"")+" ORDER BY pending.expires,pending.piece"
                +(single?"":item==null?" FETCH FIRST 100 ROWS ONLY":" FETCH FIRST 10 ROWS ONLY");
        try (var sql=c.prepareStatement(query)) {
            sql.setObject(1,id);
            sql.setLong(2,now);
            if (single) sql.setObject(3,UUID.fromString(item));
            try (var row=sql.executeQuery()) {
                while (row.next()) list.add(new Available(
                        new Claim(CatalogStore.decode(row.getString(1),ItemInstance.class),row.getLong(2)),row.getObject(3,Long.class)));
            }
        }
        return list;
    }

    /** Bind a collection to a private inventory receipt without sharing the normal item key space.
     * @param hero verified recipient
     * @param item original selector
     * @param key original collection UUID
     * @return canonical inventory order
     * @throws IllegalArgumentException for an invalid selector or key
     */
    private static Party.Order collection(UUID hero, String item, String key) {
        if (!org.jadv.protocol.ItemOrder.canonical(key)
                || !("all".equals(item) || org.jadv.protocol.ItemOrder.canonical(item)))
            throw new IllegalArgumentException("Ungültige Abholung");
        return new Party.Order(hero,"claim-"+key,"manage","claim/"+item,-1);
    }

    /** Collect once, or recover the original receipt under the same ledger lock.
     * @param c enclosing transaction
     * @param hero verified recipient
     * @param item original selector, accepted in either UUID case for legacy requests
     * @param request original client key, empty for an earlier client
     * @param now current timestamp
     * @return the confirmed receipt or null when no claim was available
     * @throws SQLException on delivery failure
     * @throws IllegalArgumentException on a changed selector or an invalid request
     */
    private Party.Receipt collect(Connection c,UUID hero,String item,String request,long now) throws SQLException {
        var order = collection(hero,request.isEmpty() && !"all".equals(item)
                ? UUID.fromString(item).toString() : item,request.isEmpty()?UUID.randomUUID().toString():request);
        ItemActions.lock(c,hero);
        var prior=ItemActions.find(c,hero,order.request());
        if (prior!=null) return prior.match(order);
        var previous=ItemLedger.load(c);
        var all=new HashMap<>(previous.stock().pieces());
        try (var delete=c.prepareStatement("DELETE FROM game_world.claim WHERE hero_id=? AND piece=?")) {
            for (var row:claims(c,hero,now,item)) {
                var piece=row.claim().piece();
                if (!piece.owner().equals(hero.toString()) || all.putIfAbsent(piece.id(),piece)!=null)
                    throw new IllegalStateException("Beute widersprüchlich");
                delete.setObject(1,hero);
                delete.setObject(2,UUID.fromString(piece.id()));
                if (delete.executeUpdate()!=1) throw new SQLException("Abholung geändert");
            }
        }
        if (all.equals(previous.stock().pieces())) return null;
        var next=new ItemStock(previous.stock().spawns(),all,previous.stock().vacant());
        return ItemActions.applyLocked(c,previous,next,order,now,"Abgeholt",repo.events,repo.limits(next,hero.toString())).receipt();
    }

    /** Read a receipt for the original selection, even after the collected piece is moved or lost.
     * @param c transaction
     * @param order exact original collection
     * @return confirmed delivery or null
     * @throws SQLException on an unreadable receipt
     */
    private static Party.Receipt collectionReceipt(Connection c, Party.Order order) throws SQLException {
        var receipt = ItemActions.find(c,order.hero(),order.request());
        return receipt == null || !receipt.order().equals(order) ? null : receipt;
    }

    /** @param row confirmed available claim
     * @param now UTC time for ordinary claims
     * @return existing collection row with the appropriate deadline label */
    private static Struct describe(Available row,long now) {
        var claim=row.claim();
        var piece=claim.piece();
        String name=(piece.craft()==null?org.jadv.protocol.Game.ACCOUNT_TYPES.get(piece.typeId()).name()
                :piece.craft().name())+" · "+piece.grade().display();
        if (row.playRemaining()!=null) {
            long seconds=Math.ceilDiv(row.playRemaining(),1000);
            return data("key",piece.id(),"name",name+" · "+seconds/60+" min "+seconds%60+" s Spielzeit");
        }
        var expiry=claim.until()==0?" · dauerhaft":(claim.until()-now<=86400000?" · bald fällig":"")
                +" · bis "+java.time.Instant.ofEpochMilli(claim.until());
        return data("key",piece.id(),"name",name+expiry);
    }

    /** @param id verified owner
     * @param input allowed request
     * @param now server time
     * @return filtered personal window */
    Struct respond(UUID id,Struct input,long now) {
        String action=text(input,"action");
        try {
            return db.transaction(c->{
                if (action.equals("filter")) filter(c,id,index(input,"minimum"));
                boolean collecting=action.equals("collect");
                boolean lookup=action.equals("claimReceipt");
                String selector=collecting || lookup?text(input,"item"):"";
                String request=input.containsFields("request")?text(input,"request"):"";
                Party.Receipt receipt=collecting?collect(c,id,selector,request,now)
                        :lookup?collectionReceipt(c,collection(id,selector,request)):null;
                var history=new ArrayList<Struct>();
                try (var sql=c.prepareStatement("""
                        SELECT attempt,body FROM game_world.reward WHERE hero_id=? ORDER BY at_ms DESC,attempt FETCH FIRST 30 ROWS ONLY
                        """)) {
                    sql.setObject(1,id);
                    try (var row=sql.executeQuery()) {
                        while (row.next()) {
                            var share=CatalogStore.decode(row.getString(2),Share.class);
                            String attempt=row.getString(1);
                            var quality=share.claims.stream().map(claim->claim.piece.craft())
                                    .filter(java.util.Objects::nonNull).map(craft->craft.quality().label).findFirst();
                            history.add(data("attempt",attempt,"line",share.copper+" Kupfer · "+share.xp
                                    +" Erfahrung · "+share.claims.size()+" Stück · "+quality.orElse("Ohne Ausrüstung")));
                        }
                    }
                }
                var list=claims(c,id,now,null).stream().map(row->describe(row,now)).toList();
                var progress=Progress.read(c,id);
                boolean more=receipt!=null && "all".equals(selector) && !list.isEmpty();
                return data("more",more,"minimum",filter(c,id),"balance",Long.toString(money(c,id,0)),"items",list,"history",history,
                        "request",request,"item",selector,"confirmed",receipt!=null,
                        "level",progress==null?"":("Stufe "+progress.level()+" · Erfahrung "+progress.rest()+" · Fähigkeitspunkte "+progress.points()));
            });
        } catch (SQLException failure) { throw new IllegalStateException("Beute nicht verfügbar",failure); }
        finally { if (action.equals("collect")) repo.invalidate(); }
    }
}
