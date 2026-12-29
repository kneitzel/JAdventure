package de.jadventure.world.profession;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.profession.Training.Art;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;

/** Personal rogue actions. Detection is always computed by the observer. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
public final class Rogue {
    /** Training authority. */
    final Training state;
    /** Voluntary concealment. */
    @lombok.Getter @lombok.Setter
    private boolean sneaking;
    /** Permanent skill. */
    @lombok.Getter @lombok.Setter
    private int stealth=10;
    /** Optional quiver refill. */
    @lombok.Getter @lombok.Setter
    private boolean reload;
    /** Last selected standard ammunition. */
    @lombok.Getter @lombok.Setter
    private Packing.Lot choice;
    /** Armed trap location. */
    @lombok.Getter @lombok.Setter
    private Point trap;
    /** Arming step. */
    @lombok.Getter @lombok.Setter
    private long armed;
    /** Hunter's mark. */
    @lombok.Getter @lombok.Setter
    private Body marked;
    /** Allow additional hostiles. */
    @lombok.Getter @lombok.Setter
    private boolean extra;
    /** Private original observation. */
    @lombok.Getter @lombok.Setter
    private String reference;
    /** Pending action. */
    @lombok.Getter @lombok.Setter
    private Art art;
    /** Exact ammunition stack. */
    @lombok.Getter @lombok.Setter
    private String ammo;
    /** Release position. */
    Point origin;

    /** @return release position */
    public Point origin() { return origin; }
    /** Selected weapon instance. */
    @lombok.Getter @lombok.Setter
    private String weapon;
    /** Held finishing points. */
    int spent;
    /** Next independent off-hand attack. */
    @lombok.Getter @lombok.Setter
    private long secondary;

    /** @param distance observer separation
     * @param tick current step
     * @return visibility multiplier in thousandths, no information about other observers */
    public int factor(double distance,long tick) {
        if (state.has("Rauchbombe",tick)) return 200;
        return sneaking && distance>1.5?600-3*Math.clamp(stealth,0,100):1000;
    }

    /** Voluntary action or actual received damage. */
    public void reveal() { sneaking=false; state.end("Rauchbombe"); }

    /** @param target original body
     * @param attacker origin
     * @return within rear 120 degrees, excluding coincidence */
    static boolean rear(Body target,Body attacker) {
        double x=attacker.getPosition().x()-target.getPosition().x(),y=attacker.getPosition().y()-target.getPosition().y();
        if (x==0 && y==0) return false;
        return Math.abs(Math.IEEEremainder(Math.toDegrees(Math.atan2(x,-y))-target.getHeading()-180,360))<=60;
    }

    /** @param action exact action
     * @return whether the action releases a projectile */
    public static boolean ranged(String action) { return action.equals("Gezielter Schuss") || action.equals("Pfeilfächer"); }

    /** @param action selected attack
     * @return allowed reach */
    public double reach(String action) {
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
    public int ratio(String action,Body target,long tick) {
        int base=switch (action) {
            case "Hinterhalt" -> (rear(target,state.getOwner())?200:150)*(state.path.equals("Assassine")?115:100);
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
    public void reserve(Art action,UUID request,long tick,long now) {
        var book=state.getOwner().getBook();
        boolean finish=action.scope().equals("Abschlussstoß") || action.scope().equals("Blutung");
        int points=finish?book.available("Kombopunkte")/1000:0;
        if (finish && points==0 || book.pending()!=null) throw new IllegalArgumentException("Keine freie Kombination");
        int amount=state.cost(action,tick)*1000;
        var costs=finish?Map.of(action.pool(),amount,"Kombopunkte",points*1000):state.reservation(action,tick);
        var grant=new Abilities.Grant("Technik",action.title(),1,false,costs,action.scope(),action.delay(),false);
        book.setTechnique(grant);
        book.prepare(request,grant.key(),now,tick+(action.scope().equals("Gezielter Schuss")?20:1));
        origin=state.getOwner().getPosition();
        spent=points;
        art=action;
        state.remember(request,action.title());
    }

    /** @param stock current ledger
     * @param hero verified owner
     * @param key selected exact stack
     * @param count released arrows or doses
     * @return updated inventory without transferring ownership */
    public static ItemStock consume(ItemStock stock,UUID hero,String key,int count) {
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
    public static ItemStock coat(ItemStock stock,UUID hero,ItemInstance blade,ItemInstance dose,long now) {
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
    public static ItemStock trigger(ItemStock stock,ItemInstance blade,long now) {
        if (blade==null || !blade.equipped() || blade.craft()==null) return stock;
        var coating=blade.craft().coating();
        if (coating==null || now>=coating.until()) return stock;
        var pieces=new LinkedHashMap<>(stock.pieces());
        var next=coating.charges()==1?null:new Craft.Coating(coating.charges()-1,coating.until());
        pieces.put(blade.id(),blade.crafted(blade.craft().coat(next)));
        return new ItemStock(stock.spawns(),pieces,stock.vacant());
    }
}
