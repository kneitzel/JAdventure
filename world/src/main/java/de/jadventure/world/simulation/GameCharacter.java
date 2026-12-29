package de.jadventure.world.simulation;

import de.jadventure.world.combat.Body;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.Inventory;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.simulation.model.CharacterId;
import java.util.UUID;

/** Shared actor state. The body owns movement, abilities, effects and the action channel. */
public final class GameCharacter {
    /**
     * Named placement relative to the owning activation, retained across respawn.
     * @param key stable placement key
     */
    public record PlacementId(String key) {}

    /**
     * A merchant incarnation and its last interruption of business.
     * The worker can observe withdrawal without retaining the merchant or the simulation.
     */
    @lombok.RequiredArgsConstructor
    @lombok.Getter
    @lombok.experimental.Accessors(fluent=true)
    @lombok.EqualsAndHashCode(exclude="valid")
    public static final class Counter {
        /** Incarnation granting access. */
        private final CharacterId seller;
        /** Private offer sequence at admission. */
        private final long revision;
        /** Withdrawal is irreversible for this revision. */
        private volatile boolean valid=true;
    }

    /** One live offer revision per visitor. Removed on departure, loss of eligibility or combat. */
    private final java.util.Map<UUID,Counter> counters=new java.util.HashMap<>();
    /** Unique within this seller's life, including after a visitor returns. */
    private long revision;

    /** Records a successful hostile action on this incarnation. */
    public void attacked() {
        counters.values().forEach(terms->terms.valid=false);
        counters.clear();
    }

    /** Invalidate outstanding terms for one customer.
     * @param visitor customer leaving or losing permission */
    public void withdraw(UUID visitor) {
        var terms=counters.remove(visitor);
        if (terms!=null) terms.valid=false;
    }

    /** Check whether the current terms need observation.
     * @param visitor local customer
     * @return whether the seller has outstanding terms for this visitor */
    public boolean offered(UUID visitor) { return counters.containsKey(visitor); }

    /**
     * Issues terms only for a living merchant outside combat.
     * @param visitor current local customer
     * @return current counter identity
     * @throws IllegalArgumentException while the seller is unavailable
     */
    public Counter counter(UUID visitor) {
        if (placement==null || !body.alive() || body.getCombat().session()!=null)
            throw new IllegalArgumentException("Handel unterbrochen");
        return counters.computeIfAbsent(visitor,ignored->new Counter(id,revision++));
    }

    /** Single identity for the life of this body. */
    @lombok.Getter
    private final CharacterId id;
    /** Locomotion, resources and current action state. */
    private final Body body;
    /** Owner-specific operations on the current stock, never a second ledger. */
    @lombok.Getter
    private final Inventory inventory;
    /** Null for player control, otherwise the placement responsible for this incarnation. */
    @lombok.Getter
    private final PlacementId placement;

    /**
     * Composes actor capabilities without retaining other actors.
     * @param id verified hero or new incarnation
     * @param body exclusively owned body
     * @param placement durable spawn rule for NPC control
     */
    private GameCharacter(CharacterId id,Body body,PlacementId placement) {
        this.id=id;
        this.body=body;
        this.placement=placement;
        inventory=new Inventory(id);
    }

    /**
     * Restores a player without minting another identity.
     * @param owner durable hero identifier
     * @param body new body
     * @return player control for this visit
     */
    public static GameCharacter player(UUID owner,Body body) {
        return new GameCharacter(new CharacterId(owner),body,null);
    }

    /**
     * Creates a new incarnation for a placement. No action, timer or possession is copied.
     * @param placement placement in this simulation
     * @param body freshly created body
     * @return NPC control for the new incarnation
     */
    public static GameCharacter spawn(PlacementId placement,Body body) {
        return new GameCharacter(new CharacterId(UUID.randomUUID()),body,placement);
    }

    /**
     * Rechecks an action at the owning simulation boundary.
     * @param expected intended incarnation
     * @return whether the living target is still the intended actor
     */
    public boolean accepts(CharacterId expected) { return id.equals(expected) && body.alive(); }

    /**
     * Computes a complete equipment proposal without publishing unconfirmed changes.
     * @param current authoritative stock
     * @param piece selected individual
     * @param limits current independent capacity
     * @param fighting restrict changes to weapon slots
     * @return the complete proposal including displaced pieces
     * @throws IllegalArgumentException on invalid ownership or layout
     */
    public ItemStock equip(ItemStock current,ItemInstance piece,Packing.Limits limits,boolean fighting) {
        return equip(current,piece,limits,fighting,null);
    }

    /** @param current authoritative stock @param piece selected individual @param limits independent capacity
     * @param fighting hand actions only @param wearer optional personal layout valuation
     * @return the complete proposal before confirmation */
    public ItemStock equip(ItemStock current,ItemInstance piece,Packing.Limits limits,boolean fighting,Gear.Wearer wearer) {
        if (!body.alive()) throw new IllegalArgumentException("Figur nicht aktiv");
        return inventory.equip(current,new Inventory.ItemId(UUID.fromString(piece.id())),limits,fighting,wearer);
    }
}
