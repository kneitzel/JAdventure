package org.jadv.server;

import de.jadventure.world.ItemInstance;
import de.jadventure.world.ItemStock;
import de.jadventure.world.Packing;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.jadv.server.Attributes.*;
import static org.junit.jupiter.api.Assertions.*;

/** Derived arithmetic, scope and privacy with stable ordering. */
@Tag("JADV-79")
final class AttributesTest {
    /** Created by JUnit. */
    AttributesTest() {}

    /** @param source identity
     * @param op stage
     * @param amount integer operand
     * @return public contribution */
    private static Change change(String source,Op op,long amount) {
        return new Change(source,op,integer(amount),0,1,false);
    }

    /** @param base initial scalar
     * @return single property graph */
    private static Attributes graph(long base) {
        return new Attributes(Map.of("x",new Definition(integer(base),0,null,null,Set.of(),null)));
    }

    /** Combine percentages once, round only at the end and fail outside long. */
    @Test void order() {
        var stats=graph(10);
        stats.replace("x",List.of(change("p",Op.PERCENT,3000),change("n",Op.PERCENT,-4000),
                change("a",Op.ADD,5),change("f",Op.MULTIPLY,2)));
        assertEquals(integer(27),stats.get("x"));
        stats.replace("x",List.of(change("a",Op.ADD,-15),change("p",Op.PERCENT,-5000)));
        assertEquals(integer(-3),stats.get("x"));
        stats.replace("x",List.of(change("n",Op.ADD,Long.MAX_VALUE)));
        assertThrows(ArithmeticException.class,()->stats.get("x"));
        assertEquals(80,resize(80,100,150,true));
        assertEquals(120,resize(80,100,150,false));
        assertEquals(50,resize(80,100,50,true));
    }

    /** Hard limits remain binding. Priority wins conflicting dynamic limits. */
    @Test void attribution() {
        var stats=new Attributes(Map.of("x",new Definition(integer(10),5,0L,50L,Set.of(),null)));
        var secret=new Change("secret",Op.SET,integer(48),2,1,true);
        var recent=new Change("new",Op.SET,integer(21),2,2,false);
        stats.replace("x",List.of(secret,recent,change("normal",Op.SET,31)));
        assertEquals(integer(21),stats.get("x"));
        assertFalse(stats.inspect("x",false).toString().contains("secret"));
        assertTrue(stats.inspect("x",true).sources().contains(secret));
        stats.replace("x",List.of(new Change("low",Op.MINIMUM,integer(40),9,0,false),
                change("high",Op.MAXIMUM,25)));
        assertEquals(integer(40),stats.get("x"));
        stats.replace("x",List.of(change("cap",Op.MINIMUM,60)));
        assertEquals(integer(50),stats.get("x"));
    }

    /** Only dirty readers recalculate. Reject a cyclic graph before any formula runs. */
    @Test void dependencies() {
        var calls=new AtomicInteger();
        var capacity=new Definition(integer(0),0,null,null,Set.of("x"),values->{
            calls.incrementAndGet();
            return integer(Long.parseLong(values.get("x").text())*2);
        });
        var x=new Definition(integer(10),5,null,null,Set.of(),null);
        assertThrows(IllegalArgumentException.class,()->new Attributes(Map.of("x",capacity)));
        var stats=new Attributes(Map.of("x",x,"y",x,"z",capacity));
        assertEquals(integer(30),stats.get("z"));
        stats.replace("y",List.of(change("y",Op.ADD,3)));
        assertEquals(integer(30),stats.get("z"));
        assertEquals(1,calls.get());
        stats.replace("x",List.of(change("x",Op.ADD,3)));
        assertEquals(integer(36),stats.get("z"));
        assertEquals(2,calls.get());
    }

    /** SET breaks ties by source and text cannot be used as an arithmetic operand. */
    @Test void typedChanges() {
        var label=new Catalog.Value(Catalog.Type.STRING,"alt");
        var graph=new Attributes(Map.of("label",new Definition(label,0,null,null,Set.of(),null),
                "flag",new Definition(new Catalog.Value(Catalog.Type.BOOLEAN,"false"),0,null,null,Set.of(),null),
                "mass",new Definition(new Catalog.Value(Catalog.Type.FLOAT,"1.5"),0,null,null,Set.of(),null)));
        var early=new Change("a",Op.SET,new Catalog.Value(Catalog.Type.STRING,"neu"),1,2,false);
        var late=new Change("b",Op.SET,label,1,2,false);
        graph.replace("label",List.of(late,early));
        assertEquals("neu",graph.get("label").text());
        assertThrows(IllegalArgumentException.class,()->graph.replace("label",List.of(change("x",Op.ADD,1))));
        graph.replace("flag",List.of(new Change("a",Op.SET,new Catalog.Value(Catalog.Type.BOOLEAN,"true"),0,1,false)));
        assertEquals("true",graph.get("flag").text());
        graph.replace("mass",List.of(change("x",Op.PERCENT,5000)));
        assertEquals("2.25",graph.get("mass").text());
    }

