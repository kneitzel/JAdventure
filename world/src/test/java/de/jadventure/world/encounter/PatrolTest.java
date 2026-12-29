package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Directional obstacle rules and account-world clock boundaries. */
@Tag("JADV-49")
final class PatrolTest {
    /** Created by JUnit. */
    PatrolTest() {}

    /** Target flags apply even if the approaching NPC has opposite flags. */
    @Test
    void directions() {
        var obstacle=new Npc(Game.meadow(),"gate",new Point(18,15),.6);
        var player=new Body(Game.meadow(),"hero",new Point(16,15),.43);
        var npc=new Npc(Game.meadow(),"walker",player.getPosition(),.43);
        for (boolean p : List.of(false,true)) {
            for (boolean n : List.of(false,true)) {
                assertTrue(obstacle.change(p,n,List.of(player,npc)));
                assertTrue(npc.change(!p,!n,List.of()));
                assertEquals(p,obstacle.blocks(player));
                assertEquals(n,obstacle.blocks(npc));
                for (var body : List.of(player,npc)) {
                    var path=body.navigation(obstacle.blocks(body)?List.of(obstacle):List.of());
                    assertEquals(!obstacle.blocks(body),path.canMove(body.getPosition(),new Point(20,15)));
                    assertFalse(path.canMove(body.getPosition(),new Point(0,0)));
                }
            }
        }
        player.getPath().add(new Point(20,15));
        assertTrue(player.advance(2.5,List.of()));
        var last=player.getPosition();
        assertFalse(player.advance(80,List.of(obstacle)));
        assertEquals(last,player.getPosition());
        npc.setPosition(obstacle.getPosition());
        assertTrue(obstacle.change(true,false,List.of(player,npc)));
        assertFalse(obstacle.change(false,true,List.of(player,npc)));
        assertTrue(obstacle.blocks(player));
        assertFalse(obstacle.blocks(npc));
    }

    /** Cross over a player, wait for a clear landing and keep the original deadline for fire. */
    @Test
    void landing() {
        var road=new ChunkMap(32,32,(x,y)->'g');
        var patrol=new Patrol(road,new Point(18,9.8));
        var player=new Body(road,"hero",new Point(18,15),.43);
        var npc=new Npc(road,"walker",new Point(16,15),.43);
        for (int tick=1;tick<=180;tick++) {
            if (tick==121) {
                player.relocate(new Point(18.25,9.8));
                assertTrue(patrol.getPosition().x()>player.getPosition().x()+patrol.getRadius()+player.getRadius());
            }
            patrol.step(tick,List.of(player,npc));
            assertEquals(tick<=120,patrol.blocks(player));
            assertEquals(tick<=120,patrol.blocks(npc));
            if (tick==135) {
                assertEquals("fly",patrol.view(tick,Set.of()).action());
                assertTrue(Navigation.distance(player.getPosition(),patrol.getPosition())<.1);
            }
        }
        var point=patrol.getPosition();
        assertTrue(point.x()<player.getPosition().x()-patrol.getRadius()-player.getRadius());
        player.relocate(point);
        patrol.step(181,List.of(player,npc));
        assertEquals("fly",patrol.view(181,Set.of()).action());
        assertEquals(3,patrol.view(181,Set.of()).elapsed());
        assertEquals(5,patrol.getAltitude());
        assertFalse(patrol.blocks(player));
        assertFalse(patrol.blocks(npc));
        assertEquals(point,player.getPosition());
        assertEquals(point,patrol.getPosition());
        player.relocate(new Point(18,15));
        long flight=patrol.animation();
        for (int tick=182;tick<=241;tick++) {
            patrol.step(tick,List.of(player,npc));
            var pose=patrol.view(tick,Set.of());
            assertEquals(tick<190?"land":"walk",pose.action());
            assertEquals((tick-(tick<190?182:190))/20.0,pose.elapsed());
            assertEquals(flight+(tick<190?1:2),patrol.animation());
            assertEquals(0,patrol.getAltitude());
            assertTrue(patrol.blocks(player));
            assertTrue(patrol.blocks(npc));
            if (tick==182) assertEquals(point.x()+1.7/20,pose.x(),1e-9);
        }
        patrol.step(242,List.of(player,npc));
        assertEquals("fire",patrol.view(242,Set.of()).action());
    }

