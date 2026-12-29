package de.jadventure.world.encounter;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.Combat;
import de.jadventure.world.inventory.Inventory;
import de.jadventure.world.inventory.ItemFactory;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.level.model.LevelDefinition;
import de.jadventure.world.perception.Knowledge;
import de.jadventure.world.perception.Perception;
import de.jadventure.world.simulation.GameCharacter;
import de.jadventure.world.simulation.Intervention;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.simulation.model.CharacterId;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Crosses the shared player and NPC model with real placements, combat and storage boundaries. */
@Tag("JADV-134")
final class CharacterTest {
    /** One immutable map for all simulations. */
    private final LevelDefinition meadow=LevelDefinition.meadow(ItemSpawn.defaults());
    /** Controlled loadout, including a carried source independent of the two occupied hands. */
    private static final List<String> KIT=List.of("sword","shield","greatsword","ring");

    /** Creates the fixture for JUnit. */
    CharacterTest() {}

    /**
     * Looks up a unique piece in the controlled kit.
     * @param stock current immutable stock
     * @param type selected template
     * @return individual piece key
     */
    private static Inventory.ItemId piece(ItemStock stock,String type) {
        return new Inventory.ItemId(UUID.fromString(stock.pieces().values().stream()
                .filter(p->p.typeId().equals(type)).findFirst().orElseThrow().id()));
    }

    /**
     * Prepares and accepts a local proposal for the current incarnation.
     * @param npc equipped merchant
     * @param item selected piece
     * @param limits current capacity
     */
    private static void equip(Npc npc,Inventory.ItemId item,Packing.Limits limits) {
        var old=npc.equipment();
        npc.accept(npc.getCharacter().getId(),old,npc.getCharacter().getInventory().equip(old,item,limits,npc.getCombat().session()!=null));
    }

    /** Attack changes the merchant's local terms and weapon, never the identity of an owned piece. */
    @Test void merchant() {
        var terrain=meadow.collisionMap();
        var home=new Point(15.5,15);
        var npc=new Npc(terrain,Game.SMITH,home,.3,new GameCharacter.PlacementId("smith"));
        var a=new Body(terrain,"A",new Point(16,15),.3);
        var b=new Body(terrain,"B",new Point(16,16),.3);
        var policy=new Combat.Policy(point->point.equals(a.getPosition()),(first,second)->false,false);
        assertFalse(policy.allows(a,npc));
        assertTrue(policy.allows(b,npc));
        var visitor=UUID.randomUUID();
        var counter=npc.getCharacter().counter(visitor);
        var owner=counter.seller();
        npc.provision(KIT);
        for (String type:List.of("sword","shield"))
            equip(npc,piece(npc.equipment(),type),Packing.DEFAULT);
        var before=npc.equipment();
        var strength=10;
        var hit=npc.melee(strength,false).parts().getFirst();
        assertEquals(Set.of("sword","shield"),Set.copyOf(npc.worn().values()));
        var great=piece(before,"greatsword");
        npc.getCombat().engage(1,b);
        npc.getCharacter().attacked();
        assertThrows(IllegalArgumentException.class,()->npc.getCharacter().counter(visitor));
        assertThrows(IllegalArgumentException.class,()->equip(npc,great,new Packing.Limits(2,10)));
        assertSame(before,npc.equipment());
        equip(npc,great,Packing.DEFAULT);
        var after=npc.equipment();
        var prior=before.loadout(owner.value().toString());
        var current=after.loadout(owner.value().toString());
        assertEquals(8020,current.grams());
        assertEquals(2,prior.slots());
        assertEquals(3,current.slots());
        assertEquals(List.of("greatsword"),current.worn().stream().map(ItemInstance::typeId).toList());
        assertThrows(IllegalArgumentException.class,()->npc.accept(npc.getCharacter().getId(),before,before));
        assertSame(current,npc.equipment().loadout(owner.value().toString()));
        var inventory=npc.getCharacter().getInventory();
        for (String type:List.of("sword","shield","ring"))
            assertInstanceOf(Inventory.ItemLocation.Carried.class,inventory.location(after,piece(before,type)));
        var equipped=assertInstanceOf(Inventory.ItemLocation.Equipped.class,inventory.location(after,great));
        assertEquals(Set.of("main","off"),Set.copyOf(equipped.slots()));
        assertEquals(Packing.grams(before,owner.value().toString()),Packing.grams(after,owner.value().toString()));
        assertTrue(npc.melee(strength,false).parts().getFirst().min()>hit.min());
        var eyes=new Perception(100);
        assertEquals(Set.of("worn-greatsword"),eyes.actor(terrain,a.getPosition(),npc,Perception.DRAGON,
                2,npc.worn().keySet()).equipped());
        assertNull(new Perception(0).actor(terrain,b.getPosition(),npc,Perception.DRAGON,2,npc.worn().keySet()));
        npc.getCombat().end(2,b);
        npc.getCombat().step(202);
        assertNotEquals(counter,npc.getCharacter().counter(visitor));
        var replacement=npc.respawn();
        assertEquals(npc.getCharacter().getPlacement(),replacement.getCharacter().getPlacement());
        assertFalse(replacement.getCharacter().accepts(owner));
        assertTrue(replacement.equipment().pieces().isEmpty());
        assertNotSame(npc.getActions(),replacement.getActions());
        assertNotSame(npc.getBook(),replacement.getBook());
        replacement.provision(KIT);
        assertThrows(IllegalArgumentException.class,()->replacement.accept(owner,before,after));
        assertTrue(replacement.worn().isEmpty());
        assertTrue(java.util.Collections.disjoint(before.pieces().keySet(),replacement.equipment().pieces().keySet()));
    }

