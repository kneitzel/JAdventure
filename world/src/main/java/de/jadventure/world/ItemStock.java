package de.jadventure.world;

import org.jadv.protocol.Game;
import org.jadv.protocol.Point;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Immutable transaction boundary for ownership and offers.
 * @param spawns definitions bound to the save
 * @param pieces every live instance, indexed by its ID
 * @param vacant sites without an offer, mapped to UTC epoch milliseconds or zero for exhausted
 */
public record ItemStock(Map<String,ItemSpawn> spawns, Map<String,ItemInstance> pieces, Map<String,Long> vacant) {
    /** Bound worst-case ground data in the client's 65,536-character full frame. */
    static final int MAX_GROUND = 128;
    /** Reserve space for both public equipment sets as well as this inventory. */
    static final int MAX_OWNED = 256;

    /** Reject missing, duplicate or contradictory locations and spawn states. */
    public ItemStock {
        spawns = Map.copyOf(spawns);
        pieces = Map.copyOf(pieces);
        vacant = Map.copyOf(vacant);
        var sites = new HashSet<>(spawns.keySet());
        var occupied = new HashSet<String>();
        var ownership = new HashMap<String,Integer>();
        var bank=new HashMap<String,Integer>();
        long free = pieces.values().stream().filter(it -> it.position()!=null && it.spawnId()==null).count();
        if (spawns.size() + free > 10_000) throw new IllegalArgumentException("Zu viele Bodenstücke");
        if (spawns.size()+free>MAX_GROUND) {
            var density=new HashMap<Long,Integer>();
            for (var site:spawns.values()) count(density,site.position());
            for (var piece:pieces.values()) if (piece.position()!=null && piece.spawnId()==null)
                count(density,piece.position());
        }
        for (String site : sites) {
            if (site.isBlank()) throw new IllegalArgumentException("Leere Fundstellen-ID");
        }
        for (var entry : vacant.entrySet()) {
            long due = entry.getValue();
            if (!sites.remove(entry.getKey()) || due < 0 ||
                    (due > 0 && spawns.get(entry.getKey()).respawnSeconds() == null)) {
                throw new IllegalArgumentException("Ungültiger Respawn");
            }
        }
        for (var entry : pieces.entrySet()) {
            ItemInstance piece = entry.getValue();
            String site = piece.spawnId();
            if (!entry.getKey().equals(piece.id()) || (site != null && (!sites.remove(site)
                    || !piece.typeId().equals(spawns.get(site).typeId())))) {
                throw new IllegalArgumentException("Ungültige Zuordnung zur Fundstelle");
            }
            if (piece.owner()!=null && !Custody.stored(piece) && ownership.merge(piece.owner(), 1, Integer::sum) > MAX_OWNED) {
                throw new IllegalArgumentException("Zu viele Gegenstände im Besitz");
            }
            if (Custody.stored(piece) && bank.merge(piece.owner(),1,Integer::sum)>Custody.PLACES)
                throw new IllegalArgumentException("Lager voll");
            if (piece.equipped()) {
                for (String slot : Gear.slots(piece)) {
                    if (!occupied.add(piece.owner() + "/" + slot)) {
                        throw new IllegalArgumentException("Doppelter Ausrüstungsplatz");
                    }
                }
            }
        }
        Gear.validate(pieces);
        Craft.validate(pieces);
        if (!sites.isEmpty()) throw new IllegalArgumentException("Fehlender Fundstellenzustand");
    }

    /** Seeds only a new world.
     * @param spawns configured sites
     * @return one independent piece per site
     */
    public static ItemStock fresh(Map<String,ItemSpawn> spawns) {
        var pieces = new HashMap<String,ItemInstance>();
        spawns.forEach((site, spawn) -> {
            var item = ItemInstance.create(spawn.typeId(), spawn.position(), site);
            pieces.put(item.id(), item);
        });
        return new ItemStock(spawns, pieces, Map.of());
    }

    /** Adds an independent loose piece without changing any timers.
     * @param piece free placement
     * @return new stock
     */
    ItemStock add(ItemInstance piece) {
        if (spawns.size()+pieces.values().stream().filter(it->it.position()!=null && it.spawnId()==null).count()>=MAX_GROUND)
            throw new IllegalArgumentException("Zu viele Bodenstücke");
        var next = new HashMap<>(pieces);
        if (next.putIfAbsent(piece.id(), piece) != null) throw new IllegalArgumentException("Doppelte ID");
        return new ItemStock(spawns, next, vacant);
    }

