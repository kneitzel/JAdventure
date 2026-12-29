package org.jadv.server.reward;

import org.jadv.server.reward.model.Loot;

import com.google.protobuf.Struct;
import de.jadventure.world.combat.model.Participation;
import de.jadventure.world.inventory.Gear.Profession;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import org.jadv.server.character.Progress;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.projection.AuthoredLoot;
import org.jadv.server.inventory.EquipmentComparison;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.port.Transactions;
import org.jadv.server.quest.Objectives;
import org.jadv.server.quest.QuestLoot;

import static org.jadv.protocol.extension.Wizard.*;

/** One atomic decision per victory. No equipped or usable piece exists before collection. */
public final class Rewards {
    /** Server-side starting value. Published victories are always read back from their receipt. */
    private static final long SEED=new java.util.Random().nextLong();
    /** Independent channel so the presence of a quest cannot change ordinary loot outcomes. */
    private static final long QUEST_SEED=new java.util.Random().nextLong();

    /** Derive the same outcome stream regardless of the database worker that wins the race.
     * @param seed server or test input
     * @param attempt server-assigned encounter
     * @return local stream for the ordered victory transaction */
    static RandomGenerator draws(long seed,UUID attempt) {
        long first=new java.util.SplittableRandom(seed+attempt.getMostSignificantBits()).nextLong();
        return new java.util.SplittableRandom(first+attempt.getLeastSignificantBits());
    }

    /** Real-time collection window. */
    public static final long WEEK=604800000L;
    /** Maximum personal claims considered for one batch collection, across both kinds. */
    public static final int BATCH_LIMIT=10;
    /** @param piece reserved item
     * @param until real time or zero for mandatory */
    public record Claim(ItemInstance piece,long until) {}

    /** @param table validated equipment and material options
     * @param owner entitled personal recipient
     * @param job permanent vocation
     * @param preferences verified eligible preferences in the same circle
     * @param rng attempt-local random stream
     * @param catalogue active item ledger edition
     * @param expires actual ordinary expiration
     * @return private material and equipment reservations */
    public static List<Claim> draw(AuthoredLoot.Table table,UUID owner,Profession job,Map<UUID,Integer> preferences,RandomGenerator rng,
                             long catalogue,long expires) {
        var result=new ArrayList<Claim>();
        for (var item:table.materials(owner,catalogue,rng)) result.add(new Claim(item,expires));
        var quality=table.equipment().quality(owner,preferences,rng);
        if (quality!=null) result.add(new Claim(table.equipment(owner,job,catalogue,quality),expires));
        return List.copyOf(result);
    }

    /** @param claim persisted existing claim format
     * @param playRemaining remaining simulated play for a milestone claim, null for traditional claims */
    private record Available(Claim claim,Long playRemaining) {}

    /** @param hero verified beneficiary
     * @param copper direct award
     * @param xp actual experience
     * @param claims generated ordinary items
     * @param npcLevel sealed ordinary enemy level, absent for legacy awards
     * @param questFinds quest quantities before actual pickup, empty for an older or unrelated victory */
    public record Share(UUID hero,long copper,long xp,List<Claim> claims,
                 @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                 Integer npcLevel,
                 @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                 List<QuestLoot.Find> questFinds) {
        /** Keep both types of results immutable, including on an older receipt. */
        public Share { claims=List.copyOf(claims); questFinds=questFinds==null?List.of():List.copyOf(questFinds); }

        /** Existing milestone and legacy personal award. */
        public Share(UUID hero,long copper,long xp,List<Claim> claims) { this(hero,copper,xp,claims,null,List.of()); }

        /** @return whether the recipient has any original item reward to collect */
        public boolean hasClaims() { return !claims.isEmpty() || !questFinds.isEmpty(); }

        /** @return personal history labels for both distinct kinds of find */
        public String itemNames() {
            return java.util.stream.Stream.concat(claims.stream().map(Rewards::itemName),questFinds.stream().map(QuestLoot.Find::name))
                    .collect(java.util.stream.Collectors.joining(", "));
        }
    }
    /** @param attempt unique attempt
     * @param enemy placement
     * @param shares fixed individual awards
     * @param resident sealed encounter identity, level and personal level inputs for authored victories */
    public record Result(UUID attempt,String enemy,List<Share> shares,
                  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                  Participation.ResidentDefeat resident) {
        /** Existing milestone and legacy victory record. */
        public Result(UUID attempt,String enemy,List<Share> shares) { this(attempt,enemy,shares,null); }
    }
    /** @param result durable decision
     * @param fresh dispatch only once */
    public record Booking(Result result,boolean fresh) {}

