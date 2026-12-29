package org.jadv.server.character;

import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.inventory.EquipmentProbe;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Movement with a large shared ledger and independent time-dependent sources. */
@Tag("JADV-143")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class OwnerCostTest {
    /** Controlled stock revision. */
    private ItemStock current;
    /** Number of effective limit evaluations in movement. */
    private int limits;
    /** Active character time in milliseconds. */
    private long play;

    /**
     * Use a controlled ledger and active clock.
     * @return test world whose base strength stays stable even when equipment expires
     */
    private Party create() {
        var store=new Party.Store() {
            @Override public ItemStock load() { return current; }
            @Override public ItemStock reconcile(ItemStock stock) { return current; }
            @Override public Integer stableStrength(ItemStock stock,UUID hero) { return 10; }
            @Override public Packing.Limits limits(ItemStock stock,String hero) {
                limits++;
                return Attributes.limits(stock,hero,10,play,10);
            }
            @Override public boolean commit(ItemStock value,UUID actor,String request) { throw new AssertionError(); }
            @Override public void delete(UUID owner,UUID key,ItemStock value) { throw new AssertionError(); }
        };
        return new Party(java.time.Clock.systemUTC(),store,"grenzland",new ChunkMap(4096,100,(x,y)->'g'),
                new Point(15.5,15.5),new Point(85.5,15.5));
    }

    /**
     * Start one character moving along the common route.
     * @param party test world
     * @param hero walking character
     * @param index unique display suffix
     */
    private static void walk(Party party,UUID hero,int index) {
        party.enter(new Hero(hero,"Alva"+index,"human"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
        party.command(hero,new Command("move","go","",24.5,15.5));
    }

    /** Reuse one projection for each of 100 walkers until a replacement stock is installed. */
    @Test void moving() {
        var people=new ArrayList<UUID>();
        var pieces=new LinkedHashMap<String,ItemInstance>();
        for (int i=0;i<100;i++) {
            var hero=new UUID(1,i);
            people.add(hero);
            for (int n=0;n<8;n++) {
                var id=new UUID(2,8*i+n).toString();
                String type=n==0?"sword":n==1?"ring":"potion";
                pieces.put(id,new ItemInstance(id,type,null,null,hero.toString(),n==0,n<2?null:new Packing.Lot(1,2,"standard")));
            }
        }
        for (int n=0;n<9200;n++) {
            var id=new UUID(3,n).toString();
            pieces.put(id,new ItemInstance(id,"legs",new Point(100.5+39*(n%100),100.5+39*(n/100)),null,null,false));
        }
        current=new ItemStock(Map.of(),pieces,Map.of());
        var first=current;
        var party=create();
        for (int i=0;i<100;i++) walk(party,people.get(i),i);
        limits=0;
        for (int tick=0;tick<6;tick++) {
            if (tick==5) {
                var id=new UUID(3,0).toString();
                pieces.put(id,new ItemInstance(id,"legs",new Point(101.5,100.5),null,null,false));
                current=new ItemStock(Map.of(),pieces,Map.of());
            }
            party.tick();
            assertEquals(tick==5?200:100,limits);
            for (var hero:people) {
                assertTrue(party.point(hero).x()>15.5+tick*.1);
                var owner=hero.toString();
                var load=current.loadout(owner);
                assertEquals(8,load.carried().size());
                assertEquals(4520,load.grams());
                if (tick<5) assertSame(first.loadout(owner),load);
                else assertNotSame(first.loadout(owner),load);
            }
        }
        for (var hero:people) EquipmentProbe.compare(current,hero.toString());
    }

    /** The next step uses exactly the expiration boundary with unchanged stock and base strength. */
    @Test void expired() {
        var hero=UUID.randomUUID();
        var owner=hero.toString();
        String id=UUID.randomUUID().toString(),ore=UUID.randomUUID().toString();
        var binding=new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null);
        var bonus=new Craft.State("Klinge",Craft.Quality.UNCOMMON,1,10,0,0,-1,Craft.Clock.PLAY,100,binding,null,Map.of());
        var sword=new ItemInstance(id,"sword",null,null,owner,true).crafted(bonus);
        var stack=new ItemInstance(ore,"ore",null,null,owner,false,new Packing.Lot(1,90,""));
        current=new ItemStock(Map.of(),Map.of(id,sword,ore,stack),Map.of());
        var party=create();
        walk(party,hero,0);
        play=99;
        party.tick();
        var before=party.point(hero);
        assertTrue(before.x()>15.5);
        play=100;
        party.tick();
        assertEquals(before,party.point(hero));
        assertEquals("Zu schwer",party.view(hero).notice());
    }
}
