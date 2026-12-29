package org.jadv.server.inventory;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import java.sql.Connection;
import org.jadv.server.port.Transactions;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.server.character.Attributes;
import org.jadv.server.character.Effects;
import org.jadv.server.character.Skills;
import org.jadv.server.simulation.GameEvents;
import org.jadv.server.trade.Followups;
import org.jadv.server.travel.Positions;

/** Shared ledger. Local writers serialize stock revisions here, separately from their projections. */
public final class Possessions implements Party.Store {
    /** Step-local UTC for load evaluation, including synchronous ledger validation on the same writer. */
    @lombok.Getter
    private final ScopedValue<Long> turnTime=ScopedValue.newInstance();
    /** Event subscriptions scoped to this server world. */
    @lombok.Getter
    private final GameEvents events;
    /** Attachment follows the controlling stay. The shared dispatcher remains the offline fallback. */
    private final java.util.Map<UUID,GameEvents> dispatchers=new java.util.HashMap<>();
    /** Active instance time of each controlling character, including a return to a running level. */
    private final java.util.Map<UUID,Long> instanceTime=new java.util.HashMap<>();

    /**
     * Route an event to the current stay.
     * @param id verified actor
     * @return current activation dispatcher or the offline authority
     */
    public GameEvents dispatcher(UUID id) { return dispatchers.getOrDefault(id,events); }

    /** Local active-time clock per participant in the loaded world. */
    private final java.util.Map<UUID,Long> activeTime=new java.util.HashMap<>();
    /** Active instance milliseconds. */
    private long simulated;
    /** Only characters with live timers need effect work. */
    private final java.util.Map<UUID,Effects> timed=new java.util.HashMap<>();
    /** Transactional inventory with one level and one shared read tracker. */
    public interface Store extends Transactions {
        /** @return active level identifier */
        String getLevel();
        /** @return shared read tracking */
        StockReads getStockReads();
    }

    /** @param hero active owner
     * @param strength authoritative character attribute */
    public void strength(UUID hero,int strength) { strengths.put(hero,strength); }

    /** @param hero departing owner */
    public void forgetStrength(UUID hero) { strengths.remove(hero); }

    /** @param hero active owner
     * @return strength for the current loadout */
    public int strength(UUID hero) { return strengths.getOrDefault(hero,10); }

    /** @param hero active owner
     * @return whether the character has joined */
    public boolean hasStrength(UUID hero) { return strengths.containsKey(hero); }

    /** Current active class bases. */
    private final java.util.Map<UUID,Integer> strengths=new java.util.HashMap<>();
    /** Transaction boundary shared with characters. */
    private final Store database;
    /** Storage metrics shared by the projection and counter. */
    @lombok.Getter
    private final StockReads reads;
    /** Optimistic write guard against replacing another committed snapshot. */
    private ItemLedger.State state;

    /** Reconcile from durable storage after a failed transfer before permitting any new write. */
    private boolean uncertain;

    /** Bound the revision cache even when different characters visit in sequence. */
    private final java.util.LinkedHashMap<UUID,Long> revisions = new java.util.LinkedHashMap<>();

    /** @param database account store */
    public Possessions(Store database) { this(database, new GameEvents()); }

    /** @param database JDBC authority
     * @param events world-scoped subscriptions */
    public Possessions(Store database, GameEvents events) {
        this.database = database;
        this.reads = database.getStockReads();
        this.events = events;
    }

    /**
     * Immutable capacity inputs for an admitted transaction.
     * @param hero verified owner
     * @param utc real time
     * @param play active character time
     * @param instance local simulation time
     * @param strength trained base strength
     */
    public record Capacity(UUID hero,long utc,long play,long instance,int strength) {
        /**
         * Evaluate the proposed load without calling back into a live simulation.
         * @param stock validated proposal
         * @return effective bag and weight limits
         */
        public de.jadventure.world.inventory.Packing.Limits limits(ItemStock stock) {
            var base=Attributes.limits(stock,hero.toString(),utc,play,instance);
            return new de.jadventure.world.inventory.Packing.Limits(base.slots(),base.strength()+strength-10);
        }
    }

    /**
     * Capture before acquiring database locks.
     * @param hero owner
     * @return immutable load inputs
     */
    public synchronized Capacity capacity(UUID hero) {
        return capacity(hero,turnTime.isBound()?turnTime.get():System.currentTimeMillis());
    }

