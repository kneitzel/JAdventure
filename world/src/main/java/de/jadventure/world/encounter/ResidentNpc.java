package de.jadventure.world.encounter;

import de.jadventure.world.combat.Actions;
import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.encounter.model.NpcBudget;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.GameCharacter;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.jadv.protocol.model.AnimalAppearance;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** One ordinary authored NPC incarnation, owned by a single level activation. */
public final class ResidentNpc extends Npc {
    /** {@inheritDoc} */
    @Override public boolean combatProtected() { return super.combatProtected() || placement.kind().protectedBody(); }

    /** Definition effective at the moment this body was created. */
    @lombok.Getter
    private final Population.Slot placement;
    /** Fixed level of this living incarnation. */
    @lombok.Getter
    private final int level;
    /** This transient body cannot become an ordinary loot or quest source. */
    @lombok.Getter
    private final boolean encounterSummon;
    /** Effective behaviour and combat values retained for this incarnation. */
    @lombok.Getter
    private final NpcBudget.Stats combatStats;
    /** Baseline defence restored on a configured same-body reset. */
    private final Damage.Defence initialDefence;
    /** Optional authored bounds of a placed encounter. */
    @lombok.Getter @lombok.Setter
    private EncounterPlan.Region encounterArea;
    /** Next opportunity for a deterministic ambient step. */
    long wanderAt;
    /** The next direction depends only on this body and its own previous ambient movement. */
    private int wander;

    /** Last credited damage and the defeat step for the current incarnation. */
    private long struck=-1, defeated=-1;
    /** A local encounter has already attempted to call, or this actor was recruited into it. */
    private boolean packUsed;

    /** @param map authoritative terrain
     * @param placement definition pinned to this body
     * @param level selected level
     * @param born initial simulation step */
    public ResidentNpc(Terrain map,Population.Slot placement,int level,long born) {
        this(map,placement,level,born,false);
    }

    /** @param map authoritative terrain @param placement pinned spawn @param level selected level
     * @param born creation step @param encounterSummon whether owned by one active attempt */
    public ResidentNpc(Terrain map,Population.Slot placement,int level,long born,boolean encounterSummon) {
        super(map,placement.kind().name(),placement.home(),placement.kind().footprint(),
                new GameCharacter.PlacementId(placement.placement()+"/"+placement.slot()));
        this.placement=placement;
        this.level=level;
        this.encounterSummon=encounterSummon;
        var configured=placement.kind().combat().get(level);
        combatStats=configured==null?NpcBudget.Stats.legacy(placement.kind().attackRange()):configured;
        if (configured!=null) {
            getBook().maximum("Leben",configured.health(),false);
            var resistance=configured.resistance()==0?List.<Damage.Resistance>of():List.of(new Damage.Resistance("NPC-Budget",
                    Set.of("fire","frost","arcane","lightning","holy","shadow","poison","bleed"),configured.resistance()));
            setDefence(new Damage.Defence(new Damage.Chances(configured.dodge(),0,0),configured.armor(),0,0,Set.of(),resistance,0,0));
        }
        initialDefence=getDefence();
        getTraining().setLevel(level);
        if (placement.facing()!=null) setHeading(placement.facing());
        change(true,true,List.of());
        wanderAt=born+20+Math.floorMod(getCharacter().getPlacement().key().hashCode(),40);
    }

    /** @param tick step of a confirmed attack credit */
    public void struck(long tick) { struck=tick; }

    /** @param tick step when the server observed the completed defeat @return whether first observed */
    public boolean defeated(long tick) {
        if (defeated>=0) return false;
        defeated=tick;
        return true;
    }

    /** @param tick step of a confirmed same-body recovery */
    public void resetEncounter(long tick) {
        setDefence(initialDefence);
        struck=defeated=-1;
        returned();
        if (placement.facing()!=null) setHeading(placement.facing());
        wander=0;
        wanderAt=tick+20+Math.floorMod(getCharacter().getPlacement().key().hashCode(),40);
    }

    @Override public String presentedAction(long tick) {
        if (!placement.kind().standardArtwork()) return super.presentedAction(tick);
        if (!alive()) return defeated>=0 && tick-defeated<AnimalAppearance.DEATH_STEPS?"death":"dead";
        String action=super.presentedAction(tick);
        if (getActions().phase()==Actions.Phase.WINDUP || getActions().phase()==Actions.Phase.RECOVERY) return action;
        if (struck>=0 && tick-struck<AnimalAppearance.HIT_STEPS) return "hit";
        if (action.equals("attack")) return getPath().isEmpty()?"idle":"run";
        return action;
    }

