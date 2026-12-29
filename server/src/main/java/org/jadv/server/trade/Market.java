package org.jadv.server.trade;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.Packing;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.server.port.Transactions.Measured;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.Releases;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.social.Factions;
import org.jadv.server.social.Justice;
import org.jadv.server.content.projection.AuthoredMarket;
import org.jadv.server.inventory.EquipmentComparison;
import org.jadv.server.inventory.ItemActions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.reward.Rewards;
import org.jadv.server.simulation.GameEvents;
import org.jadv.server.simulation.InstanceDirectory;
import org.jadv.server.trade.business.Prices;
import org.jadv.server.trade.business.Smith;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.content.model.Conditions.*;

/** Confirmed, owner-scoped cart. Both counters use the same physical supply. */
public final class Market {
    /** @param c pricing transaction @param hero verified buyer @param now transaction time @return local reputation */
    private static Conditions.Grade relationship(Connection c,UUID hero,long now) throws SQLException {
        return Justice.active(c,hero,now).isEmpty()?Factions.read(c,hero).resolve("dorf",0):Conditions.Grade.HOSTILE_III;
    }

    /** @param type template
     * @param maximum negative for unlimited
     * @param interval milliseconds for one refill or zero
     * @param personal individual quota
     * @param limit maximal units per order
     * @param authored released settlement prototype, absent for legacy pools */
    public record Offer(String type,int maximum,long interval,boolean personal,int limit,AuthoredMarket.ProductOffer authored) {
        public Offer(String type,int maximum,long interval,boolean personal,int limit) { this(type,maximum,interval,personal,limit,null); }
        /** Distinguish permanent counters from quotas and unlimited offers.
         * @return whether the offer requires durable shared allocation */
        boolean shared() { return maximum>0 && !personal; }
    }

    /** Resolve the permanent pool independently of display order.
     * @param type template
     * @return matching durable offer or null for a private or unlimited item */
    public static Offer shared(String type) {
        return OFFERS.stream().filter(o->o.shared() && o.type.equals(type)).findFirst().orElse(null);
    }
    /**
     * Supply scope is independent of the database encoding of the pool name.
     * @param hero personal owner, absent for shared inventory
     * @param type offer key
     */
    record Pool(UUID hero,String type) {
        /** Encode the stable key at the storage boundary.
         * @return existing database key */
        String key() { return (hero==null?"meadow":hero)+"/"+type; }
    }

    /** Deterministic display order. */
    public static final List<Offer> OFFERS=List.of(new Offer("bread",1,0,true,1),new Offer("arrow",5,60000,false,5),
            new Offer("ore",3,0,true,3),new Offer("sword",1,60000,false,1),new Offer("potion",-1,0,false,20),new Offer("mana",-1,0,false,20));
    /** @param units quantity at this boundary
     * @param time last replenishment
     * @param held unconfirmed outgoing units and reserved incoming slots */
    public record Supply(int units,long time,int held) {
        /** Initialise supply without outstanding orders.
         * @param units immediately available quantity
         * @param time last replenishment */
        public Supply(int units,long time) { this(units,time,0); }

        /** Exclude slots already allocated to another cart.
         * @param offer bounded pool
         * @return free capacity after unresolved allocations */
        int space(Offer offer) { return offer.maximum-units-held; }
    }
    /**
     * Both ends of the proposed interaction, independent of the durable shop.
     * @param stay controlling arrival
     * @param counter eligible seller and interruption revision
     * @param authored frozen authored profile and personal view, absent for the old smith
     */
    public record Contact(InstanceDirectory.Stay stay,de.jadventure.world.simulation.GameCharacter.Counter counter,AuthoredMarket.Visit authored) {
        public Contact(InstanceDirectory.Stay stay,de.jadventure.world.simulation.GameCharacter.Counter counter) { this(stay,counter,null); }

        /** @param other newly checked contact @return whether the same uninterrupted seller still serves this visit */
        boolean sameCounter(Contact other) {
            return other!=null && stay.equals(other.stay) && counter.equals(other.counter);
        }
    }

    /** @param key single use preview
     * @param shop specific counter
     * @param npc dialogue incarnation
     * @param contact live parties for an in-world proposal
     * @param grade relationship
     * @param expires exclusive deadline
     * @param revision personal inventory version
     * @param wallet expected wallet revision
     * @param edition current catalogue
     * @param cart exact lines
     * @param summary priced terms
     * @param stock checked personal inventory at quotation */
    public record Preview(UUID key,String shop,UUID npc,Contact contact,Grade grade,long expires,long revision,long wallet,long edition,List<Struct> cart,String summary,ItemLedger.State stock) {}

