package org.jadv.server.content;

import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises continuous travel across the real reference landscape. */
@Tag("JADV-54")
final class TravelTest {
    /** Test subject. */
    private final Hero hero=new Hero(UUID.randomUUID(),"Arno","human");
    /** Server race attributes. */
    private final Race race=new Race("human","Mensch","",180,43,100,100,"human",true);
    /** Mutable terrain cache. */
    private final ChunkMap map=Frontier.create();
    /** Default spawn. */
    private final Point start=new Point(17.5,15);

    /** Created by JUnit. */
    TravelTest() {}

    /**
     * @param terrain chosen geometry
     * @return world with a player at the default spawn
     */
    private Party create(ChunkMap terrain) {
        var world=new Party(Clock.systemUTC(),new Party.Store() {
            @Override public ItemStock load() { return ItemStock.fresh(ItemSpawn.defaults()); }
            @Override public boolean commit(ItemStock value,UUID id,String request) { fail(); return false; }
            @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        },Frontier.ID,terrain,start,new Point(120,12));
        world.enter(hero,race,null);
        return world;
    }

    /**
     * @param world simulation
     * @param goal exact target point
     */
    private void move(Party world,Point goal) {
        world.command(hero.id(),new Command("move",UUID.randomUUID().toString(),"",goal.x(),goal.y()));
    }

    /** Visit house interiors, forest, bridge, cave, ruin and dragon ground. */
    @Test @Tag("JADV-52")
    void journey() {
        var world=create(map);
        boolean bridge=false;
        for (var goal : List.of(new Point(14.5,20.5),new Point(28.5,9.5),new Point(32.5,19.5),
                new Point(47.5,23.5),new Point(61.5,15.5),new Point(70.5,15.5),
                new Point(81.5,19.5),new Point(96.5,14.5),new Point(120.5,15.5))) {
            move(world,goal);
            for (int i=0;i<1000;i++) {
                world.tick();
                var at=world.locations().get(hero.id()).point();
                assertEquals(List.of(hero.id()),world.within(at,0));
                assertFalse(map.solid((int)at.x(),(int)at.y()));
                bridge|=map.cell(at.x(),at.y())=='=';
                if (goal.equals(at)) break;
                if (world.view(hero.id()).actors().getFirst().target()==null) break;
            }
            assertEquals(goal,world.locations().get(hero.id()).point(),world.view(hero.id()).notice());
        }
        assertTrue(bridge);
        var saved=world.locations().get(hero.id());
        world.leave(hero.id());
        assertTrue(world.within(saved.point(),1).isEmpty());
        world.enter(hero,race,saved);
        assertEquals(saved,world.locations().get(hero.id()));
        var destination=new Point(4095,15);
        move(world,destination);
        assertNotNull(world.view(hero.id()).actors().getFirst().target());
        for (int i=0;i<32000 && !destination.equals(world.locations().get(hero.id()).point());i++) world.tick();
        assertEquals(new Point(4095,15),world.locations().get(hero.id()).point());
        assertTrue(map.resident()<=128);
    }

    /** A removed crossing must not permit motion through water. */
    @Test
    void blocked() {
        boolean[] closed={false};
        var terrain=new ChunkMap(4096,128,(x,y) -> closed[0] && x==64?'~':Frontier.terrain(x,y));
        var world=create(terrain);
        move(world,new Point(90,15));
        assertNotNull(world.view(hero.id()).actors().getFirst().target());
        closed[0]=true;
        terrain.invalidate();
        for (int i=0;i<800;i++) world.tick();
        assertEquals('~',world.knowledge(hero.id()).known(64,15));
        assertTrue(world.locations().get(hero.id()).point().x()<64);
        assertEquals("Weg blockiert",world.view(hero.id()).notice());
        move(world,new Point(64,15));
        assertEquals("Ziel nicht erreichbar",world.view(hero.id()).notice());
        world.leave(hero.id());
        world.enter(hero,race,new Party.Location(Frontier.ID,new Point(1e30,1e30)));
        assertEquals(start,world.locations().get(hero.id()).point());
    }

    /** Two hidden layouts must give the same acceptance, movement and feedback. */
    @Test @Tag("JADV-58")
    void unknown() {
        var open=create(new ChunkMap(256,16,(x,y)->'g'));
        var closed=create(new ChunkMap(256,16,(x,y)->x==60?'#':'g'));
        var goal=new Point(60.5,15);
        for (var world:List.of(open,closed)) world.command(hero.id(),new Command("move","same","",60.5,15));
        for (int step=0;step<80;step++) {
            var a=open.view(hero.id());
            var b=closed.view(hero.id());
            assertEquals(a.actors(),b.actors());
            assertEquals(a.replyId(),b.replyId());
            assertEquals(a.notice(),b.notice());
            assertEquals(goal,b.actors().getFirst().target());
            assertEquals('?',closed.knowledge(hero.id()).known(60,15));
            open.tick();
            closed.tick();
        }
        for (int i=0;i<320;i++) { open.tick(); closed.tick(); }
        assertEquals(goal,open.locations().get(hero.id()).point());
        assertEquals('#',closed.knowledge(hero.id()).known(60,15));
        assertTrue(closed.locations().get(hero.id()).point().x()<60);
        assertEquals("Weg blockiert",closed.view(hero.id()).notice());
        assertNull(closed.view(hero.id()).actors().getFirst().target());
    }

    /** Plan on remembered ground after a forced restart until the crossing is in view. */
    @Test @Tag("JADV-58")
    void forgottenCrossing() {
        var open=new boolean[]{true};
        var terrain=new ChunkMap(256,32,(x,y)->x==64?(open[0] && y>=14 && y<=16?'=':'~'):'g');
        var world=create(terrain);
        var memory=world.knowledge(hero.id());
        memory.observe(terrain,new Point(61.5,15.5),new de.jadventure.world.perception.model.Sight(100));
        var stored=memory.changes();
        world.leave(hero.id());
        open[0]=false;
        terrain.invalidate();
        world.enter(hero,race,null,stored);
        var here=world.knowledge(hero.id());
        assertEquals('=',here.known(64,15));
        move(world,new Point(64.5,15.5));
        assertNotNull(world.view(hero.id()).actors().getFirst().target());
        for (int i=0;i<400;i++) world.tick();
        assertEquals('~',here.known(64,15));
        assertEquals("Weg blockiert",world.view(hero.id()).notice());
        assertTrue(world.locations().get(hero.id()).point().x()<64);
    }
}
