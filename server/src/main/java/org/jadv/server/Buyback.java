package org.jadv.server;

import de.jadventure.world.ItemInstance;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Personal escrow. A standard unit credited to shared stock never enters escrow. */
final class Buyback {
    /** Excludes a second owner by original piece UUID. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.buyback (
              piece UUID PRIMARY KEY, hero_id UUID NOT NULL REFERENCES game_world.hero(id) ON DELETE CASCADE,
              shop VARCHAR(80) NOT NULL, until_ms BIGINT NOT NULL, content TEXT NOT NULL)
            ""","CREATE INDEX IF NOT EXISTS repurchase ON game_world.buyback(hero_id,shop,until_ms)");

    /** @param piece detached individual
     * @param binding exact property edition
     * @param copper original payment
     * @param materials original additional material payment
     * @param until exclusive expiry */
    record Entry(ItemInstance piece,CatalogStore.Binding binding,long copper,List<ItemInstance> materials,long until) {
        /** No negative or ambiguous consideration. */
        Entry {
            materials=List.copyOf(materials);
            if (copper<0 || !binding.template().equals(piece.typeId())
                    || materials.stream().anyMatch(a->a.lot()==null || !a.lot().properties().equals("standard")))
                throw new IllegalArgumentException("Unzulässige Gegenleistung");
        }
    }

    /** Active rows ordered by expiry. */
    final List<Entry> active=new ArrayList<>();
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
    Buyback(Connection c,UUID hero,String shop,long now) throws SQLException {
        this.hero=hero;
        this.shop=shop;
        this.now=now;
        try (var expire=c.prepareStatement("DELETE FROM game_world.buyback WHERE until_ms<=?");
             var read=c.prepareStatement("""
                     SELECT piece,content,until_ms FROM game_world.buyback WHERE hero_id=? AND shop=?
                     ORDER BY until_ms,piece
                     """)) {
            expire.setLong(1,now);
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

    /** @param goods proposed possessions
     * @param id original UUID
     * @param count complete position count */
    void returnTo(Merchandise goods,String id,int count) {
        var entry=active.stream().filter(e->e.piece.id().equals(id)).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Rückkauf nicht verfügbar"));
        if (count!=1 || !hero.equals(goods.owner) || back.contains(entry))
            throw new IllegalArgumentException("Rückkauf nur vollständig");
        for (var material:entry.materials) goods.consume(material.typeId(),material.units(),material.lot().edition());
        back.add(entry);
    }

    /** @param piece detached surrendered part
     * @param binding original immutable assignment
     * @param price amount per unit
     * @param supplies before purchase
     * @param changes pending counters
     * @param material additional consideration
     * @param edition current released version
     * @return explicit split notice */
    String allocate(ItemInstance piece,CatalogStore.Binding binding,long price,Map<String,Market.Supply> supplies,
                    Map<String,Market.Supply> changes,List<ItemInstance> material,long edition) {
        var offer=Market.OFFERS.stream().filter(o->o.type().equals(piece.typeId()) && o.maximum()>0 && !o.personal())
                .findFirst().orElse(null);
        int shared=0;
        if (offer!=null && piece.craft()==null && piece.guard()==null && binding.edition()==edition
                && binding.patch().equals(Catalog.Patch.EMPTY)
                && (piece.lot()==null || piece.lot().properties().equals("standard"))) {
            var supply=supplies.get(piece.typeId());
            shared=Math.min(piece.units(),offer.maximum()-supply.units());
            if (shared>0) {
                if (!material.isEmpty() && shared<piece.units()) throw new IllegalArgumentException("Getrennte Angebote nötig");
                supplies.put(piece.typeId(),new Market.Supply(supply.units()+shared,supply.time()));
                changes.put(Market.pool(offer,hero),supplies.get(piece.typeId()));
            }
        }
        int personal=piece.units()-shared;
        if (personal>0) sold.add(new Entry(Merchandise.slice(piece,piece.id(),personal),binding,Prices.total(price,personal),
                material,Math.addExact(now,3600000)));
        return " · Bestand "+shared+" für "+Math.multiplyExact(price,shared)
                +" · Rückkauf "+personal+" für "+Math.multiplyExact(price,personal)+" (60 min)";
    }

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
                    restore.setLong(1,entry.binding.edition());
                    restore.setString(2,CatalogStore.encode(entry.binding.patch()));
                    restore.setLong(3,Math.incrementExact(entry.binding.revision()));
                    restore.setObject(4,id);
                    if (restore.executeUpdate()!=1) throw new SQLException("Rückgabe fehlt");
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
}