    /** Authoritative store. */
    final Measured db;
    /** Sender and shared receiver on independent connections. */
    @lombok.Getter
    private final Followups deliveries;
    /** Possession policy. */
    @lombok.Getter
    private final Possessions repo;
    /** Current relationship. */
    final Dialogue dialogue;
    /** One preview per visitor, independent of other players. */
    private final Map<UUID,Preview> pending=new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Resolve only an existing preview, leaving independent receipt replay to the worker.
     * @param hero verified local visitor
     * @param key exact confirmation
     * @return immutable original terms or null if only a receipt can be retrieved
     */
    public Preview offered(UUID hero,UUID key) {
        var offer=pending.get(hero);
        return offer!=null && offer.key.equals(key)?offer:null;
    }

    /** Release the previous visit's quote and private pieces.
     * @param hero departing visitor */
    public void forget(UUID hero) { pending.remove(hero); }

    /** @param db server database
     * @param repo ledger
     * @param dialogue smith */
    public Market(Measured db,Possessions repo,Dialogue dialogue) {
        this.db=db;
        deliveries=new Followups(db);
        this.repo=repo;
        this.dialogue=dialogue;
    }

    /** @param offer released stock
     * @param hero visitor
     * @return shared or personal scope */
    public static Pool pool(Offer offer,UUID hero) { return new Pool(offer.personal?hero:null,offer.type); }

    /** @param c locked ledger
     * @param offer product or gathering rule
     * @param hero visitor, optional for shared supply
     * @param now real milliseconds
     * @return current units without reserving them, -1 for an unlimited offer
     * @throws SQLException on read failure */
    public static Supply supply(Connection c,Offer offer,UUID hero,long now) throws SQLException {
        if (offer.maximum<0) return new Supply(-1,now);
        try (var read=c.prepareStatement("SELECT units,at_ms,held FROM game_world.merchant_stock WHERE pool=?")) {
            read.setString(1,pool(offer,hero).key());
            try (var row=read.executeQuery()) {
                if (!row.next()) return new Supply(offer.maximum,now);
                long then=row.getLong(2);
                long steps=offer.interval==0?0:Math.max(0,now-then)/offer.interval;
                int held=row.getInt(3);
                if (held>offer.maximum-row.getInt(1)) throw new SQLException("Bestand widersprüchlich","JA006");
                return new Supply((int)Math.min(offer.maximum-held,row.getInt(1)+steps),then+steps*offer.interval,held);
            }
        }
    }

    /** @param c locked ledger
     * @param key personal or shared supply
     * @param value final state
     * @throws SQLException on write failure */
    public static void put(Connection c,Pool key,Supply value) throws SQLException {
        try (var remove=c.prepareStatement("DELETE FROM game_world.merchant_stock WHERE pool=?");
             var write=c.prepareStatement("INSERT INTO game_world.merchant_stock(pool,units,at_ms,held) VALUES(?,?,?,?)")) {
            remove.setString(1,key.key());
            remove.executeUpdate();
            write.setString(1,key.key());
            write.setInt(2,value.units);
            write.setLong(3,value.time);
            write.setInt(4,value.held);
            write.executeUpdate();
        }
    }

    /** @param hero verified visitor
     * @param shop server-selected counter
     * @param input menu, preview or confirmation
     * @param now real milliseconds
     * @return private offer or committed receipt
     * @throws IllegalStateException on storage failure */
    public Struct respond(UUID hero,String shop,Struct input,long now) {
        return respond(hero,shop,input,now,null);
    }

    /**
     * Validates live terms after consulting committed receipts.
     * @param hero verified visitor
     * @param shop permanent counter
     * @param input menu, preview or confirmation
     * @param now real milliseconds
     * @param contact current visit and seller or null for independent ledger operations
     * @return individual response
     * @throws IllegalStateException on storage failure
     * @throws IllegalArgumentException on a stale or unauthorized proposal
     */
    Struct respond(UUID hero,String shop,Struct input,long now,Contact contact) {
        try {
            var result=execute(capture(hero,shop,input,now,contact),()->{});
            publish(result);
            return result.response;
        } catch (RuntimeException failure) {
            failed(failure);
            throw failure;
        }
    }

    /**
     * Stable personal and seller inputs for the storage worker.
     * @param hero identified visitor
     * @param shop counter
     * @param input immutable form
     * @param now admission time
     * @param contact admitted visit or null for a lookup
     * @param capacity personal limits
     * @param speaker immutable relationship inputs
     * @param reserved separately reserved pieces
     */
    public record Request(UUID hero,String shop,Struct input,long now,Contact contact,Possessions.Capacity capacity,
                   Dialogue.Speaker speaker,java.util.Set<String> reserved) {}