    /**
     * Pair the level's wall-time sample with this character's active and simulation clocks.
     * @param hero verified owner
     * @param utc wall time in milliseconds
     * @return immutable load inputs
     */
    public synchronized Capacity capacity(UUID hero,long utc) {
        return new Capacity(hero,utc,activeTime.getOrDefault(hero,0L),
                instanceTime.getOrDefault(hero,simulated),strengths.getOrDefault(hero,10));
    }

    @Override public de.jadventure.world.inventory.Packing.Limits limits(ItemStock stock,String owner) {
        return capacity(UUID.fromString(owner)).limits(stock);
    }

    /** @param hero viewer
     * @param category required positive group permission
     * @return whether the viewer currently has this grant */
    public synchronized boolean grant(UUID hero,String category) {
        var state=timed.get(hero);
        return state!=null && state.bonus(category)>0;
    }

    /** @param hero verified character
     * @return public descriptions of current effects */
    public java.util.List<String> visible(UUID hero) {
        var state=timed.get(hero);
        return state==null ? java.util.List.of() : state.visible();
    }

    /**
     * Capture independent timers only and never share mutable spell state with the writer.
     * @param id active owner
     * @return immutable timers, or null if absent
     */
    public synchronized Effects.Snapshot snapshot(UUID id) {
        var effects=timed.get(id);
        return effects==null?null:effects.snapshot();
    }

    /**
     * Install independent timers on entry. Local sources cannot survive a change of visit.
     * @param id new resident
     * @param effects restorable state, absent for a new resident
     */
    public synchronized void restore(UUID id,Effects effects) {
        timed.remove(id);
        if (effects!=null) {
            effects.leave();
            if (!effects.empty()) timed.put(id,effects);
        }
    }

    /** @param target affected actor
     * @param now wall clock at creation
     * @return active server effect state */
    public synchronized Effects effects(UUID target,long now) {
        return timed.computeIfAbsent(target,key->new Effects(key,now));
    }

    /** @param party current spatial authority
     * @param centre aura position
     * @param radius metres
     * @param source unique aura instance
     * @param rule source-dependent aura
     * @param eligible relationship and visibility checks
     * @param now current time */
    public void aura(Party party,org.jadv.protocol.terrain.Point centre,double radius,UUID source,Effects.Rule rule,
              java.util.function.Predicate<UUID> eligible,long now) {
        if (!rule.dependent() || rule.repeat()!=Effects.Repeat.STRONGEST)
            throw new IllegalArgumentException("Auraquelle");
        var targets=new java.util.HashSet<>(party.within(centre,radius));
        targets.removeIf(eligible.negate());
        timed.forEach((id,state)->{ if (!targets.contains(id)) state.lost(source); });
        for (var id:targets) effects(id,now).apply(rule,source,source);
    }

    /**
     * Bind exactly one event destination at the same time as movement authority.
     * @param id admitted character
     * @param target activation-local event dispatcher
     * @param elapsed simulated milliseconds already reached on arrival
     * @throws IllegalStateException on duplicate control
     */
    public synchronized void bind(UUID id,GameEvents target,long elapsed) {
        if (dispatchers.putIfAbsent(id,target)!=null) throw new IllegalStateException("Figur bereits zugeordnet.");
        instanceTime.put(id,elapsed);
    }

    /**
     * Emit and remove effects under the current authority.
     * @param id effect owner
     * @param utc real-time sample
     * @param elapsed simulated milliseconds
     * @param playing owner participating
     * @param running instance advancing
     */
    private void updateEffects(UUID id,long utc,int elapsed,boolean playing,boolean running) {
        var state=timed.get(id);
        if (state==null) return;
        var events=dispatcher(id);
        var target=java.util.Set.of(id);
        boolean observe=events.observes(id,Effects.Transition.class);
        if (observe) state.transitions().forEach(change->events.emit(change,target));
        for (var signal:state.advance(utc,elapsed,playing,running)) events.emit(signal,target);
        if (observe) state.transitions().forEach(change->events.emit(change,target));
        if (state.empty()) timed.remove(id);
    }

    /**
     * Advances only residents of one activation. Other levels retain their own elapsed time.
     * @param utc server time sampled at turn start
     * @param active controlling actors in this activation
     * @param elapsed simulated milliseconds in this activation
     */
    public synchronized void advance(long utc,java.util.Set<UUID> active,long elapsed) {
        for (var id:active) {
            activeTime.merge(id,(long)Party.STEP_MILLIS,Math::addExact);
            instanceTime.put(id,elapsed);
            updateEffects(id,utc,Party.STEP_MILLIS,true,true);
        }
    }

