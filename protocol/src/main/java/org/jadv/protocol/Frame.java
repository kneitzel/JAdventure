package org.jadv.protocol;

import java.util.List;
import java.util.Set;
import java.util.Map;

/** A complete view for a single recipient.
 * @param revision increasing state version
 * @param actors visible actors
 * @param ground instance IDs and their current positions
 * @param types instance to type for visible pieces and the private inventory only
 * @param inventory private carried items
 * @param gait selected movement speed
 * @param notice personal feedback
 * @param amounts private lot quantities by piece, absent on individual equipment
 * @param replyId last acknowledged request
 */
public record Frame(long revision,
                    List<Actor> actors,
                    Map<String,Point> ground,
                    Map<String,String> types,
                    Set<String> inventory,
                    String gait,
                    String notice,
                    String replyId,
                    @com.fasterxml.jackson.annotation.JsonIgnore Map<String,Integer> amounts) {
    /** Freeze the issued projection. Local JSON omits account-only quantities. */
    public Frame {
        actors=List.copyOf(actors);
        ground=Map.copyOf(ground);
        types=Map.copyOf(types);
        inventory=Set.copyOf(inventory);
        amounts=amounts==null?Map.of():Map.copyOf(amounts);
    }

    /** Build a projection without stacks.
     * @param revision state version
     * @param actors authorised observations
     * @param ground loose positions
     * @param types released piece types
     * @param inventory private contents
     * @param gait selected speed
     * @param notice personal feedback
     * @param replyId command correlation */
    public Frame(long revision,List<Actor> actors,Map<String,Point> ground,Map<String,String> types,
                 Set<String> inventory,String gait,String notice,String replyId) {
        this(revision,actors,ground,types,inventory,gait,notice,replyId,Map.of());
    }
}
