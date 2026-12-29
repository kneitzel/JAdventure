package de.jadventure.world.inventory;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Weight arithmetic and stack identity over whole stock proposals. */
@Tag("JADV-77")
final class PackingTest {
    /** Created by JUnit. */
    PackingTest() {}

    /** @param units quantity
     * @param owner controlling character
     * @return plain potion stack */
    private ItemInstance potions(int units,String owner) {
        return new ItemInstance(UUID.randomUUID().toString(),"potion",null,null,owner,false,
                new Packing.Lot(1,units,""));
    }

    /**
     * Scan every piece with the fixture's unit masses in grams, independently of packing rules.
     * @param stock current proposal
     * @param owner checked actor
     */
    private static void weigh(ItemStock stock,String owner) {
        long grams=0;
        int slots=0;
        var ids=new java.util.HashSet<String>();
        for (var item:stock.pieces().values()) {
            if (!owner.equals(item.owner()) || "bank".equals(item.place())) continue;
            ids.add(item.id());
            long mass=switch (item.typeId()) {
                case "pack" -> 500;
                case "potion" -> 250L*item.lot().units();
                default -> throw new AssertionError(item);
            };
            if (!item.equipped() && item.place()==null) slots++;
            grams+=!item.equipped() && item.place()!=null ? Math.ceilDiv(mass,4) : mass;
        }
        assertEquals(grams,Packing.grams(stock,owner));
        assertEquals(slots,Packing.occupied(stock,owner));
        assertEquals(ids,stock.loadout(owner).carried().stream().map(ItemInstance::id).collect(java.util.stream.Collectors.toSet()));
    }

    /** The derived data never crosses a storage, transfer or save boundary.
     * @throws Exception on save or restore failure */
    @Test @Tag("JADV-143") void personal() throws Exception {
        var hero=UUID.randomUUID();
        var owner=hero.toString();
        var bag=UUID.randomUUID().toString();
        var packed=potions(3,owner);
        var loose=potions(6,owner);
        var inputs=new HashMap<String,ItemInstance>();
        inputs.put(bag,new ItemInstance(bag,"pack",null,null,owner,true,null,"bag1"));
        inputs.put(packed.id(),packed.placed(false,bag));
        inputs.put(loose.id(),loose);
        var stock=new ItemStock(Map.of(),inputs,Map.of());
        inputs.clear();
        var load=stock.loadout(owner);
        assertEquals(2188,load.grams());
        assertThrows(UnsupportedOperationException.class,()->load.carried().clear());
        var bank=Custody.bank(stock,hero,loose.id(),true,true,false,80,Packing.DEFAULT);
        var back=Custody.bank(bank,hero,loose.id(),false,true,false,80,Packing.DEFAULT);
        var sold=Packing.transfer(back,loose.id(),owner,"B",6,Packing.DEFAULT);
        var removed=Custody.destroy(back,hero,loose.id(),Custody.Consent.VALUABLE);
        var json=org.jadv.protocol.message.Game.JSON;
        var wire=json.writeValueAsBytes(sold);
        assertEquals(java.util.Set.of("spawns","pieces","vacant"),json.readValue(wire,Map.class).keySet());
        var saved=json.readValue(wire,ItemStock.class);
        assertEquals(sold,saved);
        assertEquals(sold.hashCode(),saved.hashCode());
        assertNotSame(sold.loadout(owner),saved.loadout(owner));
        assertSame(load,stock.loadout(owner));
        for (var state:java.util.List.of(stock,bank,back,sold,removed,saved)) {
            weigh(state,owner);
            weigh(state,"B");
        }
    }