    /**
     * Forgets a prior stay without releasing its durable records.
     * @param id departing actor
     */
    public void unbind(UUID id) {
        var old=dispatchers.remove(id);
        if (old!=null) old.retire(id);
        instanceTime.remove(id);
    }

    @Override public void effects(long utc,java.util.Set<UUID> active) {
        if (!active.isEmpty()) simulated=Math.addExact(simulated,Party.STEP_MILLIS);
        for (var id:active) activeTime.merge(id,(long)Party.STEP_MILLIS,Math::addExact);
        for (var target:java.util.List.copyOf(timed.keySet()))
            updateEffects(target,utc,Party.STEP_MILLIS,active.contains(target),!active.isEmpty());
    }

    /** @param now inactive UTC time, with no deferred pulses on resume */
    public void pause(long now) {
        for (var id:java.util.List.copyOf(timed.keySet())) updateEffects(id,now,0,false,false);
    }

    @Override public void departed(UUID id) {
        activeTime.remove(id);
        travel(id);
    }

    /** @param id remove local effects without resetting the character clock */
    public void travel(UUID id) {
        if (timed.containsKey(id)) timed.get(id).leave();
        timed.values().forEach(state->state.lost(id));
    }

    @Override public synchronized int vision(UUID id,int base) {
        var state=timed.get(id);
        if (state==null) return base;
        if (state.bonus("blind")>0) return 0;
        return (int)Math.clamp(base+state.bonus("vision"),1L,1000L);
    }

    @Override public ItemStock bind(ItemStock next,org.jadv.protocol.message.Command command) {
        try { return bind(next,command.item(),command.op(),hero->database.transaction(c->owner(c,hero))); }
        catch (SQLException failure) { throw new IllegalStateException("Bindung nicht verfügbar",failure); }
    }

    /** Resolve binding only if the piece requires account scope. */
    @FunctionalInterface
    private interface Owner {
        /** Resolve the current account.
         * @param hero verified new holder
         * @return account identity
         * @throws SQLException on read failure */
        UUID find(UUID hero) throws SQLException;
    }

    /** Read in the transaction holding the buyer lock.
     * @param c active connection
     * @param hero verified character
     * @return current account
     * @throws IllegalArgumentException for an unknown hero
     * @throws SQLException on read failure */
    private static UUID owner(Connection c,UUID hero) throws SQLException {
        try (var query=c.prepareStatement("SELECT owner_id FROM game_world.hero WHERE id=?")) {
            query.setObject(1,hero);
            try (var row=query.executeQuery()) {
                if (!row.next()) throw new IllegalArgumentException("Unbekannte Figur");
                return row.getObject(1,UUID.class);
            }
        }
    }

    /** Bind on the existing worker connection, including in a single-lane pool.
     * @param c locked transaction
     * @param next proposed stock
     * @param order authorised action
     * @return bound stock
     * @throws SQLException on owner read failure */
    static ItemStock bind(Connection c,ItemStock next,InventoryOrder order) throws SQLException {
        return bind(next,order.item(),order.action(),hero->owner(c,hero));
    }

    /** Apply a declared binding once.
     * @param next proposed stock
     * @param item piece ID
     * @param operation command name
     * @param owner deferred account lookup
     * @return resulting stock
     * @throws SQLException on owner read failure */
    private static ItemStock bind(ItemStock next,String item,String operation,Owner owner) throws SQLException {
        var piece=next.pieces().get(item);
        if (piece==null || piece.craft()==null) return next;
        var hero=UUID.fromString(piece.owner());
        var binding=piece.craft().binding();
        var trigger=switch (operation) {
            case "take" -> de.jadventure.world.inventory.Craft.Trigger.ACQUIRE;
            case "equip" -> de.jadventure.world.inventory.Craft.Trigger.EQUIP;
            default -> de.jadventure.world.inventory.Craft.Trigger.NEVER;
        };
        if (binding.trigger()==de.jadventure.world.inventory.Craft.Trigger.NEVER || binding.trigger()!=trigger) return next;
        UUID account=binding.target()==de.jadventure.world.inventory.Craft.Target.CHARACTER?null:owner.find(hero);
        var items=new java.util.HashMap<>(next.pieces());
        items.put(piece.id(),piece.crafted(piece.craft().bind(trigger,hero,account)));
        return new ItemStock(next.spawns(),items,next.vacant());
    }

    @Override public boolean smith() { return "drachenwiese".equals(database.getLevel()); }

