package de.jadventure.world;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.Game;
import org.jadv.protocol.Hero;
import org.jadv.protocol.Point;
import org.jadv.protocol.Race;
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
        world.rolls=new java.util.Random(23);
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
        world.health.hit(source,target,new Damage.Hit(Damage.Reaction.HIT,false,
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
        actor.position=actor.before=new Point(4,15);
        assertTrue(world.detects(smith,id));
        assertTrue(world.detects(farmer,id));
        hit(actor,smith,5);
        world.tick();
        assertNull(world.offence());
        actor.position=actor.before=new Point(7,15);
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
        first.book.adjust("Leben",-21000,0);
        hit(first,smith,5);
        world.health.heal(second,first,5*Damage.ONE);
        world.tick();
        assertTrue(world.credits.stream().anyMatch(c->c.source()==second && c.kind().equals("heal") && c.amount()>0));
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
