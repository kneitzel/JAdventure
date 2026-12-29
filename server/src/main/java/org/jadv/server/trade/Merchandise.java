package org.jadv.server.trade;

import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Inventory proposal detached from the authoritative ledger until final verification. */
public final class Merchandise {
    /** Current owner. */
    @lombok.Getter
    private final UUID owner;
    /** Original stock. */
    @lombok.Getter
    private final ItemStock before;
    /** Proposed contents. */
    @lombok.Getter
    private final Map<String,ItemInstance> pieces;
    /** Active edition for new material. */
    @lombok.Getter
    private final long edition;

    /** @param before prior ledger
     * @param owner verified owner
     * @param edition current catalogue */
    public Merchandise(ItemStock before,UUID owner,long edition) {
        this.owner=owner;
        this.before=before;
        this.edition=edition;
        pieces=new LinkedHashMap<>(before.pieces());
    }

    /** @return proposed final state */
    public ItemStock result() { return new ItemStock(before.spawns(),pieces,before.vacant()); }

    /** @param item candidate
     * @return ordinary transferable carried item without embedded children */
    public boolean transferable(ItemInstance item) {
        return movable(item) && !Craft.inserted(item)
                && pieces.values().stream().noneMatch(p->item.id().equals(p.place()) || ("gem:"+item.id()).equals(p.place()));
    }

    private boolean movable(ItemInstance item) {
        return item!=null && owner.toString().equals(item.owner()) && !item.equipped()
                && !Custody.stored(item) && !Custody.protectedItem(item)
                && (item.lot()==null || !item.lot().properties().equals("start"))
                && (item.craft()==null || item.craft().binding().key()==null);
    }

    /** @param item personal equipment @return a valued socket stone eligible for the same authored market sale */
    ItemInstance saleAttachment(ItemInstance item) {
        if (!movable(item) || Craft.inserted(item) || item.craft()==null || item.craft().extraction()==null
                || item.craft().origin()==null || item.craft().origin().points().getOrDefault("socket",BigDecimal.ZERO).signum()<=0)
            return null;
        var stock=pieces.values();
        if (stock.stream().anyMatch(part->item.id().equals(part.place()))) return null;
        var stones=stock.stream().filter(part->("gem:"+item.id()).equals(part.place())).toList();
        if (stones.size()!=1) return null;
        var stone=stones.getFirst();
        return movable(stone) && stone.typeId().equals("ring") && stone.craft()!=null && stone.craft().origin()!=null
                && stone.craft().origin().totalBudget().signum()>0?stone:null;
    }

    /** @param key exact parent @param amount complete count @param stone exact current socket attachment
     * @return detached parent of the authored market bundle */
    ItemInstance removeWithSocket(String key,int amount,ItemInstance stone) {
        var item=pieces.get(key);
        if (amount!=1 || !stone.equals(saleAttachment(item))) throw new IllegalArgumentException("Sockelware gesperrt.");
        pieces.remove(stone.id());
        return remove(key,amount);
    }

    /** @param item personal equipment @return whether a removable socket stone still prevents sale */
    boolean removableStone(ItemInstance item) {
        return item!=null && owner.toString().equals(item.owner()) && !item.equipped() && !Custody.stored(item)
                && item.craft()!=null && (item.craft().extraction()==Craft.Extraction.FREE
                || item.craft().extraction()==Craft.Extraction.SMITH)
                && pieces.values().stream().anyMatch(part->("gem:"+item.id()).equals(part.place()));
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
    public ItemInstance remove(String key,int amount) {
        var item=pieces.get(key);
        if (!transferable(item)) throw new IllegalArgumentException("Ware gesperrt");
        var part=slice(item,amount==item.units()?key:UUID.randomUUID().toString(),amount);
        if (amount==item.units()) pieces.remove(key);
        else pieces.put(key,slice(item,key,item.units()-amount).placed(false,item.place()));
        return part;
    }

    /** @param type material type
     * @param amount total units consumed */
    public void consume(String type,int amount) { consume(type,amount,0); }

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
    public void add(ItemInstance piece) {
        if (pieces.putIfAbsent(piece.id(),piece)!=null) throw new IllegalArgumentException("Doppeltes Exemplar");
    }

    /** @param type catalogue type
     * @param amount one lot
     * @param traits release marker */
    public void give(String type,int amount,String traits) {
        add(new ItemInstance(UUID.randomUUID().toString(),type,null,null,owner.toString(),false,
                type.equals("sword")?null:new Packing.Lot(edition,amount,traits)));
    }

    /** @param piece inventory piece
     * @return ordinary material, including early victory ore issued without a lot tag */
    public static boolean material(ItemInstance piece) {
        return piece.lot()!=null && (piece.lot().properties().equals("standard")
                || piece.typeId().equals("ore") && piece.lot().properties().isEmpty());
    }
}
