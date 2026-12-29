package de.jadventure.world.inventory;

import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.terrain.Point;

/**
 * A single piece in exactly one location. Only a loose offer references its spawn.
 * @param id server-generated UUID
 * @param typeId catalog key
 * @param position ground position, null for an owned piece
 * @param spawnId optional source of the current offer
 * @param owner controlling profile, null on the ground
 * @param equipped true for a worn piece
 * @param lot stack information, absent for individual equipment
 * @param place parent bag UUID, socket, chosen alternative equipment slot, or null
 * @param craft optional generated state of individual gear
 * @param guard protection and temporary floor metadata
 */
public record ItemInstance(String id, String typeId, Point position, String spawnId,
                           String owner, boolean equipped,
                           @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                           Packing.Lot lot,
                           @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                           String place,
                           @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                           Craft.State craft,
                           @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                           Custody.Guard guard) {
    /** @param id server UUID
     * @param typeId stable template
     * @param position ground location
     * @param spawnId optional source
     * @param owner controlling actor
     * @param equipped worn flag
     * @param lot optional material quantity
     * @param place optional sublocation
     * @param craft variant state */
    public ItemInstance(String id,String typeId,Point position,String spawnId,String owner,boolean equipped,
                        Packing.Lot lot,String place,Craft.State craft) {
        this(id,typeId,position,spawnId,owner,equipped,lot,place,craft,null);
    }

    /** @param policy server-verified protection
     * @return same location and quantity */
    public ItemInstance guarded(Custody.Guard policy) {
        return new ItemInstance(id,typeId,position,spawnId,owner,equipped,lot,place,craft,policy);
    }
    /** @param id server UUID
     * @param typeId stable template
     * @param position ground location
     * @param spawnId optional source
     * @param owner controlling actor
     * @param equipped worn flag
     * @param lot material quantity
     * @param place container or alternative slot */
    public ItemInstance(String id,String typeId,Point position,String spawnId,String owner,boolean equipped,
                        Packing.Lot lot,String place) {
        this(id,typeId,position,spawnId,owner,equipped,lot,place,null);
    }

    /** @return base grade independent of durability and enhancements */
    public ItemGrade grade() { return craft==null?ItemGrade.COMMON:craft.quality().appearance; }

    /** @param state whole updated variant
     * @return same identity at the same place */
    public ItemInstance crafted(Craft.State state) {
        return new ItemInstance(id,typeId,position,spawnId,owner,equipped,lot,place,state,guard);
    }

    /** @param id server UUID
     * @param typeId stable template
     * @param position ground location
     * @param spawnId source
     * @param owner controlling character
     * @param equipped worn flag
     * @param lot optional material quantity */
    public ItemInstance(String id,String typeId,Point position,String spawnId,String owner,boolean equipped,Packing.Lot lot) {
        this(id,typeId,position,spawnId,owner,equipped,lot,null);
    }

    /** @param wear desired state
     * @param target optional bag or slot
     * @return placement under the same owner */
    public ItemInstance placed(boolean wear,String target) {
        return new ItemInstance(id,typeId,null,null,owner,wear,lot,target,craft,guard);
    }

    /** @param id server UUID
     * @param typeId equipment definition
     * @param position ground location
     * @param spawnId optional source
     * @param owner controlling character
     * @param equipped worn flag */
    public ItemInstance(String id,String typeId,Point position,String spawnId,String owner,boolean equipped) {
        this(id,typeId,position,spawnId,owner,equipped,null);
    }

    /** @return owned or available units */
    public int units() { return lot==null ? 1 : lot.units(); }

    /** @param key resulting identifier
     * @param hero recipient
     * @param amount resulting material count
     * @return detached portion with identical properties */
    public ItemInstance portion(String key, String hero, int amount) {
        return new ItemInstance(key,typeId,null,null,hero,equipped && hero.equals(owner) && id.equals(key),
                new Packing.Lot(lot.edition(),amount,lot.properties()),hero.equals(owner) && id.equals(key) ? place : null,null,guard);
    }

    /** Verify location and identity even when restoring from disk. */
    public ItemInstance {
        if (!UUID.fromString(id).toString().equals(id) || !Game.ACCOUNT_TYPES.containsKey(typeId)
                || (owner == null) == (position == null) || (owner == null && equipped)
                || (owner != null && spawnId != null) || (place!=null && (owner==null || place.isBlank()))) {
            throw new IllegalArgumentException("Ungültiges Exemplar");
        }
        if (craft!=null && (lot!=null || owner!=null && craft.binding().key()!=null
                && craft.binding().target()==Craft.Target.CHARACTER && !craft.binding().key().toString().equals(owner)))
            throw new IllegalArgumentException("Unzulässige Bindung");
        if (guard!=null && (guard.floor()!=null && (owner!=null || spawnId!=null)
                || guard.floor()==null && position!=null) || "bank".equals(place) && equipped)
            throw new IllegalArgumentException("Schutz oder Ort");
        Packing.validate(typeId,lot,equipped);
        if (position != null) validate(typeId, position);
    }

    /** Validates a loose item's type and point, independent of temporary actor positions.
     * @param typeId catalog key
     * @param point proposed position
     */
    static void validate(String typeId, Point point) {
        if (typeId == null || !Game.ACCOUNT_TYPES.containsKey(typeId) || point == null
                || !Double.isFinite(point.x()) || !Double.isFinite(point.y())) {
            throw new IllegalArgumentException("Ungültiger Gegenstand oder Fundort");
        }
    }

    /** Allocates an independent piece.
     * @param typeId catalog key
     * @param point ground position
     * @param spawnId site key or null for a free placement
     * @return new piece
     */
    public static ItemInstance create(String typeId, Point point, String spawnId) {
        return ItemFactory.create(typeId,point,spawnId);
    }

    /** Preserves identity when changing ownership or equipment.
     * @param profile owner
     * @param worn equipment flag
     * @return proposed held state
     */
    public ItemInstance held(String profile, boolean worn) {
        return new ItemInstance(id, typeId, null, null, profile, worn,lot,null,craft,guard!=null && guard.floor()==null ? guard : null);
    }
}