    /** Even a nonblocking guard occupies its footprint when the dragon tries to land. */
    @Test
    void occupiedByGuard() {
        var guard=new Point(21,15);
        var store=new Party.Store() {
            /** {@inheritDoc} */
            @Override public ItemStock load() { return ItemStock.fresh(Map.of()); }
            /** {@inheritDoc} */
            @Override public List<Point> residents() { return List.of(guard); }
            /** {@inheritDoc} */
            @Override public boolean commit(ItemStock value,UUID id,String request) { return fail(); }
            /** {@inheritDoc} */
            @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        };
        var world=new Party(Clock.systemUTC(),store,"grenzland",new ChunkMap(64,32,(x,y)->'g'),
                new Point(15,15),new Point(22,15));
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        world.enter(hero,new Race("human","Mensch","",180,43,100,100,"human",true),null);
        while (world.step()<190) world.tick();
        var actors=world.view(hero.id()).actors();
        var dragon=actors.stream().filter(a->a.name().equals(Game.ACCOUNT_DRAGON)).findFirst().orElseThrow();
        var resident=actors.stream().filter(a->a.name().startsWith("Wache")).findFirst().orElseThrow();
        assertEquals("fly",dragon.action());
        assertEquals(3.45,dragon.elapsed());
        assertEquals(guard,new Point(dragon.x(),dragon.y()));
        assertEquals(guard,new Point(resident.x(),resident.y()));
    }

    /** A world left empty beyond its deadline produces just one new item at entry. */
    @Test @Tag("JADV-48")
    void vacantWorld() {
        var start=new Point(17.5,15);
        var stock=ItemStock.fresh(Map.of("site",new ItemSpawn("sword",start,3L)));
        var piece=stock.pieces().values().iterator().next();
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        var race=new Race("human","Mensch","",180,43,100,100,"human",true);
        var store=new Party.Store() {
            /** Persisted snapshot after a previous visit. */
            ItemStock state=stock.take(piece,hero.id().toString(),1000);
            /** Number of writes since wake-up. */
            int changes;
            @Override public ItemStock load() { return state; }
            @Override public boolean commit(ItemStock value,UUID id,String request) {
                changes++;
                state=value;
                return true;
            }
            @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        };
        var time=new java.util.concurrent.atomic.AtomicLong(1000);
        var world=new Party(new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return Clock.fixed(instant(),zone); }
            @Override public Instant instant() { return Instant.ofEpochMilli(time.get()); }
        },store);
        world.enter(hero,race,null);
        world.leave(hero.id());
        assertEquals(0,store.changes);
        time.set(40_000);
        world.tick();
        assertEquals(0,store.changes);
        world.enter(hero,race,null);
        assertEquals(1,store.changes);
        var frame=world.view(hero.id());
        assertEquals(Set.of(piece.id()),frame.inventory());
        assertEquals(1,frame.ground().size());
        assertFalse(frame.ground().containsKey(piece.id()));
    }

    /** Distant pages have independent density limits. */
    @Test void groundPages() {
        var pieces=new java.util.HashMap<String,ItemInstance>();
        for (int i=0;i<128;i++) {
            var key=UUID.randomUUID().toString();
            pieces.put(key,new ItemInstance(key,"sword",new Point(5,5),null,null,false));
        }
        var stock=new ItemStock(Map.of(),pieces,Map.of());
        var key=UUID.randomUUID().toString();
        assertThrows(IllegalArgumentException.class,()->stock.add(new ItemInstance(key,"sword",new Point(6,5),null,null,false)));
        assertEquals(129,stock.add(new ItemInstance(key,"sword",new Point(65,5),null,null,false)).pieces().size());
    }

    /** Two valid pages share one frame budget. Nearer visible pieces take precedence. */
    @Test @Tag("JADV-65") void groundFrame() {
        var pieces=new java.util.HashMap<String,ItemInstance>();
        for (int i=0;i<129;i++) {
            var key=UUID.randomUUID().toString();
            pieces.put(key,new ItemInstance(key,"sword",new Point(i==128?32.8:31.9,5),null,null,false));
        }
        var stock=new ItemStock(Map.of(),pieces,Map.of());
        var smaller=new java.util.HashMap<>(pieces);
        smaller.remove(pieces.values().stream().filter(item->item.position().x()<32).findFirst().orElseThrow().id());
        var control=groundView(new ItemStock(Map.of(),smaller,Map.of()));
        assertEquals(128,control.ground().size());
        assertTrue(control.ground().containsValue(new Point(32.8,5)));
        var frame=groundView(stock);
        assertEquals(128,frame.ground().size());
        assertFalse(frame.ground().containsValue(new Point(32.8,5)));
    }

    /** @param stock pieces straddling a page boundary
     * @return fresh personal projection from the near side */
    private org.jadv.protocol.message.Frame groundView(ItemStock stock) {
        var store=new Party.Store() {
            @Override public ItemStock load() { return stock; }
            @Override public boolean commit(ItemStock value,UUID id,String request) { fail(); return false; }
            @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        };
        var world=new Party(Clock.systemUTC(),store,"grenzland",new ChunkMap(256,20,(x,y)->'g'),
                new Point(31,5),new Point(90,15));
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        world.enter(hero,new Race("human","Mensch","",180,43,100,100,"human",true),null);
        return world.view(hero.id());
    }
}
