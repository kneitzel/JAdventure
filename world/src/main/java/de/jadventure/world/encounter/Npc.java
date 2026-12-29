package de.jadventure.world.encounter;

import de.jadventure.world.profession.TrainedBody;
import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.HomeRecovery;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemFactory;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.movement.SettlementProtection;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.simulation.GameCharacter;
import de.jadventure.world.simulation.model.CharacterId;
import java.util.Collection;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** Collision policy of an account-world obstacle. Only the simulation thread changes it. */
public class Npc extends TrainedBody {
    /** {@inheritDoc} */
    @Override public String drawIdentity() { return "placement/"+character.getPlacement().key(); }

    /** {@inheritDoc} */
    @Override public boolean combatProtected() { return encounterPreparing; }

    /** Shared actor capabilities, renewed on each respawn. */
    @lombok.Getter
    private final GameCharacter character;

    /** Transient spawn equipment only. Durable items never enter this stock. */
    @lombok.Getter(lombok.AccessLevel.PUBLIC)
    @lombok.experimental.Accessors(fluent=true)
    private ItemStock equipment=ItemStock.fresh(java.util.Map.of());

    /**
     * Prepares volatile equipment for a new spawn using fresh piece identities.
     * @param types equipment templates in this placement
     * @throws IllegalStateException when already provisioned
     */
    void provision(java.util.List<String> types) { provision(types,false); }

