package org.jadv.server.trade;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemBudget;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.Packing;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.EquipmentComparison;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.port.Transactions;
import org.jadv.server.reward.Rewards;

import static org.jadv.protocol.extension.Wizard.*;

/** One live exchange per character under the session monitor. Only receipts survive a restart. */
public final class Exchange {
    /** @param piece reserved item including its original quantity
     * @param count positive offered quantity */
    record Line(ItemInstance piece,int count) {}
    /** @param coins exact copper
     * @param lines offered transferable goods */
    record Offer(long coins,List<Line> lines) {
        /** Freeze after validation. */
        Offer { lines=List.copyOf(lines); }
        /** @return visible terms without hidden ownership data */
        String description() {
            var result=new StringBuilder(coins+" Kupfer");
            for (var line:lines) result.append(" · ").append(line.count).append(" × ").append(label(line.piece));
            return result.toString();
        }
    }

    /** @param item inspected offer
     * @return public description only */
    public static String label(ItemInstance item) {
        var state=item.craft();
        String name=state==null?org.jadv.protocol.message.Game.ACCOUNT_TYPES.get(item.typeId()).name():state.name();
        String details=state==null?"":" · "+state.durability()+"/"+state.maximum()
                +" · Bindung "+state.binding().trigger()+" · "+state.enhancements().values().stream()
                .map(e->e.definition()+" +"+e.strength()).toList();
        return name+" · "+item.grade().display()+details+" · "+item.id();
    }

    /** Both participants see one revision. */
    static final class Deal {
        /** Receipt identity. */
        final UUID key=UUID.randomUUID();
        /** Inviter and invitee. */
        final List<UUID> actors;
        /** Current terms. */
        final Map<UUID,Offer> offers=new HashMap<>();
        /** Valid signatures. */
        final java.util.Set<UUID> signed=new java.util.HashSet<>();
        /** Exclusive expiry. */
        long until;
        /** Visible revision. */
        int revision=1;
        /** @param a initiator
         * @param b invited participant
         * @param now real milliseconds */
        Deal(UUID a,UUID b,long now) {
            actors=List.of(a,b);
            for (var id:actors) offers.put(id,new Offer(0,List.of()));
            until=now+60000;
        }
    }

    /** Index to the same shared object. */
    private final Map<UUID,Deal> active=new HashMap<>();
    /** Transactions service. */
    private final Transactions db;
    /** Possession policy and reservations. */
    private final Possessions repo;

    /** @param db server
     * @param repo ledger */
    public Exchange(Transactions db,Possessions repo) { this.db=db; this.repo=repo; }

    /**
     * Check both parties before admitting another transaction.
     * @param hero prospective buyer
     * @return true during a live offer
     */
    public boolean active(UUID hero) { return active.containsKey(hero); }

    /** @param hero leaving visitor */
    public void cancel(UUID hero) {
        var deal=active.get(hero);
        if (deal==null) return;
        for (var id:deal.actors) {
            active.remove(id);
            reserve(deal.offers.get(id),false);
        }
    }

    /** @param offer checked terms
     * @param on reserve or release */
    private void reserve(Offer offer,boolean on) {
        var items=offer.lines.stream().map(line->line.piece.id()).toList();
        if (on) repo.getEvents().reserve(items);
        else repo.getEvents().release(items);
    }

    /** @param now server time
     * @param allowed mutual eligibility */
    public void sweep(long now,BiPredicate<UUID,UUID> allowed) {
        for (var deal:List.copyOf(active.values())) if (now>=deal.until || !allowed.test(deal.actors.getFirst(),deal.actors.getLast()))
            cancel(deal.actors.getFirst());
    }

    /** @param c transaction
     * @param hero visitor
     * @param previous same side of this deal before revision
     * @param input desired changes
     * @return complete terms
     * @throws SQLException on read failure */
    private Offer proposal(Connection c,UUID hero,Offer previous,Struct input) throws SQLException {
        var goods=new Merchandise(ItemLedger.load(c).stock(),hero,CatalogStore.current(c));
        long coins=Long.parseLong(text(input,"copper"));
        if (coins<0 || coins>Rewards.money(c,hero,0)) throw new IllegalArgumentException("Guthaben");
        var chosen=new ArrayList<Line>();
        var ids=new java.util.HashSet<String>();
        for (var row:rows(input,"pieces")) {
            String id=text(row,"id");
            int count=index(row,"count");
            var item=goods.getPieces().get(id);
            if (!ids.add(id) || ids.size()>12 || !goods.transferable(item) || !available(id,previous) || count<1 || count>item.units())
                throw new IllegalArgumentException("Ware nicht verfügbar");
            chosen.add(new Line(item,count));
        }
        return new Offer(coins,chosen);
    }

    /** @param hero requester
     * @param other authorised invitation recipient
     * @param input operation
     * @param now real milliseconds
     * @param names verified labels
     * @return private terms or the requester's exact exchange receipt
     * @throws IllegalArgumentException for malformed, stale or inadmissible actions
     * @throws IllegalStateException when the ledger cannot confirm the action
     */
    Struct respond(UUID hero,UUID other,Struct input,long now,Function<UUID,String> names) {
        return respond(hero,other,input,now,names,null,null);
    }

