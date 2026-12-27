package de.jadventure.world;

import java.util.Collection;
import org.jadv.protocol.Terrain;
import org.jadv.protocol.Point;

/** Collision policy of an account-world obstacle. Only the simulation thread changes it. */
class Npc extends Body {
    /** Shared actor capabilities, renewed on each respawn. */
    final GameCharacter character;

    /** Transient spawn equipment only. Durable items never enter this stock. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE)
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
    void provision(java.util.List<String> types,boolean enhanced) {
        if (!equipment.pieces().isEmpty()) throw new IllegalStateException("Bereits ausgerüstet");
        var pieces=new java.util.HashMap<String,ItemInstance>();
        for (String type:types) {
            var piece=ItemFactory.issue(type,character.id);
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
    void accept(GameCharacter.CharacterId expected,ItemStock previous,ItemStock proposal) {
        if (!character.accepts(expected) || previous!=equipment || !previous.pieces().keySet().equals(proposal.pieces().keySet())
                || proposal.pieces().values().stream().anyMatch(item->!expected.value().toString().equals(item.owner())))
            throw new IllegalArgumentException("Veraltetes Ziel");
        equipment=proposal;
    }

    /**
     * Projects only visible types for subsequent filtering by the viewer's perception.
     * @return public model keys and types, never private piece identifiers
     */
    java.util.Map<String,String> worn() {
        if (equipment.pieces().isEmpty()) return java.util.Map.of();
        var result=new java.util.HashMap<String,String>();
        for (var item:character.inventory.loadout(equipment).worn())
            if (org.jadv.protocol.Game.ITEM_TYPES.containsKey(item.typeId())) result.put("worn-"+item.typeId(),item.typeId());
        return java.util.Map.copyOf(result);
    }

    /**
     * Uses the same damage definition as player melee.
     * @param strength effective strength
     * @param rear target facing away
     * @return attack for the currently active weapon
     */
    Damage.Attack melee(int strength,boolean rear) {
        for (var item:character.inventory.loadout(equipment).worn()) if (Gear.slots(item).contains("main"))
            return Damage.melee(item.typeId(),strength,training.stats.get(1),rear);
        return Damage.melee("",strength,training.stats.get(1),rear);
    }

    /** Only active opponents can be selected. */
    final Threat threat=new Threat(this);
    /** Personal optical limit. */
    final Sight vision=new Sight(100);
    /** Stop approaching players. */
    private boolean blocksPlayers;
    /** Stop approaching non-player actors. */
    private boolean blocksNpcs;

    /**
     * @param map authoritative terrain
     * @param name public name
     * @param position validated starting point
     * @param radius ground radius
     */
    Npc(Terrain map,String name,Point position,double radius) {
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
    Npc(Terrain map,String name,Point position,double radius,GameCharacter.PlacementId placement) {
        super(map,name,position,radius);
        character=GameCharacter.spawn(placement,this);
    }

    /**
     * Uses only the placement, leaving all personal state on the retired body.
     * @return new occupant of this placement
     */
    Npc respawn() {
        return new Npc(geometry,name,threat.home(),radius,character.placement);
    }

    /** @return whether this location is blocked at admission */
    boolean blocksPlayers() { return blocksPlayers; }

    /**
     * @param mover approaching body
     * @return whether this obstacle prevents that body from crossing
     */
    boolean blocks(Body mover) {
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
            if (Navigation.distance(position,body.position)<radius+body.radius) return false;
        }
        blocksPlayers=players;
        blocksNpcs=npcs;
        return true;
    }
}