    /**
     * Freeze authority and limits before submission.
     * @param hero verified visitor
     * @param shop server-selected counter
     * @param input immutable form
     * @param now acceptance instant
     * @param contact original visit or null for a receipt
     * @return immutable request
     * @throws IllegalArgumentException on altered or unauthorised input
     */
    public Request capture(UUID hero,String shop,Struct input,long now,Contact contact) {
        if (contact!=null && !hero.equals(contact.stay.character().value()))
            throw new IllegalArgumentException("Fremder Aufenthalt");
        if (input.containsFields("action") && !"market".equals(text(input,"action")))
            throw new IllegalArgumentException("Handelsauftrag verändert.");
        String mode=text(input,"mode");
        boolean confirm=mode.equals("confirm");
        if (confirm
                && !java.util.Set.of("action","mode","key").containsAll(input.getFieldsMap().keySet()))
            throw new IllegalArgumentException("Handelsauftrag verändert.");
        return new Request(hero,shop,input,now,contact,repo.capacity(hero),contact!=null && contact.authored()!=null?null:dialogue.speaker(hero),
                java.util.Set.copyOf(repo.getEvents().getReserved()));
    }

    /**
     * Detached response for the simulation owner.
     * @param response individual wire response
     * @param projection complete confirmed snapshot, null before initial loading
     * @param fresh confirmed by this execution, excluding receipt replays
     */
    public record Outcome(Struct response,ItemLedger.State projection,boolean fresh) {}

    /**
     * Publish only while the simulation owner excludes conflicting read-modify-write operations.
     * @param result completed payment or lookup
     */
    public void publish(Outcome result) { repo.publish(result.projection); }

    /**
     * Prepare the next view on the worker, after releasing the payment transaction.
     * Only the immediate successor can be merged without another read.
     * @param observed confirmed global revision
     * @param committed personal write, null on replay or failure
     * @return complete snapshot, null before initial loading
     * @throws Unconfirmed if the storage gap cannot yet be closed
     */
    private ItemLedger.State project(long observed,ItemLedger.State committed) {
        var before=repo.snapshot();
        if (before==null || observed<=before.version()) return before;
        if (committed!=null && observed==before.version()+1) {
            var stock=before.stock();
            var pieces=new HashMap<>(stock.pieces());
            pieces.values().removeIf(piece->committed.owner().toString().equals(piece.owner()));
            pieces.putAll(committed.stock().pieces());
            return before.advance(new de.jadventure.world.inventory.ItemStock(stock.spawns(),pieces,stock.vacant()));
        }
        try { return repo.getReads().refresh(db,before); }
        catch (SQLException failure) { throw new Unconfirmed(failure); }
    }

    /**
     * Execute the frozen request without callbacks to live simulations.
     * @param request immutable admission
     * @param authorise fresh account check inside the one-shot confirmation scope
     * @return result for the owner
     * @throws SecurityException on revoked authority
     * @throws IllegalStateException on unresolved or failed storage
     * @throws IllegalArgumentException on a stale or invalid purchase
     */
    public Outcome execute(Request request,Runnable authorise) {
        var hero=request.hero;
        var shop=request.shop;
        var input=request.input;
        UUID confirmation=text(input,"mode").equals("confirm")?UUID.fromString(text(input,"key")):null;
        long started=System.nanoTime();
        var events=new GameEvents();
        events.reserve(request.reserved);
        try {
            authorise.run();
            var result=prepare(request,confirmation);
            if (result.preview!=null) {
                pending.entrySet().removeIf(e->request.now>=e.getValue().expires);
                pending.put(hero,result.preview);
            }
            if (result.payment==null) return new Outcome(result.response,project(result.version,null),false);
            var purchase=result.payment;
            var committed=db.transaction(c->purchase.pay(c,db,events,request.contact));
            if (committed==null) return resolve(hero,shop,confirmation);
            if (purchase.message()!=null) deliveries.attempt(purchase.message());
            return new Outcome(result.response,project(committed.version(),committed),true);
        } catch (Rejected rejection) {
            rejection.projection=project(rejection.observed,null);
            throw rejection;
        } catch (SQLException failure) {
            if (confirmation!=null) {
                Outcome proof;
                try { proof=resolve(hero,shop,confirmation); }
                catch (IllegalStateException unavailable) {
                    unavailable.addSuppressed(failure);
                    throw new Unconfirmed(unavailable);
                }
                if (text(proof.response,"state").equals("paid")) return proof;
                throw new Unpaid(failure,proof.projection);
            }
            throw new IllegalStateException("Handel nicht bestätigt",failure);
        } finally {
            repo.getReads().getMarket().record(System.nanoTime()-started);
            if (confirmation!=null)
                pending.computeIfPresent(hero,(id,p)->p.key.equals(confirmation)?null:p);
        }
    }