    /** Include a comparison against the requesting side's current equipment. */
    public Struct respond(UUID hero,UUID other,Struct input,long now,Function<UUID,String> names,Gear.Wearer wearer,ItemBudget budget) {
        String mode=text(input,"mode");
        var deal=active.get(hero);
        if (deal!=null && now>=deal.until) { cancel(hero); deal=null; }
        try {
            if (mode.equals("receipt")) {
                String raw=text(input,"key");
                if (!org.jadv.protocol.message.ItemOrder.canonical(raw)) throw new IllegalArgumentException("Ungültiger Tauschbeleg");
                var key=UUID.fromString(raw);
                int version=input.containsFields("revision")?index(input,"revision"):0;
                if (deal!=null && deal.key.equals(key)) {
                    String result=version!=0 && deal.revision!=version?"revised"
                            :deal.signed.contains(hero)?"pending":"unsigned";
                    return status(key,version,result,"Tausch noch offen");
                }
                return result(hero,key,version);
            }
            if (mode.equals("invite")) {
                if (deal!=null || other==null || hero.equals(other) || active.containsKey(other))
                    throw new IllegalArgumentException("Tausch nicht möglich");
                deal=new Deal(hero,other,now);
                active.put(hero,deal);
                active.put(other,deal);
            } else if (!mode.equals("view")) {
                if (deal==null) return result(hero,UUID.fromString(text(input,"key")),index(input,"revision"));
                if (!deal.key.toString().equals(text(input,"key")) || deal.revision!=index(input,"revision"))
                    throw new IllegalArgumentException("Vorschlag veraltet");
                switch (mode) {
                    case "cancel" -> { cancel(hero); return result(hero,deal.key,deal.revision); }
                    case "edit" -> {
                        var previous=deal.offers.get(hero);
                        var next=db.transaction(c->proposal(c,hero,previous,input));
                        reserve(deal.offers.put(hero,next),false);
                        reserve(next,true);
                        deal.revision=Math.incrementExact(deal.revision);
                        deal.signed.clear();
                    }
                    case "sign" -> {
                        if (deal.offers.values().stream().allMatch(o->o.coins==0 && o.lines.isEmpty()))
                            throw new IllegalArgumentException("Leerer Tausch");
                        deal.signed.add(hero);
                        if (deal.signed.size()==2) {
                            var approved=deal;
                            cancel(hero);
                            try { db.transaction(c->{ settle(c,approved,now); return null; }); }
                            finally { repo.invalidate(); }
                            return result(hero,approved.key,approved.revision);
                        }
                    }
                    default -> throw new IllegalArgumentException("Tauschaktion");
                }
                deal.until=now+60000;
            }
            if (deal==null) return receipt(hero);
            var view=new Merchandise(repo.reconcile(null),hero,0);
            var previous=deal.offers.get(hero);
            var possessions=wearer==null?List.<ItemInstance>of():EquipmentComparison.owned(view.getBefore(),hero);
            var items=view.getPieces().values().stream().filter(view::transferable)
                    .filter(p->available(p.id(),previous))
                    .map(p->EquipmentComparison.display(data("id",p.id(),"grade",p.grade().number(),"label",label(p)+" × "+p.units()),
                            wearer,p,null,possessions,budget)).toList();
            var lines=deal.actors.stream().map(id->names.apply(id)).toList();
            String description="Revision "+deal.revision;
            var terms=new ArrayList<Struct>();
            for (int i=0;i<2;i++) {
                var id=deal.actors.get(i);
                var offer=deal.offers.get(id);
                String heading=lines.get(i)+(deal.signed.contains(id)?" ✓ ":" · ");
                description+="\n"+heading+offer.description();
                terms.add(data("label",heading+offer.coins()+" Kupfer"));
                for (var line:offer.lines())
                    terms.add(EquipmentComparison.display(data("label",line.count()+" × "+label(line.piece()),"grade",line.piece().grade().number()),
                            wearer,line.piece(),null,possessions,budget));
            }
            String peer=lines.get(hero.equals(deal.actors.getFirst())?1:0);
            return data("key",deal.key.toString(),"revision",deal.revision,"message",description,"items",items,
                    "peer",peer,"signed",deal.signed.contains(hero),"terms",terms);
        } catch (SQLException failure) { throw new IllegalStateException("Tausch nicht bestätigt",failure); }
    }

    /** @param hero recipient
     * @return last personal receipt, even on reconnect
     * @throws SQLException on read failure */
    private Struct receipt(UUID hero) throws SQLException {
        return db.transaction(c->{
            try (var read=c.prepareStatement("""
                    SELECT result FROM game_world.item_receipt WHERE hero_id=? AND request_id LIKE 'swap-%'
                    ORDER BY revision DESC FETCH FIRST 1 ROW ONLY
                    """)) {
                read.setObject(1,hero);
                try (var row=read.executeQuery()) {
                    String status="Kein offener Tausch";
                    if (row.next()) {
                        var r=CatalogStore.decode(row.getString(1),InventoryReceipt.class);
                        if (r.order().action().equals("manage") && exchangeReceipt(r)) status="Letzter abgeschlossener Tausch · "+r.message();
                    }
                    return data("key","","revision",0,"message",status,"items",List.of());
                }
            }
        });
    }