    /** @param id verified hero
     * @param where final location in this transition
     * @param body zero life on death, positive on recovery
     * @param now server time */
    public void life(UUID id,Party.Location where,de.jadventure.world.combat.model.Abilities.State body,long now) {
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
                        var order=new InventoryOrder(id,"death-"+key,"manage","wear",-1);
                        if (ItemActions.apply(c,state,next,order,now,"Verschleiß",dispatcher(id),limits(next,id.toString())).applied())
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

    /**
     * Protects the current projection while a write awaits readback.
     * @return whether the ledger still needs reconciliation
     */
    public synchronized boolean pending() { return uncertain; }

    /**
     * Reports the last confirmed ledger size without fetching data.
     * @return all pieces including offline inventories, or -1 without a reliable snapshot
     */
    public synchronized int pieceCount() { return state==null || uncertain?-1:state.stock().pieces().size(); }

    /** Capture only the immutable predecessor for off-thread reconciliation.
     * @return last full projection, null before initial loading */
    public synchronized ItemLedger.State snapshot() { return state; }

    /** Publish only a newer complete result prepared on the worker.
     * @param result confirmed stock or null before initial loading */
    public synchronized void publish(ItemLedger.State result) {
        if (state==null || uncertain || result==null) {
            forgetRevisions();
            return;
        }
        if (result.version()<=state.version()) return;
        state=result;
        forgetRevisions();
    }

    /** Version of the receipt cache even when a failed transaction leaves the stock identity unchanged. */
    private long epoch;

    /** Discard cached receipt counters while a worker is still resolving a payment. */
    public synchronized void forgetRevisions() {
        epoch++;
        revisions.clear();
    }

    /** Keep independent counters for the immediate successor. Never install a historical receipt as current.
     * @param request original handoff
     * @param outcome settled write or lookup */
    public synchronized void publish(InventoryWrite request,InventoryWrite.Outcome outcome) {
        if (state==request.before() && !uncertain && outcome.fresh() && outcome.state().version()==state.version()+1) {
            state=outcome.state();
            remember(request.order().hero(),outcome.receipt().revision());
        } else publish(outcome.state());
    }

    /** Bound cached counters across visits.
     * @param hero verified character
     * @param value verified current private revision */
    private void remember(UUID hero,long value) {
        if (revisions.size()>=256 && !revisions.containsKey(hero)) revisions.pollFirstEntry();
        revisions.put(hero,value);
    }

    /** Inspect only memory while holding the activation writer.
     * @param hero verified character
     * @return current counter or null for a cold projection */
    public synchronized Long cached(UUID hero) { return uncertain?null:revisions.get(hero); }

    /** Capture the predecessor under the visit fence. A first class assignment can leave stock invalid
     * until the next turn. Let the first frame prepare that refresh without waiting for a turn.
     * @param hero verified character
     * @return detached read returning the writer's conditional publication */
    public synchronized java.util.function.Supplier<Runnable> prepareRevision(UUID hero) {
        var before=state;
        long generation=epoch;
        boolean reload=uncertain;
        return ()->{
            try {
                return database.transaction(c->{
                    c.setNetworkTimeout(Runnable::run,5000);
                    var current=reload?ItemLedger.arrival(c):before;
                    long value=ItemActions.revision(c,hero);
                    return (Runnable)()->{
                        synchronized (this) {
                            if (state!=before || epoch!=generation || uncertain!=reload) return;
                            if (reload) {
                                state=current;
                                uncertain=false;
                                forgetRevisions();
                            }
                            remember(hero,value);
                        }
                    };
                });
            } catch (SQLException failure) {
                throw new IllegalStateException("Revision nicht verfügbar.",failure);
            }
        };
    }

    /** Reload the ledger after a transaction outside this cache. */
    public synchronized void invalidate() {
        uncertain=true;
        forgetRevisions();
    }

    /** Refresh a cluster visit before committing its arrival without locking the stock head.
     * @throws IllegalStateException when no consistent snapshot is available */
    public synchronized void arrival() {
        try {
            var current=database.transaction(c->{
                c.setNetworkTimeout(Runnable::run,5000);
                return ItemLedger.arrival(c);
            });
            if (state!=null && current.version()<state.version()) throw new IllegalStateException("Bestand veraltet.");
            state=current;
            uncertain=false;
            forgetRevisions();
        } catch (SQLException failure) {
            throw new IllegalStateException("Bestand nicht verfügbar.",failure);
        }
    }

    /** Reload the entire projection and invalidate receipt revisions, including on failure.
     * @return confirmed complete stock
     * @throws IllegalStateException on inconsistent or unavailable storage */
    @Override public synchronized ItemStock load() { return readStock(null); }

    /** Return the shared current snapshot, reconciling only if necessary.
     * @param stock caller's local view or null, never authoritative
     * @return complete confirmed stock
     * @throws IllegalStateException on inconsistent or unavailable storage */
    @Override public synchronized ItemStock reconcile(ItemStock stock) {
        return state==null || uncertain?readStock(state):state.stock();
    }

    /** Replace the shared view after a successful read.
     * @param previous confirmed predecessor, null for a full read
     * @return confirmed inventory
     * @throws IllegalStateException on inconsistent or unavailable storage */
    private ItemStock readStock(ItemLedger.State previous) {
        try {
            state=previous==null?database.transaction(ItemLedger::load):reads.refresh(database,previous);
            forgetRevisions();
            uncertain=false;
            return state.stock();
        } catch (SQLException failure) {
            invalidate();
            throw new IllegalStateException("Bestand nicht verfügbar.",failure);
        }
    }

    /** @param hero verified character
     * @param request original intention
     * @return receipt or null when no such action was committed */
    public InventoryReceipt receipt(UUID hero, String request) {
        try {
            return database.transaction(c -> {
                c.setNetworkTimeout(Runnable::run,5000);
                return ItemActions.find(c,hero,request);
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Beleg nicht verfügbar.", failure);
        }
    }

    /** Bypass cached counters while the projection needs reconciliation.
     * @param hero verified character
     * @return current private inventory revision
     * @throws IllegalStateException on unavailable storage */
    public synchronized long revision(UUID hero) {
        try {
            Long known = uncertain?null:revisions.get(hero);
            if (known != null) return known;
            long current = database.transaction(c -> ItemActions.revision(c, hero));
            if (uncertain) return current;
            remember(hero,current);
            return current;
        } catch (SQLException failure) {
            throw new IllegalStateException("Revision nicht verfügbar.", failure);
        }
    }

    @Override public InventoryReceipt prior(InventoryOrder order) {
        var result = receipt(order.hero(), order.request());
        return result == null ? null : result.match(order);
    }

    @Override public synchronized boolean transfer(ItemStock next, InventoryOrder order, long now, String notice) {
        if (uncertain) throw new IllegalStateException("Bestand abgleichen.");
        try {
            var limits=capacity(order.hero(),turnTime.orElse(now)).limits(next);
            var result = database.transaction(c -> ItemActions.apply(c, state, next, order, now, notice, dispatcher(order.hero()),limits));
            if (result.applied()) {
                state = state.advance(next);
                revisions.replace(order.hero(), result.receipt().revision());
                dispatcher(order.hero()).committed(result.receipt());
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

    /** Remove the character only after any required stock effect is acknowledged.
     * @param owner controlling account
     * @param hero character to remove
     * @param next replacement inventory
     * @throws IllegalStateException on a pending delivery or storage failure
     * @throws IllegalArgumentException for a missing or foreign character */
    @Override public void delete(UUID owner,UUID hero,ItemStock next) {
        try {
            database.transaction(connection -> {
                update(connection,next);
                Followups.requireSettled(connection,hero);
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

    @Override public synchronized boolean commit(ItemStock next,UUID owner,String request) {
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

    @Override public org.jadv.protocol.terrain.Point patrolHome() {
        try {
            return database.transaction(c -> {
                try (var sql=c.createStatement(); var row=sql.executeQuery("SELECT x,y FROM game_world.patrol WHERE id=1")) {
                    return row.next()?new org.jadv.protocol.terrain.Point(row.getDouble(1),row.getDouble(2)):null;
                }
            });
        } catch (SQLException failure) {
            throw new IllegalStateException("Patrouille nicht lesbar.",failure);
        }
    }

    /** Lost teleport response with no reliable readback yet. */
    public static final class Unconfirmed extends IllegalStateException {
        /** Serial version. */
        private static final long serialVersionUID=1L;
        /** Server-assigned key, never exposed in diagnostics. */
        @lombok.Getter
        private final UUID event;

        /**
         * Keep the original operation for later reconciliation.
         * @param event audit key
         * @param cause failed read
         */
        public Unconfirmed(UUID event,SQLException cause) {
            super("Versetzung wird abgeglichen.",cause);
            this.event=event;
        }
    }

    /**
     * Wait for the original checkpoint fence before consulting the exact audit row.
     * @param id target of the intervention
     * @param visit original authority
     * @param event unique intervention identifier
     * @return true only after a committed teleport
     * @throws SQLException on failed lookup or superseded visit
     */
    public boolean landed(UUID id,UUID visit,UUID event) throws SQLException {
        return database.transaction(c->{
            c.setNetworkTimeout(Runnable::run,5000);
            try (var lock=c.prepareStatement("SELECT visit FROM game_world.checkpoint_head WHERE hero_id=? FOR UPDATE");
                 var read=c.prepareStatement("SELECT subject FROM game_world.intervention WHERE event_id=? AND operation='teleport'")) {
                lock.setQueryTimeout(2);
                lock.setObject(1,id);
                try (var rows=lock.executeQuery()) {
                    if (!rows.next() || !visit.equals(rows.getObject(1,UUID.class)))
                        throw new SQLException("Aufenthalt veraltet.","JA007");
                }
                read.setObject(1,event);
                try (var rows=read.executeQuery()) { return rows.next() && id.toString().equals(rows.getString(1)); }
            }
        });
    }

    /**
     * @param author acting account, determined by the server
     * @param now UTC timestamp in milliseconds
     * @param change validated write set
     */
    public void intervene(UUID author,long now,de.jadventure.world.simulation.Intervention change) {
        intervene(author,now,change,null);
    }

    /**
     * Check the destination character's visit before committing a teleport and its audit row.
     * @param author acting account
     * @param now transaction time
     * @param change validated write set
     * @param visit exact current visit for a teleport, null for inventory edits
     * @throws IllegalStateException on persistence failure
     */
    public void intervene(UUID author,long now,de.jadventure.world.simulation.Intervention change,UUID visit) {
        var event=UUID.randomUUID();
        try {
            database.transaction(c -> {
                if (change.next()!=null) update(c,change.next());
                else if (change.action().equals("teleport")) {
                    var id=UUID.fromString(change.key());
                    Positions.fence(c,id,visit);
                    try (var erase=c.prepareStatement("DELETE FROM game_world.location WHERE hero_id=?");
                         var save=c.prepareStatement("INSERT INTO game_world.location(hero_id,level_id,x,y) VALUES(?,?,?,?)")) {
                        erase.setObject(1,id);
                        erase.executeUpdate();
                        save.setObject(1,id);
                        save.setString(2,database.getLevel());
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
                        INSERT INTO game_world.intervention (event_id,account_id,at_ms,operation,subject,
                          old_x,old_y,new_x,new_y,old_type,new_type)
                        VALUES(?,?,?,?,?,?,?,?,?,?,?)
                        """)) {
                    log.setObject(1,event);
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
            if (visit!=null) {
                try {
                    if (landed(UUID.fromString(change.key()),visit,event)) return;
                } catch (SQLException unavailable) {
                    unavailable.addSuppressed(failure);
                    throw new Unconfirmed(event,unavailable);
                }
            }
            throw new IllegalStateException("Eingriff nicht gespeichert.",failure);
        }
    }

    @Override public java.util.List<de.jadventure.world.terrain.Editions.Revision> revisions() {
        try {
            return database.transaction(connection->{
                var result=new java.util.ArrayList<de.jadventure.world.terrain.Editions.Revision>();
                try (var sql=connection.createStatement();
                     var rows=sql.executeQuery("SELECT content FROM game_world.revision ORDER BY version")) {
                    while (rows.next()) try {
                        result.add(Game.JSON.readValue(rows.getString(1),de.jadventure.world.terrain.Editions.Revision.class));
                    } catch (java.io.IOException error) { throw new SQLException("Ungültige Kartenversion",error); }
                }
                return result;
            });
        } catch (SQLException failure) { throw new IllegalStateException("Kartenverlauf nicht verfügbar.",failure); }
    }

    /** @param revision complete comparison and attribution, with an exclusive version key */
    public void publish(de.jadventure.world.terrain.Editions.Revision revision) {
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

    @Override public java.util.List<org.jadv.protocol.terrain.Surface> surfaces() {
        try {
            return database.transaction(connection->{
                var result=new java.util.ArrayList<org.jadv.protocol.terrain.Surface>();
                try (var sql=connection.createStatement();
                     var rows=sql.executeQuery("SELECT content FROM game_world.surface ORDER BY code")) {
                    while (rows.next()) try {
                        result.add(Game.JSON.readValue(rows.getString(1),org.jadv.protocol.terrain.Surface.class));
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
    public void define(org.jadv.protocol.terrain.Surface value,UUID author,long time) {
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