    /**
     * Take the two locks in the same order during purchase, replay and readback.
     * @param c active transaction
     * @param db timing owner
     * @param hero authenticated actor
     * @return locked global version
     * @throws SQLException on storage failure
     * @throws IllegalArgumentException for an unavailable actor
     */
    static long lock(Connection c,Measured db,UUID hero) throws SQLException {
        c.setNetworkTimeout(Runnable::run,5000);
        long start=System.nanoTime();
        try { return ItemActions.lock(c,hero); }
        finally { db.recordLock(System.nanoTime()-start); }
    }

    /**
     * Look up only a receipt belonging to this visitor and merchant.
     * @param c locked transaction
     * @param hero authenticated actor
     * @param shop exact counter
     * @param key request ID
     * @return valid matching receipt or null
     * @throws SQLException on read failure
     * @throws IllegalArgumentException for a foreign receipt
     */
    private static InventoryReceipt receipt(Connection c,UUID hero,String shop,UUID key) throws SQLException {
        var prior=ItemActions.find(c,hero,"cart-"+key);
        if (prior!=null && (shop!=null && !prior.order().item().equals(shop) || !prior.order().action().equals("manage")))
            throw new IllegalArgumentException("Fremder Handelsbeleg");
        return prior;
    }

    /** A business rejection can still reveal a newer committed ledger. */
    public static final class Rejected extends IllegalArgumentException {
        /** Serial version for the local exception type. */
        private static final long serialVersionUID=1L;
        /** Last committed version under the guard, before any proposed change. */
        private final long observed;
        /** Confirmed projection prepared before the worker hands the failure back. */
        private transient ItemLedger.State projection;

        /** Preserve the reason for the client and the committed version for the simulation.
         * @param observed locked inventory guard
         * @param reason rejected proposal */
        Rejected(long observed,IllegalArgumentException reason) {
            super(reason.getMessage(),reason);
            this.observed=observed;
        }
    }

    /** Publish the worker's reconciliation without initiating storage under the simulation lock.
     * @param failure outcome of the admitted operation */
    public void failed(RuntimeException failure) {
        if (failure instanceof Rejected rejected) repo.publish(rejected.projection);
        else if (failure instanceof Unpaid unpaid) repo.publish(unpaid.projection);
        else if (failure instanceof IllegalStateException) repo.forgetRevisions();
    }

    /** Failed confirmation with a verified negative receipt and a reconciled projection. */
    private static final class Unpaid extends IllegalStateException {
        /** Serial version for the local exception type. */
        private static final long serialVersionUID=1L;
        /** Confirmed state, including any intervening changes. */
        private final transient ItemLedger.State projection;

        /** Preserve the storage failure for diagnostics and the successful readback for publication.
         * @param cause original storage failure
         * @param projection confirmed state or null before initial loading */
        Unpaid(SQLException cause,ItemLedger.State projection) {
            super("Handel nicht bestätigt",cause);
            this.projection=projection;
        }
    }

    /** The worker still needs to verify a receipt or reconcile the committed stock. */
    public static final class Unconfirmed extends IllegalStateException {
        /** Serial version for the local exception type. */
        private static final long serialVersionUID=1L;
        /**
         * Retain the failed check without leaking payment information.
         * @param cause failed receipt or inventory reconciliation
         */
        Unconfirmed(Throwable cause) { super("Handelsbeleg ausstehend.",cause); }
    }

    /**
     * Inspect after the original transaction has released both of its locks.
     * @param hero buyer
     * @param shop original seller
     * @param key exact request, null for a projection-only retry
     * @return read-only historical outcome
     * @throws IllegalArgumentException on a foreign receipt
     * @throws IllegalStateException when the result cannot be established
     */
    public Outcome resolve(UUID hero,String shop,UUID key) {
        try {
            var check=db.transaction(c->{
                long version=lock(c,db,hero);
                var prior=key==null?null:receipt(c,hero,shop,key);
                return new Decision(prior==null?absent(key):paid(key,prior.message()),null,null,null,version);
            });
            return new Outcome(check.response,project(check.version,null),false);
        } catch (SQLException failure) {
            throw new IllegalStateException("Belegprüfung fehlgeschlagen.",failure);
        }
    }

    /** Report an absent receipt without granting a second allocation.
     * @param key original proposal, null when no proposal could be found
     * @return explicit negative outcome */
    private static Struct absent(UUID key) {
        return data("state","absent","key",key==null?"":key.toString(),"message","Keine Buchung. Angebote erneut laden.");
    }

