package org.jadv.server.inventory;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemStock;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.UUID;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.simulation.GameEvents;

/** Durable, private inventory receipts keyed by character and intent. */
public final class ItemActions {
    /** No state outside caller transaction. */
    private ItemActions() {}

    /** @param c transaction
     * @param hero verified character
     * @return latest private inventory revision
     * @throws SQLException on database failure */
    public static long revision(Connection c, UUID hero) throws SQLException {
        try (var sql = c.prepareStatement("SELECT MAX(revision) FROM game_world.item_receipt WHERE hero_id=?")) {
            sql.setObject(1, hero);
            try (var row = sql.executeQuery()) {
                row.next();
                return row.getLong(1);
            }
        }
    }

    /** @param c transaction
     * @param hero verified character
     * @param request original intention key
     * @return original result or null for an unused key
     * @throws SQLException on broken receipt */
    public static InventoryReceipt find(Connection c, UUID hero, String request) throws SQLException {
        try (var sql = c.prepareStatement("""
                SELECT r.result,r.revision,r.at_ms FROM game_world.item_action a
                LEFT JOIN game_world.item_receipt r ON a.hero_id=r.hero_id AND a.request_id=r.request_id
                WHERE a.hero_id=? AND a.request_id=?
                """)) {
            sql.setQueryTimeout(4);
            sql.setObject(1, hero);
            sql.setString(2, request);
            try (var row = sql.executeQuery()) {
                if (!row.next()) return null;
                if (row.getString(1) == null) throw new IllegalArgumentException("Altvorgang bereits verarbeitet.");
                var result = CatalogStore.decode(row.getString(1), InventoryReceipt.class);
                if (!hero.equals(result.order().hero()) || !request.equals(result.order().request())
                        || row.getLong(2) != result.revision() || row.getLong(3) != result.at())
                    throw new SQLException("Beleg widersprüchlich", "JA006");
                return result;
            }
        }
    }

    /** @param receipt existing result
     * @param applied true only for the transaction that performed the change */
    public record Result(InventoryReceipt receipt, boolean applied) {}

    /**
     * Take the shared ledger lock before the personal lock, also for uncertain outcomes.
     * @param c active transaction
     * @param hero buyer
     * @return locked stock version
     * @throws SQLException on missing ledger or query failure
     * @throws IllegalArgumentException without a durable character
     */
    public static long lock(Connection c,UUID hero) throws SQLException {
        long version=lockLedger(c);
        lockHero(c,hero);
        return version;
    }

    /** Serialize the stock receiver and offers, even after the original buyer has been removed.
     * @param c active transaction
     * @return current version
     * @throws SQLException on a missing ledger or query failure */
    public static long lockLedger(Connection c) throws SQLException {
        try (var ledger=c.createStatement()) {
            ledger.setQueryTimeout(2);
            try (var row=ledger.executeQuery("SELECT version FROM game_world.item_state WHERE id=1 FOR UPDATE")) {
                if (!row.next()) throw new SQLException("Bestandskopf fehlt","JA005");
                return row.getLong(1);
            }
        }
    }

    /** Lock the buyer after the global stock row.
     * @param c transaction holding the ledger
     * @param hero verified buyer
     * @throws SQLException on query failure
     * @throws IllegalArgumentException without a durable character */
    private static void lockHero(Connection c,UUID hero) throws SQLException {
        try (var lock = c.prepareStatement("SELECT id FROM game_world.hero WHERE id=? FOR UPDATE")) {
            lock.setQueryTimeout(2);
            lock.setObject(1, hero);
            try (var row = lock.executeQuery()) {
                if (!row.next()) throw new IllegalArgumentException("Figur nicht verfügbar.");
            }
        }
    }

    /** Persist a complete inventory change with a replayable result.
     * @param c transaction
     * @param old previous committed stock
     * @param next server-validated result
     * @param order immutable intent
     * @param now server UTC milliseconds
     * @param message success notice
     * @param events trusted pure prerequisites
     * @param limits derived capacity at the current clock readings
     * @return receipt with original time and result on replay
     * @throws SQLException for storage failures */
    public static Result apply(Connection c, ItemLedger.State old, ItemStock next, InventoryOrder order, long now,
                        String message, GameEvents events,de.jadventure.world.inventory.Packing.Limits limits) throws SQLException {
        lock(c,order.hero());
        InventoryReceipt prior = find(c, order.hero(), order.request());
        if (prior != null) return new Result(prior.match(order), false);
        return applyLocked(c,old,next,order,now,message,events,limits);
    }

    /**
     * Apply once after locking both heads and ruling out a prior receipt.
     * @param c active transaction
     * @param old original stock
     * @param next validated replacement
     * @param order exact command
     * @param now transaction time
     * @param message receipt message
     * @param events trusted prerequisites
     * @param limits carrying capacity
     * @return newly created receipt
     * @throws SQLException on storage failure
     * @throws IllegalArgumentException on conflict or rejected terms
     */
    public static Result applyLocked(Connection c, ItemLedger.State old, ItemStock next, InventoryOrder order, long now,
                              String message, GameEvents events,de.jadventure.world.inventory.Packing.Limits limits) throws SQLException {
        permit(old,next,order,events);
        return write(c,old,next,order,now,message,limits);
    }

