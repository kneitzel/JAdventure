package de.jadventure.world.profession;

import de.jadventure.world.combat.Body;
import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.combat.model.Damage;
import de.jadventure.world.encounter.Npc;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.InventoryOrder;
import de.jadventure.world.inventory.InventoryReceipt;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.simulation.facade.Party;
import de.jadventure.world.terrain.ChunkMap;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.model.Race;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Per-observer stealth, ammunition and release boundaries. */
@Tag("JADV-107")
final class RogueTest {
    /** Test owner. */
    private final UUID id=UUID.randomUUID();
    /** Full simulation geometry. */
    private final ChunkMap map=new ChunkMap(256,20,(x,y)->'g');
    /** In-memory durable state. */
    private ItemStock stock;
    /** Number of physical consumption commits. */
    private int writes;
    /** Simulate refused storage. */
    private boolean reject;
    /** An unconfirmed pickup holds the stock row. */
    private Runnable pending;
    /** Human starting profile. */
    private final List<Integer> stats=List.of(10,16,10,10,7,7);
    /** Test map with an identified standing target. */
    private final Party party=new Party(Clock.systemUTC(),new Party.Store() {
        @Override public ItemStock load() { return stock; }
        @Override public boolean commit(ItemStock value,UUID key,String request) {
            if (reject) throw new IllegalStateException("write");
            stock=value;
            writes++;
            return true;
        }
        @Override public boolean reserveCost() { return pending==null; }
        @Override public ItemStock reconcile(ItemStock previous) { return stock; }
        @Override public boolean defer(ItemStock next,InventoryOrder order,long now,String message,
                                       java.util.function.BiConsumer<InventoryReceipt,String> complete) {
            if (!order.action().equals("take")) return false;
            pending=()->{
                stock=next;
                pending=null;
                complete.accept(new InventoryReceipt(order,1,now,message,Map.of(order.item(),false),Map.of()),"");
            };
            return true;
        }
        @Override public boolean smith() { return true; }
        @Override public void delete(UUID owner,UUID key,ItemStock value) { fail(); }
    },"grenzland",map,new Point(16.2,15),new Point(90,15));

    /** Created by JUnit. */
    RogueTest() {}

    /** @param type template
     * @param count stack count, zero for single equipment
     * @param slot optional hand
     * @return equipped item */
    private ItemInstance item(String type,int count,String slot) {
        return new ItemInstance(UUID.randomUUID().toString(),type,null,null,id.toString(),true,
                count==0?null:new Packing.Lot(1,count,"standard"),slot);
    }

    /** @param path trained path
     * @param pieces initial equipment
     * @return private target */
    private String enter(String path,ItemInstance... pieces) {
        var all=new java.util.HashMap<String,ItemInstance>();
        for (var item:pieces) all.put(item.id(),item);
        stock=new ItemStock(Map.of(),all,Map.of());
        party.enter(new Hero(id,"Alva","human","rogue"),new Race("human","Mensch","",180,43,100,100,"human",true),null);
        party.train(id,"ROGUE",50,path,stats);
        party.abilities(id).physical(false);
        party.setRolls(new java.util.Random(23));
        return Long.toString(party.view(id).actors().stream().filter(a->a.name().equals(Game.SMITH)).findFirst().orElseThrow().reference());
    }

    /** @param count ticks */
    private void run(int count) { for (int i=0;i<count;i++) party.tick(); }

    /** Reserved last arrow stays until confirmed release, even if a defence stops damage. */
    @Test void arrows() {
        var ammo=item("arrow",2,null);
        var ref=enter("Waldläufer",item("bow",0,null),ammo);
        var book=party.abilities(id);
        party.technique(id,UUID.randomUUID(),"Gezielter Schuss",ref,"",false);
        run(19);
        assertEquals(75000,book.available("Energie"));
        assertEquals(100000,book.amount("Energie"));
        assertEquals(0,writes);
        party.command(id,new Command("cancel","stop","",0,0));
        run(1);
        assertEquals(100000,book.available("Energie"));
        party.technique(id,UUID.randomUUID(),"Gezielter Schuss",ref,"",false);
        run(20);
        assertEquals(1,stock.pieces().get(ammo.id()).units());
        var enemy=party.credits().getFirst().target();
        enemy.setDefence(new Damage.Defence(new Damage.Chances(0,0,0),0,0,0,java.util.Set.of("slash"),List.of(),0,0));
        var key=UUID.randomUUID();
        party.technique(id,key,"Gezielter Schuss",ref,"",false);
        run(20);
        assertEquals(2,writes);
        assertEquals(50000,book.amount("Energie"));
        assertEquals(1000,book.amount("Kombopunkte"));
        assertFalse(stock.pieces().containsKey(ammo.id()));
        assertEquals("Bereits ausgeführt",party.technique(id,key,"Gezielter Schuss",ref,"",false));
        assertThrows(IllegalArgumentException.class,()->party.technique(id,UUID.randomUUID(),"Gezielter Schuss",ref,"",false));
    }

