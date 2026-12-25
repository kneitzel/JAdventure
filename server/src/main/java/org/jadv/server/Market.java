package org.jadv.server;

import com.google.protobuf.Struct;
import de.jadventure.world.Packing;
import de.jadventure.world.Party;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.Game;

import static org.jadv.protocol.Wizard.*;
import static org.jadv.server.Conditions.*;

/** Confirmed, owner-scoped cart. Both counters use the same physical supply. */
final class Market {
    /** One stock row per merchant pool or character and offer. */
    static final List<String> SCHEMA=List.of("""
            CREATE TABLE IF NOT EXISTS game_world.merchant_stock (
                pool VARCHAR(120) PRIMARY KEY, units INTEGER NOT NULL CHECK(units>=0), at_ms BIGINT NOT NULL)
            """);
    /** @param type template
     * @param maximum negative for unlimited
     * @param interval milliseconds for one refill or zero
     * @param personal individual quota
     * @param limit maximal units per order */
    record Offer(String type,int maximum,long interval,boolean personal,int limit) {}
    /** Deterministic display order. */
    static final List<Offer> OFFERS=List.of(new Offer("bread",1,0,true,1),new Offer("arrow",5,60000,false,5),
            new Offer("ore",3,0,true,3),new Offer("sword",1,60000,false,1),new Offer("potion",-1,0,false,20),new Offer("mana",-1,0,false,20));
    /** @param units quantity at this boundary
     * @param time last replenishment */
    record Supply(int units,long time) {}
    /** @param key single use preview
     * @param shop specific counter
     * @param npc incarnation
     * @param grade relationship
     * @param expires exclusive deadline
     * @param revision personal inventory version
     * @param edition current catalogue
     * @param cart exact lines
     * @param summary priced terms */
    record Preview(UUID key,String shop,UUID npc,Grade grade,long expires,long revision,long edition,List<Struct> cart,String summary) {}

    /** Authoritative store. */
    final Database db;
    /** Possession policy. */
    final Possessions repo;
    /** Current relationship. */
    final Dialogue dialogue;
    /** One preview per visitor, independent of other players. */
    private final Map<UUID,Preview> pending=new java.util.concurrent.ConcurrentHashMap<>();

    /** @param db server database
     * @param repo ledger
     * @param dialogue smith */
    Market(Database db,Possessions repo,Dialogue dialogue) {
        this.db=db;
        this.repo=repo;
        this.dialogue=dialogue;
    }

    /** @param offer released stock
     * @param hero visitor
     * @return shared or personal scope */
    static String pool(Offer offer,UUID hero) { return (offer.personal?hero:"meadow")+"/"+offer.type; }

    /** @param c locked ledger
     * @param offer finite product
     * @param hero visitor
     * @param now real milliseconds
     * @return current units without reserving them
     * @throws SQLException on read failure */
    static Supply supply(Connection c,Offer offer,UUID hero,long now) throws SQLException {
        try (var read=c.prepareStatement("SELECT units,at_ms FROM game_world.merchant_stock WHERE pool=?")) {
            read.setString(1,pool(offer,hero));
            try (var row=read.executeQuery()) {
                if (!row.next()) return new Supply(offer.maximum,now);
                long then=row.getLong(2);
                long steps=offer.interval==0?0:Math.max(0,now-then)/offer.interval;
                return new Supply((int)Math.min(offer.maximum,row.getInt(1)+steps),then+steps*offer.interval);
            }
        }
    }

    /** @param c locked ledger
     * @param key individual supply
     * @param value final state
     * @throws SQLException on write failure */
    static void put(Connection c,String key,Supply value) throws SQLException {
        try (var remove=c.prepareStatement("DELETE FROM game_world.merchant_stock WHERE pool=?");
             var write=c.prepareStatement("INSERT INTO game_world.merchant_stock VALUES(?,?,?)")) {
            remove.setString(1,key);
            remove.executeUpdate();
            write.setString(1,key);
            write.setInt(2,value.units);
            write.setLong(3,value.time);
            write.executeUpdate();
        }
    }

    /** @param hero verified visitor
     * @param shop server-selected counter
     * @param input menu, preview or confirmation
     * @param now real milliseconds
     * @return private offer or committed receipt
     * @throws IllegalStateException on storage failure */
    Struct respond(UUID hero,String shop,Struct input,long now) {
        try {
            var result=db.transaction(c->trade(c,hero,shop,input,now));
            if (text(input,"mode").equals("confirm") && text(result,"state").equals("paid")) {
                pending.computeIfPresent(hero,(id,p)->p.key.toString().equals(text(input,"key"))?null:p);
                repo.invalidate();
            }
            return result;
        } catch (SQLException failure) {
            repo.invalidate();
            throw new IllegalStateException("Handel nicht bestätigt",failure);
        }
    }

