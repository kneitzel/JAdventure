package org.jadv.server;

import de.jadventure.world.ItemStock;
import de.jadventure.world.Party;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.protocol.Game;

/** One versioned stock for the account meadow. The session monitor owns the live copy. */
final class Possessions implements Party.Store {
    /** Event subscriptions scoped to this server world. */
    final GameEvents events;
    /** Local active-time clock per participant in the loaded world. */
    private final java.util.Map<UUID,Long> activeTime=new java.util.HashMap<>();
    /** Active instance milliseconds. */
    private long simulated;
    /** Only characters with live timers need effect work. */
    private final java.util.Map<UUID,Effects> timed=new java.util.HashMap<>();
    /** Current active class bases. */
    final java.util.Map<UUID,Integer> strengths=new java.util.HashMap<>();
    /** Transaction boundary shared with characters. */
    private final Database database;
    /** Optimistic write guard against replacing another committed snapshot. */
    private ItemLedger.State state;

    /** Reconcile from durable storage after a failed transfer before permitting any new write. */
    private boolean uncertain;

    /** Bound the revision cache even when different characters visit in sequence. */
    private final java.util.LinkedHashMap<UUID,Long> revisions = new java.util.LinkedHashMap<>();

    /** @param database account store */
    Possessions(Database database) { this(database, new GameEvents()); }

    /** @param database JDBC authority
     * @param events world-scoped subscriptions */
    Possessions(Database database, GameEvents events) {
        this.database = database;
        this.events = events;
    }

    @Override public de.jadventure.world.Packing.Limits limits(ItemStock stock,String owner) {
        var base=Attributes.limits(stock,owner,System.currentTimeMillis(),
                activeTime.getOrDefault(UUID.fromString(owner),0L),simulated);
        return new de.jadventure.world.Packing.Limits(base.slots(),base.strength()+strengths.getOrDefault(UUID.fromString(owner),10)-10);
    }

    /** @param hero viewer
     * @param category required positive group permission
     * @return whether the viewer currently has this grant */
    boolean grant(UUID hero,String category) {
        var state=timed.get(hero);
        return state!=null && state.bonus(category)>0;
    }

    /** @param hero verified character
     * @return public descriptions of current effects */
    java.util.List<String> visible(UUID hero) {
        var state=timed.get(hero);
        return state==null ? java.util.List.of() : state.visible();
    }

    /** @param hero verified character
     * @param item inspected equipment
     * @return current strength contribution when worn */
    int strength(UUID hero,de.jadventure.world.ItemInstance item) {
        return item.craft()==null ? 0 : item.craft().strength(System.currentTimeMillis(),
                activeTime.getOrDefault(hero,0L),simulated);
    }

    /** @param target affected actor
     * @param now wall clock at creation
     * @return active server effect state */
    Effects effects(UUID target,long now) {
        return timed.computeIfAbsent(target,key->new Effects(key,now));
    }

    /** @param party current spatial authority
     * @param centre aura position
     * @param radius metres
     * @param source unique aura instance
     * @param rule source-dependent aura
     * @param eligible relationship and visibility checks
     * @param now current time */
    void aura(Party party,org.jadv.protocol.Point centre,double radius,UUID source,Effects.Rule rule,
              java.util.function.Predicate<UUID> eligible,long now) {
        if (!rule.dependent() || rule.repeat()!=Effects.Repeat.STRONGEST)
            throw new IllegalArgumentException("Auraquelle");
        var targets=new java.util.HashSet<>(party.within(centre,radius));
        targets.removeIf(eligible.negate());
        timed.forEach((id,state)->{ if (!targets.contains(id)) state.lost(source); });
        for (var id:targets) effects(id,now).apply(rule,source,source);
    }

    @Override public void effects(long utc,java.util.Set<UUID> active) {
        if (!active.isEmpty()) simulated=Math.addExact(simulated,50);
        for (var id:active) activeTime.merge(id,50L,Math::addExact);
        for (var target:java.util.List.copyOf(timed.keySet())) {
            var state=timed.get(target);
            for (var signal:state.advance(utc,50,active.contains(target),!active.isEmpty()))
                events.emit(signal,java.util.Set.of(target));
            if (state.empty()) timed.remove(target);
        }
    }

    /** @param now inactive UTC time, with no deferred pulses on resume */
    void pause(long now) {
        for (var id:java.util.List.copyOf(timed.keySet())) {
            var state=timed.get(id);
            for (var signal:state.advance(now,0,false,false)) events.emit(signal,java.util.Set.of(id));
            if (state.empty()) timed.remove(id);
        }
    }

    @Override public void departed(UUID id) {
        activeTime.remove(id);
        travel(id);
    }

