package de.jadventure.world.inventory;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Pure account inventory transitions. A rejected proposal never changes either owner. */
public final class Packing {
    /** First playable rules, including the initial effective strength. */
    public static final Limits DEFAULT = new Limits(40,10);
    /** @param type released definition
     * @return account stacking and weight policy */
    private static org.jadv.protocol.message.Game.AccountItem rule(String type) {
        return org.jadv.protocol.message.Game.ACCOUNT_ITEMS.get(type);
    }

    /** @param type released catalogue type
     * @return whether separate units can form a material lot */
    public static boolean stackable(String type) {
        return stackLimit(type)>1;
    }

    /** @param type released catalogue type @return maximum units in one lot, or zero for an unknown type */
    public static int stackLimit(String type) {
        var policy=rule(type);
        return policy==null || Gear.bag(type) || "ring".equals(type)?0:policy.max();
    }

    /** Static rules only. */
    private Packing() {}


    /** @param slots ordinary places
     * @param strength effective strength after modifiers */
    public record Limits(int slots, int strength) {
        /** Validate before multiplying. */
        public Limits {
            if (slots<0 || slots>ItemStock.MAX_OWNED || strength<0) throw new IllegalArgumentException("Tragkraft");
        }
        /** @return carrying capacity in grams */
        public long capacity() { return 10000L+2000L*strength; }

        /** @param grams total mass including equipment
         * @return mobility at this weight */
        public Load load(long grams) {
            if (grams<0) throw new IllegalArgumentException("Gewicht");
            long normal=capacity();
            if (grams>normal*3/2) return Load.IMMOBILE;
            if (grams>normal*5/4) return Load.HEAVY;
            return grams>normal ? Load.SLOW : Load.NORMAL;
        }
    }

    /** Exact thresholds are inclusive on the lighter side. */
    public enum Load {
        /** Full speed. */ NORMAL,
        /** Moderate penalty. */ SLOW,
        /** Walk only. */ HEAVY,
        /** Cannot walk. */ IMMOBILE;

        /** @param sprint requested gait
         * @return speed in metres per second */
        public double speed(boolean sprint) {
            return switch (this) {
                case NORMAL -> sprint ? 5 : 2.5;
                case SLOW -> sprint ? 4 : 2;
                case HEAVY -> 1;
                case IMMOBILE -> 0;
            };
        }
    }

    /** @param edition immutable catalog release
     * @param units quantity in this entry
     * @param properties validated, canonical per-lot characteristics */
    public record Lot(long edition, int units, String properties) {
        /** No unversioned or empty material. */
        public Lot {
            if (edition<1 || units<1 || properties==null || properties.length()>1024)
                throw new IllegalArgumentException("Stapel");
        }
    }

    /** @param type registered item type
     * @param lot optional material quantity
     * @param equipped requested equipment state */
    static void validate(String type, Lot lot, boolean equipped) {
        var rule=rule(type);
        if (rule==null || (rule.max()==1 ? lot!=null : lot==null || lot.units()>rule.max() || equipped && !type.equals("arrow")))
            throw new IllegalArgumentException("Ungültige Menge");
    }

    /** @param stock source snapshot
     * @param owner checked character
     * @return total grams */
    public static long grams(ItemStock stock, String owner) {
        return stock==null?0:stock.loadout(owner).grams();
    }

    /** @param stock container state
     * @param item inspected piece
     * @return effective grams of this stack */
    public static long mass(ItemStock stock,ItemInstance item) {
        return effectiveMass(stock.pieces(),item);
    }

    /** Apply the container discount to the stack as a whole.
     * @param pieces validated container state
     * @param item inspected piece
     * @return effective grams of this stack */
    static long effectiveMass(Map<String,ItemInstance> pieces,ItemInstance item) {
        long weight=rule(item.typeId()).grams();
        long total=Math.multiplyExact(weight,item.units());
        return Gear.inside(item) && pieces.get(item.place()).typeId().equals("pack") ? (total+3)/4 : total;
    }

    /** @param stock current stock
     * @param owner visitor
     * @return occupied backpack slots */
    public static long occupied(ItemStock stock, String owner) {
        return stock.loadout(owner).slots();
    }

    /** @param before prior snapshot
     * @param after whole proposal
     * @param owner character
     * @param limits effective limits after the transition */
    public static void verify(ItemStock before, ItemStock after, String owner, Limits limits) {
        if (occupied(after,owner)>Math.max(limits.slots,occupied(before,owner)))
            throw new IllegalArgumentException("Inventar voll");
        long weight=grams(after,owner);
        if (limits.load(weight)==Load.IMMOBILE && weight>grams(before,owner))
            throw new IllegalArgumentException("Zu schwer");
    }