    /**
     * Assemble the approved placement kit without any durable item references.
     * @param types equipment templates
     * @param enhanced give the workshop blade its intrinsic strength
     * @throws IllegalStateException when already provisioned
     */
    public void provision(java.util.List<String> types,boolean enhanced) {
        if (!equipment.pieces().isEmpty()) throw new IllegalStateException("Bereits ausgerüstet");
        var pieces=new java.util.HashMap<String,ItemInstance>();
        for (String type:types) {
            var piece=ItemFactory.issue(type,character.getId());
            if (enhanced && type.equals("greatsword"))
                piece=piece.crafted(new Craft.State("Werkstattklinge",Craft.Quality.UNCOMMON,1,3,0,0,-1,Craft.Clock.REAL,0,
                        new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),null,java.util.Map.of()));
            pieces.put(piece.id(),piece);
        }
        equipment=new ItemStock(java.util.Map.of(),pieces,java.util.Map.of());
    }

    /**
     * Accepts a fully validated proposal only for this life and revision.
     * @param expected intended incarnation
     * @param previous exact snapshot used to build the proposal
     * @param proposal complete final equipment
     * @throws IllegalArgumentException on a stale or foreign proposal
     */
    public void accept(CharacterId expected,ItemStock previous,ItemStock proposal) {
        if (!character.accepts(expected) || previous!=equipment || !previous.pieces().keySet().equals(proposal.pieces().keySet())
                || proposal.pieces().values().stream().anyMatch(item->!expected.value().toString().equals(item.owner())))
            throw new IllegalArgumentException("Veraltetes Ziel");
        equipment=proposal;
    }

    /**
     * Projects only visible types for subsequent filtering by the viewer's perception.
     * @return public model keys and types, never private piece identifiers
     */
    public java.util.Map<String,String> worn() {
        if (equipment.pieces().isEmpty()) return java.util.Map.of();
        var result=new java.util.HashMap<String,String>();
        for (var item:character.getInventory().loadout(equipment).worn())
            if (org.jadv.protocol.message.Game.ITEM_TYPES.containsKey(item.typeId())) result.put("worn-"+item.typeId(),item.typeId());
        return java.util.Map.copyOf(result);
    }

    /**
     * Uses the same damage definition as player melee.
     * @param strength effective strength
     * @param rear target facing away
     * @return attack for the currently active weapon
     */
    public Damage.Attack melee(int strength,boolean rear) {
        for (var item:character.getInventory().loadout(equipment).worn()) if (Gear.slots(item).contains("main"))
            return Damage.melee(item.typeId(),strength,getTraining().stats().get(1),rear);
        return Damage.melee("",strength,getTraining().stats().get(1),rear);
    }

    /** Only active opponents can be selected. */
    @lombok.Getter
    private final Threat threat=new Threat(this);
    /** Inactive encounter preparation, independent of movement and health recovery. */
    @lombok.Getter @lombok.Setter
    private boolean encounterPreparing;
    /** Personal optical limit. */
    @lombok.Getter
    private final Sight vision=new Sight(100);
    /** Stop approaching players. */
    private boolean blocksPlayers;
    /** Stop approaching non-player actors. */
    private boolean blocksNpcs;
    /** Movement restriction configured for a hostile placement. */
    private SettlementProtection settlement=SettlementProtection.NONE;

    /** Optional world hook for ordinary residents and opponents. */
    private java.util.function.Consumer<Npc> abandon=ignored->{};
    /** First step of a protected return and the last step included in its recovery. */
    private long homeward=-1, recoveredAt;
    /** Exclusive quiet deadline after a verified arrival or spawn. */
    private long quietUntil;
    /** Purpose, identity and count for consecutive actively obstructed movement attempts. */
    private String blockedMovement;
    private Object blockedGoal;
    private int blockedSteps;

    /** @param hook bound world callback when the last opponent leaves */
    public void onAbandon(java.util.function.Consumer<Npc> hook) { abandon=hook; }

    /** @return maximum distance from home for an ordinary pursuit */
    public double pursuitRadius() { return 60; }

    /** Notify the same owning writer synchronously after the last threat is gone. */
    public void lostOpponents() { abandon.accept(this); }

    /** {@inheritDoc} */
    @Override public boolean returning() { return homeward>=0; }

    /** @param tick first step of protected return @return whether a new return began */
    public boolean startReturn(long tick) {
        if (returning() || !alive()) return false;
        homeward=recoveredAt=tick;
        unblocked();
        return true;
    }

    /** @param profile current area recovery @param tick simulation step @param now ledger clock in milliseconds */
    public void recover(HomeRecovery profile,long tick,long now) {
        if (!returning() || tick<=recoveredAt) return;
        int amount=profile.healing(getBook().maximum("Leben"),recoveredAt-homeward,tick-homeward);
        getBook().adjust("Leben",Math.min(amount,getBook().maximum("Leben")-getBook().amount("Leben")),now);
        recoveredAt=tick;
    }

    /** @param until exclusive quiet step after an actual arrival */
    public void reachedHome(long until) {
        homeward=-1;
        quietUntil=until;
        unblocked();
    }

    /** Retire a protected mode before publishing a defeat. */
    public void endReturn() { homeward=-1; }

    /** @param tick current step @return whether initiative is still temporarily disabled */
    public boolean quiet(long tick) { return tick<quietUntil; }

    /** @param until exclusive quiet deadline after this incarnation appears */
    public void quietUntil(long until) { quietUntil=until; }

    /** An actually released hostile action can wake a quiet but otherwise attackable NPC. */
    public void wake() { quietUntil=0; }

    /** A different order or genuine movement prevents a run of blocked attempts. */
    public void unblocked() { blockedSteps=0; blockedMovement=null; blockedGoal=null; }

    /** Retains the threshold while the owning area awaits terrain for an attempted correction.
     * @param movement current movement category @param goal exact identity of the ongoing movement order
     * @param limit configured number of active failures @return whether a checked correction is due
     */
    public boolean obstructed(String movement,Object goal,int limit) {
        if (!movement.equals(blockedMovement) || !goal.equals(blockedGoal)) {
            blockedMovement=movement;
            blockedGoal=goal;
            blockedSteps=0;
        }
        if (blockedSteps<limit) blockedSteps++;
        return blockedSteps>=limit;
    }

    /**
     * @param map authoritative terrain
     * @param name public name
     * @param position validated starting point
     * @param radius ground radius
     */
    public Npc(Terrain map,String name,Point position,double radius) {
        this(map,name,position,radius,new GameCharacter.PlacementId(name));
    }

    /**
     * Associates a named spawn rule independently of the visible name.
     * @param map terrain
     * @param name display label
     * @param position validated starting position
     * @param radius ground radius
     * @param placement stable rule
     */
    public Npc(Terrain map,String name,Point position,double radius,GameCharacter.PlacementId placement) {
        super(map,name,position,radius);
        character=GameCharacter.spawn(placement,this);
    }

    /**
     * Uses only the placement, leaving all personal state on the retired body.
     * @return new occupant of this placement
     */
    public Npc respawn() {
        var next=new Npc(getGeometry(),getName(),threat.home(),getRadius(),character.getPlacement());
        next.avoidSettlement(settlement);
        return next;
    }

    /** Configure a hostile placement to stay outside authored protection.
     * @param protection authored boundary
     * @throws IllegalArgumentException when the existing home or current footprint overlaps it */
    public void avoidSettlement(SettlementProtection protection) {
        if (protection.crosses(getPosition(),getPosition(),getRadius()) || protection.crosses(threat.home(),threat.home(),getRadius()))
            throw new IllegalArgumentException("Feindlicher NPC liegt im Siedlungsschutz.");
        settlement=protection;
    }

    /** @param at proposed placement
     * @return whether the entire footprint is outside its exclusion area */
    boolean outsideSettlement(Point at) { return !settlement.crosses(at,at,getRadius()); }

    @Override public Navigation navigation(Collection<Body> actors) { return navigation(actors,settlement); }

    /** @param actors currently solid bodies
     * @param residence allowed movement area
     * @return planner combining this area's protection with the resident's range */
    Navigation withinResidence(Collection<Body> actors,Population.Range residence) {
        return navigation(actors,settlement,residence);
    }

    /** @return whether this location is blocked at admission */
    public boolean blocksPlayers() { return blocksPlayers; }

    /**
     * @param mover approaching body
     * @return whether this obstacle prevents that body from crossing
     */
    public boolean blocks(Body mover) {
        return alive() && mover.alive() && mover!=this && (mover instanceof Npc ? blocksNpcs : blocksPlayers);
    }

    /**
     * @param players requested player blocking
     * @param npcs requested NPC blocking
     * @param nearby all potentially intersecting bodies
     * @return false when the entire transition must be retried later
     */
    boolean change(boolean players,boolean npcs,Collection<? extends Body> nearby) {
        for (var body : nearby) {
            if (!body.alive() || body==this || !(body instanceof Npc ? npcs : players)) continue;
            if (Navigation.distance(getPosition(),body.getPosition())<getRadius()+body.getRadius()) return false;
        }
        blocksPlayers=players;
        blocksNpcs=npcs;
        return true;
    }
}
