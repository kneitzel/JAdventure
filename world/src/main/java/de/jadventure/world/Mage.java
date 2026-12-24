package de.jadventure.world;

import de.jadventure.world.Training.Art;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.jadv.protocol.Point;

/** Arcane training, personal school choices and released field effects. */
final class Mage {
    /** @param title school action
     * @param level first level
     * @param mana whole mana
     * @param seconds cooldown
     * @return selectable rank */
    private static Art spell(String title,int level,int mana,int seconds) {
        return new Art(title,level,"Mana",mana,seconds);
    }

    /** Available outside specialisation. */
    private static final List<Art> BASIC=List.of(spell("Zauberstab",1,0,2),spell("Frostpfeil",2,12,0),
            spell("Arkanstoß",3,14,4),spell("Barriere",4,20,25),spell("Frostkreis",5,18,18),
            spell("Meditation",6,0,30),spell("Gegenzauber",7,15,20),spell("Flammenfeld",8,24,12),
            spell("Blinzeln",9,18,15),spell("Verwandlung",10,22,20),spell("Arkanstrahl",12,6,0),
            spell("Elementargeist",15,30,90),spell("Geist folgt",15,0,0),spell("Geist greift an",15,0,0),
            spell("Geist hält inne",15,0,0),spell("Magie lösen",20,18,8),spell("Zeitgewinn",30,25,90));
    /** Fire mastery required. */
    private static final List<Integer> MASTERY=List.of(10,25,50,75,100);
    /** Whole cost for each learned fireball. */
    private static final List<Integer> PRICE=List.of(10,18,30,45,65);
    /** Minimum by rank. */
    private static final List<Integer> MIN=List.of(15,30,55,90,140);
    /** Maximum by rank. */
    private static final List<Integer> MAX=List.of(25,45,80,130,200);
    /** Owner state. */
    final Training state;
    /** Permanent mastery, independent of temporary effects. */
    int fire=10;
    /** Current selected action. */
    String action="";
    /** Current personal recipient reference. */
    String key="";
    /** Include additional enemies. */
    boolean extra;
    /** Current invocation count. */
    int paid;
    /** Fixed ground point during preparation. */
    Point ground;
    /** Companion mode. */
    String order="";
    /** Companion recipient. */
    String enemy="";
    /** Next companion attack. */
    long next;

    /** @param state current combatant */
    Mage(Training state) { this.state=state; }

    /** @return authorised spells only */
    List<Art> arts() {
        var list=new ArrayList<Art>();
        for (int i=0;i<PRICE.size();i++) if (fire>=MASTERY.get(i))
            list.add(spell("Feuerball "+(i+1),1,PRICE.get(i),0));
        for (var a:BASIC) if (a.level()<=state.level) list.add(a);
        switch (state.path) {
            case "Feuermagier" -> list.addAll(state.variants(spell("Flammenstoß",15,22,12)));
            case "Frostmagier" -> list.addAll(state.variants(spell("Eislanze",15,15,6)));
            case "Arkanist" -> list.addAll(state.variants(spell("Arkane Welle",15,20,10)));
            default -> { }
        }
        return list;
    }

    /** @param name action name
     * @return locking school separate from damage type */
    static String school(String name) {
        if (name.startsWith("Feuer") || name.startsWith("Flammen")) return "fire";
        if (name.startsWith("Frost") || name.startsWith("Eis")) return "frost";
        return "arcane";
    }

    /** @param name selected action
     * @return maximum reach or zero for self */
    int range(String name) {
        if (name.startsWith("Feuerball")) return 25;
        return switch (name) {
            case "Frostpfeil","Flammenstoß" -> 25;
            case "Eislanze" -> state.level>=50?25:20;
            case "Arkanstoß" -> 18;
            case "Arkane Welle" -> 10;
            case "Arkanstrahl","Zauberstab","Magie lösen","Gegenzauber","Verwandlung","Geist greift an" -> 20;
            default -> 0;
        };
    }

    /** @param key selected exact name
     * @param random simulation stream
     * @return fixed offensive value before resistance */
    long power(String key,RandomGenerator random) {
        int intellect=state.stats.get(3);
        if (key.startsWith("Feuerball")) {
            int rank=key.charAt(key.length()-1)-'1';
            return random.nextInt(MIN.get(rank),MAX.get(rank)+1)*10000L+intellect*6000L;
        }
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
    void start(UUID id,Art art,Body recipient,long tick,long now) {
        String name=art.scope();
        int windup=name.startsWith("Feuerball")?30:switch (name) {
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
        var owner=state.owner;
        if (owner.book.pending()!=null) throw new IllegalArgumentException("Vorbereitung läuft");
        owner.book.technique=grant;
        owner.spells.start(id,definition,recipient,tick,now);
        action=name;
        paid=0;
        state.remember(id,art.title());
    }
}
