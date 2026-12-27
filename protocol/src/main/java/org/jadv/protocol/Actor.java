package org.jadv.protocol;

import java.util.Map;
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
 * @param observation visit-local display key, independent of interaction rights
 * @param attitude negative for hostile NPCs, positive for friendly NPCs, zero for other views
 * @param form cosmetic body form, null unless released
 * @param vocation released permanent class key, empty for an anonymous or classless actor
 * @param slots visible slot to released equipment handle, empty when absent or withheld
 * @param gearGrades confirmed grades for the two trial articles among the released equipment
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
                    int attitude,
                    @com.fasterxml.jackson.annotation.JsonIgnore long observation,
                    @com.fasterxml.jackson.annotation.JsonIgnore BodyForm form,
                    @com.fasterxml.jackson.annotation.JsonIgnore String vocation,
                    @com.fasterxml.jackson.annotation.JsonIgnore Map<String, String> slots,
                    @com.fasterxml.jackson.annotation.JsonIgnore Map<String, ItemGrade> gearGrades) {
    /** Build the same appearance without optional equipment grades.
     * @param name displayed name
     * @param x map X
     * @param y map Y
     * @param heading facing
     * @param action animation
     * @param elapsed animation time
     * @param equipped public items
     * @param target own destination
     * @param reference selection key
     * @param attitude released relationship
     * @param observation display-only key
     * @param form specifically released body form
     * @param vocation specifically released permanent class
     * @param slots equipment slot bindings
     */
    public Actor(String name, double x, double y, double heading, String action, double elapsed,
                 Set<String> equipped, Point target, long reference, int attitude, long observation, BodyForm form,
                 String vocation, Map<String, String> slots) {
        this(name, x, y, heading, action, elapsed, equipped, target, reference, attitude,
                observation, form, vocation, slots, Map.of());
    }

    /** Items with artwork for released base grades. */
    public static final Set<String> GRADE_MODELS = Set.of("dagger", "robe");

    /** Slots currently represented by the humanoid renderer. */
    public static final Set<String> VISUAL_SLOTS = Set.of("main", "off", "chest", "legs", "feet", "back");

    /**
     * @param name displayed name
     * @param x map X
     * @param y map Y
     * @param heading facing
     * @param action animation
     * @param elapsed animation time
     * @param equipped public items
     * @param target own destination
     * @param reference selection key
     * @param attitude released relationship
     * @param observation display-only key
     * @param form specifically released body form
     * @param vocation specifically released permanent class
     */
    public Actor(String name, double x, double y, double heading, String action, double elapsed,
                 Set<String> equipped, Point target, long reference, int attitude, long observation, BodyForm form,
                 String vocation) {
        this(name, x, y, heading, action, elapsed, equipped, target, reference, attitude,
                observation, form, vocation, Map.of());
    }

    /**
     * @param name displayed name
     * @param x map X
     * @param y map Y
     * @param heading facing
     * @param action animation
     * @param elapsed animation time
     * @param equipped public items
     * @param target own destination
     * @param reference selection key
     * @param attitude released relationship
     * @param observation display-only key
     * @param form specifically released body form
     */
    public Actor(String name, double x, double y, double heading, String action, double elapsed,
                 Set<String> equipped, Point target, long reference, int attitude, long observation, BodyForm form) {
        this(name, x, y, heading, action, elapsed, equipped, target, reference, attitude, observation, form, "");
    }

    /**
     * @param name displayed name
     * @param x map X
     * @param y map Y
     * @param heading facing
     * @param action animation
     * @param elapsed animation time
     * @param equipped public items
     * @param target own destination
     * @param reference selection key
     * @param attitude released relationship
     * @param observation display-only key
     */
    public Actor(String name, double x, double y, double heading, String action, double elapsed,
                 Set<String> equipped, Point target, long reference, int attitude, long observation) {
        this(name, x, y, heading, action, elapsed, equipped, target, reference, attitude, observation, null);
    }
    /** Compare a continuous observation and its interaction permission independently of pose.
     * @param other released actor, or null if absent
     * @return whether the same observation still has the same identity and permission
     */
    public boolean sameObservation(Actor other) {
        return other != null && observation == other.observation && reference == other.reference
                && attitude == other.attitude && name.equals(other.name) && form == other.form && vocation.equals(other.vocation);
    }

    /** Use the local interaction key for a personal observation.
     * @param name displayed name
     * @param x map X
     * @param y map Y
     * @param heading facing
     * @param action animation
     * @param elapsed animation time
     * @param equipped public items
     * @param target own destination
     * @param reference selection key
     * @param attitude released relationship */
    public Actor(String name,double x,double y,double heading,String action,double elapsed,
                 Set<String> equipped,Point target,long reference,int attitude) {
        this(name,x,y,heading,action,elapsed,equipped,target,reference,attitude,reference);
    }

    /** Identify a continuous appearance without using its public label.
     * @return opaque key for observed actors, reserved own or local demo name otherwise */
    public String key() { return key(name,observation); }

    /** Use the same key for a row and its stored observation columns.
     * @param name displayed name
     * @param observation visit-local ordinal
     * @return key for comparison and removal */
    static String key(String name,long observation) { return observation==0?name:"#"+observation; }

    /** Keep each projection independent of the caller's mutable equipment set. */
    public Actor {
        equipped = Set.copyOf(equipped);
        vocation=vocation==null?"":vocation;
        slots=slots==null?Map.of():Map.copyOf(slots);
        gearGrades = gearGrades == null ? Map.of() : Map.copyOf(gearGrades);
        if (!VISUAL_SLOTS.containsAll(slots.keySet()) || !equipped.containsAll(slots.values())
                || !equipped.containsAll(gearGrades.keySet())) {
            throw new IllegalArgumentException("Invalid released equipment slots");
        }
    }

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
