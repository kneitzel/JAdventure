package de.jadventure.world;

import de.jadventure.world.Training.Art;
import java.util.ArrayList;
import java.util.List;
import org.jadv.protocol.Point;

/** Holy training and its independently timed contributions. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Paladin {
    /** Training authority. */
    final Training state;
    /** Selected aura or empty when switched off. */
    String aura="";
    /** Earliest switch. */
    long change;
    /** Protected group member. */
    Body bond;
    /** Start for stable tie breaks. */
    long since;
    /** Holy healing recipient. */
    Body bridge;
    /** First step permitting a new healing transfer. */
    long transfer;
    /** Personal judgement target. */
    Body marked;
    /** Fixed consecration. */
    Point ground;
    /** Next pulse. */
    long due;
    /** Extra hostile targets permitted. */
    boolean extra;

    /** @param tick current world step
     * @return whether the original consecration still owns a due pulse */
    boolean pulseDue(long tick) {
        if (!state.has("Weihe",tick)) ground=null;
        if (ground==null || tick<due) return false;
        due+=20;
        return true;
    }
    /** @param key exact blessing
     * @param now real milliseconds
     * @return strongest active contribution, never more than one */
    boolean blessed(String key,long now) {
        return state.owner.book.gifts.values().stream().anyMatch(g->g.until()>now && g.kind().equals(key));
    }

    /** @param name action
     * @param level first available
     * @param price whole mana
     * @param seconds deadline
     * @return exact learned action */
    private static Art holy(String name,int level,int price,int seconds) { return new Art(name,level,"Mana",price,seconds); }

    /** Common techniques. */
    private static final List<Art> BASIC=List.of(holy("Heiliger Hieb",1,8,4),new Art("Deckung",1,"Ausdauer",0,0),
            holy("Aura der Standhaftigkeit",2,0,0),holy("Urteil",3,12,8),new Art("Herausforderung",4,"Ausdauer",0,8),
            holy("Segen der Kraft",5,10,0),holy("Reinigung",6,12,8),new Art("Schildstoß",7,"Ausdauer",15,12),
            holy("Schutzbund",8,18,30),holy("Weihe",9,20,18),holy("Aura der Zuversicht",10,0,0),
            holy("Segen der Weisheit",12,10,0),holy("Zuflucht des Lichts",15,20,90),holy("Aura des Eifers",18,0,0),
            holy("Wiederbelebung",20,50,0),holy("Opfer des Lichts",30,0,180));
    /** First usable skill. */
    private static final int[] SKILL={10,25,50,75,100};
    /** Base healing. */
    private static final int[] HEAL={18,36,65,105,150};
    /** Mana by rank. */
    private static final int[] COST={15,22,32,45,60};

    /** @return choices with shared cooldown variants */
    List<Art> arts() {
        var list=new ArrayList<Art>();
        for (int i=0;i<5;i++) if (state.priest.healing>=SKILL[i]) list.add(holy("Handauflegen "+(i+1),1,COST[i],0));
        for (var art:BASIC) if (state.level>=art.level()) list.add(art);
        switch (state.path) {
            case "Beschützer" -> list.addAll(state.variants(holy("Schutzgelöbnis",15,15,45)));
            case "Lichtbringer" -> list.addAll(state.variants(holy("Lichtbrücke",15,15,30)));
            default -> { }
        }
        return list;
    }

    /** @param rank exact chosen rank
     * @return direct healing offered in fixed point */
    long heal(String rank) {
        long raw=10000L*(HEAL[rank.charAt(rank.length()-1)-'1']+state.stats.get(4))+2500L*state.stats.get(0);
        return state.path.equals("Lichtbringer")?Damage.scale(raw,11000):raw;
    }

    /** @param name attack
     * @param weapon equipped type
     * @param rear behind defender
     * @param bonus personal judgement consumed only on hit
     * @return shared reaction with independent immunity */
    Damage.Attack strike(String name,String weapon,boolean rear,boolean bonus) {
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