    /**
     * Describes the next step after inspecting a trade under the stock lock.
     * If an older refill is pending, {@code prepare} delivers it outside the transaction
     * and retries the inspection. Otherwise a menu or receipt needs only a response.
     * A quote carries a preview and a confirmed purchase carries a payment, never both.
     * @param response reply to release after all required commits, null while waiting for a refill
     * @param payment detached personal booking for a confirmed purchase, otherwise null
     * @param waiting earlier committed refill requiring a retry, otherwise null
     * @param preview immutable proposal to publish after commit, otherwise null
     * @param version global guard observed under lock
     */
    private record Decision(Struct response,Purchase payment,Followups.Message waiting,Preview preview,long version) {}

    /** Inspect pending effects under the same lock as the offer and the payment.
     * @param request detached cart
     * @param confirmation accepted key or null
     * @return proposal or validated booking
     * @throws SQLException on unavailable storage
     * @throws IllegalArgumentException on invalid terms
     * @throws IllegalStateException when the receiver cannot catch up or needs reconciliation */
    private Decision prepare(Request request,UUID confirmation) throws SQLException {
        for (int attempt=0;attempt<=16;attempt++) {
            var decision=db.transaction(c->trade(c,request,confirmation));
            if (decision.waiting==null) return decision;
            deliveries.send(decision.waiting);
        }
        throw new IllegalStateException("Bestandsabgleich läuft. Neu laden.");
    }

    /**
     * Reprice a proposal or allocate a validated cart.
     * @param c transaction
     * @param request detached visit and form
     * @param confirmation accepted key or null
     * @return menu, proposal or receipt
     * @throws IllegalStateException on disputed delivery evidence
     * @throws IllegalArgumentException on stale terms or invalid quantities
     * @throws SQLException on storage error
     */
    private Decision trade(Connection c,Request request,UUID confirmation) throws SQLException {
        long version=lock(c,db,request.hero);
        try { return quote(c,request,confirmation,version); }
        catch (IllegalArgumentException reason) { throw new Rejected(version,reason); }
    }

