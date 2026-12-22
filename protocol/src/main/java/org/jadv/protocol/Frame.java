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
 * @param replyId last acknowledged request
 */
public record Frame(long revision,
                    List<Actor> actors,
                    Map<String,Point> ground,
                    Map<String,String> types,
                    Set<String> inventory,
                    String gait,
                    String notice,
                    String replyId) {}