    /** A storage refusal yields no shot and no cost. */
    @Test void failure() {
        var ammo=item("arrow",1,null);
        var ref=enter("Waldläufer",item("bow",0,null),ammo);
        reject=true;
        party.technique(id,UUID.randomUUID(),"Gezielter Schuss",ref,"",false);
        run(20);
        assertEquals(100000,party.abilities(id).available("Energie"));
        assertTrue(party.credits().isEmpty());
        assertTrue(stock.pieces().containsKey(ammo.id()));
    }

    /** A finishing reservation belongs to the actor. No positional bonus when overlapping. */
    @Test void combo() {
        var ref=enter("Duellant",item("dagger",0,"main"),item("dagger",0,"off"));
        var book=party.abilities(id);
        party.technique(id,UUID.randomUUID(),"Schneller Schnitt",ref,"",false);
        run(1);
        assertEquals(1000,book.amount("Kombopunkte"));
        book.adjust("Kombopunkte",5000,0);
        party.intervene("relocate","dragon",new Point(19,15),"",change->{});
        var dragon=party.view(id).actors().stream().filter(a->a.attitude()<0).findFirst().orElseThrow();
        party.command(id,new Command("once","live",Long.toString(dragon.reference()),0,0));
        assertEquals(5000,book.available("Kombopunkte"));
        party.command(id,new Command("cancel","stop2","",0,0));
        party.technique(id,UUID.randomUUID(),"Abschlussstoß",ref,"",false);
        assertEquals(0,book.available("Kombopunkte"));
        party.command(id,new Command("cancel","stop","",0,0));
        assertEquals(5000,book.available("Kombopunkte"));
        assertEquals(0,new Abilities(book.save(0,false),1000).amount("Kombopunkte"));
        book.step(1000,true);
        assertEquals(5000,book.amount("Kombopunkte"));
        book.step(1050,false);
        assertEquals(0,book.amount("Kombopunkte"));
        var a=new TrainedBody(map,"Alpha",new Point(1,1),.3);
        var b=new TrainedBody(map,"Beta",a.getPosition(),.3);
        assertFalse(Rogue.rear(a,b));
        a.setHeading(0);
        b.setPosition(new Point(1,2));
        assertTrue(Rogue.rear(a,b));
    }

    /** A projectile keeps its reservation throughout a blocked release. */
    @Test @Tag("JADV-153") void delayedArrow() {
        var ammo=item("arrow",2,null);
        var ref=enter("Waldläufer",item("bow",0,null),ammo);
        party.technique(id,UUID.randomUUID(),"Gezielter Schuss",ref,"",false);
        run(19);
        pending=()->pending=null;
        run(21);
        assertEquals(0,writes);
        assertEquals(2,stock.pieces().get(ammo.id()).units());
        pending.run();
        run(1);
        assertEquals(1,writes);
        assertEquals(1,stock.pieces().get(ammo.id()).units());
    }

    /** A concurrent pickup delays both the strike and payment, without losing the poison charge. */
    @Test @Tag("JADV-153") void delayedPoison() {
        var craft=new Craft.State("Messer",Craft.Quality.POOR,1,0,100,100,-1,Craft.Clock.REAL,0,
                new Craft.Binding(Craft.Trigger.ACQUIRE,Craft.Target.CHARACTER,id),Craft.Extraction.SMITH,Map.of());
        var blade=item("dagger",0,"main").crafted(craft.coat(new Craft.Coating(20,Long.MAX_VALUE)));
        var sword=new ItemInstance(UUID.randomUUID().toString(),"sword",new Point(16.2,15),null,null,false);
        String ref=enter("Assassine",blade,sword);
        var other=new Hero(UUID.randomUUID(),"Ida","human");
        party.enter(other,new Race("human","Mensch","",180,43,100,100,"human",true),null);
        party.command(other.id(),new Command("take","pickup",sword.id(),0,0));
        assertNotNull(pending);
        party.technique(id,UUID.randomUUID(),"Schneller Schnitt",ref,"",false);
        run(1);
        assertEquals(0,writes);
        assertTrue(party.credits().isEmpty());
        assertEquals(20,stock.pieces().get(blade.id()).craft().coating().charges());
        pending.run();
        run(1);
        assertEquals(1,writes);
        assertEquals(other.id().toString(),stock.pieces().get(sword.id()).owner());
        assertEquals(19,stock.pieces().get(blade.id()).craft().coating().charges());
        run(40);
        assertTrue(party.credits().stream().anyMatch(c->c.type().equals("poison") && c.amount()>0));
    }