    /** @param c transaction
     * @param hero visitor
     * @param shop counter
     * @param input private choice
     * @param now UTC milliseconds
     * @return menu, proposal or receipt
     * @throws SQLException on storage error */
    private Struct trade(Connection c,UUID hero,String shop,Struct input,long now) throws SQLException {
        var old=ItemLedger.load(c);
        String op=text(input,"mode");
        UUID key=(op.equals("confirm") || op.equals("receipt"))?UUID.fromString(text(input,"key")):UUID.randomUUID();
        var prior=ItemActions.find(c,hero,"cart-"+key);
        if (prior!=null) {
            if (!prior.order().action().equals("manage") || !prior.order().item().equals(shop))
                throw new IllegalArgumentException("Fremder Handelsbeleg");
            return paid(prior.message());
        }
        if (op.equals("receipt")) return data("state","absent","message","Keine Buchung. Angebote erneut laden.");
        var context=dialogue.visitor(c,hero,now);
        if (!new Smith(Map.of()).permits("talk",context)) throw new IllegalArgumentException("Handel gesperrt");
        var grade=context.relationship(Role.SELF,Role.ACTOR);
        var npc=context.actors().get(Role.SELF);
        var rev=ItemActions.revision(c,hero);
        var goods=new Merchandise(old.stock(),hero,CatalogStore.current(c));
        var balance=Rewards.money(c,hero,0);
        var list=new ArrayList<Struct>();
        var units=new LinkedHashMap<String,Long>();
        var supplies=new LinkedHashMap<String,Supply>();
        var rules=Releases.get(c,-1).scenario().values();
        var offers=OFFERS.stream().map(a->a.type.equals("mana")?new Offer(rules.get("trade.special"),-1,0,false,20):a).toList();
        for (var offer:offers) {
            var code=offer.type;
            boolean special=code.equals(rules.get("trade.special"));
            if (special && context.relationship(Conditions.Role.SELF,Conditions.Role.ACTOR).ordinal()-3<Integer.parseInt(rules.get("faction.dorf"))) continue;
            var supply=supply(c,offer,hero,now);
            supplies.put(code,supply);
            var amount=code.equals("bread")?0L:Prices.unit(code,null,Prices.Side.SELL,context);
            if (special) amount=Math.ceilDiv(Long.parseLong(rules.get("trade.price"))*
                    (new Smith(Map.of()).permits("discount",context)?95:100),100);
            if (!code.equals("bread")) Prices.validate(List.of(Prices.unit(code,null,Prices.Side.BUY,context)),List.of(amount));
            units.put(code,amount);
            String name=Game.ACCOUNT_TYPES.get(code).name();
            list.add(data("id",code,"label","Kauf · "+name+" · "+amount+" Kupfer"+(code.equals("sword")?" + 1 Erz":"")
                    +" · "+(offer.maximum<0?"unbegrenzt":supply.units+(offer.personal?" persönlich":" gemeinsam"))));
        }
        for (var item:old.stock().pieces().values()) if (goods.transferable(item)) {
            long amount=Prices.unit(item.typeId(),item,Prices.Side.BUY,context);
            if (amount<0) continue;
            units.put(item.id(),amount);
            list.add(data("id",item.id(),"label","Verkauf · "+title(item)
                    +" × "+item.units()+" · "+amount+" Kupfer · "+item.id().substring(0,8)));
        }
        var buyback=new Buyback(c,hero,shop,now);
        for (var entry:buyback.active) {
            var item=entry.piece();
            String code="back/"+item.id();
            units.put(code,entry.copper());
            String title=title(item)+" · "+item.id().substring(0,8);
            list.add(data("id",code,"label","Rückkauf · "+title+" × "+item.units()+" · "+entry.copper()+" Kupfer"
                    +(entry.materials().isEmpty()?"":" + 1 Erz")+" · bis "+java.time.Instant.ofEpochMilli(entry.until())));
        }
        if (op.equals("menu")) return data("state","menu","message",Prices.COIN.format(balance),"offers",list);
        var held=pending.get(hero);
        if (op.equals("confirm") && (held==null || !held.key.equals(key) || !held.shop.equals(shop)))
            throw new IllegalArgumentException("Vorschau fehlt");
        var cart=switch (op) {
            case "preview" -> rows(input,"cart");
            case "confirm" -> held.cart;
            default -> throw new IllegalArgumentException("Warenkorb");
        };
        if (cart.isEmpty() || cart.size()>32) throw new IllegalArgumentException("Warenkorbgröße");
        var purchases=new LinkedHashMap<Offer,Integer>();
        var changes=new HashMap<String,Supply>();
        var lines=new ArrayList<String>();
        long delta=0;
        var materials=new ArrayList<de.jadventure.world.ItemInstance>();
        var ordered=cart.stream().sorted(java.util.Comparator.comparing(s->supplies.containsKey(text(s,"id")))).toList();
        for (var line:ordered) {
            var id=text(line,"id");
            int count=index(line,"count");
            Long price=units.remove(id);
            if (price==null || count<1) throw new IllegalArgumentException("Ware oder Menge ungültig");
            long total=Prices.total(price,count);
            var offer=offers.stream().filter(a->a.type.equals(id)).findFirst().orElse(null);
            if (id.startsWith("back/")) {
                buyback.returnTo(goods,id.substring(5),count);
                delta=Math.subtractExact(delta,total);
                var claim=buyback.back.getLast();
                var item=claim.piece();
                lines.add("Rückkauf "+item.units()+" × "+title(item)+" · "+item.id().substring(0,8)
                        +" für "+total+(claim.materials().isEmpty()?"":" und 1 Erz"));
            } else if (offer!=null) {
                var supply=supplies.get(id);
                if (count>offer.limit || offer.maximum>=0 && count>supply.units)
                    throw new IllegalArgumentException("Vorrat erschöpft");
                if (offer.maximum>=0) changes.put(pool(offer,hero),new Supply(supply.units-count,supply.units==offer.maximum?now:supply.time));
                purchases.put(offer,count);
                delta=Math.subtractExact(delta,total);
                lines.add("Kauf "+count+" × "+Game.ACCOUNT_TYPES.get(id).name()+" für "+total+(id.equals("sword")?" und 1 Erz":""));
            } else {
                var binding=CatalogStore.binding(c,UUID.fromString(id));
                var piece=goods.remove(id,count);
                var barter=new ArrayList<de.jadventure.world.ItemInstance>();
                if (shop.equals("barter") && piece.typeId().equals("sword")) {
                    barter.add(new de.jadventure.world.ItemInstance(UUID.randomUUID().toString(),"ore",null,null,
                            hero.toString(),false,new Packing.Lot(goods.edition,1,"standard")));
                    materials.addAll(barter);
                }
                var split=buyback.allocate(piece,binding,price,supplies,changes,barter,goods.edition);
                delta=Math.addExact(delta,total);
                lines.add("Verkauf "+count+" × "+title(piece)+" · "+id.substring(0,8)+" für "+total+(barter.isEmpty()?"":" und 1 Erz")+split);
            }
        }
        if (purchases.keySet().stream().anyMatch(a->a.type.equals("sword"))) goods.consume("ore",1);
        purchases.forEach((offer,n)->goods.give(offer.type,n,offer.type.equals("bread")?"start":"standard"));
        materials.forEach(goods::add);
        for (var entry:buyback.back) goods.add(entry.piece());
        if (buyback.overflow()>0) lines.add("Achtung, älteste Rückkäufe entfallen: "+buyback.overflow());
        long after=Math.addExact(balance,delta);
        if (after<0) throw new IllegalArgumentException("Zu wenig Kupfer");
        var next=goods.result();
        var limits=repo.limits(next,hero.toString());
        Packing.verify(old.stock(),next,hero.toString(),limits);
        var summary=String.join(" · ",lines)+" · Saldo "+delta+" Kupfer · "+balance+" → "+after;
        if (op.equals("preview") || now>=held.expires || !npc.equals(held.npc) || grade!=held.grade
                || held.revision!=rev || held.edition!=goods.edition || !held.summary.equals(summary)) {
            var nextKey=UUID.randomUUID();
            pending.entrySet().removeIf(e->now>=e.getValue().expires);
            pending.put(hero,new Preview(nextKey,shop,npc,grade,now+30000,rev,goods.edition,cart,summary));
            return data("state","preview","message",(op.equals("preview")?"":"Geändert · ")+summary,"key",nextKey.toString());
        }
        for (var entry:changes.entrySet()) put(c,entry.getKey(),entry.getValue());
        Rewards.money(c,hero,delta);
        var order=new Party.Order(hero,"cart-"+key,"manage",shop,rev);
        ItemActions.apply(c,old,next,order,now,summary,repo.events,limits);
        buyback.commit(c);
        return paid(summary);
    }

    /** @param message exact receipt
     * @return terminal response */
    private Struct paid(String message) { return data("state","paid","message","Gebucht · "+message); }

    /** Resolve the name consistently in offers and durable receipts.
     * @param piece displayed sale or buyback
     * @return custom name or catalogue name */
    private static String title(de.jadventure.world.ItemInstance piece) {
        return piece.craft()==null?Game.ACCOUNT_TYPES.get(piece.typeId()).name():piece.craft().name();
    }
}
