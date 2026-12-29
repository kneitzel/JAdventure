package de.jadventure.world.combat.model;

import de.jadventure.world.combat.Body;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Contributions and offences have independent lifetimes in the same encounter. */
@Tag("JADV-99")
final class ContributionTest {
    /** One stable party for the two actors. */
    private final UUID group=UUID.randomUUID();
    /** A visible protected smith and a nearby open dragon. */
    private final Party world=new Party(Clock.systemUTC(),new Party.Store() {
        @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
        @Override public boolean commit(ItemStock value,UUID id,String request) { fail(); return false; }
        @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        @Override public boolean smith() { return true; }
    },"drachenwiese",new ChunkMap(256,20,(x,y)->'g'),new Point(16.2,15),new Point(22,15));

    /** Keep target permissions independent of randomness. */
    ContributionTest() {
        world.participation(id->group,false);
        world.rules(p->false,(a,b)->true,false,(a,b)->{});
        world.setRolls(new java.util.Random(23));
    }

    /** Create a close combat participant.
     * @param paladin use the holy challenge instead of warrior provocation
     * @return the admitted actor */
    private UUID enter(boolean paladin) {
        var id=UUID.randomUUID();
        world.enter(new Hero(id,paladin?"Ada":"Bert","human",paladin?"paladin":"warrior"),
                new Race("human","Mensch","",180,43,100,100,"human",true),null);
        world.train(id,paladin?"PALADIN":"WARRIOR",50,"",List.of(12,7,13,7,11,10));
        var book=new Abilities(13,7,11,12);
        if (!paladin) book.physical(true);
        world.abilities(id,book);
        return id;
    }

    /** Access simulation fixtures solely to inject deterministic settlement events.
     * @param name field to read
     * @return actual instance under test
     * @throws ReflectiveOperationException if the fixture changes */
    private Object fixture(String name) throws ReflectiveOperationException {
        var field=Party.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(world);
    }

    /** Queue one verified, unblocked strike.
     * @param source contributing figure
     * @param target receiver
     * @param points whole hit points */
    private void hit(Body source,Body target,int points) {
        long value=points*Damage.ONE;
        world.getHealth().hit(source,target,new Damage.Hit(Damage.Reaction.HIT,false,
                List.of(new Damage.Portion("slash",value,0,value)),value),0);
    }

    /** Successful taunts open the first circle and count once despite repeated delivery.
     * @throws ReflectiveOperationException if the fixture changes */
    @Test @Tag("JADV-95") @Tag("JADV-96") @Tag("JADV-108")
    void provocations() throws ReflectiveOperationException {
        var warrior=enter(false);
        var paladin=enter(true);
        for (var id:List.of(warrior,paladin)) {
            var dragon=world.view(id).actors().stream().filter(a->a.name().equals(Game.ACCOUNT_DRAGON)).findFirst().orElseThrow();
            var ref=Long.toString(dragon.reference());
            String action=id.equals(warrior)?"Provokation":"Herausforderung";
            var key=UUID.randomUUID();
            world.technique(id,key,action,ref,"",false);
            world.technique(id,key,action,ref,"",false);
            assertNotNull(world.attempt());
        }
        var witness=enter(true);
        assertTrue(world.rewardAttempts(witness).isEmpty());
        for (var id:List.of(warrior,paladin)) {
            var attempts=world.rewardAttempts(id);
            assertEquals(1,attempts.size());
            assertEquals("Jungdrache",attempts.getFirst().enemy());
            assertTrue(attempts.getFirst().eligible());
        }
        var body=(Body)((Map<?,?>)fixture("walkers")).get(warrior);
        hit(body,(Body)fixture("patrol"),100000);
        world.tick();
        var result=world.victory().records();
        for (var id:List.of(warrior,paladin)) {
            assertEquals(1L,result.get(id).amounts().get("taunt"));
            assertEquals(group,result.get(id).circle());
            assertTrue(result.get(id).eligible());
        }
    }

    /** Read the currently identified dragon.
     * @param viewer active observer
     * @return the released patrol
     * @throws java.util.NoSuchElementException if the dragon is missing */
    private Actor dragon(UUID viewer) {
        return world.view(viewer).actors().stream().filter(a->a.name().equals(Game.ACCOUNT_DRAGON))
                .findFirst().orElseThrow();
    }