    /** A periodic wound never spends a second coating charge. */
    @Test void poison() {
        var craft=new Craft.State("Messer",Craft.Quality.POOR,1,0,100,100,-1,Craft.Clock.REAL,0,
                new Craft.Binding(Craft.Trigger.ACQUIRE,Craft.Target.CHARACTER,id),Craft.Extraction.SMITH,Map.of());
        var blade=item("dagger",0,"main").crafted(craft.coat(new Craft.Coating(20,Long.MAX_VALUE)));
        String ref=enter("Assassine",blade);
        party.technique(id,UUID.randomUUID(),"Schneller Schnitt",ref,"",false);
        run(1);
        assertEquals(19,stock.pieces().get(blade.id()).craft().coating().charges());
        assertEquals(1,writes);
        run(40);
        assertTrue(party.credits().stream().anyMatch(c->c.type().equals("poison") && c.amount()>0));
        assertEquals(19,stock.pieces().get(blade.id()).craft().coating().charges());
        assertEquals(1,writes);
    }

    /** Two observers receive different data without publishing a detection list. */
    @Test void stealth() {
        var ref=enter("Assassine",item("dagger",0,"main"));
        var near=new Hero(UUID.randomUUID(),"Ida","human");
        var far=new Hero(UUID.randomUUID(),"Beta","human");
        var race=new Race("human","Mensch","",180,43,100,100,"human",true);
        party.enter(near,race,new Party.Location("grenzland",new Point(17,15)));
        party.enter(far,race,new Party.Location("grenzland",new Point(35,15)));
        party.technique(id,UUID.randomUUID(),"Schleichen","","",false);
        run(1);
        assertTrue(party.view(near.id()).actors().stream().anyMatch(a->a.name().equals("Alva")));
        assertFalse(party.view(far.id()).actors().stream().anyMatch(a->a.x()==16.2 && a.y()==15));
        assertTrue(party.detects(new Npc(map,"Tor",new Point(17,15),.3),id));
        assertFalse(party.detects(new Npc(map,"Turm",new Point(35,15),.3),id));
        assertFalse(party.posture(id).contains("Beta"));
        party.technique(id,UUID.randomUUID(),"Hinterhalt",ref,"",false);
        run(1);
        assertEquals(100000,party.abilities(id).available("Energie"));
        assertTrue(party.credits().isEmpty());
    }

    /** An ordinary level fifteen action never spends the path discount. */
    @Test void discount() {
        var body=new TrainedBody(map,"Probe",new Point(5,5),.3);
        var state=body.getTraining();
        state.load("ROGUE",50,"Assassine",stats);
        state.begin("Konzentrationsübung",0,200);
        var smoke=state.arts().stream().filter(a->a.scope().equals("Rauchbombe")).findFirst().orElseThrow();
        assertFalse(state.core(smoke));
        assertTrue(state.core("Giftklinge"));
        assertEquals(smoke.price(),state.cost(smoke,1));
        state.load("ROGUE",9,"Assassine",stats);
        assertFalse(state.has("Konzentrationsübung",1));
        assertFalse(state.core("Giftklinge"));
    }

    /** A replay of an already accepted sprint must not reveal a newly hidden rogue. */
    @Test void sprintReplay() {
        enter("Assassine",item("dagger",0,"main"));
        var sprint=new org.jadv.protocol.message.Command("sprint","dash","",0,0);
        party.command(id,sprint);
        party.technique(id,UUID.randomUUID(),"Schleichen","","",false);
        assertTrue(party.posture(id).startsWith("Schleichen"));
        party.command(id,sprint);
        assertTrue(party.posture(id).startsWith("Schleichen"));
        party.command(id,new org.jadv.protocol.message.Command("sprint","new","",0,0));
        assertTrue(party.posture(id).startsWith("Sichtbar"));
    }

    /** Losing the path removes both the timed bonus and its target. */
    @Test void unlearnMark() {
        var state=new TrainedBody(map,"Ida",new Point(17,15),.3).getTraining();
        var enemy=new TrainedBody(map,"Wolf",new Point(18,15),.3);
        state.load("ROGUE",50,"Waldläufer",stats);
        state.getRogue().setMarked(enemy);
        state.begin("Waldläufermarke",0,200);
        assertEquals(12100,state.getRogue().ratio("Gezielter Schuss",enemy,1));
        state.load("ROGUE",14,"Waldläufer",stats);
        assertNull(state.getRogue().getMarked());
        assertFalse(state.has("Waldläufermarke",2));
        state.load("ROGUE",15,"Waldläufer",stats);
        state.getRogue().setMarked(enemy);
        state.begin("Waldläufermarke",2,200);
        state.load("ROGUE",50,"",stats);
        assertNull(state.getRogue().getMarked());
        assertFalse(state.has("Waldläufermarke",2));
        assertEquals(11000,state.getRogue().ratio("Gezielter Schuss",enemy,2));
    }
}
