package org.jadv.server.crafting;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.ItemInstance;
import java.sql.SQLException;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.trade.Merchandise;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Per-unit production, exhaustion, interruption and replay on real inventories. */
public final class WorkshopProbe {
    /** Test helpers. */
    private WorkshopProbe() {}

    /** @param key series
     * @param unit index
     * @param recipe action
     * @param item optional target
     * @param mode intent
     * @param revision approved inventory
     * @return private parameters */
    static Struct request(UUID key,int unit,String recipe,String item,String mode,String revision) {
        return data("mode",mode,"key",key.toString(),"unit",unit,"recipe",recipe,"item",item,"revision",revision);
    }

    /** @param w workshop
     * @param hero verified owner
     * @param key series
     * @param n index
     * @param recipe operation
     * @param target original piece
     * @param now time
     * @return completion intent */
    public static Struct start(Workshop w,UUID hero,UUID key,int n,String recipe,String target,long now) {
        var preview=w.respond(hero,request(key,n,recipe,target,"preview",""),now);
        var revision=text(preview,"revision");
        w.respond(hero,request(key,n,recipe,target,"start",revision),now);
        return request(key,n,recipe,target,"finish",revision);
    }

    /** @param db server
     * @param hero trained miner
     * @return last accepted unit
     * @throws SQLException on database failure */
    public static Struct write(Database db,UUID hero) throws SQLException {
        var reopened=new Accounts(db);
        var w=new Workshop(new Trades(db,reopened.getPossessions()));
        db.transaction(c->{
            var old=ItemLedger.load(c);
            var g=new Merchandise(old.stock(),hero,CatalogStore.current(c));
            var h=Trades.tool(g,"hammer");
            var bound=new Merchandise(old.stock(),hero,g.getEdition());
            var fixed=new ItemInstance(UUID.randomUUID().toString(),"wood",null,null,hero.toString(),false,
                    new de.jadventure.world.inventory.Packing.Lot(g.getEdition(),1,"start"));
            bound.add(fixed);
            assertThrows(IllegalArgumentException.class,()->bound.consume("wood",1));
            assertEquals(fixed,bound.getPieces().get(fixed.id()));
            g.getPieces().put(h.id(),h.crafted(h.craft().spend(8,0)));
            g.give("ore",5,"standard");
            g.give("wood",3,"standard");
            g.give("crystal",2,"standard");
            var book=Trades.read(c,hero);
            book.practice().put("Schmiedekunst",180);
            Trades.save(c,hero,book);
            ItemLedger.update(c,old,g.result());
            return null;
        });
        var series=UUID.randomUUID();
        var one=start(w,hero,series,1,"white","",10000);
        var retry=request(series,1,"white","","start",text(one,"revision"));
        assertEquals("In Arbeit · 1",text(w.respond(hero,retry,11999),"message"));
        assertThrows(IllegalArgumentException.class,()->w.respond(hero,
                request(series,1,"white","","start","-1"),11999));
        var query=data("action","workshop","mode","receipt","key",series.toString(),"unit",1);
        assertEquals("absent",text(w.receipt(hero,query),"state"));
        var paid=w.respond(hero,one,12000);
        assertEquals(text(paid,"message"),text(w.receipt(hero,query),"message"));
        assertEquals("absent",text(w.receipt(UUID.randomUUID(),query),"state"));
        var two=start(w,hero,series,2,"white","",12000);
        w.respond(hero,two,14000);
        assertThrows(IllegalArgumentException.class,()->start(w,hero,series,3,"white","",14000));
        assertThrows(IllegalArgumentException.class,()->de.jadventure.world.inventory.Craft.cycle(60,61,30,false));
        assertThrows(IllegalArgumentException.class,()->de.jadventure.world.inventory.Craft.cycle(60,40,60,false));
        return two;
    }

