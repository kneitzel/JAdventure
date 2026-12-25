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

import static org.jadv.protocol.Wizard.*;

/** Explicit private projection. Never transmit a stored item, effect source or arbitrary property. */
final class Belongings {
    /** Stateless. */
    private Belongings() {}

    /** @param world loaded simulation
     * @param repo storage and clocks
     * @param hero authenticated actor
     * @param request read or conditional action
     * @param combat current status from simulation
     * @return current owner view, including after a replay */
    static Struct respond(Party world,Possessions repo,UUID hero,Struct request,boolean combat) {
        String action=text(request,"action");
        if (action.equals("effects")) return data("effects",String.join("\n",repo.visible(hero)));
        String message="";
        if (!action.equals("read")) {
            String id=UUID.fromString(text(request,"id")).toString();
            String target=text(request,"target");
            if (!target.isEmpty()) target=UUID.fromString(target).toString();
            int amount=index(request,"units");
            var consent=Custody.Consent.valueOf(text(request,"consent"));
            var order=new Party.Order(hero,UUID.fromString(text(request,"request")).toString(),"manage",
                    String.join("/",action,id,target,""+amount,consent.name()),Long.parseLong(text(request,"version")));
            message=world.manage(order,action,id,target,amount,consent,combat);
        }
        var stock=world.inventoryState(hero);
        var owner=hero.toString();
        var limits=repo.limits(stock,owner);
        boolean bank=world.canSpeak(hero) && !combat;
        var items=new ArrayList<Struct>();
        var sources=new ArrayList<String>();
        sources.add("Grundwert "+repo.strengths.getOrDefault(hero,10));
        boolean ring=false;
        for (var item:stock.pieces().values().stream().filter(i->owner.equals(i.owner()))
                .sorted(Comparator.comparing(ItemInstance::id)).toList()) {
            if (Craft.inserted(item) || Custody.stored(item) && !bank) continue;
            int power=repo.strength(hero,item);
            if (item.equipped() && power!=0) sources.add(item.craft().name()+" "+String.format("%+d",power));
            if (item.craft()==null && item.typeId().equals("ring") && !item.equipped() && !Custody.stored(item)) ring=true;
            items.add(row(stock,item,power));
        }
        if (ring) sources.add("Ring im Gepäck +1");
        return data("items",items,"version",""+repo.revision(hero),"message",message,
                "load",Packing.occupied(stock,owner)+" / "+limits.slots()+" Plätze · "+Packing.grams(stock,owner)
                        +" / "+limits.capacity()+" g","strength","Kraft "+limits.strength(),
                "sources",String.join("\n",sources),"effects",String.join("\n",repo.visible(hero)),
                "bank",bank?"Lager zugänglich":"Lager beim Dorfschmied");
    }

    /** @param stock source of bag position
     * @param item only a verified personal piece
     * @param power approved effective modifier
     * @return display fields only */
    private static Struct row(ItemStock stock,ItemInstance item,int power) {
        var craft=item.craft();
        var grade=craft==null ? Craft.Quality.COMMON : craft.quality();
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
                Game.ACCOUNT_TYPES.get(item.typeId()).name():craft.name(),"grade",grade.label,"colour",grade.colour,
                "rank",grade.ordinal(),"units",item.units(),"mass",Packing.mass(stock,item),"place",place,
                "bag",item.equipped() && Gear.bag(item.typeId())?"Tasche "+(Gear.BAGS.indexOf(item.place())+1):"",
                "detail",detail,"warning",Custody.warning(item).name());
    }
}
