package de.jadventure.world.inventory;

import de.jadventure.world.simulation.model.CharacterId;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;

/** Separates construction of new pieces from rehydration of committed values. */
public final class ItemFactory {
    /** Construction boundaries only. */
    private ItemFactory() {}

    /**
     * Issues a new transient piece, independently of any old inventory.
     * @param type template key
     * @param owner controlling incarnation
     * @return new unequipped item
     * @throws IllegalArgumentException on invalid equipment
     */
    public static ItemInstance issue(String type,CharacterId owner) {
        return new ItemInstance(UUID.randomUUID().toString(),type,null,null,owner.value().toString(),false);
    }

    /**
     * Creates a fresh placement independent of any previous offer.
     * @param type template key
     * @param point placement
     * @param site optional respawn rule
     * @return newly identified piece
     * @throws IllegalArgumentException on an invalid type or position
     */
    static ItemInstance create(String type,Point point,String site) {
        return new ItemInstance(UUID.randomUUID().toString(),type,point,site,null,false);
    }

    /**
     * Recreates a fresh offer solely from the current placement rule.
     * @param site placement key
     * @param definition placement rule
     * @return new incarnation without prior personal values
     */
    static ItemInstance respawn(String site,ItemSpawn definition) {
        return create(definition.typeId(),definition.position(),site);
    }

    /**
     * Restores the validated edition's exact persistent state without allocating another identity.
     * @param id saved identifier
     * @param type verified template
     * @param point optional ground position
     * @param site optional placement key
     * @param owner saved character or null
     * @param equipped saved equipment state
     * @param lot optional material quantity
     * @param place optional slot, container or bank
     * @param craft saved individual properties
     * @param guard saved protection and deadlines
     * @return validated existing piece
     * @throws IllegalArgumentException on inconsistent persistent data
     */
    public static ItemInstance restore(UUID id,String type,Point point,String site,UUID owner,boolean equipped,
                                       Packing.Lot lot,String place,Craft.State craft,Custody.Guard guard) {
        return new ItemInstance(id.toString(),type,point,site,owner==null?null:owner.toString(),equipped,lot,place,craft,guard);
    }
}