    /** @param c single transaction
     * @param deal final agreement
     * @param now receipt time
     * @throws SQLException on write failure */
    private void settle(Connection c,Deal deal,long now) throws SQLException {
        var old=ItemLedger.load(c);
        var next=old.stock();
        var incoming=new ArrayList<ItemInstance>();
        var request="swap-"+deal.key;
        for (var id:deal.actors) {
            var inventory=new Merchandise(next,id,CatalogStore.current(c));
            var offer=deal.offers.get(id);
            if (ItemActions.find(c,id,request)!=null) throw new IllegalArgumentException("Schon gebucht");
            Rewards.money(c,id,-offer.coins);
            for (var line:offer.lines) {
                String key=line.piece.id();
                if (!line.piece.equals(inventory.getPieces().get(key))) throw new IllegalArgumentException("Ware geändert");
                incoming.add(inventory.remove(key,line.count));
            }
            next=inventory.result();
        }
        String summary="Tausch gebucht · "+deal.key;
        for (var id:deal.actors) {
            var peer=deal.actors.get(id.equals(deal.actors.getFirst())?1:0);
            var source=deal.offers.get(peer);
            var inventory=new Merchandise(next,id,CatalogStore.current(c));
            for (var part:incoming) if (part.owner().equals(peer.toString())) {
                var craft=part.craft();
                if (craft!=null && craft.binding().trigger()==de.jadventure.world.inventory.Craft.Trigger.ACQUIRE) {
                    try (var owner=c.prepareStatement("SELECT owner_id FROM game_world.hero WHERE id=?")) {
                        owner.setObject(1,id);
                        try (var row=owner.executeQuery()) {
                            if (!row.next()) throw new SQLException("Empfänger fehlt");
                            craft=craft.bind(de.jadventure.world.inventory.Craft.Trigger.ACQUIRE,id,row.getObject(1,UUID.class));
                        }
                    }
                }
                inventory.add(new ItemInstance(part.id(),part.typeId(),null,null,id.toString(),false,part.lot(),null,craft,part.guard()));
            }
            Rewards.money(c,id,source.coins);
            next=inventory.result();
            Packing.verify(old.stock(),next,id.toString(),repo.limits(next,id.toString()));
        }
        for (var id:deal.actors) {
            var peer=deal.actors.get(id.equals(deal.actors.getFirst())?1:0);
            String message=summary+" · Gegeben "+deal.offers.get(id).description()+" · Erhalten "+deal.offers.get(peer).description();
            ItemActions.apply(c,old,next,new InventoryOrder(id,request,"manage","exchange/"+deal.revision,-1),now,message,
                    repo.getEvents(),repo.limits(next,id.toString()));
            old=old.advance(next);
        }
    }

    /** @param item piece in the visitor's inventory
     * @param previous current side of the agreement
     * @return unreserved or already owned by this exact offer */
    private boolean available(String item,Offer previous) {
        return !repo.getEvents().reserved(item) || previous.lines.stream().anyMatch(line->line.piece.id().equals(item));
    }

    /** @param hero verified participant
     * @param key exact requested agreement
     * @param expected exact checked revision, or zero for a legacy query
     * @return its result without conflating a cancellation with earlier history
     * @throws SQLException on unavailable storage */
    private Struct result(UUID hero,UUID key,int expected) throws SQLException {
        return db.transaction(c->{
            var match=ItemActions.find(c,hero,"swap-"+key);
            if (match==null || !exchangeReceipt(match))
                return status(key,expected,"absent","Tausch nicht gebucht");
            String item=match.order().item();
            int version=item.equals("exchange")?0:Integer.parseInt(item.substring("exchange/".length()));
            if (expected!=0 && version!=expected)
                return status(key,expected,"revised","Andere Tauschrevision bereits gebucht");
            return status(key,version,"paid",match.message());
        });
    }

    /** Recognise both previously persisted exchanges and new revision-bound ones.
     * @param receipt original personal ledger result
     * @return whether the receipt represents an exchange
     */
    private static boolean exchangeReceipt(InventoryReceipt receipt) {
        return "manage".equals(receipt.order().action()) && receipt.order().item().matches("exchange(?:/[1-9][0-9]*)?");
    }

    /** Form a private answer to the original exchange review.
     * @param key exact original proposal
     * @param revision checked proposal version or zero in a legacy query
     * @param state confirmed outcome or a still open approval
     * @param message display feedback
     * @return receipt with no live offer rows
     */
    private static Struct status(UUID key,int revision,String state,String message) {
        return data("key","","revision",0,"message",message,"items",List.of(),
                "receipt",key.toString(),"receiptRevision",revision,"result",state);
    }
}
