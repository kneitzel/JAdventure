package org.jadv.server.trade;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.jadventure.world.inventory.ItemInstance;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.model.Catalog;
import org.jadv.server.trade.business.Prices;

/** Personal escrow. A standard unit credited to shared stock never enters escrow. */
public final class Buyback {
    /** @param piece exact enclosed socket stone @param binding its individual property edition */
    public record Attachment(ItemInstance piece,CatalogStore.Binding binding) {
        public Attachment {
            if (!piece.typeId().equals(binding.template())) throw new IllegalArgumentException("Ungültiger Sockelbeleg.");
        }
    }

    /** @param piece detached individual
     * @param binding exact property edition
     * @param copper original payment
     * @param materials original additional material payment
     * @param until exclusive expiry
     * @param saleReceipt original cart UUID, null for a proposed sale or a legacy claim
     * @param attachments unchanged component instances sold together with this individual */
    public record Entry(ItemInstance piece,CatalogStore.Binding binding,long copper,List<ItemInstance> materials,long until,UUID saleReceipt,
                 @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Attachment> attachments) {
        /** No negative or ambiguous consideration. */
        public Entry {
            materials=List.copyOf(materials);
            attachments=attachments==null?List.of():List.copyOf(attachments);
            var identities=new HashSet<String>();
            identities.add(piece.id());
            for (var entry:attachments) {
                var child=entry.piece();
                if (!identities.add(child.id()) || !piece.owner().equals(child.owner()) || child.equipped()
                        || !child.typeId().equals("ring") || !("gem:"+piece.id()).equals(child.place()))
                    throw new IllegalArgumentException("Ungültiger Sockelbeleg.");
            }
            if (copper<0 || !binding.template().equals(piece.typeId())
                    || materials.stream().anyMatch(a->a.lot()==null || !a.lot().properties().equals("standard")))
                throw new IllegalArgumentException("Unzulässige Gegenleistung");
        }

        /** @return original terms tied to the settled sale receipt
         * @param receipt confirmed sale */
        Entry soldUnder(UUID receipt) {
            return new Entry(piece,binding,copper,materials,until,java.util.Objects.requireNonNull(receipt),attachments);
        }
    }

    /** Active rows ordered by expiry. */
    @lombok.Getter
    private final List<Entry> active=new ArrayList<>();
    /** New personal claims. */
    final List<Entry> sold=new ArrayList<>();
    /** Whole redemptions. */
    final List<Entry> back=new ArrayList<>();
    /** Transaction-local visitor. */
    private final UUID hero;
    /** Stable assignment. */
    private final String shop;
    /** Receipt time. */
    private final long now;

    /** @param c locked transaction
     * @param hero visitor
     * @param shop permanent counter
     * @param now real milliseconds
     * @throws SQLException on conflicting identity */
    public Buyback(Connection c,UUID hero,String shop,long now) throws SQLException {
        this.hero=hero;
        this.shop=shop;
        this.now=now;
        try (var expire=c.prepareStatement("DELETE FROM game_world.buyback WHERE until_ms<=? AND hero_id=? AND shop=?");
             var read=c.prepareStatement("""
                     SELECT piece,content,until_ms FROM game_world.buyback WHERE hero_id=? AND shop=?
                     ORDER BY until_ms,piece
                     """)) {
            expire.setLong(1,now);
            expire.setObject(2,hero);
            expire.setString(3,shop);
            expire.executeUpdate();
            read.setObject(1,hero);
            read.setString(2,shop);
            try (var row=read.executeQuery()) {
                while (row.next()) {
                    var item=CatalogStore.decode(row.getString(2),Entry.class);
                    if (!item.piece.id().equals(row.getString(1)) || !hero.toString().equals(item.piece.owner())
                            || item.until!=row.getLong(3)) throw new SQLException("Rückkauf widersprüchlich");
                    active.add(item);
                }
            }
        }
    }

    /**
     * Resolves escrow separately from the detached item's former carrying slot.
     * @param entry personal, unexpired claim
     * @return exclusive buyback location
     * @throws IllegalArgumentException for an unavailable claim
     */
    de.jadventure.world.inventory.Inventory.ItemLocation.Buyback location(Entry entry) {
        if (!active.contains(entry) || back.contains(entry) || entry.until<=now)
            throw new IllegalArgumentException("Rückkauf nicht verfügbar");
        return new de.jadventure.world.inventory.Inventory.ItemLocation.Buyback(
                new de.jadventure.world.simulation.model.CharacterId(hero),shop,entry.until);
    }

    /** @param goods proposed possessions
     * @param id original UUID
     * @param count complete position count */
    void returnTo(Merchandise goods,String id,int count) {
        var entry=active.stream().filter(e->e.piece.id().equals(id)).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Rückkauf nicht verfügbar"));
        if (count!=1 || !location(entry).seller().value().equals(goods.getOwner()))
            throw new IllegalArgumentException("Rückkauf nur vollständig");
        for (var material:entry.materials) goods.consume(material.typeId(),material.units(),material.lot().edition());
        back.add(entry);
    }