    /** Inspect this visitor's stock and sell only under both locks.
     * @param c locked transaction
     * @param request detached cart
     * @param confirmation accepted key or null
     * @param version global stock version
     * @return individual response and any required next step
     * @throws SQLException on storage failure
     * @throws IllegalStateException on disputed delivery evidence
     * @throws IllegalArgumentException on rejected terms */
    private Decision quote(Connection c,Request request,UUID confirmation,long version) throws SQLException {
        var hero=request.hero;
        var shop=request.shop;
        var input=request.input;
        var contact=request.contact;
        long now=request.now;
        String op=text(input,"mode");
        UUID key=confirmation!=null?confirmation:op.equals("receipt")?UUID.fromString(text(input,"key")):UUID.randomUUID();
        var prior=receipt(c,hero,shop,key);
        if (prior!=null) return new Decision(paid(key,prior.message()),null,null,null,version);
        if (op.equals("receipt")) return new Decision(absent(key),null,null,null,version);
        var waiting=Followups.next(c);
        if (waiting!=null) return new Decision(null,null,waiting,null,version);
        Followups.requireClear(c);
        var held=pending.get(hero);
        if (op.equals("confirm") && (held==null || !held.key.equals(key) || !held.shop.equals(shop)
                || !(held.contact==null?contact==null:held.contact.sameCounter(contact))))
            throw new IllegalArgumentException("Vorschau fehlt");
        var cart=switch (op) {
            case "menu" -> List.<Struct>of();
            case "preview" -> rows(input,"cart");
            case "confirm" -> held.cart;
            default -> throw new IllegalArgumentException("Warenkorb");
        };
        boolean menu=op.equals("menu");
        if (!menu && cart.isEmpty() || cart.size()>32) throw new IllegalArgumentException("Warenkorbgröße");
        var cached=held!=null && now<held.expires?held.stock:null;
        var old=repo.getReads().read(c,hero,version,cached);
        var authored=contact==null?null:contact.authored();
        var context=authored==null?request.speaker.visitor(c,hero,now):null;
        if (authored==null && !new Smith(Map.of()).permits("talk",context)) throw new IllegalArgumentException("Handel gesperrt");
        var grade=authored==null?context.relationship(Role.SELF,Role.ACTOR):relationship(c,hero,now);
        if ((authored==null?!request.speaker.eligible().contains(grade):grade==Grade.HOSTILE_III)
                || contact!=null && !contact.counter.valid())
            throw new IllegalArgumentException("Handel unterbrochen");
        var npc=authored==null?context.actors().get(Role.SELF):authored.service().incarnation();
        var rev=ItemActions.revision(c,hero);
        var goods=new Merchandise(old.stock(),hero,CatalogStore.current(c));
        var balance=Rewards.money(c,hero,0);
        long wallet=Purchase.revision(c,hero);
        var requested=new java.util.HashSet<String>();
        for (var line:cart) {
            String id=text(line,"id");
            var owned=old.stock().pieces().get(id);
            requested.add(owned==null?id:owned.typeId());
        }
        var list=new ArrayList<Struct>();
        var units=new LinkedHashMap<String,Long>();
        var supplies=new LinkedHashMap<String,Supply>();
        var rules=authored==null?Releases.get(c,-1).scenario().values():Map.<String,String>of();
        var offers=authored==null?OFFERS.stream().map(a->a.type.equals("mana")?new Offer(rules.get("trade.special"),-1,0,false,20):a).toList()
                :authored.merchant().offers().stream().map(product->new Offer(product.id(),-1,0,false,32,product)).toList();
        var possessions=authored==null?List.<de.jadventure.world.inventory.ItemInstance>of():EquipmentComparison.owned(old.stock(),hero);
        for (var offer:offers) {
            var code=offer.type;
            if (!menu && !requested.contains(code)) continue;
            if (authored!=null) {
                var product=offer.authored;
                long amount=product.price(grade.ordinal()>=Grade.FRIENDLY_II.ordinal());
                supplies.put(code,new Supply(-1,now));
                units.put(code,amount);
                if (menu) {
                    var item=product.piece(hero,goods.getEdition());
                    String quantity=product.units()==1?"":product.units()+" × ";
                    list.add(assessed(data("id",code,"grade",item.grade().number(),"label","Kauf · "+quantity+product.name()
                            +" · "+amount+" Kupfer"),authored,item,null,possessions));
                }
                continue;
            }
            boolean special=code.equals(rules.get("trade.special"));
            if (special && context.relationship(Conditions.Role.SELF,Conditions.Role.ACTOR).ordinal()-3<Integer.parseInt(rules.get("faction.dorf"))) continue;
            var supply=supply(c,offer,hero,now);
            supplies.put(code,supply);
            var amount=code.equals("bread")?0L:Prices.unit(code,null,Prices.Side.SELL,context);
            if (special) amount=Math.ceilDiv(Long.parseLong(rules.get("trade.price"))*
                    (new Smith(Map.of()).permits("discount",context)?95:100),100);
            if (!code.equals("bread")) Prices.validate(List.of(Prices.unit(code,null,Prices.Side.BUY,context)),List.of(amount));
            units.put(code,amount);
            if (!menu) continue;
            String name=Game.ACCOUNT_TYPES.get(code).name();
            list.add(data("id",code,"grade",ItemGrade.COMMON.number(),"label","Kauf · "+name+" · "+ItemGrade.COMMON.display()
                    +" · "+amount+" Kupfer"+(code.equals("sword")?" + 1 Erz":"")
                    +" · "+(offer.maximum<0?"unbegrenzt":supply.units+(offer.personal?" persönlich":" gemeinsam"))));
        }
        for (var item:old.stock().pieces().values()) {
            var stone=authored==null?null:goods.saleAttachment(item);
            if (stone==null && !goods.transferable(item)) continue;
            long amount=authored==null?Prices.unit(item.typeId(),item,Prices.Side.BUY,context):authored.merchant().bid(item);
            if (amount<0) continue;
            units.put(item.id(),amount);
            String socket=stone==null?"":" · Achtung: Eingesetzter Edelstein bleibt im Stück.";
            if (menu) list.add(assessed(data("id",item.id(),"grade",item.grade().number(),"label","Verkauf · "+title(item)+" · "+item.grade().display()
                    +" × "+item.units()+" · "+amount+" Kupfer · "+item.id().substring(0,8)+socket),authored,item,stone,possessions));
        }
        if (menu && authored!=null) for (var item:old.stock().pieces().values())
            if (goods.removableStone(item) && goods.saleAttachment(item)==null)
            list.add(data("id",item.id(),"grade",item.grade().number(),"label","Verkauf gesperrt · "+title(item)
                    +" · Entnehmbaren Edelstein zuerst entfernen."));
        var buyback=new Buyback(c,hero,shop,now);
        for (var entry:buyback.getActive()) {
            var item=entry.piece();
            String code="back/"+item.id();
            units.put(code,entry.copper());
            String title=title(item)+" · "+item.id().substring(0,8)+" · "+item.grade().display();
            var stone=entry.attachments().isEmpty()?null:entry.attachments().getFirst().piece();
            if (menu) list.add(assessed(data("id",code,"grade",item.grade().number(),"label","Rückkauf · "+title+" × "+item.units()+" · "+entry.copper()+" Kupfer"
                    +(entry.materials().isEmpty()?"":" + 1 Erz")+(entry.attachments().isEmpty()?"":" · mit eingesetztem Edelstein")
                    +" · bis "+java.time.Instant.ofEpochMilli(entry.until())),authored,item,stone,possessions));
        }
        if (menu) {
            var response=data("state","menu","message",Prices.COIN.format(balance),"offers",list);
            var earliest=buyback.getActive().stream().mapToLong(Buyback.Entry::until).min();
            if (earliest.isPresent()) response=response.toBuilder()
                    .putFields("validFor",com.google.protobuf.Value.newBuilder().setNumberValue(earliest.getAsLong()-now).build())
                    .build();
            return new Decision(response,null,null,null,version);
        }
        var purchases=new LinkedHashMap<Offer,Integer>();
        var quotas=new HashMap<Pool,Supply>();
        var incoming=new HashMap<String,Integer>();
        var lines=new ArrayList<String>();
        long delta=0;
        var materials=new ArrayList<de.jadventure.world.inventory.ItemInstance>();
        var ordered=cart.stream().sorted(java.util.Comparator.comparing(s->supplies.containsKey(text(s,"id")))).toList();
        for (var line:ordered) {
            var id=text(line,"id");
            int count=index(line,"count");
            Long price=units.remove(id);
            if (authored!=null && price==null && goods.removableStone(old.stock().pieces().get(id)))
                throw new IllegalArgumentException("Entnehmbaren Edelstein zuerst entfernen.");
            if (price==null || count<1) throw new IllegalArgumentException("Ware oder Menge ungültig");
            long total=Prices.total(price,count);
            var offer=offers.stream().filter(a->a.type.equals(id)).findFirst().orElse(null);
            if (id.startsWith("back/")) {
                buyback.returnTo(goods,id.substring(5),count);
                delta=Math.subtractExact(delta,total);
                var claim=buyback.back.getLast();
                var item=claim.piece();
                lines.add("Rückkauf "+item.units()+" × "+title(item)+" · "+item.id().substring(0,8)
                        +" · "+item.grade().display()+" für "+total+(claim.materials().isEmpty()?"":" und 1 Erz")
                        +(claim.attachments().isEmpty()?"":" · mit eingesetztem Edelstein"));
            } else if (offer!=null) {
                var supply=supplies.get(id);
                if (count>offer.limit || offer.maximum>=0 && count>supply.units)
                    throw new IllegalArgumentException("Vorrat erschöpft");
                if (offer.personal) quotas.put(pool(offer,hero),new Supply(supply.units-count,supply.time));
                purchases.put(offer,count);
                delta=Math.subtractExact(delta,total);
                if (authored==null) lines.add("Kauf "+count+" × "+Game.ACCOUNT_TYPES.get(id).name()+" · "+ItemGrade.COMMON.display()
                        +" für "+total+(id.equals("sword")?" und 1 Erz":""));
                else {
                    var product=offer.authored;
                    lines.add("Kauf "+Math.multiplyExact(count,product.units())+" × "+product.name()+" für "+total+" Kupfer");
                    if (product.level()>0) {
                        var comparison=de.jadventure.world.inventory.Gear.compare(authored.wearer(),product.piece(hero,goods.getEdition()),
                                null,possessions,authored.merchant().budget());
                        if (!comparison.reason().isEmpty()) lines.add("Achtung: "+comparison.reason());
                    }
                }
            } else {
                var binding=CatalogStore.binding(c,UUID.fromString(id));
                var stone=authored==null?null:goods.saleAttachment(goods.getPieces().get(id));
                var piece=stone==null?goods.remove(id,count):goods.removeWithSocket(id,count,stone);
                var attachments=stone==null?List.<Buyback.Attachment>of():List.of(new Buyback.Attachment(stone,
                        CatalogStore.binding(c,UUID.fromString(stone.id()))));
                var barter=new ArrayList<de.jadventure.world.inventory.ItemInstance>();
                if (shop.equals("barter") && piece.typeId().equals("sword")) {
                    barter.add(new de.jadventure.world.inventory.ItemInstance(UUID.randomUUID().toString(),"ore",null,null,
                            hero.toString(),false,new Packing.Lot(goods.getEdition(),1,"standard")));
                    materials.addAll(barter);
                }
                String split=stone==null?"":" · Achtung: Eingesetzter Edelstein bleibt im Stück.";
                if (authored==null) split=buyback.allocate(piece,binding,price,supplies,incoming,barter,goods.getEdition());
                else buyback.hold(piece,binding,total,authored.merchant().buybackMillis(),attachments);
                delta=Math.addExact(delta,total);
                lines.add("Verkauf "+count+" × "+title(piece)+" · "+id.substring(0,8)
                        +" · "+piece.grade().display()+" für "+total+(barter.isEmpty()?"":" und 1 Erz")+split);
            }
        }
        if (purchases.keySet().stream().anyMatch(a->a.type.equals("sword"))) goods.consume("ore",1);
        purchases.forEach((offer,n)->{
            if (offer.authored==null) goods.give(offer.type,n,offer.type.equals("bread")?"start":"standard");
            else for (int count=0;count<n;count++) goods.add(offer.authored.piece(hero,goods.getEdition()));
        });
        materials.forEach(goods::add);
        for (var entry:buyback.back) {
            goods.add(entry.piece());
            for (var attachment:entry.attachments()) goods.add(attachment.piece());
        }
        if (buyback.overflow()>0) lines.add("Achtung, älteste Rückkäufe entfallen: "+buyback.overflow());
        long after=Math.addExact(balance,delta);
        if (after<0) throw new IllegalArgumentException("Zu wenig Kupfer");
        var next=goods.result();
        var limits=request.capacity.limits(next);
        Packing.verify(old.stock(),next,hero.toString(),limits);
        var summary=String.join(" · ",lines)+" · Saldo "+delta+" Kupfer · "+balance+" → "+after;
        if (op.equals("preview") || now>=held.expires || !npc.equals(held.npc) || grade!=held.grade
                || authored!=null && !authored.equals(held.contact.authored())
                || held.stock.stamp()!=old.stamp() || held.revision!=rev || held.wallet!=wallet || held.edition!=goods.getEdition() || !held.summary.equals(summary)) {
            var nextKey=UUID.randomUUID();
            long expires=buyback.back.stream().mapToLong(Buyback.Entry::until).filter(until->until<now+30000)
                    .min().orElse(now+30000);
            var preview=new Preview(nextKey,shop,npc,contact,grade,expires,rev,wallet,goods.getEdition(),cart,summary,old);
            return new Decision(data("state","preview","message",(op.equals("preview")?"":"Geändert · ")+summary,
                    "key",nextKey.toString(),"replaces",op.equals("confirm")?key.toString():"",
                    "validFor",expires-now),null,null,preview,version);
        }
        var order=new InventoryOrder(hero,"cart-"+key,"manage",shop,rev);
        var reserved=Purchase.reserve(key,old,next,rev,request.reserved);
        var allocation=StockOrder.of(held,hero,purchases,incoming);
        if (contact!=null && !contact.counter.valid()) throw new IllegalArgumentException("Handel unterbrochen");
        var message=allocation.allocate(c,now);
        var payment=new Purchase.Payment(wallet,balance,delta,now,summary);
        var purchase=new Purchase(key,old,next,order,payment,limits,quotas,buyback.plan(),message,reserved);
        return new Decision(paid(key,summary),purchase,null,null,version);
    }

