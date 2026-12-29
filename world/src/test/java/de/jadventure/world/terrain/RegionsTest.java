package de.jadventure.world.terrain;

import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.encounter.Patrol;
import de.jadventure.world.inventory.Custody;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.movement.Navigation;
import de.jadventure.world.perception.Knowledge;
import de.jadventure.world.perception.Optics;
import de.jadventure.world.perception.Perception;
import de.jadventure.world.perception.model.Sight;
import de.jadventure.world.simulation.Events;
import de.jadventure.world.simulation.Triggers;
import de.jadventure.world.simulation.facade.Party;
import java.time.Clock;
import java.util.*;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.MapData;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.jadv.protocol.terrain.Surface;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** JADV-145. Cross-check active populations, private observation and deterministic spatial queries. */
@Tag("JADV-145")
@lombok.NoArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class RegionsTest {
    /** Exercise both sides of each radius band, including the open class and hysteresis. */
    @Test void signatures() {
        var index=new Optics<Integer>(4096,129,32);
        var eye=new Point(4,4);
        var point=new Point(154,4);
        var sight=new Sight(100);
        var open=new ChunkMap(4096,129,8,(x,y)->'g');
        index.put(0,point,Perception.BEACON);
        assertEquals(List.of(0),index.candidates(eye,sight));
        assertEquals(Sight.Detail.OUTLINE,sight.detail(open,eye,point,Perception.BEACON,false));
        index.put(0,point,Perception.DRAGON);
        assertTrue(index.candidates(eye,sight).isEmpty());
        assertEquals(List.of(0),index.candidates(eye,new Sight(200)));
        index.remove(0);
        var random=new Random(212);
        var objects=new ArrayList<Sight.Target>();
        var positions=new ArrayList<Point>();
        for (int i=0;i<1000;i++) {
            var target=new Sight.Target(random.nextInt(1,12001),random.nextInt(1,221));
            var position=new Point(random.nextDouble(400),random.nextDouble(129));
            objects.add(target);
            positions.add(position);
            index.put(i,position,target);
        }
        for (int strength:new int[]{1,10,80,100,200,1000}) {
            var vision=new Sight(strength);
            var expected=new HashSet<Integer>();
            for (int i=0;i<1000;i++) if (Sight.distance(eye,positions.get(i))<=vision.limit(objects.get(i))*676/625)
                expected.add(i);
            var actual=index.candidates(eye,vision);
            assertEquals(actual.size(),Set.copyOf(actual).size());
            assertTrue(actual.containsAll(expected));
            actual.removeIf(i->vision.detail(open,eye,positions.get(i),objects.get(i),true)==Sight.Detail.HIDDEN);
            assertEquals(expected,Set.copyOf(actual));
        }
    }

    /** Exercise point and extended populations against full scans at all candidate resolutions. */
    @Test void scans() {
        for (int edge:new int[]{32,16,8}) {
            var index=new SpatialIndex<Integer>(4096,321,edge);
            var random=new Random(145);
            var points=new HashMap<Integer,Point>();
            var radii=new HashMap<Integer,Double>();
            var shared=new Point(32,32);
            for (int i=0;i<1000;i++) {
                var point=i<100?shared:new Point(random.nextDouble(4096),random.nextDouble(321));
                double radius=i<100?0:random.nextDouble(16);
                points.put(i,point);
                radii.put(i,radius);
                index.put(i,point,radius);
            }
            assertTrue(index.within(shared,0).containsAll(java.util.stream.IntStream.range(0,100).boxed().toList()));
            assertThrows(IllegalArgumentException.class,()->index.put(0,new Point(5,321)));
            for (int step=0;step<250;step++) {
                int id=step%61;
                var point=new Point(random.nextDouble(4096),random.nextDouble(321));
                if (step%3==0) {
                    points.remove(id);
                    index.remove(id);
                } else {
                    points.put(id,point);
                    radii.put(id,(double)(step%7));
                    index.put(id,point,radii.get(id));
                }
                var expected=new HashSet<Integer>();
                points.forEach((key,p)->{
                    if (Math.hypot(p.x()-point.x(),p.y()-point.y())<=24+radii.get(key)) expected.add(key);
                });
                var actual=index.within(point,24);
                assertEquals(expected.size(),actual.size());
                assertEquals(expected,Set.copyOf(actual));
            }
            points.keySet().forEach(index::remove);
            assertEquals(0,index.occupied());
        }
    }

    /** A rock with its centre in another bucket casts a shadow in this one. */
    @Test void overhang() {
        var rock=new Obstacle("rock",32.5,10,1.25);
        var map=new Editions(new MapData(64,33,List.of(rock),List.of()));
        var from=new Point(31.5,8);
        var to=new Point(31.5,12);
        assertTrue(map.optical(31,10));
        assertTrue(map.collision(31,10));
        assertTrue(map.projectile(31,10));
        assertTrue(map.cover(25,9));
        assertFalse(map.cover(15,9));
        assertFalse(new Navigation(map,.1,List.of()).canMove(from,to));
        assertFalse(new Sight(100).sees(map,from,31,12));
    }

    /** A door outside the terrain radius invalidates only the affected object corridor, even when hidden. */
    @Test void door() {
        var terrain=new Editions(new ChunkMap(256,129,64,(x,y)->x==53 && y==5?'#':'g'));
        var eye=new Point(3.5,5.5);
        var north=new Point(78.5,50.5);
        var other=new Perception(100);
        var eyes=new Perception(100);
        var dragon=new Patrol(terrain,new Point(78.5,5.5));
        var memory=new Knowledge(Map.of());
        memory.observe(terrain,eye,eyes.sight());
        assertNull(eyes.actor(terrain,eye,dragon,Perception.DRAGON,0,Set.of()));
        assertNotNull(other.actor(terrain,north,dragon,Perception.DRAGON,0,Set.of()));
        long prior=eyes.getLines().stamp(terrain);
        long unaffected=other.getLines().stamp(terrain);
        var wall=new Surface((char)Surface.FIRST,"door",1,"Tür","Zu","#112233","",false,100,0,300);
        terrain.register(wall);
        ChunkMapTest.paint(terrain,53,5,'g');
        assertNotEquals(prior,eyes.getLines().stamp(terrain));
        assertEquals(unaffected,other.getLines().stamp(terrain));
        assertFalse(memory.outdated(terrain));
        assertEquals('?',memory.known(78,5));
        assertNotNull(eyes.actor(terrain,eye,dragon,Perception.DRAGON,0,Set.of()));
        ChunkMapTest.paint(terrain,53,5,wall.symbol());
        assertNull(eyes.actor(terrain,eye,dragon,Perception.DRAGON,0,Set.of()));
        terrain.getRegions().object(eye);
        assertFalse(memory.outdated(terrain));
        ChunkMapTest.paint(terrain,5,5,'w');
        assertTrue(memory.outdated(terrain));
        eyes.getLines().release();
        other.getLines().release();
        memory.release();
        assertEquals(0,terrain.getRegions().links());
    }

    /** Keep demand independent of residency and bound excessive reverse maps. */
    @Test void cooling() {
        var map=new Editions(new ChunkMap(32768,32768,1,(x,y)->'g'));
        var areas=map.getRegions();
        var a=new Point(30,10);
        var b=new Point(33,10);
        var c=new Point(90,10);
        areas.require(a);
        assertEquals(Regions.Activity.READY,areas.activity(b));
        areas.require(b);
        assertEquals(Regions.Activity.ACTIVE,areas.activity(b));
        var lines=new Regions.Watch(false);
        lines.begin(areas);
        lines.cover(a,new Point(32767,32767),0);
        assertEquals(1,areas.links());
        var before=lines.stamp(map);
        areas.edit(100,20,false,true,false);
        assertNotEquals(before,lines.stamp(map));
        assertEquals(0,map.resident());
        map.cell(100,100);
        assertEquals(Regions.Activity.DORMANT,areas.activity(new Point(100,100)));
        areas.advance(39);
        areas.require(c);
        assertEquals(Regions.Activity.ACTIVE,areas.activity(b));
        areas.advance(40);
        assertEquals(Regions.Activity.READY,areas.activity(b));
        assertEquals(Regions.Activity.DORMANT,areas.activity(a));
        areas.require(a);
        assertEquals(Regions.Activity.ACTIVE,areas.activity(a));
        areas.close();
        assertEquals(Regions.Activity.UNLOADED,areas.activity(a));
        assertEquals(0,areas.links());
    }

    /** Default sight and footprint. */
    private static final Race RACE=new Race("human","Mensch","",180,43,100,100,"human",true);

    /** Create an isolated stock ledger.
     * @param stock immutable starting pieces
     * @return test ledger accepting all verified changes */
    private static Party.Store ledger(ItemStock stock) {
        return new Party.Store() {
            /** Latest transfer. */
            private ItemStock saved=stock;
            @Override public ItemStock load() { return saved; }
            @Override public boolean commit(ItemStock value,UUID id,String request) {
                saved=value;
                return true;
            }
            @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        };
    }

    /** Test inclusive endpoints where a rounded midpoint differs from the exact half-length. */
    @Test void endpoints() {
        var triggers=new Triggers(64);
        triggers.put("a",new Point(9,10),1);
        triggers.put("b",new Point(33,5),1);
        var a=new Point(10,10);
        var b=new Point(10.24,10);
        var c=new Point(31.8,5);
        var d=new Point(32,5);
        assertEquals(List.of(new Events.Crossing("a",false)),triggers.changes(a,b,false));
        assertEquals(List.of(new Events.Crossing("a",true)),triggers.changes(b,a,false));
        assertEquals(List.of(new Events.Crossing("b",true)),triggers.changes(c,d,false));
        assertEquals(List.of(new Events.Crossing("b",false)),triggers.changes(d,c,false));
    }

    /** Compare every step of the real patrol to an equally distant one across a boundary. */
    @Test void neighbour() {
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        var parties=new ArrayList<Party>();
        for (int x:new int[]{21,35}) {
            var party=new Party(Clock.systemUTC(),ledger(ItemStock.fresh(Map.of())),"road",
                    new ChunkMap(64,32,2,(i,y)->'g'),new Point(x-6,12),new Point(x,12));
            party.enter(hero,RACE,null);
            parties.add(party);
        }
        for (int step=0;step<245;step++) {
            parties.forEach(Party::tick);
            var first=parties.getFirst().view(hero.id()).actors().getLast();
            var other=parties.getLast().view(hero.id()).actors().getLast();
            assertEquals(14,other.x()-first.x(),1e-10);
            assertEquals(first.action(),other.action());
            assertEquals(first.elapsed(),other.elapsed());
        }
    }

    /** Landing touches all four pages at a corner. Only one shared page can be resident. */
    @Test void corner() {
        var jobs=new ArrayDeque<Runnable>();
        var atlas=new ChunkMap.Atlas(96,96,1,(x,y)->'g',jobs::add);
        var map=new ChunkMap(atlas,1);
        var start=new Point(32,32);
        var party=new Party(Clock.systemUTC(),ledger(ItemStock.fresh(Map.of())),"road",
                map,start,new Point(90,90));
        for (int i=0;i<4;i++) {
            assertThrows(ChunkMap.Unavailable.class,()->party.landing(RACE,null));
            assertEquals(1,jobs.size());
            jobs.remove().run();
        }
        assertEquals(start,party.landing(RACE,null));
        assertEquals(4,atlas.loads());
        assertEquals(1,atlas.resident());
        map.invalidate();
        assertThrows(ChunkMap.Unavailable.class,()->party.landing(RACE,null));
    }

    /** Delayed page delivery never consumes stamina or discards the original movement order. */
    @Test void retry() {
        for (int slots:new int[]{2,1}) {
            cross(slots,false);
            cross(slots,true);
        }
    }

    /** Exercise a working set larger than the shared cache.
     * @param slots available page handles
     * @param tracking follow a changing goal instead of one fixed click */
    private static void cross(int slots,boolean tracking) {
        var jobs=new ArrayDeque<Runnable>();
        var atlas=new ChunkMap.Atlas(128,32,slots,(x,y)->'g',jobs::add);
        var map=new ChunkMap(atlas,2);
        var start=new Point(31.5,12);
        var party=new Party(Clock.systemUTC(),ledger(ItemStock.fresh(Map.of())),"road",
                map,start,new Point(110,12));
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        var id=hero.id();
        assertThrows(ChunkMap.Unavailable.class,()->party.enter(hero,RACE,null));
        jobs.remove().run();
        party.enter(hero,RACE,null);
        party.command(id,new Command("sprint","fast","",0,0));
        if (tracking) assertTrue(party.follow(id,new Point(36,12),2));
        else party.command(id,new Command("move","go","",35,12));
        int before=party.stamina(id);
        for (int i=0;i<4;i++) {
            if (tracking) assertTrue(party.track(id,new Point(36.25+i*.25,12),2));
            party.tick();
        }
        assertEquals(start,party.point(id));
        assertEquals(before,party.stamina(id));
        var intent=party.view(id).actors().stream().filter(a->a.name().equals("Arno")).findFirst().orElseThrow();
        assertEquals(new Point(tracking?37:35,12),intent.target());
        jobs.remove().run();
        // Another simulation evicts the starting page.
        var other=new ChunkMap(atlas,2);
        assertThrows(ChunkMap.Unavailable.class,()->other.cell(90,12));
        jobs.remove().run();
        party.tick();
        assertEquals(slots==1?start:new Point(31.875,12),party.point(id));
        assertEquals(List.of(id),party.observers(party.point(id),0));
        for (int i=0;i<50 && party.point(id).x()<35;i++) {
            while (!jobs.isEmpty()) jobs.remove().run();
            party.view(id);
            party.tick();
        }
        assertEquals(new Point(35,12),party.point(id));
        assertTrue(party.stamina(id)<before);
        assertEquals(List.of(id),party.within(party.point(id),0));
    }

    /** A follower can turn back while the page in the prior direction is still absent. */
    @Test void turn() {
        var jobs=new ArrayDeque<Runnable>();
        var atlas=new ChunkMap.Atlas(128,32,2,(x,y)->'g',jobs::add);
        var start=new Point(31.5,12);
        var party=new Party(Clock.systemUTC(),ledger(ItemStock.fresh(Map.of())),"road",
                new ChunkMap(atlas,2),start,new Point(110,12));
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        var id=hero.id();
        assertThrows(ChunkMap.Unavailable.class,()->party.enter(hero,RACE,null));
        jobs.remove().run();
        party.enter(hero,RACE,null);
        assertTrue(party.follow(id,new Point(36,12),2));
        party.tick();
        assertEquals(start,party.point(id));
        assertTrue(party.track(id,new Point(25,12),2));
        party.tick();
        assertFalse(jobs.isEmpty());
        assertTrue(party.point(id).x()<start.x());
    }

    /** Even a large remembered region cannot turn a deferred first step into a budget refusal. */
    @Test void delayed() {
        var jobs=new ArrayDeque<Runnable>();
        var atlas=new ChunkMap.Atlas(128,64,16,(x,y)->'g',jobs::add);
        var start=new Point(95.5,12);
        var party=new Party(Clock.systemUTC(),ledger(ItemStock.fresh(Map.of())),"road",
                new ChunkMap(atlas,16),start,new Point(80,12));
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        var id=hero.id();
        var page="g".repeat(1024);
        var known=Map.of(0,page,1,page,2,page,1024,page,1025,page,1026,page);
        assertThrows(ChunkMap.Unavailable.class,()->party.enter(hero,RACE,null,known));
        jobs.remove().run();
        party.enter(hero,RACE,null,known);
        party.command(id,new Command("move","go","",99.5,12));
        var goal=new Point(99.5,12);
        assertTrue(party.view(id).actors().stream().anyMatch(a->goal.equals(a.target())),party.report());
        party.tick();
        assertEquals(start,party.point(id));
        while (!jobs.isEmpty()) jobs.remove().run();
        for (int i=0;i<50;i++) party.tick();
        assertEquals(goal,party.point(id));
    }

    /** A combat approach owns the new movement even when the previous page arrives later. */
    @Test void interrupted() {
        var jobs=new ArrayDeque<Runnable>();
        var atlas=new ChunkMap.Atlas(128,32,8,(x,y)->'g',jobs::add);
        var start=new Point(31.5,12);
        var party=new Party(Clock.systemUTC(),ledger(ItemStock.fresh(Map.of())),"road",
                new ChunkMap(atlas,8),start,new Point(24,12));
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        var id=hero.id();
        assertThrows(ChunkMap.Unavailable.class,()->party.enter(hero,RACE,null));
        jobs.remove().run();
        party.enter(hero,RACE,null);
        var dragon=party.view(id).actors().stream().filter(a->a.reference()>0).findFirst().orElseThrow();
        party.command(id,new Command("move","go","",35,12));
        party.tick();
        assertEquals(start,party.point(id));
        party.command(id,new Command("once","strike",Long.toString(dragon.reference()),0,0));
        assertTrue(party.view(id).actors().stream().anyMatch(a->a.target()!=null && a.target().x()<31));
        party.command(id,new Command("cancel","stop","",0,0));
        while (!jobs.isEmpty()) jobs.remove().run();
        party.tick();
        assertTrue(party.view(id).actors().stream().allMatch(a->a.target()==null));
        assertEquals(start,party.point(id));
    }

    /** Check personal, equipped and ground ownership through the actual transfer boundary. */
    @Test void ground() {
        var start=new Point(12,12);
        var stock=ItemStock.fresh(Map.of("site",new ItemSpawn("sword",start,null)));
        var key=stock.pieces().keySet().iterator().next();
        var party=new Party(Clock.systemUTC(),ledger(stock),"road",
                new ChunkMap(64,32,2,(i,y)->'g'),start,new Point(52,12));
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        var guest=new Hero(UUID.randomUUID(),"Bert","human");
        var id=hero.id();
        party.enter(hero,RACE,null);
        party.enter(guest,RACE,null);
        for (var viewer:List.of(id,guest.id())) assertEquals(Map.of(key,start),party.view(viewer).ground());
        party.command(id,new Command("take","grab",key,0,0));
        for (var viewer:List.of(id,guest.id())) assertTrue(party.view(viewer).ground().isEmpty());
        assertEquals(Set.of(key),party.view(id).inventory());
        assertTrue(party.view(guest.id()).inventory().isEmpty());
        var page=ChunkMap.Address.at(12,12);
        var before=party.terrain().getRegions().version(page);
        party.command(id,new Command("equip","draw",key,0,0));
        var after=party.terrain().getRegions().version(page);
        assertTrue(party.view(id).inventory().isEmpty());
        assertTrue(after.objects()>before.objects());
        assertEquals(before.terrain(),after.terrain());
        party.command(id,new Command("unequip","stow",key,0,0));
        var order=new InventoryOrder(id,"return","manage","drop/"+key+"//1/CONFIRMED",1);
        party.manage(order,"drop",key,"",1,Custody.Consent.CONFIRMED,false);
        for (var viewer:List.of(id,guest.id())) {
            assertEquals(Map.of(key,new Point(13,12)),party.view(viewer).ground());
            assertTrue(party.view(viewer).inventory().isEmpty());
        }
    }

    /** A stationary companion changes membership separately from the owner and terrain. */
    @Test void summon() {
        var party=new Party(Clock.systemUTC(),ledger(ItemStock.fresh(Map.of())),"road",
                new ChunkMap(96,32,3,(x,y)->'g'),new Point(12,12),new Point(85,12));
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        var guest=new Hero(UUID.randomUUID(),"Bert","human");
        var id=hero.id();
        party.enter(hero,RACE,null);
        party.enter(guest,RACE,null);
        var page=ChunkMap.Address.at(12,12);
        var areas=party.terrain().getRegions();
        var before=areas.version(page);
        party.abilities(id).learn(new Abilities.Grant("Erlernt","Geist",1,false,Map.of("Mana",10000),"arcane",5000,false));
        party.command(id,new Command("summon",UUID.randomUUID().toString(),"",0,0));
        party.tick();
        var after=areas.version(page);
        assertEquals(before.objects()+1,after.objects());
        assertEquals(before.sight(),after.sight());
        assertTrue(party.view(guest.id()).actors().stream().anyMatch(a->a.name().startsWith("Geist · ")));
        party.detach(id);
        assertEquals(after.objects()+2,areas.version(page).objects());
        assertFalse(party.view(guest.id()).actors().stream().anyMatch(a->a.name().startsWith("Geist · ")));
    }

    /** Actual membership, teleport and release of both observer indices. */
    @Test void visit() {
        var store=new Party.Store() {
            @Override public ItemStock load() { return new ItemStock(Map.of(),Map.of(),Map.of()); }
            @Override public boolean commit(ItemStock value,UUID id,String request) { return fail(); }
            @Override public void delete(UUID owner,UUID id,ItemStock value) { fail(); }
        };
        var start=new Point(3,5);
        var end=new Point(300,10);
        var party=new Party(Clock.systemUTC(),store,"rectangle",new ChunkMap(321,33,12,(x,y)->'g'),
                start,new Point(78,5));
        var hero=new Hero(UUID.randomUUID(),"Arno","human");
        party.enter(hero,new Race("human","Mensch","",180,43,100,100,"human",true),null);
        assertEquals(2,party.view(hero.id()).actors().size());
        int linked=party.terrain().getRegions().links();
        assertThrows(IllegalStateException.class,()->party.enter(hero,RACE,null));
        assertEquals(linked,party.terrain().getRegions().links());
        var failed=new Knowledge(1,k->{ throw new IllegalStateException("cold"); });
        failed.restore(0,"?".repeat(1024));
        failed.restore(1,"?".repeat(1024));
        var visitor=new Hero(UUID.randomUUID(),"Bert","human");
        assertThrows(IllegalStateException.class,()->party.enter(visitor,RACE,null,failed));
        assertEquals(linked,party.terrain().getRegions().links());
        assertEquals(List.of(hero.id()),party.observers(start,0));
        party.land(hero.id(),end);
        assertEquals(1,party.view(hero.id()).actors().size());
        assertTrue(party.observers(start,0).isEmpty());
        assertEquals(List.of(hero.id()),party.within(end,0));
        party.intervene("relocate","dragon",new Point(294,10),"",ignored->{});
        assertEquals(2,party.view(hero.id()).actors().size());
        assertTrue(party.terrain().getRegions().version(ChunkMap.Address.at(78,5)).objects()>0);
        assertTrue(party.terrain().getRegions().links()>0);
        party.detach(hero.id());
        assertTrue(party.observers(end,0).isEmpty());
        assertEquals(0,party.terrain().getRegions().links());
    }
}
