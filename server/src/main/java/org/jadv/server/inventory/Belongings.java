package org.jadv.server.inventory;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.ItemUpgrades;
import de.jadventure.world.inventory.ItemValues;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.simulation.facade.Party;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.InventoryResult;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.message.ItemOrder;
import org.jadv.server.character.Academy;

import static org.jadv.protocol.extension.Wizard.*;

/** Explicit private projection. Never transmit a stored item, effect source or arbitrary property. */
public final class Belongings {
    /** Display order for approved personal equipment effects. */
    private static final List<Map.Entry<String,String>> VALUES=List.of(
            Map.entry("strength","Kraft"),Map.entry("dexterity","Geschicklichkeit"),
            Map.entry("constitution","Konstitution"),Map.entry("intellect","Intelligenz"),
            Map.entry("wisdom","Weisheit"),Map.entry("charisma","Charisma"),
            Map.entry("damagePerSecond","Schaden pro Sekunde"),Map.entry("armor","Rüstung"),
            Map.entry("health","Leben"),Map.entry("regeneration","Regeneration"),
            Map.entry("criticalChance","Kritische Trefferchance"),Map.entry("blockChance","Blockchance"),
            Map.entry("cooldownReduction","Abklingzeitverkürzung"),Map.entry("ability","Fähigkeitswert"));

    /** Stateless. */
    private Belongings() {}

    /** Project only direct commands and canonical private belongings orders.
     * Keep the original carried pieces separate from the current view.
     * @param receipt committed receipt looked up for the active character
     * @return private result or null for an unrelated or noncanonical management order
     * @throws IllegalArgumentException if the recorded inventory contradicts its action */
    public static InventoryResult result(InventoryReceipt receipt) {
        var order=receipt.order();
        String action=order.action();
        String id=order.item();
        if ("manage".equals(action)) {
            if (order.expected()<0 || order.expected()!=receipt.revision()-1
                    || !ItemOrder.canonical(order.request())) return null;
            var parts=id.split("/",-1);
            action=parts[0];
            if (parts.length==2 && action.equals("gearApply") && Academy.LESSONS.containsKey(parts[1])) {
                id=order.request();
            } else {
                if (!matches(receipt,parts)) return null;
                id=parts[1];
            }
        }
        return new InventoryResult(order.request(),action,id,receipt.revision(),receipt.at(),
                receipt.message(),receipt.owned(),receipt.amounts());
    }

    /** Reject unused parameters and ambiguous legacy orders, including locks on stored items.
     * @param receipt committed owner-only result
     * @param parts verb, source, destination, amount and consent from the durable intent
     * @return whether the receipt describes a canonical order and its destination */
    private static boolean matches(InventoryReceipt receipt,String[] parts) {
        if (parts.length!=5) return false;
        String action=parts[0],id=parts[1],target=parts[2];
        if (!ItemOrder.canonical(id) || id.equals(target)) return false;
        int units;
        try { units=Integer.parseInt(parts[3]); }
        catch (NumberFormatException malformed) { return false; }
        if (!Integer.toString(units).equals(parts[3]) || !ItemOrder.accepts(action,parts[4],target,units)) return false;
        return switch (action) {
            case "lock" -> receipt.owned().containsKey(id);
            case "move" -> receipt.owned().containsKey(id)
                    && (target.isEmpty() || Boolean.TRUE.equals(receipt.owned().get(target)));
            case "merge" -> receipt.amounts().getOrDefault(target,0)>units;
            case "split" -> receipt.amounts().entrySet().stream().anyMatch(entry->
                    !entry.getKey().equals(id) && entry.getValue()==units
                            && Boolean.FALSE.equals(receipt.owned().get(entry.getKey())));
            default -> true;
        };
    }