    /** Follow a real taunt, pursuit and return past the scheduled touchdown.
     * @param blocked keep a second visitor under the returning patrol */
    private void airborneReturn(boolean blocked) {
        var warrior=enter(false);
        var witness=enter(true);
        while (world.step()<121) world.tick();
        world.land(warrior,new Point(11,15));
        if (blocked) world.land(witness,new Point(22,15));
        var flight=dragon(warrior);
        assertEquals("fly",flight.action());
        world.technique(warrior,UUID.randomUUID(),"Provokation",Long.toString(flight.reference()),"",false);
        assertNotNull(world.attempt());
        while (world.step()<185) {
            world.tick();
            var pose=dragon(witness);
            assertEquals("fly",pose.action());
            assertEquals((world.step()-121)/20.0,pose.elapsed());
        }
        assertTrue(dragon(witness).x()<18);
        long prior=dragon(witness).reference();
        world.leave(warrior);
        int deadline=blocked?486:260;
        while (world.step()<deadline) {
            world.tick();
            var pose=dragon(witness);
            if (!blocked && pose.action().equals("land")) break;
            assertEquals("fly",pose.action(),"step "+world.step());
            assertEquals((world.step()-121)/20.0,pose.elapsed());
            if (world.step()==260) assertEquals(22,pose.x(),1e-9);
        }
        if (blocked) {
            assertNotEquals(prior,dragon(witness).reference());
            assertEquals(22,dragon(witness).x(),1e-9);
            assertEquals(new Point(22,15),world.point(witness));
            world.land(witness,new Point(16,15));
            world.tick();
        }
        assertEquals("land",dragon(witness).action());
        assertEquals(0,dragon(witness).elapsed());
    }

    /** The flight clock survives the 300-step encounter reset until the visitor leaves. */
    @Test @Tag("JADV-49") @Tag("JADV-96") @Tag("JADV-97")
    void provokedFlight() { airborneReturn(true); }

    /** Combat cleanup on the first free return step cannot replace the confirmed landing. */
    @Test @Tag("JADV-49") @Tag("JADV-97")
    void freeReturn() { airborneReturn(false); }

    /** A successful challenge is an attack even before any injury.
     * @throws ReflectiveOperationException if the fixture changes */
    @Test @Tag("JADV-122") void witnessedChallenge() throws ReflectiveOperationException {
        var id=enter(false);
        var smith=world.view(id).actors().stream().filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow();
        assertThrows(IllegalArgumentException.class,()->world.technique(id,UUID.randomUUID(),"Provokation","0","",false));
        assertNull(world.offence());
        world.technique(id,UUID.randomUUID(),"Provokation",Long.toString(smith.reference()),"",false);
        assertNotNull(world.offence());
        assertEquals(id,world.offence().actor());
        world.reported();
        hit((Body)((Map<?,?>)fixture("walkers")).get(id),(Body)fixture("smith"),5);
        world.tick();
        assertNull(world.offence());
    }

    /** The nearby farmer can identify the attacker even when the victim dies.
     * @throws ReflectiveOperationException if the fixture changes */
    @Test @Tag("JADV-122") void witnessedFatalHit() throws ReflectiveOperationException {
        var id=enter(false);
        var smith=(Body)fixture("smith");
        hit((Body)((Map<?,?>)fixture("walkers")).get(id),smith,100000);
        world.tick();
        assertFalse(smith.alive());
        assertNotNull(world.offence());
        assertEquals(id,world.offence().actor());
        assertEquals(1,world.offence().witnesses());
    }

    /** Appearance permits combat observation but cannot identify an offender.
     * @throws ReflectiveOperationException if the fixture changes */
    @Test @Tag("JADV-56") @Tag("JADV-122") void appearanceOnly() throws ReflectiveOperationException {
        var id=enter(false);
        var actor=(Body)((Map<?,?>)fixture("walkers")).get(id);
        var smith=(Npc)fixture("smith");
        var farmer=(Npc)fixture("farmer");
        actor.relocate(new Point(4,15));
        assertTrue(world.detects(smith,id));
        assertTrue(world.detects(farmer,id));
        hit(actor,smith,5);
        world.tick();
        assertNull(world.offence());
        actor.relocate(new Point(7,15));
        hit(actor,smith,5);
        world.tick();
        assertNotNull(world.offence());
        assertEquals(id,world.offence().actor());
        assertEquals(1,world.offence().witnesses());
    }

    /** A healer's first witnessed attack is independent of previous support.
     * @throws ReflectiveOperationException if the fixture changes */
    @Test @Tag("JADV-122") void witnessedAfterSupport() throws ReflectiveOperationException {
        var a=enter(false);
        var b=enter(true);
        var actors=(Map<?,?>)fixture("walkers");
        var first=(Body)actors.get(a);
        var second=(Body)actors.get(b);
        var smith=(Body)fixture("smith");
        first.getBook().adjust("Leben",-21000,0);
        hit(first,smith,5);
        world.getHealth().heal(second,first,5*Damage.ONE);
        world.tick();
        assertTrue(world.credits().stream().anyMatch(c->c.source()==second && c.kind().equals("heal") && c.amount()>0));
        assertEquals(a,world.offence().actor());
        world.reported();
        hit(second,smith,5);
        hit(second,smith,5);
        world.tick();
        assertEquals(b,world.offence().actor());
        world.reported();
        assertNull(world.offence());
    }
}
