package org.jadv.protocol;

import java.util.Set;

/** The public state of one visible character.
 * @param name character name
 * @param x world X
 * @param y world depth
 * @param heading degrees clockwise from negative Y toward positive X
 * @param action current animation
 * @param elapsed seconds into this action
 * @param equipped visible item IDs
 * @param target destination or null
 * @param reference opaque observer-local selection key, zero for self and noninteractive views
 * @param attitude negative for hostile NPCs, positive for friendly NPCs, zero for other views
 */
public record Actor(String name,
                    double x,
                    double y,
                    double heading,
                    String action,
                    double elapsed,
                    Set<String> equipped,
                    Point target,
                    long reference,
                    int attitude) {
    /** Keep each projection independent of the caller's mutable equipment set. */
    public Actor { equipped=Set.copyOf(equipped); }

    /** Build an untargetable observation.
     * @param name displayed name
     * @param x map X
     * @param y map Y
     * @param heading facing
     * @param action animation
     * @param elapsed animation time
     * @param equipped public items
     * @param target movement destination
     */
    public Actor(String name,double x,double y,double heading,String action,double elapsed,Set<String> equipped,Point target) {
        this(name,x,y,heading,action,elapsed,equipped,target,0,0);
    }
}