    /** @param piece detached surrendered part
     * @param binding original immutable assignment
     * @param price amount per unit
     * @param supplies before purchase
     * @param incoming reserved capacity by offer
     * @param material additional consideration
     * @param edition current released version
     * @return explicit split notice */
    String allocate(ItemInstance piece,CatalogStore.Binding binding,long price,Map<String,Market.Supply> supplies,
                    Map<String,Integer> incoming,List<ItemInstance> material,long edition) {
        var offer=Market.shared(piece.typeId());
        int shared=0;
        if (offer!=null && piece.craft()==null && piece.guard()==null && binding.edition()==edition
                && binding.patch().equals(Catalog.Patch.EMPTY)
                && (piece.lot()==null || piece.lot().properties().equals("standard"))) {
            var supply=supplies.get(piece.typeId());
            shared=Math.min(piece.units(),supply.space(offer)-incoming.getOrDefault(piece.typeId(),0));
            if (shared>0) {
                if (!material.isEmpty() && shared<piece.units()) throw new IllegalArgumentException("Getrennte Angebote nötig");
                incoming.merge(piece.typeId(),shared,Math::addExact);
            }
        }
        int personal=piece.units()-shared;
        if (personal>0) sold.add(new Entry(Merchandise.slice(piece,piece.id(),personal),binding,Prices.total(price,personal),
                material,Math.addExact(now,3600000),null,List.of()));
        return " · Bestand "+shared+" für "+Math.multiplyExact(price,shared)
                +" · Rückkauf "+personal+" für "+Math.multiplyExact(price,personal)+" (60 min)";
    }

    /** Keep the exact surrendered lot or item in this stable settlement counter's personal escrow.
     * @param piece detached sold item or portion
     * @param binding immutable previous catalogue assignment
     * @param total actual copper paid for this portion
     * @param lifetime approved personal lifetime in milliseconds
     * @param attachments exact sold components under the same receipt */
    void hold(ItemInstance piece,CatalogStore.Binding binding,long total,long lifetime,List<Attachment> attachments) {
        sold.add(new Entry(piece,binding,total,List.of(),Math.addExact(now,lifetime),null,attachments));
    }

    /** Immutable changes to private claims.
     * @param active expected private positions
     * @param sold new private remainder
     * @param back redemptions */
    record Plan(List<Entry> active,List<Entry> sold,List<Entry> back) {
        /** Freeze all three lists. */
        Plan {
            active=List.copyOf(active);
            sold=List.copyOf(sold);
            back=List.copyOf(back);
        }

        /** Check private claims again and settle the original pieces.
         * @param c settlement transaction
         * @param order buyer and counter
         * @param receipt confirmed cart UUID
         * @param now acceptance instant
         * @throws SQLException on storage failure
         * @throws IllegalArgumentException on conflicting claims */
        void apply(Connection c,de.jadventure.world.inventory.InventoryOrder order,UUID receipt,long now) throws SQLException {
            if (sold.isEmpty() && back.isEmpty()) return;
            var current=new Buyback(c,order.hero(),order.item(),now);
            if (!current.active.equals(active)) throw new IllegalArgumentException("Rückkauf veraltet.");
            for (var entry:sold) current.sold.add(entry.soldUnder(receipt));
            current.back.addAll(back);
            current.commit(c);
        }
    }

    /** Freeze pending changes for the personal commit.
     * @return immutable personal settlement plan */
    Plan plan() { return new Plan(active,sold,back); }

    /** @return how many old claims are displaced */
    int overflow() { return Math.max(0,active.size()-back.size()+sold.size()-50); }

    /** @param c same transaction as the committed inventory
     * @throws SQLException on missing or conflicting rows */
    void commit(Connection c) throws SQLException {
        if (sold.size()>50) throw new IllegalArgumentException("Zu viele neue Rückkäufe");
        int lost=overflow();
        try (var delete=c.prepareStatement("DELETE FROM game_world.buyback WHERE piece=? AND hero_id=?");
             var restore=c.prepareStatement("UPDATE game_world.binding SET edition=?,patch=?,revision=? WHERE id=?");
             var save=c.prepareStatement("INSERT INTO game_world.buyback VALUES(?,?,?,?,?)")) {
            for (var entry:active) {
                var id=UUID.fromString(entry.piece.id());
                if (back.contains(entry)) {
                    restore(restore,entry.piece(),entry.binding());
                    for (var attachment:entry.attachments()) restore(restore,attachment.piece(),attachment.binding());
                } else if (lost>0) lost--;
                else continue;
                delete.setObject(1,id);
                delete.setObject(2,hero);
                if (delete.executeUpdate()!=1) throw new SQLException("Anspruch fehlt");
            }
            for (var item:sold) {
                save.setObject(1,UUID.fromString(item.piece.id()));
                save.setObject(2,hero);
                save.setString(3,shop);
                save.setLong(4,item.until);
                save.setString(5,CatalogStore.encode(item));
                save.executeUpdate();
            }
        }
    }

    private static void restore(java.sql.PreparedStatement restore,ItemInstance piece,CatalogStore.Binding binding)
            throws SQLException {
        restore.setLong(1,binding.edition());
        restore.setString(2,CatalogStore.encode(binding.patch()));
        restore.setLong(3,Math.incrementExact(binding.revision()));
        restore.setObject(4,UUID.fromString(piece.id()));
        if (restore.executeUpdate()!=1) throw new SQLException("Rückgabe fehlt");
    }

}