    /** In-memory authority that can refuse a complete write. */
    private static final class Storage implements Party.Store {
        /** Committed state, visible to subsequent visits only after acceptance. */
        private ItemStock saved=ItemStock.fresh(Map.of());
        /** Failure injection before publication. */
        private boolean fail;

        /** Creates an independent authority. */
        private Storage() {}

        @Override public ItemStock load() { return saved; }
        @Override public boolean commit(ItemStock proposal,UUID owner,String request) {
            if (fail) throw new IllegalStateException("Speicherung unterbrochen");
            saved=proposal;
            return true;
        }
        @Override public void delete(UUID owner,UUID id,ItemStock proposal) { fail(); }
    }

    /** Independent runs of one template and a failed player write followed by a confirmed restart. */
    @Test void player() {
        var storage=new Storage();
        var hero=new Hero(UUID.randomUUID(),"Alva","human");
        var race=new Race("human","Mensch","",180,43,100,100,"human",true);
        var id=hero.id();
        var items=new HashMap<String,ItemInstance>();
        for (var type:KIT) {
            var item=ItemFactory.issue(type,new CharacterId(id));
            items.put(item.id(),item);
        }
        storage.saved=new ItemStock(Map.of(),items,Map.of());
        var first=new Party(Clock.systemUTC(),storage,meadow);
        var second=new Party(Clock.systemUTC(),new Storage(),meadow);
        first.prepare();
        second.prepare();
        first.enter(hero,race,null);
        first.tick();
        assertEquals(0,second.population());
        assertEquals(0,second.step());
        assertNotSame(first.terrain(),second.terrain());
        assertNotEquals(first.dragonId(),second.dragonId());
        for (String type:List.of("sword","shield"))
            first.command(id,new Command("equip",type,piece(storage.saved,type).value().toString(),0,0));
        var before=storage.saved;
        assertEquals(2,before.pieces().values().stream().filter(ItemInstance::equipped).count());
        var great=piece(before,"greatsword").value().toString();
        storage.fail=true;
        first.command(id,new Command("equip","retry",great,0,0));
        assertSame(before,first.inventoryState(id));
        assertSame(before,storage.saved);
        storage.fail=false;
        first.command(id,new Command("equip","confirmed",great,0,0));
        first.leave(id);
        var next=new Party(Clock.systemUTC(),storage,meadow);
        next.enter(hero,race,null);
        var restored=next.inventoryState(id);
        assertEquals(List.of(great),restored.pieces().values().stream().filter(ItemInstance::equipped)
                .map(ItemInstance::id).toList());
        assertEquals(Packing.grams(before,id.toString()),Packing.grams(restored,id.toString()));
    }

    /** Cold storage failure cannot split a booked position from its spatial index. */
    @Test @Tag("JADV-52") void relocation() {
        var unavailable=new java.util.concurrent.atomic.AtomicBoolean(true);
        var outage=new java.sql.SQLException("Lesen unterbrochen");
        var memory=new Knowledge(1,key->{
            if (unavailable.get()) throw new IllegalStateException("Speicherung unterbrochen",outage);
            return "g".repeat(1024);
        });
        memory.restore(4,"g".repeat(1024));
        memory.restore(0,"g".repeat(1024));
        var start=new Point(15,15);
        var destination=new Point(140,15);
        var map=new ChunkMap(256,16,(x,y)->'g');
        var party=new Party(Clock.systemUTC(),new Storage(),"plain",map,start,new Point(220,15));
        var hero=new Hero(UUID.randomUUID(),"Alva","human");
        party.enter(hero,new Race("human","Mensch","",180,43,100,100,"human",true),null,memory);
        var bookings=new java.util.ArrayList<Intervention>();
        party.intervene("teleport",hero.id().toString(),destination,"",bookings::add);
        assertEquals(1,bookings.size());
        assertEquals(destination,party.point(hero.id()));
        assertEquals(List.of(hero.id()),party.within(destination,1));
        assertTrue(party.within(start,1).isEmpty());
        assertEquals(memory.resident(),party.residentPages());
        var failure=assertThrows(IllegalStateException.class,()->party.knowledge(hero.id()));
        assertSame(outage,failure.getCause());
        unavailable.set(false);
        assertEquals('g',party.knowledge(hero.id()).known(140,15));
        assertEquals(1,bookings.size());
        var intermediate=new Point(75,15);
        party.intervene("teleport",hero.id().toString(),intermediate,"",bookings::add);
        party.intervene("teleport",hero.id().toString(),start,"",bookings::add);
        assertEquals('g',memory.known(75,15));
        assertFalse(memory.current(75,15));
        assertEquals(3,bookings.size());
    }

    /** A respawn is a distinct offer and cannot inherit personal state. */
    @Test void respawn() {
        var site=new ItemSpawn("sword",new Point(15,15),1L);
        var initial=ItemStock.fresh(Map.of("site",site));
        var first=initial.pieces().values().iterator().next();
        var taken=initial.take(first,UUID.randomUUID().toString(),1000);
        assertSame(taken,taken.replenish(1999));
        var stock=taken.replenish(2000);
        var next=stock.pieces().values().stream().filter(item->item.owner()==null).findFirst().orElseThrow();
        assertNotEquals(first.id(),next.id());
        assertEquals("site",next.spawnId());
        assertNull(next.craft());
        assertNull(next.guard());
        assertEquals(new Inventory.ItemLocation.Ground(meadow.id(),site.position()),Inventory.locate(next,meadow.id()));
    }
}
