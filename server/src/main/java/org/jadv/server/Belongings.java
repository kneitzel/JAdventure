package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Craft;
import de.jadventure.world.Custody;
import de.jadventure.world.Gear;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.ItemStock;
import de.jadventure.world.Packing;
import de.jadventure.world.Party;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.UUID;
import org.jadv.protocol.Game;
import org.jadv.protocol.InventoryResult;
import org.jadv.protocol.ItemOrder;

import static org.jadv.protocol.Wizard.*;

/** Explicit private projection. Never transmit a stored item, effect source or arbitrary property. */
final class Belongings {
    /** Stateless. */
    private Belongings() {}

    /** Project only direct commands and canonical private belongings orders.
     * Keep the original carried pieces separate from the current view.
     * @param receipt committed receipt looked up for the active character
     * @return private result or null for an unrelated or noncanonical management order
     * @throws IllegalArgumentException if the recorded inventory contradicts its action */
    static InventoryResult result(Party.Receipt receipt) {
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
    private static boolean matches(Party.Receipt receipt,String[] parts) {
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
    static Struct respond(Party world,Possessions repo,UUID hero,Struct request,boolean combat) {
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
            var order=new Party.Order(hero,key,"manage",
                    String.join("/",action,id,target,""+amount,consent.name()),Long.parseLong(text(request,"version")));
            message=world.manage(order,action,id,target,amount,consent,combat);
        }
        var stock=world.inventoryState(hero);
        var owner=hero.toString();
        var capacity=repo.capacity(hero);
        var limits=capacity.limits(stock);
        boolean bank=world.canSpeak(hero) && !combat;
        var items=new ArrayList<Struct>();
        var sources=new ArrayList<String>();
        sources.add("Grundwert "+capacity.strength());
        boolean ring=false;
        for (var item:stock.pieces().values().stream().filter(i->owner.equals(i.owner()))
                .sorted(Comparator.comparing(ItemInstance::id)).toList()) {
            if (Craft.inserted(item) || Custody.stored(item) && !bank) continue;
            int power=item.craft()==null ? 0
                    : item.craft().strength(capacity.utc(),capacity.play(),capacity.instance());
            if (item.equipped() && power!=0) sources.add(item.craft().name()+" "+String.format("%+d",power));
            if (item.craft()==null && item.typeId().equals("ring") && !item.equipped() && !Custody.stored(item)) ring=true;
            items.add(row(stock,item,power));
        }
        if (ring) sources.add("Ring im Gepäck +1");
        long grams=Packing.grams(stock,owner);
        return data("items",items,"sets","","saved","","version",""+repo.revision(hero),"message",message,
                "burden",burden(limits.load(grams)),"load",Packing.occupied(stock,owner)+" / "+limits.slots()+" Plätze · "+grams
                        +" / "+limits.capacity()+" g","strength","Kraft "+limits.strength(),
                "sources",String.join("\n",sources),"effects",String.join("\n",repo.visible(hero)),
                "bank",bank?"Lager zugänglich":"Lager beim Dorfschmied");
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
     * @return display fields only */
    private static Struct row(ItemStock stock,ItemInstance item,int power) {
        var craft=item.craft();
        var grade=item.grade();
        String place=Custody.stored(item)?"Lager":item.equipped()?"Angelegt":"Inventar";
        if (Gear.inside(item)) place="Tasche "+(Gear.BAGS.indexOf(stock.pieces().get(item.place()).place())+1);
        String detail=Custody.protectedItem(item)?"Geschützt":"";
        if (craft!=null) {
            detail+=" · Leistung "+craft.rating()+" · Kraft "+String.format("%+d",power)
                    +(craft.binding().key()==null?" · Ungebunden":" · Gebunden")
                    +(craft.maximum()==0?"":" · Haltbarkeit "+craft.durability()+"/"+craft.maximum())
                    +(craft.charges()<0?"":" · Ladungen "+craft.charges())
                    +(craft.extraction()==null?"":" · Sockel "+(stock.pieces().values().stream()
                        .anyMatch(i->("gem:"+item.id()).equals(i.place()))?"belegt":"frei"));
        }
        return data("id",item.id(),"type",item.typeId(),"name",craft==null ?
                Game.ACCOUNT_TYPES.get(item.typeId()).name():craft.name(),"grade",grade.display(),"colour",grade.colour(),
                "rank",grade.number()-1,"units",item.units(),"mass",Packing.mass(stock,item),"place",place,
                "bag",item.equipped() && Gear.bag(item.typeId())?"Tasche "+(Gear.BAGS.indexOf(item.place())+1):"",
                "detail",detail,"warning",Custody.warning(item).name(),
                "locked",item.guard()!=null && item.guard().locked());
    }
}