    /** @param a existing target
     * @param b incoming piece
     * @return true only for the same material, version and individual properties */
    private static boolean matches(ItemInstance a, ItemInstance b) {
        return !Custody.trading(a) && !Custody.trading(b)
                && !Custody.stored(a) && !Custody.stored(b) && java.util.Objects.equals(a.guard(),b.guard())
                && a.lot()!=null && b.lot()!=null && a.typeId().equals(b.typeId())
                && a.lot().edition()==b.lot().edition() && a.lot().properties().equals(b.lot().properties());
    }

    /** @param entries proposed stock without the incoming piece
     * @param incoming detached entry, already assigned to recipient */
    static void fill(Map<String,ItemInstance> entries, ItemInstance incoming) {
        int left=incoming.units();
        if (incoming.lot()!=null) {
            var targets=entries.values().stream().filter(i -> incoming.owner().equals(i.owner()) && matches(i,incoming))
                    .sorted(Comparator.comparing(ItemInstance::id)).toList();
            for (var target:targets) {
                int add=Math.min(left,rule(target.typeId()).max()-target.units());
                entries.put(target.id(),target.portion(target.id(),target.owner(),target.units()+add));
                left-=add;
                if (left==0) return;
            }

        }
        if (entries.putIfAbsent(incoming.id(),incoming.lot()==null ? incoming : incoming.portion(incoming.id(),incoming.owner(),left))!=null) throw new IllegalArgumentException("Doppelte ID");
    }

    /** @param stock previous stock
     * @param id verified source
     * @param owner authenticated owner
     * @param recipient destination owner, identical for manual split
     * @param units quantity to move
     * @param limits recipient capacity
     * @return complete proposal ready for one commit
     * @throws IllegalArgumentException on protected items, invalid quantities or insufficient capacity */
    public static ItemStock transfer(ItemStock stock, String id, String owner, String recipient, int units, Limits limits) {
        var item=stock.pieces().get(id);
        if (item==null || !owner.equals(item.owner()) || item.equipped() || Craft.inserted(item) || Custody.stored(item)
                || Custody.protectedItem(item) || !owner.equals(recipient)
                && item.craft()!=null && item.craft().binding().key()!=null || units<1 || units>item.units()
                || recipient==null || recipient.isBlank() || (owner.equals(recipient) && units==item.units()))
            throw new IllegalArgumentException("Ungültige Übergabe");
        var entries=new HashMap<>(stock.pieces());
        entries.remove(id);
        var moving=item.held(recipient,false);
        if (units<item.units()) {
            entries.put(id,item.portion(id,owner,item.units()-units));
            moving=item.portion(UUID.randomUUID().toString(),recipient,units);
        }
        if (owner.equals(recipient)) {
            if (entries.putIfAbsent(moving.id(),moving)!=null) throw new IllegalArgumentException("Doppelte ID");
        } else fill(entries,moving);
        var next=new ItemStock(stock.spawns(),entries,stock.vacant());
        verify(stock,next,recipient,limits);
        return next;
    }

    /** @param stock original inventory
     * @param owner authenticated character
     * @param from source entry
     * @param to merge target
     * @param units requested quantity
     * @return proposal retaining the destination UUID */
    public static ItemStock merge(ItemStock stock, String owner, String from, String to, int units) {
        return merge(stock,owner,from,to,units,DEFAULT);
    }

    /** @param stock original holdings
     * @param owner checked character
     * @param from source stack
     * @param to destination stack
     * @param units quantity
     * @param limits effective capacity
     * @return validated holdings after changing both stacks
     * @throws IllegalArgumentException on an equipped source, protection, incompatible stacks or insufficient capacity */
    public static ItemStock merge(ItemStock stock, String owner, String from, String to, int units,Limits limits) {
        var a=stock.pieces().get(from);
        var b=stock.pieces().get(to);
        if (a==null || b==null || a==b || !owner.equals(a.owner()) || !owner.equals(b.owner())
                || a.equipped() || Custody.protectedItem(a) || Custody.protectedItem(b)
                || !matches(a,b) || units<1 || units>a.units() || units>rule(b.typeId()).max()-b.units())
            throw new IllegalArgumentException("Unpassende Stapel");
        var entries=new HashMap<>(stock.pieces());
        entries.put(to,b.portion(to,owner,b.units()+units));
        if (units==a.units()) entries.remove(from);
        else entries.put(from,a.portion(from,owner,a.units()-units));
        var result=new ItemStock(stock.spawns(),entries,stock.vacant());
        verify(stock,result,owner,limits);
        return result;
    }
}