    /** Include each boundary and both immediate neighbours. */
    @Test void thresholds() {
        var limits=Packing.DEFAULT;
        assertEquals(30000,limits.capacity());
        var states=new Packing.Load[]{Packing.Load.NORMAL,Packing.Load.SLOW,Packing.Load.HEAVY,Packing.Load.IMMOBILE};
        int i=0;
        for (long value:new long[]{30000,37500,45000}) {
            assertEquals(states[i],limits.load(value-1));
            assertEquals(states[i],limits.load(value));
            assertEquals(states[++i],limits.load(value+1));
        }
        assertEquals(0,Packing.Load.IMMOBILE.speed(true));
        assertEquals(Packing.Load.HEAVY.speed(false),Packing.Load.HEAVY.speed(true));
        assertThrows(IllegalArgumentException.class,()->potions(Integer.MAX_VALUE,"A"));
        assertThrows(IllegalArgumentException.class,()->potions(0,"A"));
    }

    /** Fill first, split and recombine without moving the remainder. */
    @Test void identities() {
        var x=potions(17,"A");
        var y=potions(10,"B");
        var stock=new ItemStock(Map.of(),Map.of(x.id(),x,y.id(),y),Map.of());
        var next=Packing.transfer(stock,y.id(),"B","A",10,Packing.DEFAULT);
        assertEquals(20,next.pieces().get(x.id()).units());
        assertEquals(7,next.pieces().get(y.id()).units());
        var held=next.pieces().get(y.id()).guarded(new Custody.Guard(false,false,true,null));
        var reserved=new ItemStock(Map.of(),Map.of(held.id(),held),Map.of());
        assertThrows(IllegalArgumentException.class,()->Packing.transfer(reserved,held.id(),"A","A",3,Packing.DEFAULT));
        var split=Packing.transfer(next,y.id(),"A","A",3,Packing.DEFAULT);
        var key=split.pieces().keySet().stream().filter(k->!stock.pieces().containsKey(k)).findFirst().orElseThrow();
        assertEquals(4,split.pieces().get(y.id()).units());
        assertEquals(next,Packing.merge(split,"A",key,y.id(),3));
        var given=Packing.transfer(next,y.id(),"A","B",2,Packing.DEFAULT);
        assertEquals(5,given.pieces().get(y.id()).units());
        assertEquals(500,Packing.grams(given,"B"));
        assertThrows(IllegalArgumentException.class,()->Packing.merge(split,"A",key,x.id(),Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class,()->Packing.transfer(next,y.id(),"B","A",1,Packing.DEFAULT));
    }

    /** Equal protection never authorises consuming one of the protected identities. */
    @Test void protectedStacks() {
        for (var guard:java.util.List.of(new Custody.Guard(true,false,false,null),
                new Custody.Guard(false,true,false,null),new Custody.Guard(false,false,true,null))) {
            var a=potions(2,"A").guarded(guard);
            var b=potions(3,"A").guarded(guard);
            var stock=new ItemStock(Map.of(),Map.of(a.id(),a,b.id(),b),Map.of());
            assertThrows(IllegalArgumentException.class,()->Packing.transfer(stock,a.id(),"A","A",1,Packing.DEFAULT));
            assertThrows(IllegalArgumentException.class,()->Packing.merge(stock,"A",a.id(),b.id(),2));
            assertEquals(1250,Packing.grams(stock,"A"));
        }
    }

    /** Keep a full ammunition stack in the equipment slot until explicitly unequipped. */
    @Test void ammunition() {
        String source=UUID.randomUUID().toString(),target=UUID.randomUUID().toString();
        var loose=new ItemInstance(source,"arrow",null,null,"A",false,new Packing.Lot(1,199,""));
        var worn=new ItemInstance(target,"arrow",null,null,"A",true,new Packing.Lot(1,1,""));
        var stock=new ItemStock(Map.of(),Map.of(source,loose,target,worn),Map.of());
        assertThrows(IllegalArgumentException.class,()->Packing.merge(stock,"A",target,source,1));
        var filled=Packing.merge(stock,"A",source,target,199);
        assertEquals(200,filled.pieces().get(target).units());
        assertTrue(filled.pieces().get(target).equipped());
        assertFalse(filled.pieces().containsKey(source));
    }

    /** Extra units may fill existing entries when the last free slot is occupied. */
    @Test void wholeResult() {
        var map=new HashMap<String,ItemInstance>();
        for (int i=0;i<39;i++) {
            var id=UUID.randomUUID().toString();
            map.put(id,new ItemInstance(id,"arrow",null,null,"A",false,new Packing.Lot(1,1,""+i)));
        }
        var a=potions(17,"A");
        var b=potions(10,"B");
        map.put(a.id(),a);
        map.put(b.id(),b);
        var stock=new ItemStock(Map.of(),map,Map.of());
        assertEquals(40,Packing.occupied(stock,"A"));
        assertThrows(IllegalArgumentException.class,()->Packing.transfer(stock,b.id(),"B","A",4,Packing.DEFAULT));
        assertEquals(17,stock.pieces().get(a.id()).units());
        var next=Packing.transfer(stock,b.id(),"B","A",3,Packing.DEFAULT);
        assertEquals(20,next.pieces().get(a.id()).units());
        assertEquals(7,next.pieces().get(b.id()).units());
        assertEquals(40,Packing.occupied(next,"A"));
        for (var lot:java.util.List.of(new Packing.Lot(2,1,""),new Packing.Lot(1,1,"bound"))) {
            var id=UUID.randomUUID().toString();
            var other=new ItemInstance(id,"potion",new Point(15,15),null,null,false,lot);
            var proposed=stock.add(other).take(other,"A",0);
            assertThrows(IllegalArgumentException.class,()->Packing.verify(stock,proposed,"A",Packing.DEFAULT));
        }
    }

    /** Lower effective strength cannot destroy property or prevent relief. */
    @Test void excess() {
        var id=UUID.randomUUID().toString();
        var ore=new ItemInstance(id,"ore",null,null,"A",false,new Packing.Lot(1,91,""));
        var stock=new ItemStock(Map.of(),Map.of(id,ore),Map.of());
        assertThrows(IllegalArgumentException.class,()->Packing.transfer(stock,id,"A","B",91,Packing.DEFAULT));
        var next=Packing.transfer(stock,id,"A","B",90,Packing.DEFAULT);
        assertEquals(45000,Packing.grams(next,"B"));
        var weaker=new Packing.Limits(40,1);
        assertEquals(Packing.Load.IMMOBILE,weaker.load(Packing.grams(next,"B")));
        Packing.verify(next,stock,"B",weaker);
    }

    /** A transfer with only character identifiers cannot prove common account ownership. */
    @Test void boundTransfer() {
        var owner=UUID.randomUUID().toString();
        var other=UUID.randomUUID().toString();
        var plain=new ItemInstance(UUID.randomUUID().toString(),"sword",null,null,owner,false);
        var stock=new ItemStock(Map.of(),Map.of(plain.id(),plain),Map.of());
        assertEquals(other,Packing.transfer(stock,plain.id(),owner,other,1,Packing.DEFAULT)
                .pieces().get(plain.id()).owner());
        var binding=new Craft.Binding(Craft.Trigger.ACQUIRE,Craft.Target.ACCOUNT,UUID.randomUUID());
        var piece=plain.crafted(new Craft.State("Schwert",Craft.Quality.POOR,1,0,100,100,-1,
                Craft.Clock.REAL,0,binding,Craft.Extraction.SMITH,Map.of()));
        var bound=new ItemStock(Map.of(),Map.of(piece.id(),piece),Map.of());
        assertThrows(IllegalArgumentException.class,()->Packing.transfer(bound,piece.id(),owner,other,1,Packing.DEFAULT));
    }

    /** Equal guards do not permit merging reserved quantities. */
    @Test void trade() {
        var guard=new Custody.Guard(false,false,true,null);
        var x=potions(2,"A").guarded(guard);
        var y=potions(3,"A").guarded(guard);
        var stock=new ItemStock(Map.of(),Map.of(x.id(),x,y.id(),y),Map.of());
        assertThrows(IllegalArgumentException.class,()->Packing.merge(stock,"A",x.id(),y.id(),2));
    }
}
