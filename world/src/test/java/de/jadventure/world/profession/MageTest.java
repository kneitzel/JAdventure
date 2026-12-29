package de.jadventure.world.profession;

import de.jadventure.world.encounter.Spirit;
import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.encounter.Patrol;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Actual reservations, controlled interruption and account world integration. */
@Tag("JADV-105")
final class MageTest {
    /** Open hall with a wall crossing one proposed blink. */
    private final ChunkMap map=new ChunkMap(256,20,(x,y)->x==20 || this.closed && x==15?'#':'g');
    /** Human mage profile. */
    private final List<Integer> stats=List.of(6,10,8,16,12,8);
    /** Caster. */
    private final TrainedBody owner=new TrainedBody(map,"Ida",new Point(14,15),.43);
    /** Receiver. */
    private final Body enemy=new TrainedBody(map,"Ari",new Point(16,15),.43);
    /** Initial spell body. */
    private final Mage mage=owner.getTraining().getMage();
    /** Test identity. */
    private final UUID id=UUID.randomUUID();
    /** Full simulation authority. */
    private final Party party=new Party(Clock.systemUTC(),new Party.Store() {
        @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
        @Override public boolean commit(ItemStock value,UUID key,String request) { fail(); return false; }
        @Override public void delete(UUID account,UUID key,ItemStock value) { fail(); }
        @Override public boolean smith() { return true; }
    },"drachenwiese",map,new Point(14,15),new Point(90,15));

