package de.jadventure.world;

import de.jadventure.world.Training.Art;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.Point;

/** Priest curriculum and original beneficiary of a prepared action. */
final class Priest {
    /** Training authority. */
    final Training state;
    /** Spell being prepared. */
    String action="";
    /** Original recipient. */
    Body target;
    /** Current hostile reference. */
    String reference;
    /** Ground selection. */
    Point ground;
    /** Snapshot of the offered life. */
    UUID death;
    /** Current encounter at start of preparation. */
    UUID attempt;
    /** Current team at start of preparation. */
    UUID group;
    /** Deadline to publish when a channel ends. */
    long cooldown;
    /** First committed application. */
    long started;
    /** Base healing proficiency. */
    int healing=15;

    /** @param state caster */
    Priest(Training state) { this.state=state; }

    /** @param name exact prayer
     * @param level first level
     * @param price whole mana
     * @param seconds cooldown
     * @return selectable action */
    private static Art prayer(String name,int level,int price,int seconds) { return new Art(name,level,"Mana",price,seconds); }

    /** Basic learning gates. */
    private static final List<Art> BASIC=List.of(prayer("Lichtfunke",1,10,0),prayer("Erneuerung",2,18,0),
            prayer("Schutzwort",3,20,8),prayer("Schattenmal",4,15,6),prayer("Schnelle Hilfe",5,22,6),
            prayer("Reinigung",6,12,5),prayer("Gebet",7,0,90),prayer("Stille",8,16,15),
            prayer("Gruppenheilung",9,35,12),prayer("Wiederbelebung",10,40,0),prayer("Heilkreis",12,30,25),
            prayer("Bann",15,20,12),prayer("Rettungsgebet",20,30,180),prayer("Rückruf",30,65,600));
    /** Healing thresholds. */
    private static final List<Integer> TRAINED=List.of(15,30,50,75,100);
    /** Mana by rank. */
    private static final List<Integer> COST=List.of(15,23,34,48,65);
    /** Healing before wisdom. */
    private static final List<Integer> BASE=List.of(25,50,85,135,200);

    /** @return exact ranks, milestones and alternatives */
    List<Art> arts() {
        var list=new ArrayList<Art>();
        for (int i=0;i<5;i++) if (healing>=TRAINED.get(i)) list.add(prayer("Grundheilung "+(i+1),1,COST.get(i),0));
        for (var a:BASIC) if (a.level()<=state.level) list.add(a);
        switch (state.path) {
            case "Heiler" -> list.addAll(state.variants(prayer("Heilwelle",15,32,15)));
            case "Bewahrer" -> list.addAll(state.variants(prayer("Zuflucht",15,32,25)));
            case "Schattenpriester" -> list.addAll(state.variants(prayer("Seelenband",15,7,12)));
            default -> { }
        }
        return list;
    }

    /** @param name spell
     * @return offensive targeting */
    static boolean harmful(String name) { return List.of("Lichtfunke","Stille","Schattenmal","Seelenband").contains(name); }

    /** @param name spell
     * @return requires dead recipient */
    static boolean raises(String name) { return name.equals("Wiederbelebung") || name.equals("Rückruf"); }

    /** @param name spell
     * @return metres */
    static int range(String name) {
        if (name.startsWith("Handauflegen")) return 15;
        if (name.startsWith("Grundheilung")) return 25;
        return switch (name) {
            case "Erneuerung","Schutzwort","Heilwelle","Lichtfunke" -> 25;
            case "Rückruf" -> 15;
            default -> 20;
        };
    }

    /** @return fixed direct healing before recipient limits */
    long direct() {
        if (action.startsWith("Handauflegen")) return state.paladin.heal(action);
        int base=action.startsWith("Grundheilung")?BASE.get(action.charAt(action.length()-1)-'1'):action.equals("Schnelle Hilfe")?15:25;
        return (base+state.stats.get(4))*(state.path.equals("Heiler")?11000L:10000L);
    }

    /** @param id request
     * @param art exact action
     * @param recipient confirmed initial target
     * @param tick simulation step
     * @param now real milliseconds */
    void start(UUID id,Art art,Body recipient,long tick,long now) {
        String name=art.scope();
        int delay=name.startsWith("Grundheilung") || name.startsWith("Handauflegen")?30:switch (name) {
            case "Lichtfunke","Bann" -> 30;
            case "Gruppenheilung","Heilwelle" -> 40;
            case "Gebet","Seelenband" -> 20;
            case "Wiederbelebung" -> state.job.equals("PALADIN")?160:120;
            case "Rückruf" -> 80;
            default -> 0;
        };
        var caster=state.owner;
        if (caster.book.pending()!=null) throw new IllegalArgumentException("Vorbereitung läuft");
        int count=name.equals("Gebet")?4:name.equals("Seelenband")?3:1;
        int cost=state.cost(art,tick);
        var grant=new Abilities.Grant("Gebet",name,1,false,cost==0?Map.of():Map.of("Mana",cost*1000),
                name,count==1?art.delay():0,false);
        var spell=new Spells.Definition(grant.key(),name.equals("Seelenband") || name.equals("Schattenmal")?"shadow":"holy",
                Spells.Shape.BOLT,delay,count,20,1,range(name),0,1,true);
        caster.book.technique=grant;
        caster.spells.start(id,spell,raises(name)?caster:recipient,tick,now);
        started=name.equals("Gebet")?Math.max(1,now):0;
        cooldown=count>1?art.delay():0;
        action=name;
        target=recipient;
        death=recipient.book.life.saved().death();
        state.remember(id,art.title());
    }
}
