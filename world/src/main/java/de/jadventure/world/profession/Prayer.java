package de.jadventure.world.profession;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Spells;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.profession.Training.Art;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;

/** Prepared action shared by priests and paladins. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class Prayer {
    /** Training authority. */
    final Training state;
    /** Spell being prepared. */
    @lombok.Getter
    private String action="";
    /** Original recipient. */
    @lombok.Getter
    private Body target;
    /** Current hostile reference. */
    @lombok.Getter
    private String reference;
    /** Ground selection. */
    @lombok.Getter
    private Point ground;
    /** Snapshot of the offered life. */
    @lombok.Getter
    private UUID death;
    /** Current encounter at start of preparation. */
    @lombok.Getter
    private UUID attempt;
    /** Current team at start of preparation. */
    @lombok.Getter
    private UUID group;
    /** Deadline to publish when a channel ends. */
    @lombok.Getter
    private long cooldown;
    /** First committed application. */
    @lombok.Getter
    private long started;
    /** Bound once at preparation, retained for channel ticks. */
    private ClassProfile.Rank rank;

    /** Capture the original target and encounter before testing the cast.
     * @param name ability
     * @param recipient selected body
     * @param hostile hostile reference
     * @param point selected ground
     * @param team original team
     * @param encounter original attempt */
    public void prepare(String name,Body recipient,String hostile,Point point,UUID team,UUID encounter) {
        action=name;
        target=recipient;
        reference=hostile;
        ground=point;
        group=team;
        attempt=encounter;
        death=recipient.getBook().getLife().saved().death();
        rank=state.rank(name);
    }

    /** @param now time of first application */
    public void markStarted(long now) { if (started==0) started=Math.max(1,now); }

    /** Deadline was published. */
    public void clearCooldown() { cooldown=0; }

    /** @return recipient range in metres */
    public int reach() { return rank!=null?rank.range():state.job().equals("PALADIN")?15:range(action); }

    /** @param name spell
     * @return offensive targeting */
    public static boolean harmful(String name) { return List.of("Lichtfunke","Stille","Schattenmal","Seelenband").contains(name); }

    /** @param name spell
     * @return requires dead recipient */
    public static boolean raises(String name) { return name.equals("Wiederbelebung") || name.equals("Rückruf"); }

    /** @param name spell
     * @return metres */
    public static int range(String name) {
        return switch (name) {
            case "Erneuerung","Schutzwort","Heilwelle","Lichtfunke" -> 25;
            case "Rückruf" -> 15;
            default -> 20;
        };
    }

    /** @return fixed direct healing before recipient limits */
    public long direct() {
        if (rank!=null) return rank.effect().power(rank.base(),state);
        int base=action.equals("Schnelle Hilfe")?15:25;
        return (base+state.stats.get(4))*(state.path.equals("Heiler")?11000L:10000L);
    }

    /** @param id request
     * @param art exact action
     * @param recipient confirmed initial target
     * @param tick simulation step
     * @param now real milliseconds */
    public void start(UUID id,Art art,Body recipient,long tick,long now) {
        String name=art.scope();
        int delay=rank!=null?30:switch (name) {
            case "Lichtfunke","Bann" -> 30;
            case "Gruppenheilung","Heilwelle" -> 40;
            case "Gebet","Seelenband" -> 20;
            case "Wiederbelebung" -> state.job.equals("PALADIN")?160:120;
            case "Rückruf" -> 80;
            default -> 0;
        };
        var caster=state.getOwner();
        if (caster.getBook().pending()!=null) throw new IllegalArgumentException("Vorbereitung läuft");
        int count=name.equals("Gebet")?4:name.equals("Seelenband")?3:1;
        int cost=state.cost(art,tick);
        var grant=new Abilities.Grant("Gebet",name,1,false,cost==0?Map.of():Map.of("Mana",cost*1000),
                name,count==1?art.delay():0,false);
        var spell=new Spells.Definition(grant.key(),name.equals("Seelenband") || name.equals("Schattenmal")?"shadow":"holy",
                Spells.Shape.BOLT,delay,count,20,1,rank==null?range(name):rank.range(),0,1,true);
        caster.getBook().setTechnique(grant);
        caster.getSpells().start(id,spell,raises(name)?caster:recipient,tick,now);
        started=name.equals("Gebet")?Math.max(1,now):0;
        cooldown=count>1?art.delay():0;
        state.remember(id,art.title());
    }
}
