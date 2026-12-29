package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;

/** Short-lived companion with no independent reward claim. */
public final class Spirit extends Npc {
    /** Original caster. */
    private final Body owner;

    /** @param owner controlling actor
     * @param name display name */
    public Spirit(Body owner,String name) {
        super(owner.getGeometry(),name,owner.getPosition(),.25);
        this.owner=owner;
    }

    /** {@inheritDoc} */
    @Override public Body responsible() { return owner; }

    /** {@inheritDoc} */
    @Override public String drawIdentity() { return "companion/"+owner.drawIdentity(); }
}
