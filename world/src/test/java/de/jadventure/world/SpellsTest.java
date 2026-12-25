package de.jadventure.world;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Simulated steps with a bystander between source and original target. */
@Tag("JADV-93")
final class SpellsTest {
    /** Created by JUnit. */
    SpellsTest() {
        mage.book.learn(grant);
        mage.book.adjust("Mana",-107000,0);
    }
    /** Terrain. */
    private final ChunkMap map=new ChunkMap(32,32,(x,y)->'g');
    /** Caster. */
    private final Body mage=new Body(map,"A",new Point(5,5),.3);
    /** Initial target. */
    private final Body enemy=new Body(map,"B",new Point(8,5),.3);
    /** Bystander. */
    private final Body middle=new Body(map,"C",new Point(7,5),.3);
    /** Candidates including an ineligible caster. */
    private final List<Body> all=List.of(mage,middle,enemy);
    /** Six mana per pulse. */
    private final Abilities.Grant grant=new Abilities.Grant("known","spell",1,false,Map.of("Mana",6000),"spell",0,false);

    /** @param kind targeting
     * @param windup ticks before first release
     * @param count pulses
     * @return sample definition */
    private Spells.Definition definition(Spells.Shape kind,int windup,int count) {
        return new Spells.Definition(grant.key(),"fire",kind,windup,count,4,5,25,8,20,true);
    }

    /** @param tick controlled step
     * @return applications against other bodies */
    private List<Spells.Application> step(int tick) {
        return mage.spells.step(tick,tick*50L,all,(a,b)->b!=a);
    }

    /** The request alone does not identify a spell reservation. */
    @Test void replacedReservation() {
        var id=UUID.randomUUID();
        mage.spells.start(id,definition(Spells.Shape.BOLT,1,1),enemy,0,0);
        mage.book.cancel();
        var other=new Abilities.Grant("known","other",1,false,Map.of("Mana",1),"other",0,false);
        mage.book.learn(other);
        mage.book.prepare(id,other.key(),0,1);
        assertTrue(step(1).isEmpty());
        assertFalse(mage.spells.active());
        assertEquals(other,mage.book.pending().grant());
        assertEquals(13000,mage.book.amount("Mana"));
    }

    /** Per-pulse funding stops before an unpaid effect. */
    @Test void channel() {
        mage.spells.start(UUID.randomUUID(),definition(Spells.Shape.BOLT,0,4),enemy,0,0);
        assertSame(enemy,step(0).getFirst().recipient());
        assertTrue(step(1).isEmpty());
        assertSame(enemy,step(4).getFirst().recipient());
        assertTrue(step(8).isEmpty());
        assertFalse(mage.spells.active());
        assertEquals(1000,mage.book.amount("Mana"));
    }

    /** Movement and school suppression release the reservation without paying. */
    @Test void interrupt() {
        var def=definition(Spells.Shape.BOLT,8,1);
        mage.spells.start(UUID.randomUUID(),def,enemy,0,0);
        assertEquals(7000,mage.book.available("Mana"));
        mage.position=new Point(4,5);
        assertTrue(step(3).isEmpty());
        assertEquals(13000,mage.book.available("Mana"));
        mage.spells.start(UUID.randomUUID(),def,enemy,4,200);
        mage.spells.interrupt("fire",64);
        assertThrows(IllegalArgumentException.class,()->mage.spells.start(UUID.randomUUID(),def,enemy,63,3150));
        assertEquals(13000,mage.book.available("Mana"));
        mage.spells.start(UUID.randomUUID(),def,enemy,64,3200);
        enemy.position=new Point(30,5);
        assertTrue(step(72).isEmpty());
        assertEquals(13000,mage.book.available("Mana"));
    }

    /** No second hit when a rendered missile would arrive. */
    @Test void bolt() {
        mage.spells.start(UUID.randomUUID(),definition(Spells.Shape.BOLT,8,1),enemy,0,0);
        assertTrue(step(7).isEmpty());
        assertSame(enemy,step(8).getFirst().recipient());
        enemy.position=new Point(29,25);
        assertTrue(step(9).isEmpty());
        assertTrue(step(30).isEmpty());
        assertEquals(7000,mage.book.amount("Mana"));
    }

    /** Every recipient needs its own approval and chain targets are unique. */
    @Test void recipients() {
        mage.spells.start(UUID.randomUUID(),definition(Spells.Shape.CIRCLE,0,1),enemy,0,0);
        var area=mage.spells.step(0,0,all,(a,b)->b==middle);
        assertEquals(1,area.size());
        assertSame(middle,area.getFirst().recipient());
        mage.spells.start(UUID.randomUUID(),definition(Spells.Shape.CHAIN,0,1),enemy,20,1000);
        var chain=step(20);
        assertEquals(2,chain.size());
        assertEquals(160000,chain.getLast().power());
        assertSame(middle,chain.getLast().recipient());
    }

    /** A companion has a responsible owner and expires at the exclusive boundary. */
    @Test void summon() {
        mage.spells.start(UUID.randomUUID(),definition(Spells.Shape.SPIRIT,0,1),mage,0,0);
        assertTrue(mage.spells.step(0,0,all,(a,b)->a==b).isEmpty());
        assertSame(mage,mage.spells.companion(3).responsible());
        assertNull(mage.spells.companion(4));
        var book=new Abilities(10,20,10,10);
        book.bind("a",30000);
        book.bind("b",50000);
        assertEquals(120000,book.available("Mana"));
        book.bind("b",0);
        assertEquals(170000,book.available("Mana"));
        assertEquals(200000,book.amount("Mana"));
    }
}
