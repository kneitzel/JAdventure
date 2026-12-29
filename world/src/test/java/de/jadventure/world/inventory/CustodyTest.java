package de.jadventure.world.inventory;

import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static de.jadventure.world.inventory.Custody.*;
import static org.junit.jupiter.api.Assertions.*;

/** Voluntary loss and personal storage at controlled deadlines. */
@Tag("JADV-82")
final class CustodyTest {
    /** Test owner. */
    private final UUID hero=UUID.randomUUID();
    /** Exact instance. */
    private final String key=UUID.randomUUID().toString();
    /** Carried piece. */
    private final ItemInstance item=new ItemInstance(key,"ring",null,null,hero.toString(),false);

    /** Created by JUnit. */
    CustodyTest() {}

    /** @param piece fixture item
     * @return one-piece stock */
    private ItemStock stock(ItemInstance piece) { return new ItemStock(Map.of(),Map.of(key,piece),Map.of()); }

    /** Protection is exclusive through the millisecond before public access. */
    @Test void deadlines() {
        var other=UUID.randomUUID().toString();
        var dropped=drop(stock(item),hero,key,Consent.CONFIRMED,"home",new Point(5,5),0);
        var floor=dropped.pieces().get(key);
        assertEquals(stock(item),dropped.take(floor,hero.toString(),29999));
        assertThrows(IllegalStateException.class,()->dropped.take(floor,other,29999));
        assertEquals(other,dropped.take(floor,other,30000).pieces().get(key).owner());
        assertSame(dropped,dropped.expire(899999));
        assertThrows(IllegalStateException.class,()->dropped.take(floor,other,900000));
        assertTrue(dropped.expire(900000).pieces().isEmpty());
    }

    /** Reserved, quest and pinned items survive accidental loss. */
    @Test void confirmation() {
        for (var guard:java.util.List.of(new Guard(true,false,false,null),new Guard(false,true,false,null),
                new Guard(false,false,true,null))) {
            var restricted=stock(item.guarded(guard));
            assertThrows(IllegalArgumentException.class,()->destroy(restricted,hero,key,Consent.VALUABLE));
            assertThrows(IllegalArgumentException.class,()->drop(restricted,hero,key,Consent.VALUABLE,
                    "home",new Point(5,5),0));
        }
        assertThrows(IllegalArgumentException.class,()->destroy(stock(item),hero,key,Consent.NONE));
        var state=Craft.create("cloth",Gear.Profession.MAGE,Map.of(Craft.Quality.EPIC,"Kleinod"),Craft.Quality.EPIC,
                1,new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null));
        var rare=stock(item.crafted(state));
        assertThrows(IllegalArgumentException.class,()->destroy(rare,hero,key,Consent.CONFIRMED));
        assertTrue(destroy(rare,hero,key,Consent.VALUABLE).pieces().isEmpty());
    }

    /** Reject missing access, combat and full destinations. */
    @Test void storage() {
        var original=stock(item);
        assertThrows(IllegalArgumentException.class,()->bank(original,hero,key,true,false,false,80,Packing.DEFAULT));
        assertThrows(IllegalArgumentException.class,()->bank(original,hero,key,true,true,true,80,Packing.DEFAULT));
        assertThrows(IllegalArgumentException.class,()->bank(original,hero,key,true,true,false,0,Packing.DEFAULT));
        var result=bank(original,hero,key,true,true,false,80,Packing.DEFAULT);
        assertEquals(0,Packing.grams(result,hero.toString()));
        assertEquals(0,Packing.occupied(result,hero.toString()));
        assertEquals(original,bank(result,hero,key,false,true,false,80,Packing.DEFAULT));
        assertThrows(IllegalArgumentException.class,()->bank(result,hero,key,false,true,false,80,new Packing.Limits(0,10)));
    }

    /** Even the first deposit rejects a capacity the stock cannot represent. */
    @Test void capacityLimit() {
        assertThrows(IllegalArgumentException.class,()->bank(stock(item),hero,key,true,true,false,PLACES+1,Packing.DEFAULT));
    }

    /** The world must detect conflicting intent even with a store keyed only by request. */
    @Test void reusedRequest() {
        var request=new InventoryOrder(hero,"one","manage","destroy/"+key+"//1/CONFIRMED",1);
        var saved=new InventoryReceipt(request,2,100,"ok",Map.of(),Map.of());
        var party=new Party(java.time.Clock.systemUTC(),new Party.Store() {
            @Override public ItemStock load() { return stock(item); }
            @Override public InventoryReceipt prior(InventoryOrder order) { return saved; }
            @Override public boolean commit(ItemStock value,UUID actor,String id) { fail(); return false; }
            @Override public void delete(UUID account,UUID actor,ItemStock value) { fail(); }
        },"drachenwiese",new ChunkMap(256,4,(x,y)->'g'),new Point(14,15),new Point(90,15));
        party.enter(new org.jadv.protocol.model.Hero(hero,"Ida","human"),
                new org.jadv.protocol.model.Race("human","Mensch","",180,43,100,100,"human",true),null);
        assertEquals("ok",party.manage(request,"destroy",key,"",1,Consent.CONFIRMED,false));
        var conflict=new InventoryOrder(hero,"one","manage","drop/"+key+"//1/CONFIRMED",1);
        assertThrows(IllegalArgumentException.class,()->party.manage(conflict,"drop",key,"",1,Consent.CONFIRMED,false));
    }
}