    /** @param db reopened database
     * @param hero trained miner
     * @param last exact receipt
     * @throws SQLException on storage failure */
    public static void read(Database db,UUID hero,Struct last) throws SQLException {
        var accounts=new Accounts(db);
        var pending=new java.util.HashMap<UUID,Workshop.Work>();
        var w=new Workshop(pending,new Trades(db,accounts.getPossessions()));
        var reserved=accounts.getPossessions().getEvents().getReserved();
        w.respond(hero,last,18000);
        var stock=new Possessions(db).load();
        var pieces=stock.pieces().values().stream().filter(p->hero.toString().equals(p.owner())).toList();
        var swords=pieces.stream().filter(p->p.typeId().equals("sword")).toList();
        assertEquals(2,swords.size());
        assertEquals(2,pieces.stream().filter(p->p.typeId().equals("ore")).mapToInt(ItemInstance::units).sum());
        assertEquals(1,pieces.stream().filter(p->p.typeId().equals("wood")).mapToInt(ItemInstance::units).sum());
        assertEquals(184,db.transaction(c->Trades.read(c,hero)).practice().get("Schmiedekunst"));
        var sword=swords.getFirst();
        var enchant=start(w,hero,UUID.randomUUID(),1,"enchant",sword.id(),18000);
        w.respond(hero,enchant,20000);
        var current=new Possessions(db).load().pieces().get(sword.id());
        assertEquals(Craft.Quality.COMMON,current.craft().quality());
        assertEquals(5,current.craft().strength(20000,0,0));
        db.transaction(c->{
            var old=ItemLedger.load(c);
            var g=new Merchandise(old.stock(),hero,CatalogStore.current(c));
            var hammer=pieces.stream().filter(p->p.typeId().equals("hammer")).findFirst().orElseThrow();
            g.getPieces().put(hammer.id(),hammer.crafted(hammer.craft().repair()));
            var book=Trades.read(c,hero);
            book.practice().put("Schmiedekunst",250);
            Trades.save(c,hero,book);
            ItemLedger.update(c,old,g.result());
            return null;
        });
        var aborted=start(w,hero,UUID.fromString(text(last,"key")),3,"white","",22000);
        w.respond(hero,last,23000);
        assertEquals(3,w.getActive().get(hero).unit());
        var held=w.getActive().get(hero);
        for (var stale:java.util.List.of(request(UUID.randomUUID(),3,"white","","cancel",""),
                request(held.key(),2,"white","","cancel",""))) {
            w.respond(hero,stale,23000);
            assertSame(held,w.getActive().get(hero));
            assertTrue(reserved.containsAll(held.ids()));
        }
        pending.put(hero,new Workshop.Work(held.key(),held.unit(),held.recipe(),held.item(),
                held.revision()-1,held.ids(),held.due()));
        assertThrows(IllegalArgumentException.class,()->w.respond(hero,
                request(UUID.randomUUID(),1,"white","","finish",""),24000));
        assertTrue(w.getActive().containsKey(hero));
        assertThrows(IllegalArgumentException.class,()->w.respond(hero,aborted,24000));
        assertFalse(w.getActive().containsKey(hero));
        assertThrows(IllegalArgumentException.class,()->w.respond(hero,aborted,24000));
        var cancelled=UUID.randomUUID();
        start(w,hero,cancelled,1,"green","",24500);
        var materials=w.getActive().get(hero).ids();
        assertFalse(materials.isEmpty());
        assertTrue(reserved.containsAll(materials));
        var cancel=request(cancelled,1,"green","","cancel","");
        w.respond(hero,cancel,24750);
        assertFalse(w.getActive().containsKey(hero));
        assertTrue(java.util.Collections.disjoint(materials,reserved));
        var green=start(w,hero,UUID.randomUUID(),1,"green","",25000);
        w.respond(hero,cancel,25100);
        assertTrue(reserved.containsAll(w.getActive().get(hero).ids()));
        assertThrows(IllegalArgumentException.class,()->w.respond(hero,green,26999));
        assertTrue(w.getActive().containsKey(hero));
        w.respond(hero,green,27000);
        var finalItems=new Possessions(db).load().pieces().values();
        assertEquals(1,finalItems.stream().filter(p->hero.toString().equals(p.owner()) && p.craft()!=null
                && p.craft().quality()==Craft.Quality.UNCOMMON).count());
        assertEquals(2,finalItems.stream().filter(p->hero.toString().equals(p.owner()) && p.typeId().equals("sword")
                && p.craft().quality()==Craft.Quality.COMMON).count());
    }
}
