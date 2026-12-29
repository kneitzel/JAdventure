package de.jadventure.world.combat;

import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.terrain.ChunkMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Simulated steps with a bystander between source and original target. */
@Tag("JADV-93")
final class SpellsTest {
    /** Created by JUnit. */
    SpellsTest() {
        mage.getBook().learn(grant);
        mage.getBook().adjust("Mana",-107000,0);
    }
    /** Terrain. */
    private final ChunkMap map=new ChunkMap(32,32,(x,y)->'g');
    /** Caster. */
    private final Body mage=new Body(map,"A",new Point(5,5),.3) {
        @Override protected Body summon(String name) { return new de.jadventure.world.encounter.Spirit(this,name); }
    };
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
        return mage.getSpells().step(tick,tick*50L,all,(a,b)->b!=a);
    }

    /** The request alone does not identify a spell reservation. */
    @Test void replacedReservation() {
        var id=UUID.randomUUID();
        mage.getSpells().start(id,definition(Spells.Shape.BOLT,1,1),enemy,0,0);
        mage.getBook().cancel();
        var other=new Abilities.Grant("known","other",1,false,Map.of("Mana",1),"other",0,false);
        mage.getBook().learn(other);
        mage.getBook().prepare(id,other.key(),0,1);
        assertTrue(step(1).isEmpty());
        assertFalse(mage.getSpells().active());
        assertEquals(other,mage.getBook().pending().grant());
        assertEquals(13000,mage.getBook().amount("Mana"));
    }

    /** Per-pulse funding stops before an unpaid effect. */
    @Test void channel() {
        mage.getSpells().start(UUID.randomUUID(),definition(Spells.Shape.BOLT,0,4),enemy,0,0);
        assertSame(enemy,step(0).getFirst().recipient());
        assertTrue(step(1).isEmpty());
        assertSame(enemy,step(4).getFirst().recipient());
        assertTrue(step(8).isEmpty());
        assertFalse(mage.getSpells().active());
        assertEquals(1000,mage.getBook().amount("Mana"));
    }

    /** Movement and school suppression release the reservation without paying. */
    @Test void interrupt() {
        var def=definition(Spells.Shape.BOLT,8,1);
        mage.getSpells().start(UUID.randomUUID(),def,enemy,0,0);
        assertEquals(7000,mage.getBook().available("Mana"));
        mage.setPosition(new Point(4,5));
        assertTrue(step(3).isEmpty());
        assertEquals(13000,mage.getBook().available("Mana"));
        mage.getSpells().start(UUID.randomUUID(),def,enemy,4,200);
        mage.getSpells().interrupt("fire",64);
        assertThrows(IllegalArgumentException.class,()->mage.getSpells().start(UUID.randomUUID(),def,enemy,63,3150));
        assertEquals(13000,mage.getBook().available("Mana"));
        mage.getSpells().start(UUID.randomUUID(),def,enemy,64,3200);
        enemy.setPosition(new Point(30,5));
        assertTrue(step(72).isEmpty());
        assertEquals(13000,mage.getBook().available("Mana"));
    }

    /** No second hit when a rendered missile would arrive. */
    @Test void bolt() {
        mage.getSpells().start(UUID.randomUUID(),definition(Spells.Shape.BOLT,8,1),enemy,0,0);
        assertTrue(step(7).isEmpty());
        assertSame(enemy,step(8).getFirst().recipient());
        enemy.setPosition(new Point(29,25));
        assertTrue(step(9).isEmpty());
        assertTrue(step(30).isEmpty());
        assertEquals(7000,mage.getBook().amount("Mana"));
    }

    /** Every recipient needs its own approval and chain targets are unique. */
    @Test void recipients() {
        mage.getSpells().start(UUID.randomUUID(),definition(Spells.Shape.CIRCLE,0,1),enemy,0,0);
        var area=mage.getSpells().step(0,0,all,(a,b)->b==middle);
        assertEquals(1,area.size());
        assertSame(middle,area.getFirst().recipient());
        mage.getSpells().start(UUID.randomUUID(),definition(Spells.Shape.CHAIN,0,1),enemy,20,1000);
        var chain=step(20);
        assertEquals(2,chain.size());
        assertEquals(160000,chain.getLast().power());
        assertSame(middle,chain.getLast().recipient());
    }

    /** A companion has a responsible owner and expires at the exclusive boundary. */
    @Test void summon() {
        mage.getSpells().start(UUID.randomUUID(),definition(Spells.Shape.SPIRIT,0,1),mage,0,0);
        assertTrue(mage.getSpells().step(0,0,all,(a,b)->a==b).isEmpty());
        assertSame(mage,mage.getSpells().companion(3).responsible());
        assertNull(mage.getSpells().companion(4));
        var book=new Abilities(10,20,10,10);
        book.bind("a",30000);
        book.bind("b",50000);
        assertEquals(120000,book.available("Mana"));
        book.bind("b",0);
        assertEquals(170000,book.available("Mana"));
        assertEquals(200000,book.amount("Mana"));
    }
}