    /** Moves or removes a loose piece. Explicit removal retires its offer.
     * @param id instance key
     * @param destination new position or null for deletion
     * @return new stock
     */
    ItemStock relocate(String id, Point destination) {
        var old = pieces.get(id);
        if (old == null) throw new NoSuchElementException(id);
        if (old.owner() != null) throw new IllegalStateException("Gegenstand in Besitz");
        var next = new HashMap<>(pieces);
        var empty = new HashMap<>(vacant);
        if (destination == null) {
            next.remove(id);
            if (old.spawnId() != null) empty.put(old.spawnId(), 0L);
        } else {
            next.put(id, new ItemInstance(id, old.typeId(), destination, old.spawnId(), null, false, old.lot(),null,old.craft(),old.guard()));
        }
        return new ItemStock(spawns, next, empty);
    }

    /** Changes location and arms the originating site as one operation.
     * @param piece current loose instance
     * @param owner new owner
     * @param now pickup timestamp in UTC milliseconds
     * @return new stock
     */
    public ItemStock take(ItemInstance piece, String owner, long now) {
        if (!Custody.available(piece,owner,now) || piece.position() == null || !piece.equals(pieces.get(piece.id()))) {
            throw new IllegalStateException("Gegenstand nicht verfügbar");
        }
        var next = new HashMap<>(pieces);
        next.remove(piece.id());
        Packing.fill(next,piece.held(owner, false));
        var empty = new HashMap<>(vacant);
        if (piece.spawnId() != null) {
            Long delay = spawns.get(piece.spawnId()).respawnSeconds();
            empty.put(piece.spawnId(), delay == null ? 0L : Math.addExact(now, delay * 1000));
        }
        return new ItemStock(spawns, next, empty);
    }

    /** Applies the verified equipment transition including all conflicting slots.
     * @param piece owned item
     * @param worn requested state
     * @return updated stock
     */
    ItemStock wear(ItemInstance piece, boolean worn) {
        var next = new HashMap<>(pieces);
        if (worn) {
            var slots = Game.ITEM_TYPES.get(piece.typeId()).slots();
            next.replaceAll((id, old) -> piece.owner().equals(old.owner()) && old.equipped()
                    && !Collections.disjoint(Game.ITEM_TYPES.get(old.typeId()).slots(), slots)
                    ? old.held(old.owner(), false) : old);
        }
        next.put(piece.id(), piece.held(piece.owner(), worn));
        return new ItemStock(spawns, next, vacant);
    }

    /** @param now current UTC milliseconds
     * @return only unexpired placements, leaving ordinary spawn data unchanged */
    public ItemStock expire(long now) {
        if (Custody.earliest(pieces)>now) return this;
        var active=new HashMap<>(pieces);
        active.values().removeIf(item->Custody.floor(item)!=null && now>=Custody.floor(item).expires());
        return new ItemStock(spawns,active,vacant);
    }

    /** Refills each elapsed vacancy once, even after long downtime.
     * @param now UTC epoch milliseconds
     * @return this snapshot when no write is needed, otherwise the next snapshot
     */
    public ItemStock replenish(long now) {
        if (vacant.values().stream().noneMatch(due -> due > 0 && due <= now)) return this;
        var next = new HashMap<>(pieces);
        var empty = new HashMap<>(vacant);
        vacant.forEach((site, due) -> {
            if (due > 0 && due <= now) {
                ItemSpawn spawn = spawns.get(site);
                var item = ItemInstance.create(spawn.typeId(), spawn.position(), site);
                next.put(item.id(), item);
                empty.remove(site);
            }
        });
        return new ItemStock(spawns, next, empty);
    }

    /**
     * @param density count by 32 metre page, including empty sites
     * @param point offer position
     */
    private static void count(Map<Long,Integer> density,Point point) {
        long key=((long)(point.x()/32)<<32) | ((long)(point.y()/32)&0xffffffffL);
        if (density.merge(key,1,Integer::sum)>MAX_GROUND)
            throw new IllegalArgumentException("Zu viele Bodenstücke im Bereich");
    }
}
