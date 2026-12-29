package de.jadventure.world.terrain;

import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.perception.model.Changes;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.sync.TerrainSurvey;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Compare an issued, encoded sequence against a separate world using a fresh search on every call. */
@Tag("JADV-150")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class ProjectionTest {
    /** One shared immutable starting allocation. */
    private final ItemStock stock=ItemStock.fresh(Map.of("site",new ItemSpawn("sword",new Point(19,15.5),null)));
    /** Reused spawn on the test road. */
    private static final Point START=new Point(15.5,15.5);
    /** Personal visitor in both worlds. */
    private final UUID observer=UUID.randomUUID();
    /** Only the first world may reuse its personal release. */
    private final Party actual=world(),expected=world();
    /** Visit-specific cursors, including real wire reconstruction. */
    private final Updates tx=new Updates(),rx=new Updates();
    /** Most recent decision made by the serving world. */
    private boolean reused;

    /** Create an independent terrain and simulation with the same initially concealed patrol.
     * @return test world before arrivals */
    private Party world() {
        var terrain=new ChunkMap(256,96,(x,y)->x==65 && y==15?'#':'g');
        return new Party(Clock.systemUTC(),new Party.Store() {
            @Override public ItemStock load() { return stock; }
            @Override public boolean commit(ItemStock value,UUID id,String request) { return fail(); }
            @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        },"grenzland",terrain,START,new Point(90.5,15.5));
    }

    /** Enter the same public identity in both simulations.
     * @param id new visitor
     * @param name display name
     * @param x initial position along the road */
    private void enter(UUID id,String name,double x) {
        var hero=new Hero(id,name,"human");
        var race=new Race("human","Mensch","",180,43,100,100,"human",true);
        for (var world:List.of(actual,expected))
            world.enter(hero,race,new Party.Location("grenzland",new Point(x,15.5)));
    }

    /** Compare every field after a fresh network round trip.
     * @return transmitted change before reconstruction
     * @throws IOException on invalid encoding */
    private Play compare() throws IOException {
        var knowledge=actual.knowledge(observer);
        var patch=knowledge.window(0,0);
        var survey=new TerrainSurvey(knowledge.eye(),knowledge.strength(),patch,patch,patch);
        tx.movement(actual.discontinuity(observer));
        var release=actual.observation(observer,tx.reusable(rx.sequence(),knowledge.replacements()));
        reused=release.steady();
        var delta=tx.publish(release,actual.step(),rx.sequence(),survey,null,knowledge.replacements());
        var bytes=AccountPacket.command(1,"frame","","","","").withPlay(delta).encode();
        var frame=rx.apply(AccountPacket.decode(bytes,true).play());
        assertEquals(expected.view(observer),frame);
        assertEquals(expected.knowledge(observer).window(0,0),rx.terrain());
        return delta;
    }

    /** Sample the dragon after a gap in publication, with the simulation still running.
     * @param tick requested simulation step
     * @return changed dragon row on the wire
     * @throws IOException on invalid encoding */
    private Actor dragonAt(int tick) throws IOException {
        while (actual.step()<tick) {
            actual.tick();
            expected.tick();
        }
        return dragon(compare().frame());
    }

    /** Select the named patrol regardless of other visible actors.
     * @param frame personal release or decoded change
     * @return the expected dragon
     * @throws java.util.NoSuchElementException if the dragon was absent */
    private static Actor dragon(Frame frame) {
        return frame.actors().stream()
                .filter(a->a.name().equals(Game.ACCOUNT_DRAGON)).findFirst().orElseThrow();
    }

    /** A delayed delta and a new arrival both start midway through the confirmed landing.
     * @throws IOException on invalid encoding */
    @Test @Tag("JADV-49") void landing() throws IOException {
        enter(observer,"Ada",76);
        assertEquals("fly",dragonAt(180).action());
        var landing=dragonAt(185);
        assertEquals("land",landing.action());
        assertEquals(.2,landing.elapsed());
        var late=UUID.randomUUID();
        enter(late,"Bert",77);
        var other=dragon(actual.view(late));
        assertEquals(landing.action(),other.action());
        assertEquals(landing.elapsed(),other.elapsed());
        for (var world:List.of(actual,expected)) world.leave(late);
        var walk=dragonAt(189);
        assertEquals("walk",walk.action());
        assertEquals(0,walk.elapsed());
    }

    /** With movement suspended the pose still expires on the confirmed clock.
     * @throws IOException on invalid encoding */
    @Test @Tag("JADV-49") void suspendedLanding() throws IOException {
        enter(observer,"Ada",76);
        var landing=dragonAt(185);
        assertEquals("land",landing.action());
        for (var world:List.of(actual,expected)) {
            world.leave(observer);
            while (world.step()<194) world.tick();
        }
        var late=UUID.randomUUID();
        enter(late,"Bert",77);
        var dragon=dragon(actual.view(late));
        assertEquals(landing.x(),dragon.x());
        assertEquals("walk",dragon.action());
        assertEquals(.25,dragon.elapsed());
    }

    /** Closing the sight line revokes fire. A fresh observation uses the current pose.
     * @throws IOException on invalid encoding */
    @Test @Tag("JADV-97") void hiddenFire() throws IOException {
        enter(observer,"Ada",76);
        var fire=dragonAt(251);
        assertEquals("fire",fire.action());
        assertEquals(.5,fire.elapsed());
        var wall=registerDoor();
        for (var world:List.of(actual,expected)) ChunkMapTest.paint(world.terrain(),82,15,wall.symbol());
        assertEquals(List.of(fire.key()),compare().removed());
        for (var world:List.of(actual,expected)) ChunkMapTest.paint(world.terrain(),82,15,'g');
        var again=dragonAt(271);
        assertNotEquals(fire.reference(),again.reference());
        assertEquals("fire",again.action());
        assertEquals(1.5,again.elapsed());
    }

    /** Prepare the same opaque door for both simulations.
     * @return the terrain surface to insert on the sight line */
    private Surface registerDoor() {
        var wall=new Surface((char)Surface.FIRST,"door",1,"Tür","Zu","#112233","",false,100,0,300);
        for (var world:List.of(actual,expected)) world.terrain().register(wall);
        return wall;
    }

    /** A distant door is not a terrain grant. Its ray still matters for a stationary recipient.
     * @throws IOException on encoding failure */
    @Test void door() throws IOException {
        enter(observer,"Ada",START.x());
        assertEquals(1,compare().frame().actors().size());
        assertNull(compare().terrain());
        assertTrue(reused);
        var wall=registerDoor();
        for (char symbol:new char[]{'g',wall.symbol()}) {
            for (var world:List.of(actual,expected)) world.edit(GroundDraft.Target.INSTANCE,world.terrain().version(),
                    List.of(new GroundDraft.Cell(65,15,symbol)),0,observer,"Sicht",ignored->{});
            var delta=compare();
            assertFalse(reused);
            if (symbol=='g') assertEquals(90.5,delta.frame().actors().getFirst().x());
            else assertEquals(1,delta.removed().size());
            assertEquals('?',rx.terrain().cells().charAt(15*96+65));
            assertNull(delta.terrain());
            compare();
            assertTrue(reused);
        }
        for (var world:List.of(actual,expected)) ChunkMapTest.paint(world.terrain(),205,60,'w');
        compare();
        assertTrue(reused);
        for (var world:List.of(actual,expected)) world.intervene("relocate","dragon",new Point(205,61),"",change->{});
        compare();
        assertFalse(reused);
        for (var world:List.of(actual,expected)) ChunkMapTest.paint(world.terrain(),65,15,'g');
        compare();
        assertTrue(reused);
    }

    /** Departures, arrivals, public appearance and movement across a dense group.
     * @throws IOException on invalid personal views */
    @Test void crowd() throws IOException {
        enter(observer,"Ada",START.x());
        var visitors=new java.util.ArrayList<UUID>();
        for (int i=0;i<99;i++) {
            var id=UUID.randomUUID();
            visitors.add(id);
            enter(id,"Gast"+i,START.x());
        }
        assertEquals(100,compare().frame().actors().size());
        compare();
        assertTrue(reused);
        for (int i=0;i<visitors.size();i++) {
            var command=new Command("move","walk-"+i,"",21+i%3,15.5);
            for (var world:List.of(actual,expected)) world.command(visitors.get(i),command);
        }
        for (int i=0;i<53;i++) {
            actual.tick();
            expected.tick();
            compare();
            if (i==0) assertFalse(reused);
        }
        for (var world:List.of(actual,expected)) for (var id:visitors) world.leave(id);
        assertEquals(99,compare().removed().size());
        compare();
        assertTrue(reused);
    }

    /** A remote transfer and a rejected edit confer no new knowledge.
     * @throws IOException on invalid projection */
    @Test void endpoints() throws IOException {
        enter(observer,"Ada",START.x());
        var visitor=UUID.randomUUID();
        enter(visitor,"Bert",180);
        compare();
        for (double x:new double[]{210,21,220}) {
            for (var world:List.of(actual,expected)) world.land(visitor,new Point(x,15.5));
            var delta=compare();
            assertEquals(x==210,reused);
            if (x==21) assertEquals("Bert",delta.frame().actors().getFirst().name());
            if (x==220) assertFalse(delta.frame().actors().stream().anyMatch(a->a.x()==220));
        }
        var key=stock.pieces().keySet().iterator().next();
        var far=new Point(145,15.5);
        assertThrows(IllegalStateException.class,()->actual.intervene("moveItem",key,far,"",change->{
            throw new IllegalStateException("rollback");
        }));
        compare();
        assertTrue(reused);
        for (var world:List.of(actual,expected)) world.intervene("moveItem",key,far,"",change->{});
        assertEquals(List.of(key),compare().retired());
        for (var world:List.of(actual,expected)) world.intervene("moveItem",key,new Point(19,15.5),"",change->{});
        assertTrue(compare().frame().ground().containsKey(key));
        for (int i=0;i<2;i++) {
            for (var world:List.of(actual,expected)) world.intervene("moveItem",key,new Point(21,15.5),"",change->{});
            assertTrue(compare().frame().ground().keySet().iterator().next().startsWith("view-"));
        }
    }

    /** Only a reader missing the retained prefix loses its object base.
     * @throws IOException on invalid recovery */
    @Test void overrun() throws IOException {
        enter(observer,"Ada",START.x());
        var fast=UUID.randomUUID();
        enter(fast,"Bert",19);
        var leaving=UUID.randomUUID();
        enter(leaving,"Clara",12);
        compare();
        var other=actual.observation(fast,null);
        var history=actual.terrain().getRegions().getChanges();
        for (int i=0;i<=Changes.LIMIT;i++) {
            history.record(i/10,new Point(225,53),null);
            if (i%64==0) {
                other=actual.observation(fast,other.mark());
                assertTrue(other.steady());
            }
        }
        for (var world:List.of(actual,expected)) world.leave(leaving);
        var discarded=actual.observation(observer,tx.reusable(rx.sequence(),actual.knowledge(observer).replacements()));
        assertTrue(discarded.expired());
        expected.view(observer);
        assertEquals(0,compare().base());
        assertFalse(reused);
        assertFalse(actual.observation(fast,other.mark()).expired());
        assertNotEquals(0,compare().base());
        assertTrue(reused);
        // The intermediate proposal sees a new object but its connection has no credit.
        for (int i=0;i<Changes.LIMIT/2-1;i++) history.record(i,new Point(225,53),null);
        enter(leaving,"Clara",12);
        var attempt=actual.observation(observer,tx.reusable(rx.sequence(),actual.knowledge(observer).replacements()));
        assertFalse(attempt.steady());
        assertFalse(attempt.expired());
        assertEquals(expected.view(observer),attempt.data());
        for (int i=0;i<=Changes.LIMIT/2;i++) history.record(i,new Point(225,53),null);
        assertEquals(0,compare().base());
        actual.leave(leaving);
        var old=other.mark();
        actual.leave(fast);
        actual.enter(new Hero(fast,"Bert","human"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
        assertFalse(actual.observation(fast,old).steady());
        actual.leave(fast);
        actual.leave(observer);
        assertEquals(0,actual.terrain().getRegions().links());
    }
}
