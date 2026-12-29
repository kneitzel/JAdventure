package de.jadventure.world.profession;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Combat;
import java.util.function.ObjLongConsumer;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Terrain;

/** A participant whose combat decisions depend on a personal training record. */
public class TrainedBody extends Body {
    /** Training belongs to one incarnation. */
    @lombok.Getter
    private final Training training=new Training(this);

    /** @param terrain collision map
     * @param name display name
     * @param position starting point
     * @param radius collision radius */
    public TrainedBody(Terrain terrain,String name,Point position,double radius) {
        super(terrain,name,position,radius);
    }

    /** {@inheritDoc} */
    @Override public int combatLevel() { return training.getLevel(); }

    /** {@inheritDoc} */
    @Override protected int switchSteps() { return training.getWarrior().switchSteps(); }

    /** {@inheritDoc} */
    @Override protected int attackSpeed(long step) {
        return 100+(training.getWarrior().trained("Berserker",10)?10:0)+(training.has("Raserei",step)?20:0);
    }

    /** {@inheritDoc} */
    @Override protected void holyHit(long loss,long step,Combat.Policy policy,ObjLongConsumer<Body> heal) {
        training.getPaladin().transfer(loss,step,policy,heal);
    }
}
