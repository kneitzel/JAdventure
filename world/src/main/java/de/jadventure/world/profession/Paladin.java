package de.jadventure.world.profession;

import de.jadventure.world.combat.Actions;
import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Combat;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.combat.model.Damage;
import java.util.ArrayList;
import org.jadv.protocol.terrain.Point;

/** Holy training and its independently timed contributions. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class Paladin {
    /** Training authority. */
    final Training state;
    /** Credit a valid bridge once per second after a direct holy hit.
     * @param loss effective damage
     * @param step current step
     * @param policy current group permissions
     * @param heal enqueue healing for simultaneous settlement */
    void transfer(long loss,long step,Combat.Policy policy,java.util.function.ObjLongConsumer<Body> heal) {
        var source=state.getOwner();
        if (bridge!=null && state.has("Lichtbrücke",step) && step>=transfer && bridge.alive()
                && policy.allies().test(source.getHero(),bridge.getHero())
                && Navigation.distance(source.getPosition(),bridge.getPosition())<=15
                && source.getActions().reaches(bridge,new Actions.Weapon("",15,0,1,1,0))) {
            heal.accept(bridge,Damage.scale(loss,state.getLevel()>=50?3500:2500));
            transfer=step+20;
        }
    }

    /** Selected aura or empty when switched off. */
    @lombok.Getter @lombok.Setter
    private String aura="";
    /** Earliest switch. */
    @lombok.Getter @lombok.Setter
    private long change;
    /** Protected group member. */
    @lombok.Getter @lombok.Setter
    private Body bond;
    /** Start for stable tie breaks. */
    @lombok.Getter @lombok.Setter
    private long since;
    /** Holy healing recipient. */
    @lombok.Getter @lombok.Setter
    private Body bridge;
    /** First step permitting a new healing transfer. */
    @lombok.Getter @lombok.Setter
    private long transfer;
    /** Personal judgement target. */
    @lombok.Getter @lombok.Setter
    private Body marked;
    /** Fixed consecration. */
    @lombok.Getter @lombok.Setter
    private Point ground;
    /** Next pulse. */
    @lombok.Getter @lombok.Setter
    private long due;
    /** Extra hostile targets permitted. */
    @lombok.Getter @lombok.Setter
    private boolean extra;

    /** @param tick current world step
     * @return whether the original consecration still owns a due pulse */
    public boolean pulseDue(long tick) {
        if (!state.has("Weihe",tick)) ground=null;
        if (ground==null || tick<due) return false;
        due+=20;
        return true;
    }
    /** @param key exact blessing
     * @param now real milliseconds
     * @return strongest active contribution, never more than one */
    public boolean blessed(String key,long now) {
        return state.getOwner().getBook().gifts().stream().anyMatch(g->g.until()>now && g.kind().equals(key));
    }

    /** @param name attack
     * @param weapon equipped type
     * @param rear behind defender
     * @param bonus personal judgement consumed only on hit
     * @return shared reaction with independent immunity */
    public Damage.Attack strike(String name,String weapon,boolean rear,boolean bonus) {
        var parts=new ArrayList<Damage.Part>();
        int strength=state.stats.get(0),wisdom=state.stats.get(4);
        if (name.equals("Urteil")) parts.add(new Damage.Part("holy",12,18,3000L*(strength+wisdom),false,false,true));
        else {
            parts.addAll(Damage.melee(weapon,strength,state.stats.get(1),rear).parts());
            long holy=50000L+4000L*wisdom;
            parts.add(new Damage.Part("holy",0,0,bonus?holy*3/2:holy,false,false,true));
        }
        return new Damage.Attack(parts,0,false,500,15000,0,0,rear);
    }
}
