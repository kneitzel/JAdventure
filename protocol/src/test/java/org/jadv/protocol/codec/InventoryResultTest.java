package org.jadv.protocol.codec;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.ItemOrder;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Separate private management receipts from direct game commands. */
@Tag("JADV-73")
@lombok.NoArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class InventoryResultTest {

    /** Check the carried target and other private quantities on the wire.
     * @throws IOException if a valid receipt fails to decode */
    @Test void managedReceipts() throws IOException {
        var id=UUID.randomUUID().toString();
        var stack=UUID.randomUUID().toString();
        var remaining=Map.of(stack,true);
        var carried=Map.of(stack,true,id,false);
        var amounts=Map.of(stack,12);
        for (String action:List.of("drop","store","destroy","fetch")) {
            assertTrue(InventoryResult.managed(action));
            assertFalse(InventoryResult.supports(action));
            boolean fetch=action.equals("fetch");
            var result=new InventoryResult("key",action,id,2,100,"Bestätigt",fetch?carried:remaining,amounts);
            assertEquals(result,InventoryResult.decode(result.encode()));
            assertThrows(IllegalArgumentException.class,()->new InventoryResult("key",action,id,2,100,"",
                    fetch?remaining:carried,amounts));
            assertThrows(IllegalArgumentException.class,()->new InventoryResult("key",action,id,2,100,"",Map.of(id,true)));
        }
        for (String action:List.of("take","equip","unequip")) {
            assertTrue(InventoryResult.supports(action));
            assertFalse(InventoryResult.managed(action));
        }
        assertFalse(InventoryResult.managed("manage"));
        assertThrows(IllegalArgumentException.class,()->new InventoryResult("key","manage",id,2,100,"",carried));
    }

    /** Enforce each destination, unit count and consent before submitting the order. */
    @Test void orderFields() {
        var key=UUID.randomUUID().toString();
        var id=UUID.randomUUID().toString();
        var target=UUID.randomUUID().toString();
        var intent=new Command("move",key,id,0,0);
        assertEquals(new ItemOrder(intent,2,"NONE","",1),new ItemOrder(intent,2,"NONE"));
        for (String action:List.of("move","split","merge","lock")) {
            assertTrue(InventoryResult.managed(action));
            assertFalse(InventoryResult.supports(action));
            assertTrue(ItemOrder.accepts(action,"NONE"));
            assertFalse(ItemOrder.accepts(action,"CONFIRMED"));
            assertFalse(ItemOrder.accepts(action,"NONE","0-0-0-0-0",1));
            assertFalse(ItemOrder.accepts(action,"NONE",target,0));
            assertFalse(ItemOrder.accepts(action,"NONE","",200));
        }
        assertTrue(ItemOrder.accepts("move","NONE",target,1));
        assertTrue(ItemOrder.accepts("move","NONE","",1));
        assertTrue(ItemOrder.accepts("split","NONE","",199));
        assertTrue(ItemOrder.accepts("merge","NONE",target,199));
        assertFalse(ItemOrder.accepts("merge","NONE","",1));
        assertFalse(ItemOrder.accepts("split","NONE",target,1));
        assertFalse(ItemOrder.accepts("move","NONE",target,2));
        assertFalse(ItemOrder.accepts("lock","NONE",target,1));
        assertFalse(ItemOrder.accepts("gearApply","NONE","",1));
    }

    /** Round-trip partial and complete merges and reject incompatible historical states.
     * @throws IOException if a valid receipt fails to decode */
    @Test void personalReceipts() throws IOException {
        var key=UUID.randomUUID().toString();
        var id=UUID.randomUUID().toString();
        var target=UUID.randomUUID().toString();
        var both=Map.of(id,false,target,false);
        var amounts=Map.of(id,2,target,3);
        var worn=Map.of(target,true);
        for (String action:List.of("move","split","merge","lock")) {
            var result=new InventoryResult(key,action,id,2,100,"Bestätigt",both,amounts);
            assertEquals(result,InventoryResult.decode(result.encode()));
            assertThrows(IllegalArgumentException.class,()->new InventoryResult(key,action,id,2,100,"",Map.of()));
        }
        for (var result:List.of(new InventoryResult(key,"merge",id,2,100,"",worn,Map.of(target,5)),
                new InventoryResult(key,"lock",target,2,100,"",worn),new InventoryResult(key,"gearApply",key,2,100,"",worn)))
            assertEquals(result,InventoryResult.decode(result.encode()));
        assertThrows(IllegalArgumentException.class,()->new InventoryResult(key,"gearApply",id,2,100,"",worn));
        assertThrows(IllegalArgumentException.class,()->new InventoryResult(key,"move",target,2,100,"",worn));
        assertThrows(IllegalArgumentException.class,()->new InventoryResult(key,"merge",id,2,100,"",both,Map.of(id,2)));
        assertThrows(IllegalArgumentException.class,()->new InventoryResult(key,"split",id,2,100,"",both,Map.of(target,2)));
    }
}