    /** Prepare a trained mage without inventory dependencies. */
    MageTest() {
        owner.getTraining().load("MAGE",50,"Feuermagier",stats);
        owner.setBook(new Abilities(8,16,12,6));
        party.enter(new Hero(id,"Ida","human","mage"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
        party.abilities(id,owner.getBook());
        party.train(id,"MAGE",50,"Feuermagier",stats);
        party.setRolls(new java.util.Random(23));
    }

    /** @param title exact action
     * @return owned spell */
    private Training.Art art(String title) { return owner.getTraining().arts().stream().filter(a->a.title().equals(title)).findFirst().orElseThrow(); }

    /** No regeneration, preparation, release, rejection, school and rank boundaries. */
    @Test void mana() {
        var fire=art("Feuerball 1");
        assertThrows(java.util.NoSuchElementException.class,()->art("Feuerball 2"));
        mage.setFire(100);
        assertEquals(65,art("Feuerball 5").price());
        mage.start(UUID.randomUUID(),fire,enemy,0,0);
        owner.getSpells().interrupt("fire",60);
        assertNull(owner.getBook().pending());
        assertThrows(IllegalArgumentException.class,()->mage.start(UUID.randomUUID(),fire,enemy,30,1500));
        mage.start(UUID.randomUUID(),art("Frostpfeil"),enemy,30,1500);
        owner.getSpells().cancel();
        for (int i=1;i<=17;i++) {
            int tick=i*60;
            mage.start(UUID.randomUUID(),fire,enemy,tick,tick*50L);
            assertTrue(owner.getSpells().step(tick+29,0,List.of(),(a,b)->true).isEmpty());
            assertSame(enemy,owner.getSpells().step(tick+30,(tick+30)*50L,List.of(),(a,b)->true).getFirst().recipient());
        }
        assertEquals(2000,owner.getBook().amount("Mana"));
        assertThrows(IllegalArgumentException.class,()->mage.start(UUID.randomUUID(),fire,enemy,1200,60000));
    }

    /** @return identified smith */
    private String reference() {
        return Long.toString(party.view(id).actors().stream().filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow().reference());
    }

    /** @param count simulation steps without regeneration */
    private void run(int count) { for (int i=0;i<count;i++) party.tick(); }

    /** Each path has its own outcome, using the original visible target. */
    @Test void fire() {
        party.technique(id,UUID.randomUUID(),"Feuerball 1",reference(),"",false);
        run(30);
        assertEquals(162000,owner.getBook().amount("Mana"));
        assertTrue(party.credits().stream().anyMatch(c->id.equals(c.source().getHero())));
        party.train(id,"MAGE",50,"Frostmagier",stats);
        run(40);
        assertTrue(party.credits().stream().anyMatch(c->id.equals(c.source().getHero())));
        party.technique(id,UUID.randomUUID(),"Frostpfeil",reference(),"",false);
        run(30);
        assertTrue(party.credits().stream().anyMatch(c->Training.of(c.target()).has("Eis",party.step())));
    }

    /** Third pulse refunds its price. The fourth costs mana and there is no fifth. */
    @Test void arcane() {
        party.train(id,"MAGE",50,"Arkanist",stats);
        party.technique(id,UUID.randomUUID(),"Arkanstrahl",reference(),"",false);
        run(60);
        assertEquals(160000,owner.getBook().amount("Mana"));
        run(20);
        assertEquals(154000,owner.getBook().amount("Mana"));
        run(20);
        assertTrue(party.credits().stream().noneMatch(c->id.equals(c.source().getHero())));
        assertEquals(154000,owner.getBook().amount("Mana"));
    }

    /** Recheck a stationary ground centre and enforce the original cost and deadline. */
    @Test void ground() {
        var aim=new Point(16,15);
        var key=UUID.randomUUID();
        party.technique(id,key,"Flammenfeld","","",false,aim);
        assertEquals(148000,owner.getBook().available("Mana"));
        assertEquals(172000,owner.getBook().amount("Mana"));
        run(40);
        assertEquals(148000,owner.getBook().amount("Mana"));
        run(20);
        assertTrue(party.credits().isEmpty());
        assertEquals("Bereits ausgeführt",party.technique(id,key,"Flammenfeld","","",false,aim));
        assertThrows(IllegalArgumentException.class,()->party.technique(id,UUID.randomUUID(),"Flammenfeld","","",false,aim));
        assertEquals(148000,owner.getBook().amount("Mana"));
    }

    /** Available ranks and specialisations come only from the personal live profile. */
    @Test void choices() {
        party.mastery(id,Map.of("Feuer",249));
        assertFalse(party.training(id).stream().anyMatch(a->a.name().equals("Feuerball 2")));
        party.mastery(id,Map.of("Feuer",250));
        assertTrue(party.training(id).stream().anyMatch(a->a.name().equals("Feuerball 2")));
        assertThrows(IllegalArgumentException.class,()->party.technique(id,UUID.randomUUID(),"Eislanze",reference(),"",false));
        party.train(id,"MAGE",35,"Frostmagier",stats);
        assertEquals(3,party.training(id).stream().filter(a->a.scope().equals("Eislanze")).count());
        assertFalse(party.training(id).stream().anyMatch(a->a.scope().equals("Flammenstoß")));
        party.technique(id,UUID.randomUUID(),"Eislanze · sparsam",reference(),"",false);
        run(20);
        assertEquals(160000,owner.getBook().amount("Mana"));
        assertThrows(IllegalArgumentException.class,()->party.technique(id,UUID.randomUUID(),"Eislanze",reference(),"",false));
    }

    /** Barrier and companion details are personal and expire at their exact step. */
    @Test void barrier() {
        party.technique(id,UUID.randomUUID(),"Barriere","","",false);
        run(1);
        assertTrue(party.posture(id).contains("Barriere 46"));
        run(159);
        assertTrue(party.posture(id).contains("Barriere 46"));
        run(1);
        assertFalse(party.posture(id).contains("Barriere"));
    }

    /** A wall refuses the whole operation before payment. */
    @Test void blink() {
        assertThrows(IllegalArgumentException.class,()->party.technique(id,UUID.randomUUID(),"Blinzeln","","",false,new Point(22,15)));
        assertEquals(172000,owner.getBook().amount("Mana"));
        var to=new Point(16,15);
        party.technique(id,UUID.randomUUID(),"Blinzeln","","",false,to);
        run(1);
        assertEquals(to,party.point(id));
        assertEquals(154000,owner.getBook().amount("Mana"));
    }

    /** Owner remains responsible after a path change. No second spirit or lifetime extension. */
    @Test void spirit() {
        party.technique(id,UUID.randomUUID(),"Elementargeist","","",false);
        run(40);
        assertTrue(party.posture(id).contains("Geist 30 s"));
        assertEquals(1,party.view(id).actors().stream().filter(a->a.name().startsWith("Geist · ")).count());
        party.train(id,"MAGE",50,"Arkanist",stats);
        run(20);
        assertThrows(IllegalArgumentException.class,()->party.technique(id,UUID.randomUUID(),"Elementargeist","","",false));
        party.technique(id,UUID.randomUUID(),"Geist greift an",reference(),"",false);
        run(1);
        assertTrue(party.credits().stream().anyMatch(c->c.source() instanceof Spirit && id.equals(c.source().responsible().getHero())));
        party.technique(id,UUID.randomUUID(),"Geist hält inne","","",false);
        run(580);
        assertTrue(party.view(id).actors().stream().noneMatch(a->a.name().startsWith("Geist · ")));
    }

    /** Temporary wall between origin and reserved ground target. */
    private boolean closed;

    /** A newly obstructed field must release its reservation without casting. */
    @Test void obstructed() {
        party.technique(id,UUID.randomUUID(),"Flammenfeld","","",false,new Point(16,15));
        assertEquals(148000,owner.getBook().available("Mana"));
        closed=true;
        map.invalidate();
        run(60);
        assertEquals(172000,owner.getBook().available("Mana"));
        assertEquals(172000,owner.getBook().amount("Mana"));
        assertTrue(party.credits().isEmpty());
    }

    /** Disengagement clears the previous attempt's burn before its first pulse. */
    @Test void smithReset() {
        party.technique(id,UUID.randomUUID(),"Feuerball 1",reference(),"",false);
        run(30);
        var hit=party.credits().stream().filter(c->id.equals(c.source().getHero())).findFirst().orElseThrow();
        var smith=(Npc)hit.target();
        smith.getThreat().forget(hit.source());
        run(1);
        assertEquals(smith.getBook().maximum("Leben"),smith.getBook().amount("Leben"));
        run(39);
        assertFalse(party.credits().stream().anyMatch(c->id.equals(c.source().getHero())));
    }

    /** Moving the caster behind a distant wall cannot move the field. */
    @Test void fixedField() {
        var centre=new Point(16,15);
        party.technique(id,UUID.randomUUID(),"Flammenfeld","","",true,centre);
        run(59);
        party.intervene("teleport",id.toString(),new Point(60,15),"",change->{});
        party.intervene("relocate","dragon",centre,"",change->{});
        run(1);
        assertTrue(party.credits().stream().anyMatch(c->id.equals(c.source().getHero()) && c.target() instanceof Patrol
                && c.kind().equals("damage") && c.amount()>0));
    }

    /** Disengagement also clears temporary control effects. */
    @Test void smithFrost() {
        party.train(id,"MAGE",50,"Frostmagier",stats);
        party.technique(id,UUID.randomUUID(),"Frostpfeil",reference(),"",false);
        run(30);
        var hit=party.credits().stream().filter(c->id.equals(c.source().getHero())).findFirst().orElseThrow();
        var smith=(Npc)hit.target();
        assertTrue(smith.getTraining().has("Eis",party.step()));
        smith.getThreat().forget(hit.source());
        run(1);
        assertFalse(smith.getTraining().has("Eis",party.step()));
    }
}