    /** A charm works inside a bag and a sword only while equipped for both kinds of actor. */
    @Test void possessions() {
        for (String owner:List.of("hero","npc")) {
            String bag=UUID.randomUUID().toString(), ring=UUID.randomUUID().toString(),
                    sword=UUID.randomUUID().toString(), units=UUID.randomUUID().toString();
            var items=new java.util.HashMap<String,ItemInstance>();
            items.put(bag,new ItemInstance(bag,"bag",null,null,owner,true,null,"bag1"));
            items.put(ring,new ItemInstance(ring,"ring",null,null,owner,false,null,bag));
            items.put(sword,new ItemInstance(sword,"sword",null,null,owner,true));
            items.put(units,new ItemInstance(units,"arrow",null,null,owner,false,new Packing.Lot(1,7,"")));
            var stock=new ItemStock(Map.of(),items,Map.of());
            assertEquals(32000,Attributes.limits(stock,owner).capacity());
            var rules=List.of(new Passive("ring",Scope.DIRECT_INVENTORY,"direct",Mode.UNIQUE,1,100,false),
                    new Passive("ring",Scope.IN_INVENTORY,"luck",Mode.UNIQUE,1,1,false),
                    new Passive("sword",Scope.ACTIVE_HAND,"blade",Mode.STRONGEST,1,5,false),
                    new Passive("arrow",Scope.CARRIED,"feathers",Mode.STACK,1,2,true),
                    new Passive("arrow",Scope.CARRIED,"count",Mode.PER_UNIT,1,1,false));
            var stats=graph(10);
            stats.replace("x",inventory(stock,owner,rules));
            assertEquals(integer(25),stats.get("x"));
            var split=Packing.transfer(stock,units,owner,owner,3,Packing.DEFAULT);
            stats.replace("x",inventory(split,owner,rules));
            assertEquals(integer(25),stats.get("x"));
            items.put(sword,new ItemInstance(sword,"sword",null,null,owner,false));
            stats.replace("x",inventory(new ItemStock(Map.of(),items,Map.of()),owner,rules));
            assertEquals(integer(20),stats.get("x"));
        }
    }

    /** Cached, shallow dependencies must still count in a longer derived path. */
    @Test void depth() {
        var definitions=new java.util.LinkedHashMap<String,Definition>();
        definitions.put("0",new Definition(integer(1),0,null,null,Set.of(),null));
        for (int i=1;i<=64;i++) {
            var parent=Integer.toString(i-1);
            definitions.put(Integer.toString(i),new Definition(integer(0),0,null,null,Set.of(parent),v->v.get(parent)));
        }
        assertThrows(IllegalArgumentException.class,()->new Attributes(definitions));
        definitions.remove("64");
        assertDoesNotThrow(()->new Attributes(definitions));
    }

    /** Integral definition limits apply even with no modifiers. */
    @Test void definitionBounds() {
        var stats=new Attributes(Map.of("x",new Definition(integer(5),0,1L,2L,Set.of(),null),
                "y",new Definition(integer(0),0,1L,2L,Set.of(),null)));
        assertEquals(integer(2),stats.get("x"));
        assertEquals(integer(1),stats.get("y"));
        assertThrows(IllegalArgumentException.class,()->new Definition(integer(5),0,3L,2L,Set.of(),null));
    }

    /** Fractional constraints apply to the representable result. */
    @Test void integerBounds() {
        var stats=graph(1);
        var min=new Change("a",Op.MINIMUM,new Catalog.Value(Catalog.Type.FLOAT,"2.4"),0,1,false);
        var max=new Change("b",Op.MAXIMUM,new Catalog.Value(Catalog.Type.FLOAT,"2.6"),0,1,false);
        stats.replace("x",List.of(min));
        assertEquals(integer(3),stats.get("x"));
        stats.replace("x",List.of(max,change("p",Op.ADD,10)));
        assertEquals(integer(2),stats.get("x"));
        var upper=new Change("top",Op.MAXIMUM,max.amount(),1,1,false);
        var lower=new Change("top",Op.MINIMUM,min.amount(),1,1,false);
        stats.replace("x",List.of(upper,new Change("lo",Op.MINIMUM,integer(4),0,1,false)));
        assertEquals(integer(2),stats.get("x"));
        stats.replace("x",List.of(lower,new Change("hi",Op.MAXIMUM,integer(1),0,1,false)));
        assertEquals(integer(3),stats.get("x"));
        stats.replace("x",List.of(min,max));
        assertThrows(IllegalArgumentException.class,()->stats.get("x"));
    }
}