    /** Project one authoritative inventory and a single sample for every contribution.
     * @param world loaded simulation
     * @param repo storage and clocks
     * @param hero authenticated actor
     * @param request read or conditional action
     * @param combat current status from simulation
     * @return current owner view, including after a replay
     * @throws IllegalArgumentException on a malformed or rejected order
     * @throws IllegalStateException if the ledger is unavailable */
    public static Struct respond(Party world,Possessions repo,UUID hero,Struct request,boolean combat) {
        String action=text(request,"action");
        if (action.equals("effects")) return data("effects",String.join("\n",repo.visible(hero)));
        String message="";
        if (!action.equals("read")) {
            String id=text(request,"id");
            String key=text(request,"request");
            String target=text(request,"target");
            if (!ItemOrder.canonical(id) || !ItemOrder.canonical(key)) throw new IllegalArgumentException("Ungültiger Auftrag");
            int amount=index(request,"units");
            var consent=Custody.Consent.valueOf(text(request,"consent"));
            var order=new InventoryOrder(hero,key,"manage",
                    String.join("/",action,id,target,""+amount,consent.name()),Long.parseLong(text(request,"version")));
            message=world.manage(order,action,id,target,amount,consent,combat);
        }
        var stock=world.inventoryState(hero);
        var owner=hero.toString();
        var capacity=repo.capacity(hero);
        var limits=capacity.limits(stock);
        boolean bank=world.bankAccess(hero) && !combat;
        var items=new ArrayList<Struct>();
        var sources=new ArrayList<String>();
        sources.add("Grundwert "+capacity.strength());
        boolean ring=false;
        var possessions=EquipmentComparison.owned(stock,hero);
        var wearer=world.wearer(hero);
        var budget=world.comparisonBudget();
        for (var item:possessions.stream().sorted(Comparator.comparing(ItemInstance::id)).toList()) {
            if (Craft.inserted(item) || Custody.stored(item) && !bank) continue;
            int power=item.craft()==null ? 0
                    : item.craft().strength(capacity.utc(),capacity.play(),capacity.instance());
            if (item.equipped() && power!=0) sources.add(item.craft().name()+" "+String.format("%+d",power));
            if (item.craft()==null && item.typeId().equals("ring") && !item.equipped() && !Custody.stored(item)) ring=true;
            items.add(EquipmentComparison.display(row(stock,item,power,world,hero),wearer,item,
                    EquipmentComparison.gem(possessions,item),possessions,budget));
        }
        if (ring) sources.add("Ring im Gepäck +1");
        long grams=Packing.grams(stock,owner);
        return data("items",items,"sets","","saved","","version",""+repo.revision(hero),"message",message,
                "burden",burden(limits.load(grams)),"load",Packing.occupied(stock,owner)+" / "+limits.slots()+" Plätze · "+grams
                        +" / "+limits.capacity()+" g","strength","Kraft "+limits.strength(),
                "sources",String.join("\n",sources),"effects",String.join("\n",repo.visible(hero)),
                "bank",bank?"Lager zugänglich":budget!=null?"Lager beim Vorratswart":"Lager beim Dorfschmied");
    }

    /** Translate the same weight category that determines walking and sprint speed.
     * @param load authoritative movement limit
     * @return approved private label */
    static String burden(Packing.Load load) {
        return switch (load) {
            case NORMAL -> "Normale Last";
            case SLOW -> "Verlangsamt";
            case HEAVY -> "Sprint gesperrt";
            case IMMOBILE -> "Bewegung blockiert";
        };
    }

    /** Format one visible row without raw properties.
     * @param stock source of bag position
     * @param item only a verified personal piece
     * @param power approved effective modifier
     * @param world current active equipment and wearer rules
     * @param hero verified owner
     * @return display fields only */
    private static Struct row(ItemStock stock,ItemInstance item,int power,Party world,UUID hero) {
        var craft=item.craft();
        var grade=item.grade();
        String place=Custody.stored(item)?"Lager":item.equipped()?"Angelegt":"Inventar";
        if (Gear.inside(item)) place="Tasche "+(Gear.BAGS.indexOf(stock.pieces().get(item.place()).place())+1);
        String detail=Custody.protectedItem(item)?"Geschützt":"";
        if (craft!=null) {
            if (craft.itemLevel()!=null) {
                var gem=world.socketGem(hero,item);
                int current=ItemUpgrades.totalLevel(craft,gem);
                detail+=" · Itemlevel "+current;
                var price=world.equipmentBasePrice(hero,item);
                if (price.isPresent()) detail+=" · Grundpreis "+price.get().stripTrailingZeros().toPlainString()+" Kupfer";
                var extra=craft.additional();
                if (extra!=null) {
                    var wearer=world.wearer(hero);
                    detail+=" · "+extra.label();
                    if (!extra.activeFor(wearer.level(),wearer.primary()))
                        detail+=" ruht · Nutzbar "+ItemUpgrades.usableLevel(craft,gem,wearer.level(),wearer.primary());
                }
            }
            detail+=" · Leistung "+craft.rating()+" · Kraft "+String.format("%+d",power)
                    +(craft.binding().key()==null?" · Ungebunden":" · Gebunden")
                    +(craft.maximum()==0?"":" · Haltbarkeit "+craft.durability()+"/"+craft.maximum())
                    +(craft.charges()<0?"":" · Ladungen "+craft.charges())
                    +(craft.extraction()==null?"":" · Sockel "+(stock.pieces().values().stream()
                        .anyMatch(i->("gem:"+item.id()).equals(i.place()))?"belegt":"frei"));
        }
        if (item.equipped() && craft!=null && craft.origin()!=null) {
            ItemValues values=world.equipmentValues(hero,item);
            var display=new StringBuilder(detail);
            for (var entry:VALUES) {
                var amount=values.value(entry.getKey());
                if (amount.signum()>0) display.append(" · ").append(entry.getValue()).append(" +")
                        .append(amount.stripTrailingZeros().toPlainString());
            }
            detail=display.toString();
        }
        return data("id",item.id(),"type",item.typeId(),"name",craft==null ?
                Game.ACCOUNT_TYPES.get(item.typeId()).name():craft.name(),"grade",grade.display(),"colour",grade.colour(),
                "rank",grade.number()-1,"units",item.units(),"mass",Packing.mass(stock,item),"place",place,
                "bag",item.equipped() && Gear.bag(item.typeId())?"Tasche "+(Gear.BAGS.indexOf(item.place())+1):"",
                "detail",detail,"warning",Custody.warning(item).name(),
                "locked",item.guard()!=null && item.guard().locked());
    }
}