    /** Preserve existing shop fields while projecting the same domain comparison used by all private tools. */
    private static Struct assessed(Struct row,AuthoredMarket.Visit visit,de.jadventure.world.inventory.ItemInstance item,
                                   de.jadventure.world.inventory.ItemInstance gem,
                                   java.util.Collection<de.jadventure.world.inventory.ItemInstance> possessions) {
        if (visit==null) return row;
        var comparison=de.jadventure.world.inventory.Gear.compare(visit.wearer(),item,gem,possessions,visit.merchant().budget());
        var projected=EquipmentComparison.attach(row,comparison,visit.wearer(),item,possessions);
        if (item.craft()==null || item.craft().itemLevel()==null || !comparison.category().equals("EQUIPMENT")) return projected;
        boolean usable=comparison.improvement()!=null;
        var fields=data("itemLevel",item.craft().itemLevel(),"minimumLevel",de.jadventure.world.inventory.Gear.minimumLevel(item),"usable",usable);
        var result=projected.toBuilder().putAllFields(fields.getFieldsMap());
        result.putAllFields((usable?data("improvement",comparison.improvement()):data("reason",comparison.reason())).getFieldsMap());
        return result.build();
    }

    /** @param key original approved proposal
     * @param message exact receipt
     * @return terminal response */
    private Struct paid(UUID key,String message) {
        return data("state","paid","key",key.toString(),"message","Gebucht · "+message);
    }

    /** Resolve the name consistently in offers and durable receipts.
     * @param piece identified own piece
     * @return the confirmed name */
    private static String title(de.jadventure.world.inventory.ItemInstance piece) {
        return piece.craft()==null?Game.ACCOUNT_TYPES.get(piece.typeId()).name():piece.craft().name();
    }
}