    @Override public long presentedSince(long tick) {
        if (!placement.kind().standardArtwork()) return super.presentedSince(tick);
        return switch (presentedAction(tick)) {
            case "hit" -> struck;
            case "death" -> defeated;
            case "dead" -> defeated>=0?defeated+AnimalAppearance.DEATH_STEPS:super.presentedSince(tick);
            default -> super.presentedSince(tick);
        };
    }

    /** @param observer personal viewer, absent from a generic appearance lookup
     * @return relationship suitable only for a personally identified view */
    public int attitude(Body observer) {
        if (!alive()) return 0;
        if (placement.kind().protectedBody()) return 1;
        return placement.kind().aggression()==Population.Aggression.PROXIMITY
                || observer!=null && getThreat().amount(observer)>0?-1:0;
    }

    /** @return weapon timing and reach for the registered resident behaviour */
    public Actions.Weapon weapon() {
        return switch (placement.kind().behavior()) {
            case ROAM_MELEE -> new Actions.Weapon("bite",combatStats.reach(),
                    AnimalAppearance.WINDUP_STEPS,AnimalAppearance.RECOVERY_STEPS,combatStats.attackInterval(),0);
        };
    }

    /** @return whether the registered local behaviour seeks visible opponents on approach */
    public boolean proactive() {
        return switch (placement.kind().behavior()) {
            case ROAM_MELEE -> placement.kind().aggression()==Population.Aggression.PROXIMITY;
        };
    }

    /** @return whether this resident can take part in a wolf pack */
    boolean packMember() {
        return switch (placement.kind().role()) {
            case "WOLF","ALPHA" -> !placement.kind().protectedBody();
            default -> false;
        };
    }

    /** @return an idle packmate whose last call or recruitment ended with an actual return */
    public boolean availableForPack() { return packMember() && alive() && !packUsed && !getThreat().busy(); }

    /** @return whether this fight can attempt a call; never true for a recruited helper */
    public boolean callPack() {
        if (packUsed || !packMember() || placement.kind().helpers()==0) return false;
        packUsed=true;
        return true;
    }

    /** Prevent a recruited actor from forwarding the call during this fight. */
    public void recruited() { packUsed=true; }

    /** A completed return ends the fight even though this body retains its incarnation. */
    public void returned() { packUsed=false; }

    @Override public Damage.Attack melee(int strength,boolean rear) {
        var attack=super.melee(strength,rear);
        return switch (placement.kind().role()) {
            case "HARE","RAT","WOLF","ALPHA" -> {
                var base=attack.parts().getFirst();
                var bite=new Damage.Part("pierce",base.min(),base.max(),base.bonus(),true,true,true);
                yield new Damage.Attack(List.of(bite),attack.mastery(),attack.offhand(),attack.critical(),attack.factor(),
                        attack.penetration(),attack.pierce(),attack.rear());
            }
            default -> attack;
        };
    }

    /** @return independent placement and incarnation details for privileged checks */
    public Population.Resident snapshot() {
        var kind=placement.kind();
        return new Population.Resident(placement.placement(),placement.slot(),getCharacter().getId().value(),kind.blueprint(),
                getName(),kind.role(),kind.species(),kind.protectedBody(),level,placement.home(),getPosition(),getRadius(),
                getBook().amount("Leben"),alive());
    }

    /** @param tick current step @return active roaming goal, or null during the normal pause */
    public Point wander(long tick) {
        if (getTarget()==null && tick>=wanderAt) {
            wanderAt=tick+80;
            var home=placement.home();
            var planner=navigation(java.util.List.of());
            for (int attempt=0;attempt<8;attempt++) {
                double angle=(placement.slot()+wander++)*2.399963229728653;
                double length=Math.min(placement.kind().roam(),2.5);
                var destination=new Point(home.x()+length*Math.cos(angle),home.y()+length*Math.sin(angle));
                if (!destination.equals(getPosition()) && planner.canMove(destination,destination)) {
                    setTarget(destination);
                    break;
                }
            }
        }
        return getTarget();
    }

    @Override public double pursuitRadius() { return placement.kind().chase(); }

    @Override public Navigation navigation(Collection<Body> actors) {
        boolean pursuing=getThreat().busy();
        var home=placement.home();
        var kind=placement.kind();
        double limit=getThreat().isReturning()?Math.max(kind.roam(),pursuitRadius()):pursuing?pursuitRadius():kind.roam();
        var area=pursuing?null:placement.confinement();
        return withinResidence(actors,(from,to,footprint)->Navigation.distance(home,to)<=limit+1e-8
                && (area==null || area.permits(from,to,footprint)) && (encounterArea==null || encounterArea.contains(to)));
    }
}