    /** @param id remove local effects without resetting the character clock */
    void travel(UUID id) {
        if (timed.containsKey(id)) timed.get(id).leave();
        timed.values().forEach(state->state.lost(id));
    }

    @Override public int vision(UUID id,int base) {
        var state=timed.get(id);
        if (state==null) return base;
        if (state.bonus("blind")>0) return 0;
        return (int)Math.clamp(base+state.bonus("vision"),1L,1000L);
    }

    @Override public ItemStock bind(ItemStock next,org.jadv.protocol.Command command) {
        var piece=next.pieces().get(command.item());
        if (piece==null || piece.craft()==null) return next;
        var hero=UUID.fromString(piece.owner());
        var binding=piece.craft().binding();
        var trigger=switch (command.op()) {
            case "take" -> de.jadventure.world.Craft.Trigger.ACQUIRE;
            case "equip" -> de.jadventure.world.Craft.Trigger.EQUIP;
            default -> de.jadventure.world.Craft.Trigger.NEVER;
        };
        if (binding.trigger()==de.jadventure.world.Craft.Trigger.NEVER || binding.trigger()!=trigger) return next;
        try {
            UUID account=binding.target()==de.jadventure.world.Craft.Target.CHARACTER ? null :
                    database.transaction(c->{
                        try (var query=c.prepareStatement("SELECT owner_id FROM game_world.hero WHERE id=?")) {
                            query.setObject(1,hero);
                            try (var row=query.executeQuery()) {
                                if (!row.next()) throw new IllegalArgumentException("Unbekannte Figur");
                                return row.getObject(1,UUID.class);
                            }
                        }
                    });
            var items=new java.util.HashMap<>(next.pieces());
            items.put(piece.id(),piece.crafted(piece.craft().bind(trigger,hero,account)));
            return new ItemStock(next.spawns(),items,next.vacant());
        } catch (SQLException failure) {
            throw new IllegalStateException("Bindung nicht verfügbar",failure);
        }
    }

    @Override public boolean smith() { return "drachenwiese".equals(database.level); }

    /** @param id verified hero
     * @param where final location in this transition
     * @param body zero life on death, positive on recovery
     * @param now server time */
    void life(UUID id,Party.Location where,de.jadventure.world.Abilities.State body,long now) {
        if (state==null || uncertain) load();
        UUID key=body.revival().death();
        try {
            var result=database.transaction(c->{
                ItemStock changed=null;
                if (key!=null) {
                    var before=state.stock();
                    var items=new java.util.HashMap<>(before.pieces());
                    items.replaceAll((k,item)->{
                        var craft=item.craft();
                        if (!id.toString().equals(item.owner()) || !item.equipped() || craft==null
                                || craft.maximum()==0) return item;
                        return item.crafted(craft.spend(Math.ceilDiv(craft.maximum(),20),0));
                    });
                    if (!items.equals(before.pieces())) {
                        var next=new ItemStock(before.spawns(),items,before.vacant());
                        var order=new Party.Order(id,"death-"+key,"manage","wear",-1);
                        if (ItemActions.apply(c,state,next,order,now,"Verschleiß",events,limits(next,id.toString())).applied())
                            changed=next;
                    }
                }
                Skills.write(c,id,body);
                try (var remove=c.prepareStatement("DELETE FROM game_world.location WHERE hero_id=?");
                     var add=c.prepareStatement("INSERT INTO game_world.location(hero_id,level_id,x,y) VALUES(?,?,?,?)")) {
                    remove.setObject(1,id);
                    remove.executeUpdate();
                    add.setObject(1,id);
                    add.setString(2,where.level());
                    add.setDouble(3,where.point().x());
                    add.setDouble(4,where.point().y());
                    add.executeUpdate();
                }
                return changed;
            });
            if (result!=null) {
                state=state.advance(result);
                revisions.remove(id);
            }
            if (key!=null && timed.containsKey(id)) timed.get(id).death();
        } catch (SQLException failure) {
            invalidate();
            throw new IllegalStateException("Rückkehr nicht gespeichert",failure);
        }
    }

    /** Reload the ledger after a transaction outside this cache. */
    void invalidate() {
        uncertain=true;
        revisions.clear();
    }

    @Override public ItemStock load() {
        try {
            state = database.transaction(ItemLedger::load);
            revisions.clear();
            uncertain = false;
            return state.stock();
        } catch (SQLException failure) {
            throw new IllegalStateException("Bestand nicht verfügbar.",failure);
        }
    }

    @Override public ItemStock reconcile(ItemStock stock) {
        return uncertain || state==null ? load() : state.stock();
    }