    /** Check the authoritative simulation once before handing off immutable data.
     * @param old confirmed predecessor
     * @param next proposed stock
     * @param order immutable command
     * @param events current dispatcher
     * @throws IllegalArgumentException on conflict or rejected terms */
    public static void permit(ItemLedger.State old,ItemStock next,InventoryOrder order,GameEvents events) {
        for (String id:events.getReserved())
            if (!java.util.Objects.equals(old.stock().pieces().get(id),next.pieces().get(id)))
                throw new IllegalArgumentException("Im Tausch reserviert");
        if (!events.allows(order)) throw new IllegalArgumentException("Aktion derzeit nicht möglich.");
    }

    /** Write an authorised operation under ledger and hero locks after excluding replay.
     * @param c active transaction
     * @param old confirmed predecessor
     * @param next validated replacement
     * @param order immutable command
     * @param now transaction time
     * @param message receipt message
     * @param limits carrying capacity
     * @return new receipt
     * @throws SQLException on storage failure
     * @throws IllegalArgumentException on a stale or invalid proposal */
    static Result write(Connection c, ItemLedger.State old, ItemStock next, InventoryOrder order, long now,
                        String message,de.jadventure.world.inventory.Packing.Limits limits) throws SQLException {
        return write(c,old,next,order,now,message,limits,true);
    }

    /** @param c transaction holding stock and character @param state unchanged ordinary holdings
     * @param order verified management action @param now transaction time @param message acknowledged change
     * @param events trusted prerequisites @param limits current ordinary capacity
     * @return ordinary-format receipt for the resulting unchanged pack @throws SQLException on write failure */
    public static Result recordManagement(Connection c,ItemLedger.State state,InventoryOrder order,long now,String message,
                                   GameEvents events,de.jadventure.world.inventory.Packing.Limits limits) throws SQLException {
        if (!order.action().equals("manage")) throw new IllegalArgumentException("Verwaltungsauftrag fehlt.");
        permit(state,state.stock(),order,events);
        return write(c,state,state.stock(),order,now,message,limits,false);
    }

    /** @param c transaction holding stock and character @param old original stock @param next resulting stock
     * @param order verified request @param now transaction time @param message acknowledged change
     * @param limits current ordinary capacity @param saveStock whether this action writes the ordinary ledger
     * @return exact original result @throws SQLException on write failure */
    private static Result write(Connection c,ItemLedger.State old,ItemStock next,InventoryOrder order,long now,
                                String message,de.jadventure.world.inventory.Packing.Limits limits,boolean saveStock) throws SQLException {
        long version = revision(c, order.hero());
        if (order.expected() != -1 && order.expected() != version)
            throw new IllegalArgumentException("Inventar veraltet. Neu laden.");

        String owner=order.hero().toString();
        de.jadventure.world.inventory.Packing.verify(old.stock(),next,owner,limits);
        var source=old.stock().pieces().get(order.item());
        if (order.action().equals("take") && source!=null
                && !de.jadventure.world.inventory.Custody.available(source,owner,now))
            throw new IllegalArgumentException("Schutzfrist");
        if (order.action().equals("take") && source!=null && source.lot()!=null
                && !old.stock().take(source,owner,now).equals(next))
            throw new IllegalArgumentException("Unvollständige Aufnahme");
        var amounts=new HashMap<String,Integer>();
        var owned = new HashMap<String,Boolean>();
        next.pieces().forEach((id, item) -> {
            if (owner.equals(item.owner()) && !de.jadventure.world.inventory.Custody.stored(item)
                    && !de.jadventure.world.inventory.Craft.inserted(item)) {
                owned.put(id, item.equipped());
                if (item.lot()!=null) amounts.put(id,item.units());
            }
        });
        boolean merged=order.action().equals("take") && source!=null && source.lot()!=null
                && !next.pieces().containsKey(order.item());
        if (!order.action().equals("manage") && !merged && (!owned.containsKey(order.item()) || owned.get(order.item()) != order.action().equals("equip")))
            throw new IllegalArgumentException("Zielzustand ungültig.");
        var result = new InventoryReceipt(order, Math.incrementExact(version), now, message, owned, amounts);
        if (saveStock) ItemLedger.update(c, old, next);
        try (var key = c.prepareStatement("INSERT INTO game_world.item_action VALUES(?,?)");
             var receipt = c.prepareStatement("INSERT INTO game_world.item_receipt VALUES(?,?,?,?,?)")) {
            key.setObject(1, order.hero());
            key.setString(2, order.request());
            key.executeUpdate();
            receipt.setObject(1, order.hero());
            receipt.setString(2, order.request());
            receipt.setLong(3, result.revision());
            receipt.setLong(4, now);
            receipt.setString(5, CatalogStore.encode(result));
            receipt.executeUpdate();
        }
        return new Result(result, true);
    }
}
