package de.jadventure.world.inventory;

import de.jadventure.world.simulation.model.CharacterId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Operations on a character's holdings. Locations are derived from the one immutable proposal. */
@lombok.RequiredArgsConstructor
public final class Inventory {
    /**
     * One individual piece independent of the current owner.
     * @param value stable piece identity
     */
    public record ItemId(UUID value) {}

    /**
     * Identity and authority for one committed or reserved holding.
     * @param id unique piece
     * @param location exactly one current placement
     * @param owner controlling character, absent for ground items
     * @param revision expected durable inventory revision
     * @param reservation binding request key, absent when free
     */
    public record Holding(ItemId id,ItemLocation location,CharacterId owner,long revision,UUID reservation) {
        /**
         * Reject contradictory ownership before handing a piece to another worker.
         * @throws IllegalArgumentException on a missing identity, invalid location or revision
         */
        public Holding {
            if (id==null || id.value()==null || location==null || revision<0
                    || (location instanceof ItemLocation.Ground)!=(owner==null)
                    || owner!=null && owner.value()==null
                    || location instanceof ItemLocation.Buyback claim && !claim.seller().equals(owner))
                throw new IllegalArgumentException("Ungültige Besitzzuordnung");
        }
    }

    /**
     * Personal inventory of a player or NPC. Time-dependent effects retain their source, never a clock reading.
     * @param carried all carried pieces including equipment and socket contents
     * @param worn equipped subset
     * @param grams effective mass after bag reductions
     * @param slots ordinary backpack entries
     * @param plain first uncrafted inventory source per type in ID order, including bags but excluding sockets
     * @param permanent permanent strength contributions keyed by equipped piece
     * @param timed equipped sources requiring current clock readings
     */
    public record Loadout(List<ItemInstance> carried,List<ItemInstance> worn,long grams,int slots,
                          Map<String,String> plain,Map<String,Integer> permanent,List<ItemInstance> timed) {
        /** Shared only when there are no personal pieces to retain. */
        public static final Loadout EMPTY=from(Map.of(),List.of());

        /** Detach all derived collections from the inventory builder. */
        public Loadout {
            carried=List.copyOf(carried);
            worn=List.copyOf(worn);
            plain=Map.copyOf(plain);
            permanent=Map.copyOf(permanent);
            timed=List.copyOf(timed);
        }

        /**
         * Evaluate the full personal inventory once, after validating containers and sockets.
         * @param pieces validated stock for direct bag lookups only
         * @param items one character's carried pieces
         * @return snapshot-local weight and effect sources
         */
        static Loadout from(Map<String,ItemInstance> pieces,List<ItemInstance> items) {
            var worn=new java.util.ArrayList<ItemInstance>();
            var timed=new java.util.ArrayList<ItemInstance>();
            var permanent=new java.util.HashMap<String,Integer>();
            var plain=new java.util.HashMap<String,String>();
            long grams=0;
            int slots=0;
            for (var item:items) {
                grams=Math.addExact(grams,Packing.effectiveMass(pieces,item));
                if (item.equipped()) {
                    worn.add(item);
                    var state=item.craft();
                    if (state==null) continue;
                    if (state.deadline()!=0 || state.enhancements().values().stream().anyMatch(e->e.expires()!=0))
                        timed.add(item);
                    else permanent.put(item.id(),state.strength(0,0,0));
                } else if (!Craft.inserted(item)) {
                    if (!Gear.inside(item)) slots++;
                    if (item.craft()==null)
                        plain.merge(item.typeId(),item.id(),(a,b)->a.compareTo(b)<0?a:b);
                }
            }
            return new Loadout(items,worn,grams,slots,plain,permanent,timed);
        }
    }

    /** Exactly one current owner for all actions through this inventory. */
    private final CharacterId owner;

    /** One mutually exclusive location, including storage outside a personal inventory. */
    public sealed interface ItemLocation {
        /**
         * Ground placement in the stable level namespace.
         * @param level stable level key
         * @param point authoritative position
         */
        record Ground(String level,org.jadv.protocol.terrain.Point point) implements ItemLocation {}

        /**
         * Personal escrow for one seller.
         * @param seller original owner
         * @param shop permanent counter
         * @param until exclusive expiry
         */
        record Buyback(CharacterId seller,String shop,long until) implements ItemLocation {}

        /** Loose in the main inventory. */
        record Carried() implements ItemLocation {}

        /**
         * A single equipped piece may occupy both hands.
         * @param slots all occupied positions
         */
        record Equipped(List<String> slots) implements ItemLocation {
            /** Retains a read-only list of occupied slots. */
            public Equipped { slots=List.copyOf(slots); }
        }

        /**
         * Personal bag or socket.
         * @param parent enclosing item
         * @param socket whether inserted into equipment
         */
        record Contained(ItemId parent,boolean socket) implements ItemLocation {}

        /** Personal bank. */
        record Stored() implements ItemLocation {}
    }

    /**
     * Select only this character's carried pieces.
     * @param stock current local snapshot
     * @return the owner's loadout including worn pieces
     */
    public Loadout loadout(ItemStock stock) {
        return stock.loadout(owner.value().toString());
    }

    /**
     * Resolves the current personal location without consulting a second index.
     * @param stock owner's current view
     * @param id selected piece
     * @return current location
     * @throws IllegalArgumentException if no longer held by this owner
     */
    public ItemLocation location(ItemStock stock,ItemId id) {
        var item=stock.pieces().get(id.value().toString());
        if (item==null || !owner.value().toString().equals(item.owner()))
            throw new IllegalArgumentException("Gegenstand nicht verfügbar");
        return locate(item,null);
    }

    /**
     * Derives a ledger location from the saved representation, including legacy ground.
     * @param item validated piece
     * @param original level for historical untagged placements
     * @return one authoritative location
     */
    public static ItemLocation locate(ItemInstance item,String original) {
        if (item.owner()==null) {
            var floor=Custody.floor(item);
            return new ItemLocation.Ground(floor==null?java.util.Objects.requireNonNull(original):floor.level(),item.position());
        }
        if (Custody.stored(item)) return new ItemLocation.Stored();
        if (item.equipped()) return new ItemLocation.Equipped(Gear.slots(item));
        if (item.place()==null) return new ItemLocation.Carried();
        boolean socket=Craft.inserted(item);
        String parent=socket?item.place().substring("gem:".length()):item.place();
        return new ItemLocation.Contained(new ItemId(UUID.fromString(parent)),socket);
    }

    /**
     * Applies identical final-state and carrying rules to player and NPC equipment.
     * @param stock authoritative stock
     * @param id selected piece
     * @param limits independent capacity and strength
     * @param fighting weapon-only changes
     * @return one validated proposed layout
     * @throws IllegalArgumentException on invalid ownership, location or capacity
     */
    public ItemStock equip(ItemStock stock,ItemId id,Packing.Limits limits,boolean fighting) {
        return equip(stock,id,limits,fighting,null);
    }

    /** @param stock authoritative stock @param id selected piece @param limits independent capacity and strength
     * @param fighting restrict to active hand actions @param wearer optional private slot valuation
     * @return one validated proposed layout */
    public ItemStock equip(ItemStock stock,ItemId id,Packing.Limits limits,boolean fighting,Gear.Wearer wearer) {
        var place=location(stock,id);
        if (place instanceof ItemLocation.Stored || place instanceof ItemLocation.Contained nested && nested.socket())
            throw new IllegalArgumentException("Nicht anlegbar");
        return Gear.equip(stock,owner.value().toString(),List.of(new Gear.Selection(id.value().toString(),"")),
                limits,Map.of(),fighting,wearer);
    }
}