    /** Storage authority. */
    private final Transactions db;
    /** Personal inventory authority. */
    private final Possessions repo;
    /** Separate testable random source for ordinary authored victories. */
    private Function<UUID,RandomGenerator> authoredDraws=attempt->draws(SEED,attempt);
    /** Quest rolls never consume the ordinary item stream. */
    private Function<UUID,RandomGenerator> questDraws=attempt->draws(QUEST_SEED,attempt);

    /** @param db game database
     * @param repo live stock */
    public Rewards(Transactions db,Possessions repo) { this.db=db; this.repo=repo; }

    /** @param source deterministic draw stream factory for private acceptance fixtures */
    public void authoredDraws(Function<UUID,RandomGenerator> source) { authoredDraws=java.util.Objects.requireNonNull(source); }

    /** @param source deterministic independent quest draw stream for controlled runtime tests */
    public void questDraws(Function<UUID,RandomGenerator> source) { questDraws=java.util.Objects.requireNonNull(source); }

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
    public static void filter(Connection c,UUID hero,int floor) throws SQLException {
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
    public static long money(Connection c,UUID id,long amount) throws SQLException {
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
    public static void reserve(Connection c,UUID id,Claim claim) throws SQLException {
        try (var insert=c.prepareStatement("INSERT INTO game_world.claim VALUES(?,?,?,?)")) {
            insert.setObject(1,id);
            insert.setObject(2,UUID.fromString(claim.piece.id()));
            insert.setLong(3,claim.until);
            insert.setString(4,CatalogStore.encode(claim.piece));
            insert.executeUpdate();
        }
    }

    /** Add one private claim to a reserved victory in the same transaction. Mandatory sources may use no expiry.
     * @param c victory or quest settlement transaction
     * @param id verified owner
     * @param attempt exact ordinary victory
     * @param claim already allocated personal item
     * @throws SQLException on conflicting or unavailable storage */
    static void reserveVictoryClaim(Connection c,UUID id,UUID attempt,Claim claim) throws SQLException {
        reserve(c,id,claim);
        try (var link=c.prepareStatement("INSERT INTO game_world.victory_claim(piece,attempt) VALUES(?,?)")) {
            link.setObject(1,UUID.fromString(claim.piece().id()));
            link.setObject(2,attempt);
            link.executeUpdate();
        }
    }

    /** @param c active transaction
     * @param victory sealed contribution record
     * @param copper total to distribute
     * @param now settlement time
     * @param rng server random stream
     * @return committed or newly proposed result
     * @throws SQLException on database failure */
    public static Booking book(Connection c,Participation.Victory victory,long copper,long now,RandomGenerator rng) throws SQLException {
        return book(c,victory,copper,now,rng,Loot.BOSS,true,null,null);
    }

    /** @param c transaction
     * @param victory sealed event
     * @param copper pool
     * @param now settlement time
     * @param rng random source
     * @param boss frozen release
     * @param ordinaryClaims whether this encounter supplies ordinary item claims
     * @param authored released authored table or null for a legacy encounter
     * @param questRng independent authored quest-loot channel, absent for a legacy encounter
     * @return committed result
     * @throws SQLException on storage failure */
    private static Booking book(Connection c,Participation.Victory victory,long copper,long now,RandomGenerator rng,
                                Loot.Table boss,boolean ordinaryClaims,AuthoredLoot.Table authored,RandomGenerator questRng)
            throws SQLException {
        // Reserve the attempt before locking participants, including victories with no remaining heroes.
        // On PostgreSQL a duplicate key aborts the statement's transaction until rolled back to a savepoint.
        var reservation=c.setSavepoint();
        try (var insert=c.prepareStatement("INSERT INTO game_world.victory VALUES(?,?,?)")) {
            insert.setObject(1,victory.attempt());
            insert.setLong(2,now);
            insert.setString(3,CatalogStore.encode(new Result(victory.attempt(),victory.enemy(),List.of(),victory.resident())));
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
        victory=new Participation.Victory(victory.attempt(),victory.enemy(),remaining,victory.resident());
        Objectives.victory(c,victory,now);
        var ids=new ArrayList<>(victory.records().values().stream().filter(Participation.Record::eligible)
                .map(Participation.Record::actor).distinct().sorted().toList());
        var filters=new HashMap<UUID,Map<UUID,Integer>>();
        if (ordinaryClaims) {
            for (var id:ids) filters.computeIfAbsent(victory.records().get(id).circle(),k->new LinkedHashMap<>())
                    .put(id,filter(c,id));
        }
        if (authored==null) for (int i=ids.size();i>1;i--) Collections.swap(ids,i-1,rng.nextInt(i));
        var shares=new ArrayList<Share>();
        var source="dragon".equals(victory.enemy())?boss:Loot.ORDINARY;
        var maximumLevels=new HashMap<UUID,Integer>();
        var resident=victory.resident();
        if (authored!=null) for (var id:ids) maximumLevels.merge(victory.records().get(id).circle(),
                resident.participantLevels().getOrDefault(id,1),Math::max);
        long catalogue=authored==null?0:CatalogStore.current(c);
        for (var id:ids) {
            var progress=Progress.read(c,id);
            // Pre-class saves may only receive universally wearable cloth.
            var job=progress==null?Profession.MAGE:progress.job();
            int level=progress==null?1:progress.level();
            UUID circle=victory.records().get(id).circle();
            long xp=progress==null?0:authored==null?Progress.share(100,ids.size(),1-level):authored.experience().share(
                    resident.baseExperience(),ids.size(),resident.npcLevel(),resident.participantLevels().getOrDefault(id,level),
                    maximumLevels.get(circle));
            if (progress!=null) Progress.award(c,id,victory.attempt(),new Progress.Grant(xp,Progress.DEFAULT,"",0));
            var claims=new ArrayList<Claim>();
            if (authored!=null) claims.addAll(draw(authored,id,job,filters.get(circle),rng,catalogue,Math.addExact(now,WEEK)));
            else if (ordinaryClaims) {
                var selected=source.roll(id,job,filters.get(circle),rng);
                if (selected!=null) claims.add(new Claim(new ItemInstance(UUID.randomUUID().toString(),selected.type(),
                        null,null,id.toString(),false).crafted(selected.craft()),Math.addExact(now,WEEK)));
                claims.add(new Claim(new ItemInstance(UUID.randomUUID().toString(),"ore",null,null,id.toString(),false,
                        new Packing.Lot(CatalogStore.current(c),1,"standard")),0));
            }
            long coins=authored!=null?authored.copper():copper/ids.size()+(shares.size()<copper%ids.size()?1:0);
            money(c,id,coins);
            List<QuestLoot.Find> finds=authored==null?List.of():QuestLoot.draw(c,id,victory.attempt(),resident.blueprint(),now,questRng);
            shares.add(new Share(id,coins,xp,claims,resident==null?null:resident.npcLevel(),finds));
        }
        var result=new Result(victory.attempt(),victory.enemy(),List.copyOf(shares),resident);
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
            for (var claim:row.claims) {
                if (authored==null) reserve(c,row.hero,claim);
                else reserveVictoryClaim(c,row.hero,result.attempt,claim);
            }
            for (var find:row.questFinds) QuestLoot.reserve(c,find);
        }
        return new Booking(result,true);
    }

    /** @param c current transaction
     * @param attempt confirmed encounter identity
     * @return existing victory receipt or null before confirmation
     * @throws SQLException on unavailable evidence */
    public static Booking prior(Connection c,UUID attempt) throws SQLException {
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
    public static Booking stagedVictory(Connection c,Participation.Victory victory,long now) throws SQLException {
        return book(c,victory,101,now,draws(SEED,victory.attempt()),Loot.BOSS,false,null,null);
    }

    /** @param victory pending simulation result
     * @param now real time
     * @return receipt safe to announce */
    public Booking book(Participation.Victory victory,long now) {
        return book(victory,now,Loot.BOSS);
    }

    /** @param victory sealed event
     * @param now settlement time
     * @param boss encounter release
     * @return idempotent receipt */
    public Booking book(Participation.Victory victory,long now,Loot.Table boss) {
        try { return db.transaction(c->book(c,victory,101,now,draws(SEED,victory.attempt()),boss,true,null,null)); }
        catch (SQLException failure) { throw new IllegalStateException("Sieg ausstehend",failure); }
    }

    /** @param victory sealed ordinary NPC defeat
     * @param now settlement time
     * @param table checked effective personal source
     * @return idempotent ordinary victory receipt */
    public Booking bookAuthored(Participation.Victory victory,long now,AuthoredLoot.Table table) {
        try { return db.transaction(c->book(c,victory,0,now,authoredDraws.apply(victory.attempt()),Loot.BOSS,true,table,
                questDraws.apply(victory.attempt()))); }
        catch (SQLException failure) { throw new IllegalStateException("Sieg ausstehend",failure); }
    }

    /** @param c transaction
     * @param id verified hero
     * @param now current time
     * @param item null for display, all or a specific claim for collection
     * @param attempt optional ordinary victory selected by the owner
     * @return current pending items only
     * @throws SQLException on failure */
    private static List<Available> claims(Connection c,UUID id,long now,String item,UUID attempt) throws SQLException {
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
                """+(single?" AND pending.piece=?":"")+(attempt==null?"":"""
                    AND EXISTS (SELECT 1 FROM game_world.victory_claim scope WHERE scope.piece=pending.piece AND scope.attempt=?)
                """)+" ORDER BY pending.expires,pending.piece"
                +(single?"":item==null?" FETCH FIRST 100 ROWS ONLY":" FETCH FIRST "+BATCH_LIMIT+" ROWS ONLY");
        try (var sql=c.prepareStatement(query)) {
            sql.setObject(1,id);
            sql.setLong(2,now);
            if (single) sql.setObject(3,UUID.fromString(item));
            if (attempt!=null) sql.setObject(single?4:3,attempt);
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
     * @param attempt originally selected ordinary victory, absent on the global view
     * @return canonical inventory order
     * @throws IllegalArgumentException for an invalid selector or key
     */
    private static InventoryOrder collection(UUID hero,String item,String key,UUID attempt) {
        if (!org.jadv.protocol.message.ItemOrder.canonical(key)
                || !("all".equals(item) || org.jadv.protocol.message.ItemOrder.canonical(item)))
            throw new IllegalArgumentException("Ungültige Abholung");
        return new InventoryOrder(hero,"claim-"+key,"manage",selection(item,attempt),-1);
    }

    /** @param item selected claim or all @param attempt optional selected victory @return scoped receipt selector */
    private static String selection(String item,UUID attempt) { return "claim/"+(attempt==null?"":attempt+"/")+item; }

    /** Collect once, or recover the original receipt under the same ledger lock.
     * @param c enclosing transaction
     * @param hero verified recipient
     * @param item original selector, accepted in either UUID case for legacy requests
     * @param order exact original collection order or internal automatic receipt
     * @param attempt optional ordinary victory selected by the owner
     * @param now current timestamp
     * @return the confirmed receipt or null when no claim was available
     * @throws SQLException on delivery failure
     * @throws IllegalArgumentException on a changed selector or an invalid request
     */
    private InventoryReceipt collect(Connection c,UUID hero,String item,InventoryOrder order,UUID attempt,long now) throws SQLException {
        ItemActions.lock(c,hero);
        var prior=ItemActions.find(c,hero,order.request());
        if (prior!=null) return prior.match(order);
        var finds=QuestLoot.finds(c,hero,now,item,attempt);
        int ordinaryLimit=(item.equals("all")?BATCH_LIMIT:1)-finds.size();
        var ordinary=ordinaryLimit==0?List.<Available>of():claims(c,hero,now,item,attempt).stream().limit(ordinaryLimit).toList();
        boolean questCollected=false;
        for (var find:finds) if (QuestLoot.take(c,find,now)>0) questCollected=true;
        if (ordinary.isEmpty() && !questCollected) return null;

        var previous=ItemLedger.load(c);
        if (ordinary.isEmpty()) return questReceipt(c,previous,order,now,"Questfund abgeholt");
        var all=new HashMap<>(previous.stock().pieces());
        for (var row:ordinary) {
            var piece=row.claim().piece();
            if (!piece.owner().equals(hero.toString()) || all.putIfAbsent(piece.id(),piece)!=null)
                throw new IllegalStateException("Beute widersprüchlich");
        }
        var next=new ItemStock(previous.stock().spawns(),all,previous.stock().vacant());
        var limits=repo.limits(next,hero.toString());
        try { Packing.verify(previous.stock(),next,hero.toString(),limits); }
        catch (IllegalArgumentException full) {
            if (!questCollected) throw full;
            return questReceipt(c,previous,order,now,"Questfund abgeholt. Gewöhnliche Beute bleibt offen.");
        }
        try (var delete=c.prepareStatement("DELETE FROM game_world.claim WHERE hero_id=? AND piece=?")) {
            for (var row:ordinary) {
                delete.setObject(1,hero);
                delete.setObject(2,UUID.fromString(row.claim().piece().id()));
                if (delete.executeUpdate()!=1) throw new SQLException("Abholung geändert");
            }
        }
        return ItemActions.applyLocked(c,previous,next,order,now,"Abgeholt",repo.getEvents(),limits).receipt();
    }

    /** @param c active collection transaction @param prior unchanged ordinary pack @param order exact collection
     * @param now transaction time @param message original private result @return confirmed scoped pickup receipt
     * @throws SQLException on storage failure */
    private InventoryReceipt questReceipt(Connection c,ItemLedger.State prior,InventoryOrder order,long now,String message) throws SQLException {
        return ItemActions.recordManagement(c,prior,order,now,message,repo.getEvents(),repo.limits(prior.stock(),order.hero().toString())).receipt();
    }

    /** Collect the exact reserved finds automatically, respecting the ordinary pack for ordinary items.
     * @param hero verified live recipient
     * @param attempt ordinary victory already booked
     * @param now settlement time */
    public void autoCollect(UUID hero,UUID attempt,long now) {
        try {
            db.transaction(c->{
                if (automatic(c,hero)) {
                    var order=new InventoryOrder(hero,"claim-auto-"+attempt,"manage",selection("all",attempt),-1);
                    collect(c,hero,"all",order,attempt,now);
                }
                return null;
            });
        } catch (IllegalArgumentException refused) { /* The same claims remain available for manual pickup. */ }
        catch (SQLException failure) { throw new IllegalStateException("Automatische Beute nicht bestätigt",failure); }
        finally { repo.invalidate(); }
    }

    /** @param c active transaction @param hero verified character @return whether ordinary authored pickup is automatic */
    private static boolean automatic(Connection c,UUID hero) throws SQLException {
        try (var query=c.prepareStatement("SELECT automatic FROM game_world.authored_loot_preference WHERE hero_id=?")) {
            query.setObject(1,hero);
            try (var row=query.executeQuery()) { return !row.next() || row.getBoolean(1); }
        }
    }

    /** Store the personal preference without changing the existing private grade filter.
     * @param c active transaction @param hero verified character @param enabled new preference */
    private static void automatic(Connection c,UUID hero,boolean enabled) throws SQLException {
        try (var change=c.prepareStatement("UPDATE game_world.authored_loot_preference SET automatic=? WHERE hero_id=?")) {
            change.setBoolean(1,enabled);
            change.setObject(2,hero);
            if (change.executeUpdate()!=0) return;
        }
        try (var insert=c.prepareStatement("INSERT INTO game_world.authored_loot_preference(hero_id,automatic) VALUES(?,?)")) {
            insert.setObject(1,hero);
            insert.setBoolean(2,enabled);
            insert.executeUpdate();
        }
    }

    /** Verify personal entitlement to a scoped window, even after its original corpse is gone.
     * @param c active transaction @param hero verified character @param attempt optional ordinary victory */
    private static void entitled(Connection c,UUID hero,UUID attempt) throws SQLException {
        if (attempt==null) return;
        try (var query=c.prepareStatement("SELECT 1 FROM game_world.reward WHERE hero_id=? AND attempt=?")) {
            query.setObject(1,hero);
            query.setObject(2,attempt);
            try (var row=query.executeQuery()) {
                if (!row.next()) throw new IllegalArgumentException("Keine persönliche Beute.");
            }
        }
    }

    /** Read a receipt for the original selection, even after the collected piece is moved or lost.
     * @param c transaction
     * @param order exact original collection
     * @return confirmed delivery or null
     * @throws SQLException on an unreadable receipt
     */
    private static InventoryReceipt collectionReceipt(Connection c, InventoryOrder order) throws SQLException {
        var receipt = ItemActions.find(c,order.hero(),order.request());
        return receipt == null || !receipt.order().equals(order) ? null : receipt;
    }

    /** @param row confirmed available claim
     * @param now UTC time for ordinary claims
     * @return existing collection row with the appropriate deadline label */
    private static Struct describe(Available row,long now) {
        var claim=row.claim();
        var piece=claim.piece();
        String name=(piece.craft()==null?org.jadv.protocol.message.Game.ACCOUNT_TYPES.get(piece.typeId()).name()
                :piece.craft().name())+" · "+piece.grade().display();
        if (row.playRemaining()!=null) {
            long seconds=Math.ceilDiv(row.playRemaining(),1000);
            return data("key",piece.id(),"grade",piece.grade().number(),"name",name+" · "+seconds/60+" min "+seconds%60+" s Spielzeit");
        }
        var expiry=claim.until()==0?" · dauerhaft":(claim.until()-now<=86400000?" · bald fällig":"")
                +" · bis "+java.time.Instant.ofEpochMilli(claim.until());
        return data("key",piece.id(),"grade",piece.grade().number(),"name",name+expiry);
    }

    /** @param until real-time expiry, zero for a required find @param key pending identity
     * @param view private row @param piece ordinary item, absent for a required quest find */
    private record Pending(long until,String key,Struct view,ItemInstance piece) {}

    /** @param c current transaction @param hero authenticated recipient @param now authoritative time
     * @param attempt optional original corpse scope @return first personal rows in ordinary collection order
     * @throws SQLException if personal finds cannot be read consistently */
    private static List<Struct> available(Connection c,UUID hero,long now,UUID attempt,Gear.Wearer wearer,ItemBudget budget,
                                          List<ItemInstance> possessions) throws SQLException {
        var ordinary=claims(c,hero,now,null,attempt).stream().map(row->{
            var claim=row.claim();
            return new Pending(claim.until(),claim.piece().id(),describe(row,now),claim.piece());
        });
        var quest=QuestLoot.finds(c,hero,now,null,attempt).stream().map(find->{
            String key=find.id().toString();
            var view=data("key",key,"name",find.name(),"quest",true,"quantity",find.units());
            return new Pending(0,key,view,null);
        });
        return java.util.stream.Stream.concat(ordinary,quest).sorted(Comparator.comparingLong(Pending::until).thenComparing(Pending::key))
                .limit(100).map(row->{
                    if (wearer==null) return row.view();
                    if (row.piece()==null) return EquipmentComparison.quest(row.view());
                    return EquipmentComparison.display(row.view(),wearer,row.piece(),null,possessions,budget);
                }).toList();
    }

    /** @param claim already booked private claim @return recipient-facing name and count */
    static String itemName(Claim claim) {
        var piece=claim.piece();
        String label=piece.craft()==null?org.jadv.protocol.message.Game.ACCOUNT_TYPES.get(piece.typeId()).name():piece.craft().name();
        return piece.lot()!=null && piece.lot().units()>1?piece.lot().units()+" × "+label:label;
    }

    /** @param id verified owner
     * @param input allowed request
     * @param now server time
     * @return filtered personal window */
    public Struct respond(UUID id,Struct input,long now) {
        return respond(id,input,now,false,null);
    }

    /** @param id verified owner
     * @param input allowed request
     * @param now server time
     * @param authored whether server-managed pickup is available
     * @param bodyAttempt ordinary attempt resolved from an authorized corpse, if any
     * @return the scoped personal window */
    Struct respond(UUID id,Struct input,long now,boolean authored,UUID bodyAttempt) {
        return respond(id,input,now,authored,bodyAttempt,null,null);
    }

    /** Add the viewing hero's comparison to the current pending claims. */
    public Struct respond(UUID id,Struct input,long now,boolean authored,UUID bodyAttempt,Gear.Wearer wearer,ItemBudget budget) {
        String action=text(input,"action");
        String scope=input.containsFields("attempt")?text(input,"attempt"):"";
        UUID attempt=bodyAttempt!=null?bodyAttempt:scope.isEmpty()?null:UUID.fromString(scope);
        if (!scope.isEmpty() && !attempt.toString().equals(scope)) throw new IllegalArgumentException("Ungültiger Beuteversuch.");
        var possessions=wearer==null?List.<ItemInstance>of():EquipmentComparison.owned(repo.reconcile(null),id);
        try {
            return db.transaction(c->{
                entitled(c,id,attempt);
                if (action.equals("filter")) filter(c,id,index(input,"minimum"));
                if (action.equals("lootPreference")) {
                    var preference=input.getFieldsMap().get("automatic");
                    if (!authored || preference==null || preference.getKindCase()!=com.google.protobuf.Value.KindCase.BOOL_VALUE)
                        throw new IllegalArgumentException("Ungültige Beuteeinstellung.");
                    automatic(c,id,preference.getBoolValue());
                }
                boolean collecting=action.equals("collect");
                boolean lookup=action.equals("claimReceipt");
                String selector=collecting || lookup?text(input,"item"):"";
                String request=input.containsFields("request")?text(input,"request"):"";
                InventoryReceipt receipt=null;
                if (collecting) {
                    var key=request.isEmpty()?UUID.randomUUID().toString():request;
                    var item=request.isEmpty() && !"all".equals(selector)?UUID.fromString(selector).toString():selector;
                    receipt=collect(c,id,item,collection(id,item,key,attempt),attempt,now);
                } else if (lookup) receipt=collectionReceipt(c,collection(id,selector,request,attempt));
                var history=new ArrayList<Struct>();
                String historyQuery="SELECT attempt,body FROM game_world.reward WHERE hero_id=?"
                        +(attempt==null?"":" AND attempt=?")+" ORDER BY at_ms DESC,attempt FETCH FIRST 30 ROWS ONLY";
                try (var sql=c.prepareStatement(historyQuery)) {
                    sql.setObject(1,id);
                    if (attempt!=null) sql.setObject(2,attempt);
                    try (var row=sql.executeQuery()) {
                        while (row.next()) {
                            var share=CatalogStore.decode(row.getString(2),Share.class);
                            String historyAttempt=row.getString(1);
                            history.add(data("attempt",historyAttempt,"line",historyLine(share)));
                        }
                    }
                }
                var list=available(c,id,now,attempt,wearer,budget,possessions);
                var progress=Progress.read(c,id);
                boolean more=receipt!=null && "all".equals(selector) && !list.isEmpty();
                var response=data("more",more,"minimum",filter(c,id),"balance",Long.toString(money(c,id,0)),"items",list,"history",history,
                        "request",request,"item",selector,"confirmed",receipt!=null,
                        "level",progress==null?"":("Stufe "+progress.level()+" · Erfahrung "+progress.rest()+" · Fähigkeitspunkte "+progress.points()));
                if (!authored && attempt==null) return response;
                var reply=response.toBuilder().putAllFields(data("attempt",attempt==null?"":attempt.toString()).getFieldsMap());
                if (authored) reply.putAllFields(data("automatic",automatic(c,id)).getFieldsMap());
                return reply.build();
            });
        } catch (SQLException failure) { throw new IllegalStateException("Beute nicht verfügbar",failure); }
        finally { if (action.equals("collect")) repo.invalidate(); }
    }

    /** @param share exact persisted personal award @return private history summary */
    private static String historyLine(Share share) {
        String amounts=share.copper+" Kupfer · "+share.xp+" Erfahrung";
        if (share.npcLevel!=null) {
            String pieces=share.hasClaims()?share.itemNames():"Keine Gegenstände";
            return "Stufe "+share.npcLevel+" · "+amounts+" · "+pieces;
        }
        var quality=share.claims.stream().map(claim->claim.piece.craft()).filter(java.util.Objects::nonNull)
                .map(craft->craft.quality().getLabel()).findFirst();
        return amounts+" · "+share.claims.size()+" Stück · "+quality.orElse("Ohne Ausrüstung");
    }
}
