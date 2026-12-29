package org.jadv.protocol.message;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;

/** A complete view for a single recipient.
 * @param revision increasing state version
 * @param actors visible actors
 * @param ground instance IDs and their current positions
 * @param types instance to type for visible pieces and the private inventory only
 * @param inventory private carried items
 * @param gait selected movement speed
 * @param notice personal feedback
 * @param amounts private lot quantities by piece, absent on individual equipment
 * @param localOpenDoors open leaf IDs in a complete demo snapshot
 * @param groundGrades base grades for identified loose pieces in the account stream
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
                    @com.fasterxml.jackson.annotation.JsonIgnore Map<String,Integer> amounts,
                    @com.fasterxml.jackson.annotation.JsonIgnore Map<String,ItemGrade> groundGrades,
                    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                    Set<String> localOpenDoors) {
    /** Freeze the issued projection. Local JSON omits account-only quantities. */
    public Frame {
        actors=List.copyOf(actors);
        ground=Map.copyOf(ground);
        types=Map.copyOf(types);
        inventory=Set.copyOf(inventory);
        amounts=amounts==null?Map.of():Map.copyOf(amounts);
        groundGrades=groundGrades==null?Map.of():Map.copyOf(groundGrades);
        localOpenDoors=localOpenDoors==null?Set.of():Set.copyOf(localOpenDoors);
        if (localOpenDoors.size()>FieldEdge.LIMIT) throw new IllegalArgumentException("Too many local doors");
        if (!ground.keySet().containsAll(groundGrades.keySet())
                || !types.keySet().containsAll(groundGrades.keySet())
                || groundGrades.keySet().stream().anyMatch(id->!ItemOrder.canonical(id)))
            throw new IllegalArgumentException("Unidentified ground grade");
    }

    /** @param revision authoritative state version
     * @param actors authorised observations
     * @param ground loose positions
     * @param types released piece types
     * @param inventory private contents
     * @param gait selected speed
     * @param notice personal feedback
     * @param replyId command correlation
     * @param amounts private lot quantities
     * @param groundGrades identified account grades */
    public Frame(long revision,List<Actor> actors,Map<String,Point> ground,Map<String,String> types,Set<String> inventory,
                 String gait,String notice,String replyId,Map<String,Integer> amounts,Map<String,ItemGrade> groundGrades) {
        this(revision,actors,ground,types,inventory,gait,notice,replyId,amounts,groundGrades,Set.of());
    }

    /** Build a projection without ground grades.
     * @param revision state version
     * @param actors authorised observations
     * @param ground loose positions
     * @param types released piece types
     * @param inventory private contents
     * @param gait selected speed
     * @param notice personal feedback
     * @param replyId command correlation
     * @param amounts private lot quantities */
    public Frame(long revision,List<Actor> actors,Map<String,Point> ground,Map<String,String> types,
                 Set<String> inventory,String gait,String notice,String replyId,Map<String,Integer> amounts) {
        this(revision,actors,ground,types,inventory,gait,notice,replyId,amounts,Map.of());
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
