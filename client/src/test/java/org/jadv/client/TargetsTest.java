package org.jadv.client;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.Actor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Observer-local attack and focus. */
@Tag("JADV-88")
final class TargetsTest {
    /** Created by JUnit. */
    TargetsTest() {}

    /** @param key alias
     * @param name displayed name
     * @param relation attitude to observer
     * @return one overlap */
    private Actor actor(long key,String name,int relation) {
        return new Actor(name,2,2,0,"idle",0,Set.of(),null,key,relation);
    }

    /** Friendly protection, cycling and invalidation even across missed frames. */
    @Test void visible() {
        var t=new Targets("Ana");
        var first=actor(3,"Wolf",-1);
        t.update(List.of(actor(0,"Ana",0),actor(0,"Fern",-1),first,actor(4,"Bär",-2),actor(5,"Helfer",1)));
        t.select("Fern");
        assertEquals("",t.selected());
        t.cycle(false);
        assertEquals(3,t.attack());
        t.pin();
        t.cycle(true);
        assertEquals(4,t.attack());
        t.select("Helfer");
        assertEquals(0,t.attack());
        t.protect=false;
        assertEquals(5,t.attack());
        t.recall();
        t.inspect("Wolf");
        t.update(List.of(actor(13,"Wolf",-1)));
        assertNull(t.refresh(first));
        t.recall();
        assertEquals(0,t.attack());
        assertFalse(t.status().contains("Wolf"));
        t.select("Wolf");
        t.update(List.of());
        assertEquals(0,t.attack());
        var layout=ToolLayout.GAME;
        assertNotEquals(layout.file(UUID.randomUUID()),layout.file(UUID.randomUUID()));
    }
}
