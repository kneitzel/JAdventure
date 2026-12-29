package de.jadventure.world.profession;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Spells;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.profession.Training.Art;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.jadv.protocol.terrain.Point;

/** Arcane training, personal school choices and released field effects. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class Mage {
    /** Owner state. */
    final Training state;
    /** Permanent mastery, independent of temporary effects. */
    @lombok.Getter @lombok.Setter
    private int fire=10;
    /** Current selected action. */
    String action="";

    /** @return current selected action */
    public String action() { return action; }
    /** Current personal recipient reference. */
    @lombok.Getter @lombok.Setter
    private String key="";
    /** Include additional enemies. */
    @lombok.Getter @lombok.Setter
    private boolean extra;
    /** Current invocation count. */
    @lombok.Getter @lombok.Setter
    private int paid;
    /** Fixed ground point during preparation. */
    @lombok.Getter @lombok.Setter
    private Point ground;
    /** Companion mode. */
    @lombok.Getter @lombok.Setter
    private String order="";
    /** Companion recipient. */
    @lombok.Getter @lombok.Setter
    private String enemy="";
    /** Next companion attack. */
    @lombok.Getter @lombok.Setter
    private long next;

    /** @param name action name
     * @return a configured fireball rank */
    public static boolean fireball(String name) {
        var rank=ClassProfile.of("MAGE").rank(name);
        return rank!=null && rank.effect()==ClassProfile.Effect.FIREBALL;
    }

    /** @param name action name
     * @return locking school separate from damage type */
    public static String school(String name) {
        if (fireball(name) || name.startsWith("Feuer") || name.startsWith("Flammen")) return "fire";
        if (name.startsWith("Frost") || name.startsWith("Eis")) return "frost";
        return "arcane";
    }

    /** @param name selected action
     * @return maximum reach or zero for self */
    public int range(String name) {
        var rank=ClassProfile.of("MAGE").rank(name);
        if (rank!=null) return rank.range();
        return switch (name) {
            case "Frostpfeil","Flammenstoß" -> 25;
            case "Eislanze" -> state.getLevel()>=50?25:20;
            case "Arkanstoß" -> 18;
            case "Arkane Welle" -> 10;
            case "Arkanstrahl","Zauberstab","Magie lösen","Gegenzauber","Verwandlung","Geist greift an" -> 20;
            default -> 0;
        };
    }

    /** @param key selected exact name
     * @param random simulation stream
     * @return fixed offensive value before resistance */
    public long power(String key,RandomGenerator random) {
        int intellect=state.stats.get(3);
        var rank=ClassProfile.of("MAGE").rank(key);
        if (rank!=null) return rank.effect().power(random.nextInt(rank.base(),rank.maximum()+1),state);
        return switch (key) {
            case "Frostpfeil" -> random.nextInt(12,19)*10000L+intellect*5000L;
            case "Eislanze" -> random.nextInt(16,23)*10000L+intellect*5000L;
            case "Arkanstoß" -> random.nextInt(11,18)*10000L+intellect*4000L;
            case "Arkane Welle" -> random.nextInt(15,21)*10000L+intellect*4500L;
            case "Arkanstrahl" -> 90000L+intellect*3000L;
            case "Flammenstoß" -> power("Feuerball 1",random)*6/10;
            case "Flammenfeld" -> 50000L+intellect*1000L;
            default -> random.nextInt(6,10)*10000L+intellect*2500L;
        };
    }

    /** @param id verified request
     * @param art authorised choice
     * @param recipient exact initial recipient
     * @param tick step
     * @param now real milliseconds */
    public void start(UUID id,Art art,Body recipient,long tick,long now) {
        String name=art.scope();
        int windup=fireball(name)?30:switch (name) {
            case "Frostpfeil","Verwandlung" -> 30;
            case "Elementargeist","Flammenfeld" -> 40;
            case "Arkanstrahl","Meditation" -> 20;
            default -> 0;
        };
        int count=name.equals("Arkanstrahl") || name.equals("Meditation")?4:1;
        var shape=name.equals("Elementargeist")?Spells.Shape.SPIRIT:Spells.Shape.BOLT;
        int cost=state.cost(art,tick);
        var grant=new Abilities.Grant("Magie",name,1,false,cost==0?Map.of():Map.of("Mana",cost*1000),name,art.delay(),false);
        var definition=new Spells.Definition(grant.key(),school(name),shape,windup,count,
                shape==Spells.Shape.SPIRIT?600:20,1,range(name),0,1,!name.equals("Zauberstab"));
        var owner=state.getOwner();
        if (owner.getBook().pending()!=null) throw new IllegalArgumentException("Vorbereitung läuft");
        owner.getBook().setTechnique(grant);
        owner.getSpells().start(id,definition,recipient,tick,now);
        action=name;
        paid=0;
        state.remember(id,art.title());
    }
}
