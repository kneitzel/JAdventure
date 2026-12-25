package org.jadv.server;

import de.jadventure.world.Craft;
import de.jadventure.world.Custody;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.ItemStock;
import de.jadventure.world.Packing;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Inventory proposal detached from the authoritative ledger until final verification. */
final class Merchandise {
    /** Current owner. */
    final UUID owner;
    /** Original stock. */
    final ItemStock before;
    /** Proposed contents. */
    final Map<String,ItemInstance> pieces;
    /** Active edition for new material. */
    final long edition;

    /** @param before prior ledger
     * @param owner verified owner
     * @param edition current catalogue */
    Merchandise(ItemStock before,UUID owner,long edition) {
        this.owner=owner;
        this.before=before;
        this.edition=edition;
        pieces=new LinkedHashMap<>(before.pieces());
    }

    /** @return proposed final state */
    ItemStock result() { return new ItemStock(before.spawns(),pieces,before.vacant()); }

    /** @param item candidate
     * @return ordinary transferable carried item without embedded children */
    boolean transferable(ItemInstance item) {
        return item!=null && owner.toString().equals(item.owner()) && !item.equipped()
                && !Custody.stored(item) && !Custody.protectedItem(item) && !Craft.inserted(item)
                && (item.lot()==null || !item.lot().properties().equals("start"))
                && (item.craft()==null || item.craft().binding().key()==null)
                && pieces.values().stream().noneMatch(p->item.id().equals(p.place()) || ("gem:"+item.id()).equals(p.place()));
    }

    /** @param item exact stack
     * @param id resulting identity
     * @param quantity positive amount
     * @return detached individual or lot */
    static ItemInstance slice(ItemInstance item,String id,int quantity) {
        if (quantity<1 || quantity>item.units()) throw new IllegalArgumentException("Menge");
        return new ItemInstance(id,item.typeId(),null,null,item.owner(),false,
                item.lot()==null?null:new Packing.Lot(item.lot().edition(),quantity,item.lot().properties()),null,item.craft(),item.guard());
    }

    /** @param key exact piece
     * @param amount amount surrendered
     * @return removed portion */
    ItemInstance remove(String key,int amount) {
        var item=pieces.get(key);
        if (!transferable(item)) throw new IllegalArgumentException("Ware gesperrt");
        var part=slice(item,amount==item.units()?key:UUID.randomUUID().toString(),amount);
        if (amount==item.units()) pieces.remove(key);
        else pieces.put(key,slice(item,key,item.units()-amount).placed(false,item.place()));
        return part;
    }

    /** @param type material type
     * @param amount total units consumed */
    void consume(String type,int amount) { consume(type,amount,0); }

    /** @param type expected type
     * @param amount required units
     * @param version exact edition or zero for any edition */
    void consume(String type,int amount,long version) {
        for (String id:new java.util.TreeSet<>(pieces.keySet())) {
            var item=pieces.get(id);
            if (!type.equals(item.typeId()) || !transferable(item) || !material(item)
                    || version!=0 && item.lot().edition()!=version) continue;
            int n=Math.min(amount,item.units());
            remove(id,n);
            amount-=n;
            if (amount==0) return;
        }
        throw new IllegalArgumentException("Material fehlt");
    }

    /** @param piece detached grant */
    void add(ItemInstance piece) {
        if (pieces.putIfAbsent(piece.id(),piece)!=null) throw new IllegalArgumentException("Doppeltes Exemplar");
    }

    /** @param type catalogue type
     * @param amount one lot
     * @param traits release marker */
    void give(String type,int amount,String traits) {
        add(new ItemInstance(UUID.randomUUID().toString(),type,null,null,owner.toString(),false,
                type.equals("sword")?null:new Packing.Lot(edition,amount,traits)));
    }

    /** @param piece inventory piece
     * @return ordinary material, including early victory ore issued without a lot tag */
    static boolean material(ItemInstance piece) {
        return piece.lot()!=null && (piece.lot().properties().equals("standard")
                || piece.typeId().equals("ore") && piece.lot().properties().isEmpty());
    }
}
