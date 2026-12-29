package de.jadventure.world.inventory;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;

/** Voluntary item loss and private storage. Every proposal has one location per UUID. */
public final class Custody {
    /** UTC protection duration in milliseconds. */
    public static final long PROTECTION=30_000;
    /** Total UTC lifetime from voluntary placement. */
    public static final long LIFETIME=900_000;
    /** Initial personal storage slots. */
    public static final int PLACES=80;

    /** @param level stable deployment level
     * @param previous character with temporary priority
     * @param release public access instant
     * @param expires exclusive pickup deadline */
    public record Floor(String level,UUID previous,long release,long expires) {
        /** Validate even on reload. */
        public Floor {
            if (level.isBlank() || previous==null || release<0 || expires<=release)
                throw new IllegalArgumentException("Bodenfrist");
        }
    }

    /** @param locked personal protection
     * @param quest mandatory quest protection
     * @param trading reserved by a trade
     * @param floor voluntary placement, null elsewhere */
    public record Guard(boolean locked,boolean quest,boolean trading,Floor floor) {
        /** No reserved item can be dropped. */
        public Guard {
            if (floor!=null && (locked || quest || trading)) throw new IllegalArgumentException("Geschützte Ablage");
        }
    }

    /** Confirmation strength. */
    public enum Consent {
        /** No confirmation. */
        NONE,
        /** Ordinary confirmation. */
        CONFIRMED,
        /** Confirmation for valuable goods. */
        VALUABLE
    }

    /** Pure proposals. */
    private Custody() {}

    /** @param item any piece
     * @return voluntary ground metadata, if present */
    public static Floor floor(ItemInstance item) { return item.guard()==null ? null : item.guard().floor; }

    /** @param item inspected piece
     * @return true for personal storage */
    public static boolean stored(ItemInstance item) { return "bank".equals(item.place()); }

    /** @param item inspected piece
     * @return true if loss, trade or disposal is blocked */
    public static boolean protectedItem(ItemInstance item) {
        return item.guard()!=null && (item.guard().locked || item.guard().quest || item.guard().trading);
    }

    /** @param item subject
     * @param owner would-be recipient
     * @param now UTC milliseconds
     * @return whether the floor lease permits pickup */
    public static boolean available(ItemInstance item,String owner,long now) {
        var floor=floor(item);
        return floor==null || now<floor.expires && (now>=floor.release || floor.previous.toString().equals(owner));
    }

    /** @param stock source
     * @param hero verified owner
     * @param id carried key
     * @return eligible movable piece */
    private static ItemInstance require(ItemStock stock,UUID hero,String id) {
        var item=stock.pieces().get(id);
        if (item==null || !hero.toString().equals(item.owner()) || item.equipped() || Craft.inserted(item)
                || item.guard()!=null && item.guard().trading)
            throw new IllegalArgumentException("Stück nicht verfügbar");
        return item;
    }

    /** @param item piece under consideration
     * @return required level of warning */
    public static Consent warning(ItemInstance item) {
        return item.craft()==null ? Consent.CONFIRMED : Consent.VALUABLE;
    }

    /** @param stock current placement
     * @param hero verified owner
     * @param id owned piece
     * @param consent explicit acceptance
     * @return verified removable piece */
    private static ItemInstance confirmed(ItemStock stock,UUID hero,String id,Consent consent) {
        var item=require(stock,hero,id);
        requireLoss(item,consent);
        return item;
    }

    /** Check whether a trade owns the reservation.
     * @param item piece under consideration
     * @return whether its identity and place are reserved for a trade */
    public static boolean trading(ItemInstance item) {
        return item.guard()!=null && item.guard().trading;
    }

    /** Protect an item before an irreversible loss.
     * @param item owned piece that would be lost
     * @param consent explicit acknowledgement of the loss
     * @throws IllegalArgumentException for protected items or insufficient confirmation */
    static void requireLoss(ItemInstance item,Consent consent) {
        if (stored(item) || protectedItem(item) || consent==null || consent.ordinal()<warning(item).ordinal())
            throw new IllegalArgumentException("Geschützt oder Bestätigung fehlt");
    }

    /** @param stock current placement
     * @param hero verified owner
     * @param id owned piece
     * @param consent explicit acceptance
     * @return stock after permanent removal */
    public static ItemStock destroy(ItemStock stock,UUID hero,String id,Consent consent) {
        confirmed(stock,hero,id,consent);
        var next=new HashMap<>(stock.pieces());
        next.remove(id);
        return new ItemStock(stock.spawns(),next,stock.vacant());
    }

    /** @param stock current placement
     * @param hero verified owner
     * @param id owned piece
     * @param consent explicit acceptance
     * @param level stable level
     * @param point authoritative reachable position
     * @param now UTC milliseconds
     * @return durable placement unrelated to any spawn */
    public static ItemStock drop(ItemStock stock,UUID hero,String id,Consent consent,String level,Point point,long now) {
        var item=confirmed(stock,hero,id,consent);
        if (item.craft()!=null && item.craft().binding().key()!=null)
            throw new IllegalArgumentException("Gebundenes Stück");
        var floor=new Floor(level,hero,Math.addExact(now,PROTECTION),Math.addExact(now,LIFETIME));
        var ground=new ItemInstance(id,item.typeId(),point,null,null,false,item.lot(),null,item.craft(),
                new Guard(false,false,false,floor));
        var items=new HashMap<>(stock.pieces());
        items.put(id,ground);
        return new ItemStock(stock.spawns(),items,stock.vacant());
    }

    /** @param stock current placement
     * @param hero verified owner
     * @param id item UUID
     * @param deposit true to store
     * @param contact server-checked local access
     * @param combat whether actor is in combat
     * @param capacity available personal places from zero to {@link #PLACES}
     * @param limits result carrying limits
     * @return proposed inventory and storage */
    public static ItemStock bank(ItemStock stock,UUID hero,String id,boolean deposit,boolean contact,boolean combat,
                                 int capacity,Packing.Limits limits) {
        var item=require(stock,hero,id);
        if (!contact || combat || stored(item)==deposit || capacity<0 || capacity>PLACES)
            throw new IllegalArgumentException("Lager nicht verfügbar");
        if (deposit && stock.pieces().values().stream().filter(i->item.owner().equals(i.owner()) && stored(i)).count()>=capacity)
            throw new IllegalArgumentException("Lager voll");
        var items=new HashMap<>(stock.pieces());
        items.put(id,item.placed(false,deposit ? "bank" : null));
        var result=new ItemStock(stock.spawns(),items,stock.vacant());
        Packing.verify(stock,result,item.owner(),limits);
        return result;
    }

    /** @param items loaded entries
     * @return earliest real-time deadline or sentinel */
    public static long earliest(Map<String,ItemInstance> items) {
        long next=Long.MAX_VALUE;
        for (var item:items.values()) if (floor(item)!=null) next=Math.min(next,floor(item).expires);
        return next;
    }
}
