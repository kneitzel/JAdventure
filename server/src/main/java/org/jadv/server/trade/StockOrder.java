package org.jadv.server.trade;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.content.CatalogStore;

/**
 * Immutable terms of one shared allocation. Quantities in transit occupy capacity in both directions.
 * @param hero visitor
 * @param key single proposal
 * @param shop permanent counter
 * @param revision personal revision
 * @param wallet wallet revision
 * @param edition catalogue version
 * @param summary priced terms including the individual split
 * @param lines exact original pieces and offers
 * @param transfers shared effects in offer order
 */
record StockOrder(UUID hero,UUID key,String shop,long revision,long wallet,long edition,String summary,
                  List<Line> lines,List<Transfer> transfers) {
    /** Pin line order and exclude mutation during settlement. */
    StockOrder {
        lines=List.copyOf(lines);
        transfers=List.copyOf(transfers);
    }

    /** An original cart position.
     * @param id complete selection key
     * @param count accepted quantity */
    record Line(String id,int count) {}

    /** Both directions of a single shared pool.
     * @param type permanent shared pool
     * @param taken reserved for delivery to the buyer
     * @param incoming reserved for replenishment by the seller */
    record Transfer(String type,int taken,int incoming) {
        /** Reject an empty, negative or impossible transfer.
         * @throws IllegalArgumentException on broken quantities */
        Transfer {
            if (taken<0 || incoming<0 || (long)taken+incoming<1 || (long)taken+incoming>Integer.MAX_VALUE)
                throw new IllegalArgumentException("Unzulässige Bestandsmenge");
        }

        /** Look up the shared rule by permanent product ID.
         * @return current finite offer
         * @throws IllegalArgumentException on an unknown pool */
        private Market.Offer offer() {
            var rule=Market.shared(type);
            if (rule==null) throw new IllegalArgumentException("Unbekannter Bestand");
            return rule;
        }

        /** Reserve only original goods and free capacity, never spend a pending refill.
         * @param c locked allocation transaction
         * @param now admission time
         * @throws SQLException on storage failure
         * @throws IllegalArgumentException on conflicting supply */
        void hold(Connection c,long now) throws SQLException {
            var rule=offer();
            var supply=Market.supply(c,rule,null,now);
            if (taken>supply.units() || incoming>supply.space(rule))
                throw new IllegalArgumentException("Vorrat erschöpft");
            Market.put(c,Market.pool(rule,null),new Market.Supply(supply.units()-taken,
                    supply.units()==rule.maximum()?now:supply.time(),supply.held()+taken+incoming));
        }

        /** Release only the paid slots. Keep the replenishment clock of the original sale.
         * @param c locked receiver transaction
         * @throws SQLException on inconsistent capacity or storage failure */
        void receive(Connection c) throws SQLException {
            var rule=offer();
            var supply=Market.supply(c,rule,null,0);
            if (supply.held()<taken+incoming) throw new SQLException("Zuteilung fehlt","JA006");
            Market.put(c,Market.pool(rule,null),new Market.Supply(supply.units()+incoming,
                    supply.time(),supply.held()-taken-incoming));
        }
    }

    /** Bind an accepted cart to both directions of each shared offer.
     * @param held admitted preview
     * @param hero visitor
     * @param purchases selected offers
     * @param incoming accepted standard units
     * @return exact detached order */
    static StockOrder of(Market.Preview held,UUID hero,Map<Market.Offer,Integer> purchases,Map<String,Integer> incoming) {
        var lines=held.cart().stream().map(line->new Line(org.jadv.protocol.extension.Wizard.text(line,"id"),
                org.jadv.protocol.extension.Wizard.index(line,"count"))).toList();
        var transfers=Market.OFFERS.stream().filter(Market.Offer::shared)
                .filter(o->purchases.containsKey(o) || incoming.containsKey(o.type()))
                .map(o->new Transfer(o.type(),purchases.getOrDefault(o,0),incoming.getOrDefault(o.type(),0))).toList();
        return new StockOrder(hero,held.key(),held.shop(),held.revision(),held.wallet(),held.edition(),held.summary(),lines,transfers);
    }

    /** Reserve once under the allocation lock. Legacy keys remain consumed.
     * @param c allocation transaction
     * @param now acceptance instant
     * @return bound delivery or null when no shared resource participates
     * @throws SQLException on storage failure
     * @throws IllegalArgumentException on conflicting terms or quantities */
    Followups.Message allocate(Connection c,long now) throws SQLException {
        if (transfers.isEmpty()) return null;
        var message=new Followups.Message(hero,key,CatalogStore.encode(this));
        try (var read=c.prepareStatement("""
                SELECT a.shop,t.payload FROM game_world.cart_allocation a LEFT JOIN game_world.cart_terms t
                ON a.hero_id=t.hero_id AND a.request_id=t.request_id WHERE a.hero_id=? AND a.request_id=?
                """)) {
            message.bind(read);
            try (var row=read.executeQuery()) {
                if (row.next()) {
                    if (shop.equals(row.getString(1)) && message.payload().equals(row.getString(2))) return message;
                    throw new IllegalArgumentException("Zuteilung widersprüchlich. Klärung erforderlich.");
                }
            }
        }
        try (var claim=c.prepareStatement("INSERT INTO game_world.cart_allocation VALUES(?,?,?)");
             var terms=c.prepareStatement("INSERT INTO game_world.cart_terms VALUES(?,?,?)")) {
            message.bind(claim);
            claim.setString(3,shop);
            claim.executeUpdate();
            message.write(terms);
        }
        for (var transfer:transfers) transfer.hold(c,now);
        return message;
    }
}
