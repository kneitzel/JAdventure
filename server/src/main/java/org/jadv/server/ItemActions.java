package org.jadv.server;

import de.jadventure.world.ItemStock;
import de.jadventure.world.Party.Order;
import de.jadventure.world.Party.Receipt;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

/** Durable, private inventory receipts keyed by character and intent. */
final class ItemActions {
    /** Older keys without receipts still prevent double spending. */
    static final List<String> SCHEMA = List.of("""
            CREATE TABLE IF NOT EXISTS game_world.item_receipt (
              hero_id UUID NOT NULL, request_id VARCHAR(240) NOT NULL,
              revision BIGINT NOT NULL, at_ms BIGINT NOT NULL, result TEXT NOT NULL,
              PRIMARY KEY(hero_id,request_id), UNIQUE(hero_id,revision),
              FOREIGN KEY(hero_id,request_id) REFERENCES game_world.item_action(hero_id,request_id) ON DELETE CASCADE)
            """);

    /** No state outside caller transaction. */
    private ItemActions() {}

    /** @param c transaction
     * @param hero verified character
     * @return latest private inventory revision
     * @throws SQLException on database failure */
    static long revision(Connection c, UUID hero) throws SQLException {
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
    static Receipt find(Connection c, UUID hero, String request) throws SQLException {
        try (var sql = c.prepareStatement("""
                SELECT r.result,r.revision,r.at_ms FROM game_world.item_action a
                LEFT JOIN game_world.item_receipt r ON a.hero_id=r.hero_id AND a.request_id=r.request_id
                WHERE a.hero_id=? AND a.request_id=?
                """)) {
            sql.setObject(1, hero);
            sql.setString(2, request);
            try (var row = sql.executeQuery()) {
                if (!row.next()) return null;
                if (row.getString(1) == null) throw new IllegalArgumentException("Altvorgang bereits verarbeitet.");
                var result = CatalogStore.decode(row.getString(1), Receipt.class);
                if (!hero.equals(result.order().hero()) || !request.equals(result.order().request())
                        || row.getLong(2) != result.revision() || row.getLong(3) != result.at())
                    throw new SQLException("Beleg widersprüchlich", "JA006");
                return result;
            }
        }
    }

    /** @param receipt existing result
     * @param applied true only for the transaction that performed the change */
    record Result(Receipt receipt, boolean applied) {}

    /** @param c transaction
     * @param old previous committed stock
     * @param next server-validated result
     * @param order immutable intent
     * @param now server UTC milliseconds
     * @param message success notice
     * @param events trusted pure prerequisites
     * @param limits derived capacity at the current clock readings
     * @return receipt with original time and result on replay
     * @throws SQLException for storage failures */
    static Result apply(Connection c, ItemLedger.State old, ItemStock next, Order order, long now,
                        String message, GameEvents events,de.jadventure.world.Packing.Limits limits) throws SQLException {
        // Cached callers must take the same ledger-first lock order as ItemLedger.load.
        try (var ledger=c.createStatement()) {
            ledger.setQueryTimeout(2);
            try (var row=ledger.executeQuery("SELECT version FROM game_world.item_state WHERE id=1 FOR UPDATE")) {
                if (!row.next()) throw new SQLException("Bestandskopf fehlt","JA005");
            }
        }
        try (var lock = c.prepareStatement("SELECT id FROM game_world.hero WHERE id=? FOR UPDATE")) {
            lock.setQueryTimeout(2);
            lock.setObject(1, order.hero());
            try (var row = lock.executeQuery()) {
                if (!row.next()) throw new IllegalArgumentException("Figur nicht verfügbar.");
            }
        }
        Receipt prior = find(c, order.hero(), order.request());
        if (prior != null) return new Result(prior.match(order), false);
        long version = revision(c, order.hero());
        if (order.expected() != -1 && order.expected() != version)
            throw new IllegalArgumentException("Inventar veraltet. Neu laden.");
        for (String id:events.reserved)
            if (!java.util.Objects.equals(old.stock().pieces().get(id),next.pieces().get(id)))
                throw new IllegalArgumentException("Im Tausch reserviert");
        if (!events.allows(order)) throw new IllegalArgumentException("Aktion derzeit nicht möglich.");
        String owner=order.hero().toString();
        de.jadventure.world.Packing.verify(old.stock(),next,owner,limits);
        var source=old.stock().pieces().get(order.item());
        if (order.action().equals("take") && source!=null
                && !de.jadventure.world.Custody.available(source,owner,now))
            throw new IllegalArgumentException("Schutzfrist");
        if (order.action().equals("take") && source!=null && source.lot()!=null
                && !old.stock().take(source,owner,now).equals(next))
            throw new IllegalArgumentException("Unvollständige Aufnahme");
        var amounts=new HashMap<String,Integer>();
        var owned = new HashMap<String,Boolean>();
        next.pieces().forEach((id, item) -> {
            if (owner.equals(item.owner()) && !de.jadventure.world.Custody.stored(item)
                    && !de.jadventure.world.Craft.inserted(item)) {
                owned.put(id, item.equipped());
                if (item.lot()!=null) amounts.put(id,item.units());
            }
        });
        boolean merged=order.action().equals("take") && source!=null && source.lot()!=null
                && !next.pieces().containsKey(order.item());
        if (!order.action().equals("manage") && !merged && (!owned.containsKey(order.item()) || owned.get(order.item()) != order.action().equals("equip")))
            throw new IllegalArgumentException("Zielzustand ungültig.");
        var result = new Receipt(order, Math.incrementExact(version), now, message, owned, amounts);
        ItemLedger.update(c, old, next);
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
