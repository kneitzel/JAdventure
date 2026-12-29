package de.jadventure.world.combat;

import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.terrain.ChunkMap;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Controlled steps with no wall-clock dependency. */
@Tag("JADV-89")
final class ActionsTest {
    /** Created by JUnit. */
    ActionsTest() {}

    /** Close between windup and release. */
    private boolean closed;
    /** Corridor for every combatant. */
    private final ChunkMap map=new ChunkMap(32,32,(x,y)->closed && x==12?'#':'g');
    /** Origin facing north. */
    private final Body owner=at(10,10);
    /** Test weapon. */
    private final Actions.Weapon blade=new Actions.Weapon("s",3,8,16,36,45);
    /** Same public name on purpose. */
    private final Body front=at(13,10);
    /** @param x east
     * @param y south
     * @return test participant */
    private Body at(double x,double y) { return new Body(map,"Wolf",new Point(x,y),.5); }

    /** @param tick step
     * @return released body or null */
    private Body tick(long tick) { return owner.getActions().step(tick,blade,order->true,null); }

    /** The target at release must still be reachable after all movement. */
    @Test void revalidate() {
        var order=new Actions.Order(front,4,false);
        assertTrue(owner.getActions().request(0,order));
        assertNull(tick(0));
        assertEquals(90,owner.getHeading());
        front.setPosition(new Point(14,10));
        assertTrue(owner.getActions().reaches(front,blade));
        front.setPosition(new Point(14.01,10));
        assertNull(tick(8));
        assertEquals(Actions.Phase.RECOVERY,owner.getActions().phase());
        tick(24);
        front.setPosition(new Point(13,10));
        assertTrue(owner.getActions().request(36,order));
        tick(36);
        closed=true;
        map.invalidate();
        assertNull(tick(44));
        assertFalse(owner.navigation(java.util.List.of()).canMove(owner.getPosition(),front.getPosition()));
        closed=false;
        map.invalidate();
        front.setAltitude(6);
        assertFalse(owner.getActions().reaches(front,blade));
        assertTrue(owner.getActions().reaches(front,new Actions.Weapon("bow",30,8,16,36,0)));
    }

    /** Overlap never invents a bearing for the primary or extra targets. */
    @Test void overlap() {
        owner.setHeading(90);
        var target=at(10,10);
        assertTrue(owner.getActions().request(0,new Actions.Order(target,1,true)));
        tick(0);
        assertSame(target,tick(8));
        assertEquals(90,owner.getHeading());
        assertTrue(owner.getActions().secondary(front,blade));
        assertTrue(owner.getActions().secondary(at(11,11),blade));
        assertFalse(owner.getActions().secondary(at(10,10),blade));
        assertFalse(owner.getActions().secondary(at(9,10),blade));
        assertTrue(owner.getActions().secondary(at(10,10),new Actions.Weapon("s",3,8,16,36,180)));
        assertNull(tick(9));
        tick(24);
        tick(36);
        assertSame(target,tick(44));
        owner.getActions().step(45,blade,order->false,null);
        assertTrue(owner.getActions().busy());
        tick(60);
        assertFalse(owner.getActions().busy());
    }

    /** Only the last valid queued request survives. */
    @Test void queue() {
        var first=new Actions.Order(front,4,false);
        owner.getActions().request(0,first);
        tick(0);
        assertSame(front,tick(8));
        tick(24);
        assertFalse(owner.getActions().request(29,first));
        assertTrue(owner.getActions().request(30,first));
        var last=at(9,10);
        assertTrue(owner.getActions().request(31,new Actions.Order(last,7,false)));
        tick(36);
        assertSame(last,tick(44));
        assertEquals(-90,owner.getHeading());
        tick(60);
        assertNull(tick(72));
        assertFalse(owner.getActions().busy());
    }

    /** A cancelled change keeps the old item. An instant hit cannot bypass an interval. */
    @Test void swap() {
        var attack=new Actions.Order(front,4,false);
        var slow=new Actions.Weapon("slow",3,0,1,80,0);
        owner.getActions().request(0,attack);
        assertSame(front,owner.getActions().step(0,slow,o->true,null));
        tick(1);
        int[] switches={0};
        assertTrue(owner.getActions().change(1,()->switches[0]++));
        tick(20);
        owner.getActions().cancel();
        tick(21);
        assertEquals(0,switches[0]);
        assertTrue(owner.getActions().change(21,()->switches[0]++));
        tick(40);
        assertEquals(0,switches[0]);
        tick(41);
        assertEquals(1,switches[0]);
        assertFalse(owner.getActions().request(42,attack));
        assertTrue(owner.getActions().request(80,attack));
        assertNull(tick(80));
        assertSame(front,tick(88));
    }

    /** Replacing a waiting attack on the ready step cannot leave a hidden third strike. */
    @Test void immediate() {
        var order=new Actions.Order(front,4,false);
        owner.getActions().request(0,order);
        tick(0);
        tick(8);
        tick(24);
        assertTrue(owner.getActions().request(30,order));
        var last=at(9,10);
        assertTrue(owner.getActions().request(36,new Actions.Order(last,7,false)));
        tick(36);
        assertSame(last,tick(44));
        tick(72);
        assertFalse(owner.getActions().busy());
    }

    /** A cancelled windup cannot extend the six-step input window. */
    @Test void cancelledDeadline() {
        var order=new Actions.Order(front,4,false);
        var slow=new Actions.Weapon("slow",3,30,1,10,0);
        assertTrue(owner.getActions().request(0,order));
        owner.getActions().step(0,slow,o->true,null);
        owner.getActions().cancel();
        assertFalse(owner.getActions().request(3,order));
        assertTrue(owner.getActions().request(4,order));
    }

    /** Losing the target clears repetition without shortening recovery. */
    @Test void lostAfterRelease() {
        assertTrue(owner.getActions().request(0,new Actions.Order(front,4,true)));
        tick(0);
        assertSame(front,tick(8));
        owner.getActions().step(9,blade,order->false,null);
        assertNull(owner.getActions().target());
        assertEquals(Actions.Phase.RECOVERY,owner.getActions().phase());
        tick(24);
        assertEquals(Actions.Phase.FREE,owner.getActions().phase());
        assertNull(tick(36));
    }

    /** Invalid inventory verbs share the invalid input contract. */
    @Test void missingVerb() {
        assertThrows(IllegalArgumentException.class,()->new InventoryOrder(java.util.UUID.randomUUID(),"bad",null,"",0));
    }

    /** Cancellation after release does not permit an early weapon change. */
    @Test void cancelledRecovery() {
        owner.getActions().request(0,new Actions.Order(front,4,true));
        tick(0);
        assertSame(front,tick(8));
        owner.getActions().cancel();
        assertFalse(owner.getActions().change(9,()->fail()));
        tick(24);
        assertTrue(owner.getActions().change(24,()->{}));
    }
}
