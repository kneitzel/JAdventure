package de.jadventure.world.level.model;

import java.util.Set;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;

/** An authored trigger and the state reconstructed from confirming it once.
 * @param title public label for the party's shared journal
 * @param trigger authoritative event category
 * @param point destination for an arrival target, otherwise absent
 * @param target stable object or enemy name, empty for an arrival target
 * @param required whether successful exit depends on this stage
 * @param opens doors restored when this stage has been confirmed
 * @param reward optional personal reward type, empty for no reward */
public record Milestone(String title,Trigger trigger,Point point,String target,boolean required,Set<String> opens,String reward) {
    /** Supported authorable evidence sources. */
    public enum Trigger {
        /** A living actor reaches the declared position. */ ARRIVE,
        /** A living actor uses the specified object or door. */ USE,
        /** A defined enemy is defeated through the normal fight. */ VICTORY
    }

    /** Keep authored values bounded and independent of simulation classes. */
    public Milestone {
        opens=opens==null?Set.of():Set.copyOf(opens);
        target=target==null?"":target;
        reward=reward==null?"":reward;
        if (title==null || title.isBlank() || title.length()>64 || trigger==null || opens.size()>32
                || (trigger==Trigger.ARRIVE ? point==null || !target.isEmpty() : point!=null || !key(target))
                || opens.stream().anyMatch(door->!key(door)) || !reward.isEmpty() && !Game.ACCOUNT_TYPES.containsKey(reward))
            throw new IllegalArgumentException("Ungültiges Etappenziel.");
    }

    /** @param key candidate stable definition identifier
     * @return whether the key is portable across versions */
    public static boolean key(String key) { return key!=null && key.matches("[a-z0-9-]{1,48}"); }
}