    /** @param hero verified character
     * @param request original intention
     * @return receipt or null when no such action was committed */
    Party.Receipt receipt(UUID hero, String request) {
        try {
            return database.transaction(c -> ItemActions.find(c, hero, request));
        } catch (SQLException failure) {
            throw new IllegalStateException("Beleg nicht verfügbar.", failure);
        }
    }

    /** @param hero verified character
     * @return current private inventory revision */
    long revision(UUID hero) {
        try {
            Long known = revisions.get(hero);
            if (known != null) return known;
            long current = database.transaction(c -> ItemActions.revision(c, hero));
            if (revisions.size() >= 256) revisions.pollFirstEntry();
            revisions.put(hero, current);
            return current;
        } catch (SQLException failure) {
            throw new IllegalStateException("Revision nicht verfügbar.", failure);
        }
    }

    @Override public Party.Receipt prior(Party.Order order) {
        var result = receipt(order.hero(), order.request());
        return result == null ? null : result.match(order);
    }

    @Override public boolean transfer(ItemStock next, Party.Order order, long now, String notice) {
        if (uncertain) throw new IllegalStateException("Bestand abgleichen.");
        try {
            var result = database.transaction(c -> ItemActions.apply(c, state, next, order, now, notice, events,limits(next,order.hero().toString())));
            if (result.applied()) {
                state = state.advance(next);
                revisions.replace(order.hero(), result.receipt().revision());
                events.committed(result.receipt());
            }
            return result.applied();
        } catch (SQLException failure) {
            invalidate();
            throw new IllegalStateException("Buchung prüfen.", failure);
        }
    }

    /** @param connection current transaction
     * @param next validated replacement
     * @throws SQLException if another writer committed first */
    private void update(Connection connection, ItemStock next) throws SQLException {
        if (uncertain) throw new IllegalStateException("Bestand abgleichen.");
        ItemLedger.update(connection, state, next);
    }

    @Override public void delete(UUID owner,UUID hero,ItemStock next) {
        try {
            database.transaction(connection -> {
                update(connection,next);
                try (var sql=connection.prepareStatement("DELETE FROM game_world.hero WHERE id=? AND owner_id=?")) {
                    sql.setObject(1,hero);
                    sql.setObject(2,owner);
                    if (sql.executeUpdate()!=1) throw new IllegalArgumentException("Figur nicht verfügbar.");
                }
                return null;
            });
            state = state.advance(next);
            revisions.remove(hero);
        } catch (SQLException failure) {
            invalidate();
            throw new IllegalStateException("Löschen fehlgeschlagen.",failure);
        }
    }

    @Override public boolean commit(ItemStock next,UUID owner,String request) {
        try {
            database.transaction(connection -> {
                update(connection,next);
                if (owner!=null) {
                    try (var sql=connection.prepareStatement("INSERT INTO game_world.item_action VALUES(?,?)")) {
                        sql.setObject(1,owner);
                        sql.setString(2,request);
                        sql.executeUpdate();
                    }
                }
                return null;
            });
            state = state.advance(next);
            return true;
        } catch (SQLException failure) {
            invalidate();
            if (owner!=null && request!=null && "23505".equals(failure.getSQLState())) {
                try {
                    if (database.transaction(c->{
                        try (var key=c.prepareStatement("SELECT 1 FROM game_world.item_action WHERE hero_id=? AND request_id=?")) {
                            key.setObject(1,owner);
                            key.setString(2,request);
                            try (var rows=key.executeQuery()) { return rows.next(); }
                        }
                    })) return false;
                } catch (SQLException lookup) {
                    failure.addSuppressed(lookup);
                }
            }
            throw new IllegalStateException("Bestand nicht gespeichert.",failure);
        }
    }

