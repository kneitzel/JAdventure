package de.jadventure.world.encounter;

import de.jadventure.world.combat.Actions;
import de.jadventure.world.combat.Body;

import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.terrain.ChunkMap;
import java.util.List;
import java.util.stream.IntStream;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Stable order and stepped visibility without a remembered position for sounds. */
@Tag("JADV-95")
final class ThreatTest {
    /** Created by JUnit. */
    ThreatTest() {}
    /** Flat world. */
    private final ChunkMap map=new ChunkMap(128,128,(x,y)->'g');
    /** Observer. */
    private final Npc npc=new Npc(map,"A",new Point(5,5),.3);
    /** Opponents. */
    private final Body a=new Body(map,"Same",new Point(7,5),.3);
    /** Distinct opponent with a matching label. */
    private final Body b=new Body(map,"Same",new Point(6,5),.3);
    /** Observer's list. */
    private final Threat list=npc.getThreat();

    /** @param tick current time
     * @return best accessible target */
    private Body choose(long tick) { return list.choose(tick,t->true,t->true); }

    /** Keep exact switch boundaries distinct. */
    @Test void largeThresholds() {
        long base=1_000_000_000_000_000_001L;
        list.add(a,base,0);
        assertSame(a,choose(0));
        list.add(b,1_100_000_000_000_000_001L,1);
        assertSame(a,choose(1));
        list.add(b,1,2);
        assertSame(b,choose(2));
        a.setPosition(new Point(16,5));
        list.add(a,430_000_000_000_000_001L,3);
        assertSame(b,choose(3));
        list.add(a,1,4);
        assertSame(a,choose(4));
    }

    /** Melee and ranged thresholds. */
    @Test void thresholds() {
        list.add(a,100,0);
        assertSame(a,choose(0));
        list.add(b,109,0);
        assertSame(a,choose(1));
        list.add(b,1,1);
        assertSame(b,choose(2));
        a.setPosition(new Point(16,5));
        list.add(a,42,2);
        assertSame(b,choose(3));
        list.add(a,1,3);
        assertSame(a,choose(4));
        assertSame(b,list.choose(5,x->true,x->x!=a));
    }

    /** Last permitted taunt wins. Renewed control is never shortened. */
    @Test void taunts() {
        list.add(a,100,0);
        list.provoke(b,2,60);
        assertEquals(100,list.amount(b));
        list.provoke(a,2,60);
        assertSame(a,choose(2));
        list.provoke(b,7,60);
        list.provoke(b,8,2);
        list.add(a,200,8);
        assertSame(b,choose(66));
        assertSame(a,choose(67));
        list.provoke(b,90,0);
        assertSame(a,choose(91));
    }

    /** One effective heal split once among five observers. */
    @Test void share() {
        var group=IntStream.range(0,5).mapToObj(i->new Npc(map,"N"+i,new Point(i+3,5),.3)).toList();
        Threat.support(a,200L*Damage.ONE,group,0);
        for (var unit:group) assertEquals(20L*Damage.ONE,unit.getThreat().amount(a));
        Threat.support(b,0,group,1);
        assertEquals(0,group.getFirst().getThreat().amount(b));
    }

    /** Sound does not supply an opponent. Cycles cannot amplify a call. */
    @Test void alarm() {
        var one=new Npc(map,"E",new Point(14,5),.3);
        var two=new Npc(map,"F",new Point(24,5),.3);
        var last=new Npc(map,"G",new Point(34,5),.3);
        var all=List.of(npc,one,two,last,one);
        assertEquals(1,Threat.signal(npc,a,all,(x,y)->false,0,2));
        assertTrue(one.getThreat().alert(39));
        assertFalse(one.getThreat().alert(40));
        assertFalse(one.getThreat().busy());
        assertEquals(2,Threat.signal(npc,a,all,(x,y)->true,1,2));
        assertEquals(Damage.ONE,one.getThreat().amount(a));
        assertEquals(Damage.ONE,two.getThreat().amount(a));
        assertEquals(0,last.getThreat().amount(a));
    }

    /** Purge unreachable actors and stop at the placement radius. */
    @Test void returnHome() {
        list.add(a,100,0);
        assertNull(list.choose(99,t->false,t->true));
        assertEquals(100,list.amount(a));
        assertNull(list.choose(100,t->false,t->true));
        assertEquals(0,list.amount(a));
        assertTrue(list.isReturning());
        list.add(a,1,101);
        npc.setPosition(new Point(66,5));
        assertNull(choose(101));
        assertEquals(new Point(5,5),list.home());
        assertEquals(0,list.amount(a));
    }

    /** A fractional reduction always removes one minimal unit. Relocation drops the chase. */
    @Test void reset() {
        list.add(a,3,0);
        assertTrue(list.feint(a));
        assertEquals(2,list.amount(a));
        npc.getPath().add(new Point(7,5));
        list.anchor(new Point(4,4));
        assertFalse(list.busy());
        assertTrue(npc.getPath().isEmpty());
    }

    /** A remaining opponent cannot keep a pending strike against a departed body alive. */
    @Test void departedTarget() {
        list.add(a,200,0);
        list.add(b,100,0);
        assertSame(a,choose(0));
        npc.getActions().request(0,new Actions.Order(a,0,false));
        var blade=new Actions.Weapon("bite",3,8,16,36,0);
        npc.getActions().step(0,blade,o->true,null,target->true);
        list.forget(a);
        assertSame(b,choose(1));
        assertNull(npc.getActions().step(8,blade,o->true,null,target->true));
        assertNull(npc.getActions().target());
        npc.getActions().request(9,new Actions.Order(b,0,false));
        npc.getPath().add(b.getPosition());
        list.forget(b);
        assertNull(npc.getActions().target());
        assertTrue(npc.getPath().isEmpty());
        assertTrue(list.isReturning());
    }
}
