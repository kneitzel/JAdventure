package de.jadventure.world.combat;

import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.combat.model.Revival;
import de.jadventure.world.encounter.Encounter;
import de.jadventure.world.terrain.ChunkMap;
import java.util.List;
import java.util.Set;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static de.jadventure.world.combat.model.Damage.ONE;
import static org.junit.jupiter.api.Assertions.*;

/** One instance and one deterministic simulation step per example. */
@Tag("JADV-92")
final class SettlementTest {
    /** Created by JUnit. */
    SettlementTest() {}
    /** Flat test terrain. */
    private final ChunkMap map=new ChunkMap(32,32,(x,y)->'g');
    /** Target. */
    private final Body a=new Body(map,"Wolf",new Point(10,10),.3);
    /** Guard. */
    private final Body b=new Body(map,"Wolf",new Point(11,10),.3);
    /** Attacker. */
    private final Body c=new Body(map,"Wolf",new Point(12,10),.3);
    /** Step collector. */
    private final Settlement step=new Settlement();

    /** @param points mitigated amount
     * @return ordinary physical hit */
    private Damage.Hit hit(int points) {
        long value=(long)points*ONE;
        return new Damage.Hit(Damage.Reaction.HIT,false,List.of(new Damage.Portion("slash",value,0,value)),value);
    }

    /** A released poison keeps its original owner beyond death. No new attack starts. */
    @Test @Tag("JADV-98") void poison() {
        var id=java.util.UUID.randomUUID();
        var fight=new Encounter(new Encounter.Definition(true,300,List.of()));
        fight.attack(id,Set.of(id));
        c.getBook().adjust("Leben",-150000,0);
        fight.decide(1,150,150,Set.of());
        assertTrue(fight.locked());
        var poison=new Damage.Hit(Damage.Reaction.HIT,false,List.of(new Damage.Portion("poison",
                160L*ONE,0,160L*ONE)),160L*ONE);
        step.hit(c,b,hit(1),0);
        step.residual(c,a,poison);
        var result=step.finish(299,14950);
        assertEquals(150000,b.getBook().amount("Leben"));
        assertEquals(1,result.size());
        assertEquals(c,result.getFirst().source());
        assertEquals("poison",result.getFirst().type());
        fight.decide(299,a.getBook().amount("Leben"),150000,Set.of());
        assertEquals(Encounter.Status.WON,fight.status());
        fight.decide(301,0,150000,Set.of());
        assertEquals(Encounter.Status.WON,fight.status());
        assertTrue(step.finish(301,15050).isEmpty());
    }

    /** Withdrawal of an offer, a point at the boundary, healing penalty and expiration. */
    @Test @Tag("JADV-98") void choices() {
        var life=a.getBook().getLife();
        life.fall(1000);
        life.confirmed();
        var o=life.offer(1000,"Alma",a.getPosition(),Revival.Route.SPELL);
        assertEquals(List.of(o),life.choices(10999,false,false,b.getPosition()));
        life.decline(o.id());
        assertTrue(life.choices(10999,false,false,b.getPosition()).isEmpty());
        assertTrue(life.choices(11000,false,true,b.getPosition()).isEmpty());
        assertEquals(Revival.Route.POINT,life.choices(11000,false,false,b.getPosition()).getFirst().route());
        life.offer(1000,"Alma",a.getPosition(),Revival.Route.COMBAT);
        assertTrue(life.choices(61000,true,true,b.getPosition()).isEmpty());
        c.setPower(8000);
        step.hit(c,a,hit(20),0);
        step.heal(c,a,10*ONE);
        step.finish(1,0);
        assertEquals(142000,a.getBook().amount("Leben"));
    }

    /** Do not clamp a negative intermediate balance before healing. */
    @Test void simultaneous() {
        a.getBook().adjust("Leben",-140000,0);
        assertEquals(10000,a.getBook().amount("Leben"));
        step.heal(b,a,40*ONE);
        step.hit(c,a,hit(30),0);
        step.finish(1,50);
        assertEquals(20000,a.getBook().amount("Leben"));
        a.getBook().adjust("Leben",-10000,50);
        step.hit(c,a,hit(30),0);
        step.heal(b,a,40*ONE);
        step.finish(2,100);
        assertEquals(20000,a.getBook().amount("Leben"));
        assertEquals(80*ONE,Settlement.healing(50,40,7500,12500,8000,false));
        assertEquals(120*ONE,Settlement.healing(50,40,7500,12500,8000,true));
        assertTrue(step.finish(1,50).isEmpty());
    }

