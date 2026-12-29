package org.jadv.protocol.message;

import java.util.Map;
import java.util.Set;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.ItemGrade;
import org.jadv.protocol.terrain.Point;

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
 * @param animal personally released visual family, or null for an unrecognized or non-animal actor
 * @param inspection personally released level, living status and action grant, or null
 * @param correctionEpoch position discontinuity marker, zero on an observation without a correction
 * @param recovery personally released protected return status, or null
 * @param serviceRole personally released settlement service, or null
 * @param questHint personal quest context for an identified cook, or null
 * @param questSupplier a personally identified living supplier for an unmet quest objective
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
                    @com.fasterxml.jackson.annotation.JsonIgnore Map<String, ItemGrade> gearGrades,
                    @com.fasterxml.jackson.annotation.JsonIgnore AnimalAppearance animal,
                    @com.fasterxml.jackson.annotation.JsonIgnore Inspection inspection,
                    @com.fasterxml.jackson.annotation.JsonIgnore long correctionEpoch,
                    @com.fasterxml.jackson.annotation.JsonIgnore Recovery recovery,
                    @com.fasterxml.jackson.annotation.JsonIgnore ServiceRole serviceRole,
                    @com.fasterxml.jackson.annotation.JsonIgnore QuestHint questHint,
                    @com.fasterxml.jackson.annotation.JsonIgnore boolean questSupplier) {
    /** Settlement services that the server permits the owner to address. */
    public enum ServiceRole { COOK, MERCHANT }

    /** Personal relevance of the cook's task in the current release. */
    public enum QuestHint { OFFER, ACTIVE, READY }

    /** Preserve the original actor constructor for worlds without authored settlement services.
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
     * @param vocation specifically released permanent class key
     * @param slots equipment slot bindings
     * @param gearGrades released equipment grades
     * @param animal personally released visual family
     * @param inspection personally released details
     * @param correctionEpoch position discontinuity marker
     * @param recovery personally released protected return status */
    public Actor(String name,double x,double y,double heading,String action,double elapsed,Set<String> equipped,Point target,
                 long reference,int attitude,long observation,BodyForm form,String vocation,
                 Map<String,String> slots,Map<String,ItemGrade> gearGrades,AnimalAppearance animal,Inspection inspection,
                 long correctionEpoch,Recovery recovery) {
        this(name,x,y,heading,action,elapsed,equipped,target,reference,attitude,observation,form,vocation,
                slots,gearGrades,animal,inspection,correctionEpoch,recovery,null,null);
    }

    /** Preserve observations released before personal quest suppliers. */
    public Actor(String name,double x,double y,double heading,String action,double elapsed,Set<String> equipped,Point target,
                 long reference,int attitude,long observation,BodyForm form,String vocation,
                 Map<String,String> slots,Map<String,ItemGrade> gearGrades,AnimalAppearance animal,Inspection inspection,
                 long correctionEpoch,Recovery recovery,ServiceRole serviceRole,QuestHint questHint) {
        this(name,x,y,heading,action,elapsed,equipped,target,reference,attitude,observation,form,vocation,
                slots,gearGrades,animal,inspection,correctionEpoch,recovery,serviceRole,questHint,false);
    }

    /** @param needed current recipient's need for this living identified supplier
     * @return the same observation with its independent quest mark */
    public Actor withQuestSupplier(boolean needed) {
        return questSupplier==needed?this:new Actor(name,x,y,heading,action,elapsed,equipped,target,reference,attitude,
                observation,form,vocation,slots,gearGrades,animal,inspection,correctionEpoch,recovery,serviceRole,questHint,needed);
    }

    /** @param hint current quest context or null if the marker has cleared
     * @return the same observation with its personal marker */
    public Actor withQuestHint(QuestHint hint) {
        return questHint==hint?this:new Actor(name,x,y,heading,action,elapsed,equipped,target,reference,attitude,
                observation,form,vocation,slots,gearGrades,animal,inspection,correctionEpoch,recovery,serviceRole,hint,questSupplier);
    }
    /** Personal identity details used for presentation and action admission.
     * @param level current character level or the resident's fixed level for this incarnation
     * @param lifePercent whole percentage of life remaining, zero when defeated
     * @param attackable current grant for a directed harmful action against an identified resident */
    public record Inspection(int level, int lifePercent, boolean attackable) {
        /** @throws IllegalArgumentException for an invalid level, life value or defeated action grant */
        public Inspection {
            if (level < 1 || lifePercent < 0 || lifePercent > 100 || attackable && lifePercent == 0) {
                throw new IllegalArgumentException("Invalid released inspection");
            }
        }
    }

    /** A personally identified figure recovering during its protected return.
     * @param lifePercent whole percentage of life remaining, between one and one hundred */
    public record Recovery(int lifePercent) {
        /** @throws IllegalArgumentException if the figure is defeated or its life amount is invalid */
        public Recovery {
            if (lifePercent<1 || lifePercent>100) throw new IllegalArgumentException("Invalid released recovery");
        }
    }

    /** Build the original observation without a return or positional correction.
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
     * @param vocation specifically released permanent class key
     * @param slots equipment slot bindings
     * @param gearGrades released equipment grades
     * @param animal personally released visual family
     * @param inspection personally released details */
    public Actor(String name,double x,double y,double heading,String action,double elapsed,Set<String> equipped,Point target,
                 long reference,int attitude,long observation,BodyForm form,String vocation,
                 Map<String,String> slots,Map<String,ItemGrade> gearGrades,AnimalAppearance animal,Inspection inspection) {
        this(name,x,y,heading,action,elapsed,equipped,target,reference,attitude,observation,form,vocation,
                slots,gearGrades,animal,inspection,0,null);
    }

    /** Build an appearance without personal inspection details.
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
     * @param vocation specifically released permanent class key
     * @param slots equipment slot bindings
     * @param gearGrades released equipment grades
     * @param animal personally released visual family */
    public Actor(String name,double x,double y,double heading,String action,double elapsed,Set<String> equipped,Point target,
                 long reference,int attitude,long observation,BodyForm form,String vocation,
                 Map<String,String> slots,Map<String,ItemGrade> gearGrades,AnimalAppearance animal) {
        this(name,x,y,heading,action,elapsed,equipped,target,reference,attitude,observation,form,vocation,slots,gearGrades,animal,null);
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
     * @param vocation specifically released permanent class key
     * @param slots equipment slot bindings
     * @param gearGrades released equipment grades
     */
    public Actor(String name,double x,double y,double heading,String action,double elapsed,Set<String> equipped,Point target,
                 long reference,int attitude,long observation,BodyForm form,String vocation,
                 Map<String,String> slots,Map<String,ItemGrade> gearGrades) {
        this(name,x,y,heading,action,elapsed,equipped,target,reference,attitude,observation,form,vocation,slots,gearGrades,null);
    }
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
                && attitude == other.attitude && name.equals(other.name) && form == other.form && vocation.equals(other.vocation)
                && animal == other.animal && serviceRole==other.serviceRole && returning()==other.returning()
                && (inspection == null ? other.inspection == null
                : other.inspection != null && inspection.attackable() == other.inspection.attackable());
    }

    /** @return whether the personally identified figure is returning under protection */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean returning() { return recovery!=null; }

    /** @return whether the personally identified appearance can address a corpse inspection */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean lootCorpse() {
        return reference==0 && observation>0 && inspection!=null && inspection.lifePercent()==0;
    }

    /** @return whether the exact personal reference is available for a directed harmful action */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean harmfulTarget() {
        return reference>0 && !returning() && (inspection==null?attitude!=0:inspection.attackable());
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
    public static String key(String name,long observation) { return observation==0?name:"#"+observation; }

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
        boolean corpse=reference==0 && observation>0 && ("death".equals(action) || "dead".equals(action));
        if (animal!=null && (form!=null || !vocation.isEmpty() || !corpse && (reference<=0 || observation!=reference))) {
            throw new IllegalArgumentException("Invalid released animal appearance");
        }
        if (inspection!=null && (reference>0 ? observation!=reference || inspection.lifePercent()==0
                : inspection.attackable() || observation>0 && (!corpse || inspection.lifePercent()!=0))) {
            throw new IllegalArgumentException("Invalid released inspection reference");
        }
        if (correctionEpoch<0 || recovery!=null && (reference<=0 || observation!=reference
                || "death".equals(action) || "dead".equals(action)
                || inspection!=null && (inspection.attackable() || inspection.lifePercent()!=recovery.lifePercent()))) {
            throw new IllegalArgumentException("Invalid released position or recovery");
        }
        if (serviceRole!=null && (reference<=0 || observation!=reference || animal!=null
                || "death".equals(action) || "dead".equals(action)) || questHint!=null && serviceRole!=ServiceRole.COOK) {
            throw new IllegalArgumentException("Invalid released settlement service");
        }
        if (questSupplier && (reference<=0 || inspection==null || inspection.lifePercent()==0 || corpse))
            throw new IllegalArgumentException("Unidentified quest supplier");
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
