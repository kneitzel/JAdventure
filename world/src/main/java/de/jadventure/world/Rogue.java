package de.jadventure.world;

import de.jadventure.world.Training.Art;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.Point;

/** Personal rogue actions. Detection is always computed by the observer. */
final class Rogue {
    /** Training authority. */
    final Training state;
    /** Voluntary concealment. */
    boolean sneaking;
    /** Permanent skill. */
    int stealth=10;
    /** Optional quiver refill. */
    boolean reload;
    /** Last selected standard ammunition. */
    Packing.Lot choice;
    /** Armed trap location. */
    Point trap;
    /** Arming step. */
    long armed;
    /** Hunter's mark. */
    Body marked;
    /** Allow additional hostiles. */
    boolean extra;
    /** Private original observation. */
    String reference;
    /** Pending action. */
    Art art;
    /** Exact ammunition stack. */
    String ammo;
    /** Release position. */
    Point origin;
    /** Selected weapon instance. */
    String weapon;
    /** Held finishing points. */
    int spent;
    /** Next independent off-hand attack. */
    long secondary;

    /** @param state combatant */
    Rogue(Training state) { this.state=state; }

    /** @param name exact title
     * @param level first level
     * @param price whole energy
     * @param seconds shared cooldown
     * @return selectable action */
    private static Art skill(String name,int level,int price,int seconds) { return new Art(name,level,"Energie",price,seconds); }

    /** Common actions. */
    private static final List<Art> BASIC=List.of(skill("Schneller Schnitt",1,25,0),skill("Abschlussstoß",1,25,0),
            skill("Schleichen",2,0,0),skill("Hinterhalt",3,35,0),skill("Gezielter Schuss",4,25,0),
            skill("Köcher nachladen",4,0,0),skill("Tritt",5,15,15),new Art("Fluchtsprung",6,"Ausdauer",20,12),
            skill("Giftauftrag",7,10,0),skill("Fesseltritt",8,20,10),skill("Schlingenfalle",9,25,15),
            skill("Finte",10,20,30),skill("Blutung",12,25,0),skill("Rauchbombe",15,30,90),
            skill("Pfeilfächer",20,35,12),skill("Konzentration",30,0,90));

    /** @return available training */
    List<Art> arts() {
        var list=new ArrayList<Art>();
        for (var a:BASIC) if (a.level()<=state.level) list.add(a);
        switch (state.path) {
            case "Assassine" -> list.addAll(state.variants(skill("Giftklinge",15,20,20)));
            case "Duellant" -> list.addAll(state.variants(skill("Riposte",15,15,4)));
            case "Waldläufer" -> list.addAll(state.variants(skill("Waldläufermarke",15,15,20)));
            default -> { }
        }
        return list;
    }

    /** @param distance observer separation
     * @param tick current step
     * @return visibility multiplier in thousandths, no information about other observers */
    int factor(double distance,long tick) {
        if (state.has("Rauchbombe",tick)) return 200;
        return sneaking && distance>1.5?600-3*Math.clamp(stealth,0,100):1000;
    }

    /** Voluntary action or actual received damage. */
    void reveal() { sneaking=false; state.active.remove("Rauchbombe"); }

    /** @param target original body
     * @param attacker origin
     * @return within rear 120 degrees, excluding coincidence */
    static boolean rear(Body target,Body attacker) {
        double x=attacker.position.x()-target.position.x(),y=attacker.position.y()-target.position.y();
        if (x==0 && y==0) return false;
        return Math.abs(Math.IEEEremainder(Math.toDegrees(Math.atan2(x,-y))-target.heading-180,360))<=60;
    }

    /** @param action exact action
     * @return whether the action releases a projectile */
    static boolean ranged(String action) { return action.equals("Gezielter Schuss") || action.equals("Pfeilfächer"); }

    /** @param action selected attack
     * @return allowed reach */
    double reach(String action) {
        return switch (action) {
            case "Gezielter Schuss","Waldläufermarke" -> state.path.equals("Waldläufer")?35:30;
            case "Pfeilfächer" -> 20;
            case "Finte" -> 10;
            default -> 1.5;
        };
    }