    @Override public org.jadv.protocol.Point patrolHome() {
        try {
            return database.transaction(c -> {
                try (var sql=c.createStatement(); var row=sql.executeQuery("SELECT x,y FROM game_world.patrol WHERE id=1")) {
                    return row.next()?new org.jadv.protocol.Point(row.getDouble(1),row.getDouble(2)):null;
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Patrouille nicht lesbar.",failure);
        }
    }

    /**
     * @param author acting account, determined by the server
     * @param now UTC timestamp in milliseconds
     * @param change validated write set
     */
    void intervene(UUID author,long now,de.jadventure.world.Intervention change) {
        try {
            database.transaction(c -> {
                if (change.next()!=null) update(c,change.next());
                else if (change.action().equals("teleport")) {
                    var id=UUID.fromString(change.key());
                    try (var erase=c.prepareStatement("DELETE FROM game_world.location WHERE hero_id=?");
                         var save=c.prepareStatement("INSERT INTO game_world.location(hero_id,level_id,x,y) VALUES(?,?,?,?)")) {
                        erase.setObject(1,id);
                        erase.executeUpdate();
                        save.setObject(1,id);
                        save.setString(2,database.level);
                        save.setDouble(3,change.after().x());
                        save.setDouble(4,change.after().y());
                        save.executeUpdate();
                    }
                } else if (change.action().equals("relocate")) {
                    try (var erase=c.createStatement();
                         var save=c.prepareStatement("INSERT INTO game_world.patrol(id,x,y) VALUES(1,?,?)")) {
                        erase.executeUpdate("DELETE FROM game_world.patrol WHERE id=1");
                        save.setDouble(1,change.after().x());
                        save.setDouble(2,change.after().y());
                        save.executeUpdate();
                    }
                } else throw new SQLException("Unbekannter Eingriff");
                try (var log=c.prepareStatement("""
                        INSERT INTO game_world.intervention
                          (event_id,account_id,at_ms,operation,subject,old_x,old_y,new_x,new_y,old_type,new_type)
                        VALUES(?,?,?,?,?,?,?,?,?,?,?)
                        """)) {
                    log.setObject(1,UUID.randomUUID());
                    log.setObject(2,author);
                    log.setLong(3,now);
                    log.setString(4,change.action());
                    log.setString(5,change.key());
                    log.setObject(6,change.before()==null?null:change.before().x());
                    log.setObject(7,change.before()==null?null:change.before().y());
                    log.setObject(8,change.after()==null?null:change.after().x());
                    log.setObject(9,change.after()==null?null:change.after().y());
                    log.setString(10,change.previous());
                    log.setString(11,change.type());
                    log.executeUpdate();
                }
                return null;
            });
            if (change.next()!=null) state = state.advance(change.next());
        } catch (SQLException failure) {
            if (change.next()!=null) invalidate();
            throw new IllegalStateException("Eingriff nicht gespeichert.",failure);
        }
    }

    @Override public java.util.List<de.jadventure.world.Editions.Revision> revisions() {
        try {
            return database.transaction(connection->{
                var result=new java.util.ArrayList<de.jadventure.world.Editions.Revision>();
                try (var sql=connection.createStatement();
                     var rows=sql.executeQuery("SELECT content FROM game_world.revision ORDER BY version")) {
                    while (rows.next()) try {
                        result.add(Game.JSON.readValue(rows.getString(1),de.jadventure.world.Editions.Revision.class));
                    } catch (java.io.IOException error) { throw new SQLException("Ungültige Kartenversion",error); }
                }
                return result;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Kartenverlauf nicht verfügbar.",failure); }
    }

    /** @param revision complete comparison and attribution, with an exclusive version key */
    void publish(de.jadventure.world.Editions.Revision revision) {
        try {
            database.transaction(connection->{
                try (var sql=connection.prepareStatement("INSERT INTO game_world.revision VALUES (?,?,?)")) {
                    sql.setInt(1,revision.version());
                    sql.setObject(2,revision.author());
                    try { sql.setString(3,Game.JSON.writeValueAsString(revision)); }
                    catch (java.io.IOException error) { throw new SQLException("Ungültige Kartenversion",error); }
                    sql.executeUpdate();
                }
                return null;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Kartenversion nicht gespeichert.",failure); }
    }

    @Override public java.util.List<org.jadv.protocol.Surface> surfaces() {
        try {
            return database.transaction(connection->{
                var result=new java.util.ArrayList<org.jadv.protocol.Surface>();
                try (var sql=connection.createStatement();
                     var rows=sql.executeQuery("SELECT content FROM game_world.surface ORDER BY code")) {
                    while (rows.next()) try {
                        result.add(Game.JSON.readValue(rows.getString(1),org.jadv.protocol.Surface.class));
                    } catch (java.io.IOException error) { throw new SQLException("Geländefehler",error); }
                }
                return result;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Geländetypen nicht verfügbar.",failure); }
    }

    /**
     * @param value new immutable version
     * @param author acting account
     * @param time server UTC milliseconds
     */
    void define(org.jadv.protocol.Surface value,UUID author,long time) {
        try {
            database.transaction(connection->{
                try (var sql=connection.prepareStatement("INSERT INTO game_world.surface VALUES(?,?,?,?,?,?)")) {
                    sql.setInt(1,value.symbol());
                    sql.setString(2,value.id());
                    sql.setInt(3,value.version());
                    sql.setObject(4,author);
                    sql.setLong(5,time);
                    try { sql.setString(6,Game.JSON.writeValueAsString(value)); }
                    catch (java.io.IOException error) { throw new SQLException("Geländefehler",error); }
                    sql.executeUpdate();
                }
                return null;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Geländetyp nicht gespeichert.",failure); }
    }
}
