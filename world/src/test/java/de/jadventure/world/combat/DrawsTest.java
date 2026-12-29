package de.jadventure.world.combat;

import de.jadventure.world.encounter.Npc;
import de.jadventure.world.terrain.ChunkMap;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The same gameplay draws survive different worker and actor order. */
@Tag("JADV-153")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class DrawsTest {
    /** Use duplicate labels and a new runtime body at a stable placement. */
    @Test void streams() {
        var terrain=new ChunkMap(64,2,(x,y)->'g');
        var here=new Point(4,4);
        var target=new Npc(terrain,"Guard",here,.4);
        var a=new Body(terrain,"Same",here,.4);
        var b=new Body(terrain,"Same",here,.4);
        a.setHero(new UUID(1,1));
        b.setHero(new UUID(1,2));
        var reference=new Draws(42);
        var replay=new Draws(42);
        long first=reference.forAction(7,a,target,"strike").nextLong();
        long second=reference.forAction(7,a,target,"strike").nextLong();
        assertNotEquals(first,second);
        assertNotEquals(first,replay.forAction(7,b,target,"strike").nextLong());
        assertNotEquals(first,replay.forAction(7,a,target,"spell").nextLong());
        var replacement=new Npc(terrain,"Guard",here,.4);
        assertEquals(first,replay.forAction(7,a,replacement,"strike").nextLong());
        assertEquals(second,replay.forAction(7,a,replacement,"strike").nextLong());
        long next=replay.forAction(8,a,target,"strike").nextLong();
        assertNotEquals(first,next);
        assertEquals(next,new Draws(42).forAction(8,a,target,"strike").nextLong());
    }
}