    /** @param action attack name
     * @param target original enemy
     * @param tick current simulation step
     * @return attack factor prior to defence in basis points */
    int ratio(String action,Body target,long tick) {
        int base=switch (action) {
            case "Hinterhalt" -> (rear(target,state.owner)?200:150)*(state.path.equals("Assassine")?115:100);
            case "Abschlussstoß" -> 7000+4000*spent;
            case "Blutung" -> 6000+5000*spent;
            case "Riposte" -> 14000;
            case "Gezielter Schuss" -> 11000;
            case "Pfeilfächer" -> 7500;
            default -> 9000;
        };
        return ranged(action) && marked==target && state.has("Waldläufermarke",tick)?base*110/100:base;
    }

    /** @param action selected attack
     * @param request invocation
     * @param tick current step
     * @param now UTC milliseconds */
    void reserve(Art action,UUID request,long tick,long now) {
        var book=state.owner.book;
        boolean finish=action.scope().equals("Abschlussstoß") || action.scope().equals("Blutung");
        int points=finish?book.available("Kombopunkte")/1000:0;
        if (finish && points==0 || book.pending()!=null) throw new IllegalArgumentException("Keine freie Kombination");
        int energy=state.cost(action,tick)*1000;
        var costs=finish?Map.of("Energie",energy,"Kombopunkte",points*1000):Map.of("Energie",energy);
        var grant=new Abilities.Grant("Technik",action.title(),1,false,costs,action.scope(),action.delay(),false);
        book.technique=grant;
        book.prepare(request,grant.key(),now,tick+(action.scope().equals("Gezielter Schuss")?20:1));
        origin=state.owner.position;
        spent=points;
        art=action;
        state.remember(request,action.title());
    }

    /** @param stock current ledger
     * @param hero verified owner
     * @param key selected exact stack
     * @param count released arrows or doses
     * @return updated inventory without transferring ownership */
    static ItemStock consume(ItemStock stock,UUID hero,String key,int count) {
        var item=stock.pieces().get(key);
        if (item==null || !hero.toString().equals(item.owner()) || item.lot()==null || item.units()<count
                || count<1 || Custody.stored(item) || item.guard()!=null && (item.guard().locked() || item.guard().trading()))
            throw new IllegalArgumentException("Kein Vorrat");
        var next=new LinkedHashMap<>(stock.pieces());
        if (count==item.units()) next.remove(key);
        else next.put(key,item.portion(key,item.owner(),item.units()-count).placed(item.equipped(),item.place()).guarded(item.guard()));
        return new ItemStock(stock.spawns(),next,stock.vacant());
    }

    /** @param stock immutable prior
     * @param hero owner
     * @param blade exact weapon
     * @param dose inventory material
     * @param now UTC milliseconds
     * @return one transaction consuming a dose and replacing the application */
    static ItemStock coat(ItemStock stock,UUID hero,ItemInstance blade,ItemInstance dose,long now) {
        if (!dose.typeId().equals("poison") || !hero.toString().equals(blade.owner()) || !blade.equipped()
                || blade.craft()==null || !List.of("sword","dagger").contains(blade.typeId()))
            throw new IllegalArgumentException("Gift oder Klinge fehlt");
        var after=consume(stock,hero,dose.id(),1);
        var pieces=new LinkedHashMap<>(after.pieces());
        pieces.put(blade.id(),blade.crafted(blade.craft().coat(new Craft.Coating(20,now+1800000))));
        return new ItemStock(stock.spawns(),pieces,stock.vacant());
    }

    /** @param stock current inventory
     * @param blade weapon after ordinary physical damage
     * @param now UTC milliseconds
     * @return unchanged inventory if not applicable */
    static ItemStock trigger(ItemStock stock,ItemInstance blade,long now) {
        if (blade==null || !blade.equipped() || blade.craft()==null) return stock;
        var coating=blade.craft().coating();
        if (coating==null || now>=coating.until()) return stock;
        var pieces=new LinkedHashMap<>(stock.pieces());
        var next=coating.charges()==1?null:new Craft.Coating(coating.charges()-1,coating.until());
        pieces.put(blade.id(),blade.crafted(blade.craft().coat(next)));
        return new ItemStock(stock.spawns(),pieces,stock.vacant());
    }
}
