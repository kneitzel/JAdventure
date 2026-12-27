package de.jadventure.world;

import java.util.HashMap;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

/** Independent combat streams for one turn, confined to the activation writer. */
@lombok.RequiredArgsConstructor
final class Draws {
    /** Server-selected initial value or replay input. */
    private final long seed;
    /** Only the current turn can retain sequence counters. */
    private final HashMap<Event,Integer> sequence=new HashMap<>();
    /** Logical turn to which the counters belong. */
    private long turn;

    /** Identify a draw without runtime object identities or completion order.
     * @param source actor or placement
     * @param target confirmed victim or empty for a ground effect
     * @param purpose mechanic and hand */
    private record Event(String source,String target,String purpose) {}

    /** Use the owner for a temporary companion and the stable placement for an NPC.
     * @param actor participant or absent target
     * @return replay identity within the activation */
    private static String identity(Body actor) {
        if (actor==null) return "";
        if (actor instanceof Spells.Spirit spirit) return "companion/"+identity(spirit.owner);
        if (actor instanceof Npc npc) return "placement/"+npc.character.placement.key();
        return "hero/"+actor.hero;
    }

    /** Begin a deterministic stream for the next occurrence of this operation.
     * The generator's draw order belongs exclusively to this occurrence.
     * @param step current turn
     * @param source responsible actor
     * @param target affected actor or null
     * @param purpose stable mechanic name
     * @return private stream */
    RandomGenerator forAction(long step,Body source,Body target,String purpose) {
        if (turn!=step) {
            sequence.clear();
            turn=step;
        }
        var event=new Event(identity(source),identity(target),purpose);
        int occurrence=sequence.merge(event,1,Integer::sum);
        long value=new SplittableRandom(seed+step).nextLong();
        value=include(value,event.source);
        value=include(value,event.target);
        value=include(value,purpose);
        return new SplittableRandom(value+occurrence);
    }

    /** Fold one length-delimited identifier into the replay key.
     * @param value preceding seed
     * @param label stable name
     * @return seed for the next field */
    private static long include(long value,String label) {
        value=value*257+label.length();
        for (int i=0;i<label.length();i++) value=value*65537+label.charAt(i);
        return new SplittableRandom(value).nextLong();
    }
}
