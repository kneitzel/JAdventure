package de.jadventure.world;

import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static de.jadventure.world.Custody.*;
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
}