    /** One strongest transfer with a reciprocal link and maximum armour. */
    @Test void redirect() {
        a.protect(new Settlement.Link(c,2000,0));
        a.protect(new Settlement.Link(b,3000,1));
        b.protect(new Settlement.Link(a,5000,0));
        b.setDefence(new Damage.Defence(new Damage.Chances(0,0,0),900,0,0,Set.of(),List.of(),0,0));
        b.getWards().add(new Settlement.Ward(c,1,2,Set.of(),20));
        step.hit(c,a,hit(100),0);
        var credits=step.finish(1,50);
        assertEquals(80000,a.getBook().amount("Leben"));
        assertEquals(140000,b.getBook().amount("Leben"));
        assertEquals(1,credits.stream().filter(x->x.kind().equals("redirect")).count());
        assertTrue(credits.contains(new Settlement.Credit(c,b,"absorb",20*ONE,0)));
        assertTrue(b.getWards().isEmpty());
    }

    /** Expiry, eligibility and depleted capacity. */
    @Test void wards() {
        var general=new Settlement.Ward(a,5,50,Set.of(),100);
        a.getWards().add(general);
        a.getWards().add(new Settlement.Ward(a,8,1,Set.of(),100));
        a.getWards().add(new Settlement.Ward(a,5,60,Set.of("slash"),30));
        step.hit(c,a,hit(60),0);
        step.finish(1,50);
        assertEquals(70*ONE,general.getLeft());
        step.hit(c,a,hit(100),0);
        step.finish(2,100);
        assertEquals(120000,a.getBook().amount("Leben"));
        assertTrue(a.getWards().isEmpty());
    }

    /** Proportional healing excludes overflow, including full health and integer ties. */
    @Test void excess() {
        a.getBook().adjust("Leben",-30000,0);
        step.heal(b,a,20*ONE);
        step.heal(c,a,40*ONE);
        var result=step.finish(1,50);
        assertEquals(10*ONE,result.getFirst().amount());
        assertEquals(20*ONE,result.getLast().amount());
        assertEquals(20*ONE,result.getLast().excess());
        step.heal(c,a,40*ONE);
        assertEquals(0,step.finish(2,100).getFirst().amount());
        a.getBook().adjust("Leben",-1000,100);
        step.heal(b,a,ONE);
        step.heal(c,a,ONE);
        var tie=step.finish(3,150);
        assertSame(b,tie.getFirst().source());
        assertEquals(ONE,tie.getFirst().amount());
        assertEquals(ONE,tie.stream().mapToLong(Settlement.Credit::amount).sum());
    }

    /** Actual damage caps leech. Reflections do not recurse. */
    @Test void reactions() {
        a.getBook().adjust("Leben",-145000,0);
        c.getBook().adjust("Leben",-20000,0);
        a.setReflect(2000);
        c.setReflect(2000);
        step.hit(c,a,hit(100),ONE);
        step.finish(1,50);
        assertEquals(134000,c.getBook().amount("Leben"));
        assertFalse(a.alive());
        step.heal(c,a,100*ONE);
        step.finish(2,100);
        a.getBook().step(9000,false);
        assertFalse(a.alive());
        step.hit(b,c,hit(200),0);
        step.hit(c,b,hit(200),0);
        step.finish(3,150);
        assertFalse(b.alive());
        assertFalse(c.alive());
    }

    /** Save once at the final death boundary. */
    @Test void rescue() {
        a.setRescue(true);
        step.hit(b,a,hit(200),0);
        step.finish(1,50);
        assertEquals(1000,a.getBook().amount("Leben"));
        step.hit(b,a,hit(1),0);
        step.finish(2,100);
        assertFalse(a.alive());
    }

    /** Four fixed units round to zero thousandths and must trigger rescue. */
    @Test void roundedRescue() {
        a.setRescue(true);
        long raw=a.getBook().amount("Leben")*10L-4;
        var hit=new Damage.Hit(Damage.Reaction.HIT,false,List.of(new Damage.Portion("slash",raw,0,raw)),raw);
        step.hit(c,a,hit,0);
        step.finish(1,50);
        assertFalse(a.isRescue());
        assertEquals(1000,a.getBook().amount("Leben"));
    }

    /** Weakness applies once to damage and once to direct healing. */
    @Test void weakenedDrain() {
        a.getBook().adjust("Leben",-40000,0);
        a.setPower(5000);
        step.hit(a,c,hit(40),5000);
        step.heal(a,a,10*ONE);
        step.finish(1,50);
        assertEquals(125000,a.getBook().amount("Leben"));
    }

    /** A dead protector cannot absorb or displace a weaker live link. */
    @Test void deadProtector() {
        var dead=new Body(map,"Wolf",new Point(13,10),.3);
        dead.getBook().adjust("Leben",-150000,0);
        a.protect(new Settlement.Link(dead,5000,0));
        a.protect(new Settlement.Link(b,3000,1));
        step.hit(c,a,hit(100),0);
        step.finish(1,50);
        assertEquals(80000,a.getBook().amount("Leben"));
        assertEquals(120000,b.getBook().amount("Leben"));
    }
}
