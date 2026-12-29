package org.jadv.server.trade;

import de.jadventure.world.inventory.Inventory;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.simulation.model.CharacterId;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.port.Transactions.Measured;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.reward.Rewards;
import org.jadv.server.simulation.GameEvents;

/**
 * Frozen personal side of a purchase, independent of the merchant after allocation.
 * @param key single-use proposal
 * @param old locked inventory at allocation
 * @param next proposed stock
 * @param order exact buyer, counter and revision
 * @param payment accepted charge and terms
 * @param limits admitted carrying constraints
 * @param quotas personal limits only
 * @param escrow private remainder and redemptions
 * @param message immutable order for the stock receiver or null
 * @param reserved changed pieces, including consumed materials
 */
record Purchase(UUID key,ItemLedger.State old,ItemStock next,InventoryOrder order,Payment payment,
                Packing.Limits limits,Map<Market.Pool,Market.Supply> quotas,
                Buyback.Plan escrow,Followups.Message message,List<Inventory.Holding> reserved) {
    /** Retain only immutable handoff data. */
    Purchase {
        quotas=Map.copyOf(quotas);
        reserved=List.copyOf(reserved);
    }

    /**
     * Credit, charge and quote admitted together.
     * @param wallet expected wallet revision, negative when absent
     * @param balance expected credit
     * @param delta signed change
     * @param now transaction time
     * @param summary priced terms
     */
    record Payment(long wallet,long balance,long delta,long now,String summary) {}

    /**
     * Identify changed pieces and exclude workshop or exchange reservations before allocation.
     * @param key single-use proposal
     * @param old locked inventory
     * @param next validated new inventory
     * @param revision current personal version
     * @param blocked previously reserved pieces
     * @return detached holdings for the payment
     * @throws IllegalArgumentException on conflicting claims
     */
    static List<Inventory.Holding> reserve(UUID key,ItemLedger.State old,ItemStock next,long revision,
                                           java.util.Set<String> blocked) {
        var reserved=new ArrayList<Inventory.Holding>();
        var ids=new java.util.HashSet<>(old.stock().pieces().keySet());
        ids.addAll(next.pieces().keySet());
        for (var id:ids) {
            var before=old.stock().pieces().get(id);
            var after=next.pieces().get(id);
            if (java.util.Objects.equals(before,after)) continue;
            if (blocked.contains(id)) throw new IllegalArgumentException("Stück nicht verfügbar");
            var item=before==null?after:before;
            reserved.add(new Inventory.Holding(new Inventory.ItemId(UUID.fromString(id)),Inventory.locate(item,null),
                    new CharacterId(UUID.fromString(item.owner())),revision,key));
        }
        return reserved;
    }

    /**
     * Detect even a debit followed by an equal credit.
     * @param c transaction holding the buyer lock
     * @param hero verified buyer
     * @return current version or -1 before first payment
     * @throws SQLException on read failure
     */
    static long revision(Connection c,UUID hero) throws SQLException {
        try (var read=c.prepareStatement("SELECT revision FROM game_world.wallet WHERE hero_id=? FOR UPDATE")) {
            read.setObject(1,hero);
            try (var row=read.executeQuery()) { return row.next()?row.getLong(1):-1; }
        }
    }

    /**
     * Charge the whole cart and write exactly one receipt, without visiting the counter.
     * @param c personal transaction
     * @param db lock measurement owner
     * @param events trusted prerequisites
     * @param contact revocable admission for a local order without a shared allocation
     * @return new private projection after commit, null on replay
     * @throws SQLException on storage failure
     * @throws IllegalArgumentException if the reserved inputs no longer match
     */
    ItemLedger.State pay(Connection c,Measured db,GameEvents events,Market.Contact contact) throws SQLException {
        var hero=order.hero();
        long version=Market.lock(c,db,hero);
        var prior=ItemActions.find(c,hero,order.request());
        if (prior!=null) {
            prior.match(order);
            return null;
        }
        var current=old.checked(c,version);
        if (current==null || !hero.equals(current.owner()) || revision(c,hero)!=payment.wallet || Rewards.money(c,hero,0)!=payment.balance
                || ItemActions.revision(c,hero)!=order.expected())
            throw new Market.Rejected(version,new IllegalArgumentException("Kauf veraltet. Neu laden."));
        for (var piece:reserved)
            if (!hero.equals(piece.owner().value()) || !key.equals(piece.reservation())
                    || piece.revision()!=order.expected() || events.reserved(piece.id().value().toString()))
                throw new IllegalArgumentException("Stück nicht verfügbar");
        if (message==null && contact!=null && !contact.counter().valid())
            throw new Market.Rejected(version,new IllegalArgumentException("Handel unterbrochen"));
        Rewards.money(c,hero,payment.delta);
        for (var entry:quotas.entrySet()) Market.put(c,entry.getKey(),entry.getValue());
        ItemActions.applyLocked(c,current,next,order,payment.now,payment.summary,events,limits);
        escrow.apply(c,order,key,payment.now);
        if (message!=null) message.enqueue(c,payment.now);
        return current.advance(next);
    }
}
