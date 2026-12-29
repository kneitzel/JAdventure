package de.jadventure.world.combat.model;

import de.jadventure.world.combat.model.Abilities.Grant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Reservations, regeneration and real-time deadlines under controlled steps. */
@Tag("JADV-90")
final class AbilitiesTest {
    /** Created by JUnit. */
    AbilitiesTest() {}
    /** Typical human. */
    private final Abilities book=new Abilities(10,10,10,10);
    /** Stable request. */
    private final UUID request=UUID.randomUUID();

    /** A regeneration delay cannot wrap to an earlier instant. */
    @Test void finalDelay() {
        var pool=new Abilities.Pool(100,100,0,10000,10000,10,0).adjust(-10,Long.MAX_VALUE-2);
        assertEquals(Long.MAX_VALUE,pool.resume());
        assertSame(pool,pool.recover(Long.MAX_VALUE-1,false,10));
        book.adjust("Mana",-1000,0);
        int before=book.amount("Mana");
        book.delay("Mana",Long.MAX_VALUE-2);
        book.step(Long.MAX_VALUE-1,false,10000);
        assertEquals(before,book.amount("Mana"));
    }

    /** A drain below the bound amount must not fund a large multi-pool cost. */
    @Test void drainedBindings() {
        book.bind("ward",100000);
        book.adjust("Mana",-120000,0);
        var grant=new Grant("learned","Blitz",1,false,Map.of("Mana",Integer.MAX_VALUE,"Ausdauer",1),"storm",0,false);
        book.learn(grant);
        int stamina=book.amount("Ausdauer");
        assertThrows(IllegalArgumentException.class,()->book.prepare(request,grant.key(),0,1));
        assertNull(book.pending());
        assertEquals(0,book.available("Mana"));
        assertEquals(stamina,book.available("Ausdauer"));
    }

    /** A removed pool cannot retain bindings or reserve a surviving resource. */
    @Test void changePools() {
        book.bind("ward",1000);
        var grant=new Grant("learned","Blitz",1,false,Map.of("Mana",5000,"Ausdauer",1000),"storm",0,false);
        book.learn(grant);
        book.prepare(request,grant.key(),0,1);
        book.physical(false);
        assertNull(book.pending());
        assertEquals(book.amount("Ausdauer"),book.available("Ausdauer"));
        book.bind("ward",0);
        assertThrows(IllegalArgumentException.class,()->book.bind("ward",1));
        var loan=new Grant("staff","Sprung",1,false,Map.of("Energie",1000),"move",0,false);
        book.borrow(List.of(loan));
        book.prepare(request,loan.key(),0,1);
        book.physical(true);
        assertNull(book.pending());
    }

    /** Removing an independent source cancels its pending reservation and keeps permanent ranks. */
    @Test void sources() {
        var base=new Grant("learned","Feuerball",2,false,Map.of("Mana",18000),"fire",5000,false);
        var wand=new Grant("staff","Feuerball",4,false,Map.of("Mana",45000),"fire",5000,false);
        book.learn(base);
        book.borrow(List.of(wand));
        book.prepare(request,wand.key(),0,8);
        book.prepare(request,wand.key(),0,8);
        assertEquals(75000,book.available("Mana"));
        book.borrow(List.of());
        assertNull(book.release(8,400));
        assertEquals(120000,book.available("Mana"));
        assertEquals(List.of(base),book.grants());
        assertThrows(IllegalArgumentException.class,()->book.prepare(request,wand.key(),0,10));
        book.prepare(request,base.key(),0,8);
        assertEquals(base,book.release(8,400));
        assertNull(book.release(9,450));
        assertEquals(102000,book.amount("Mana"));
        var reload=new Abilities(book.save(450,false),5000);
        reload.borrow(List.of(wand));
        assertThrows(IllegalArgumentException.class,()->reload.prepare(UUID.randomUUID(),wand.key(),5399,11));
        reload.prepare(UUID.randomUUID(),wand.key(),5400,11);
    }

    /** No partial charge, life or reagent spend on hostile drain. */
    @Test void atomic() {
        book.resource("Ladung",2,0,0,0);
        book.resource("Erz",1,0,0,0);
        var cost=Map.of("Leben",149000,"Mana",50000,"Ladung",1000,"Erz",1000);
        var g=new Grant("item","Test",1,false,cost,"test",100,false);
        book.learn(g);
        book.prepare(request,g.key(),0,2);
        book.adjust("Mana",-80000,1);
        assertNull(book.release(2,100));
        assertEquals(2000,book.available("Ladung"));
        assertEquals(1000,book.available("Erz"));
        assertEquals(150000,book.amount("Leben"));
        book.adjust("Mana",10000,100);
        book.adjust("Leben",-1,100);
        assertThrows(IllegalArgumentException.class,()->book.prepare(request,g.key(),100,2));
        book.adjust("Leben",1,100);
        book.prepare(request,g.key(),100,2);
        assertEquals(g,book.release(2,100));
        assertEquals(1000,book.amount("Leben"));
        assertEquals(0,book.amount("Erz"));
        assertEquals(1000,book.amount("Ladung"));
    }

    /** Offline recovery requires a confirmed safe logout. */
    @Test void fractions() {
        book.adjust("Leben",-20000,0);
        for (int i=0;i<100;i++) book.step(i*50,false);
        assertEquals(130000,book.amount("Leben"));
        for (int i=100;i<180;i++) book.step(i*50,false);
        assertEquals(136000,book.amount("Leben"));
        assertEquals(142000,new Abilities(book.save(9000,true),13000).amount("Leben"));
        assertEquals(136000,new Abilities(book.save(9000,false),13000).amount("Leben"));
        book.resource("Rest",1,1,1,0);
        book.adjust("Rest",-1000,0);
        for (int i=0;i<199;i++) book.step(i*50,true);
        assertEquals(0,book.amount("Rest"));
        var next=new Abilities(book.save(9950,false),9950);
        next.step(10000,true);
        assertEquals(1,next.amount("Rest"));
    }

    /** Reconnection, hostile drain and invalid clocks must preserve the ledger. */
    @Test void balances() {
        book.adjust("Leben",-150000,0);
        book.life().fall(0);
        book.life().confirmed();
        assertEquals(0,new Abilities(book.save(1,true),60000).amount("Leben"));
        assertThrows(IllegalArgumentException.class,()->book.step(10,true,-1,10000));
        assertThrows(IllegalArgumentException.class,()->book.step(10,true,10000,Integer.MAX_VALUE));
        book.bind("a",90000);
        book.adjust("Mana",-80000,0);
        assertThrows(IllegalArgumentException.class,()->book.bind("a",41000));
        book.bind("a",0);
        var grant=new Grant("staff","Feuerball",1,false,Map.of("Mana",10000),"fire",5000,false);
        book.learn(grant);
        book.prepare(request,grant.key(),0,1);
        assertThrows(ArithmeticException.class,()->book.release(1,Long.MAX_VALUE));
        assertNotNull(book.pending());
        assertEquals(40000,book.amount("Mana"));
    }

    /** Switching physical profiles never mixes resources. Regeneration cannot erase a cost. */
    @Test void physicalPools() {
        book.physical(true);
        assertEquals("Wut",book.primary());
        book.physical(false);
        assertEquals("Energie",book.primary());
        book.charge("Ausdauer",1000,1);
        book.adjust("Ausdauer",1000,1);
        assertEquals(1000,book.charged("Ausdauer"));
        book.physical(true);
        assertEquals("Wut",book.primary());
        assertFalse(book.save(2,false).pools().containsKey("Kombopunkte"));
        assertFalse(book.save(2,false).pools().containsKey("Energie"));
    }

    /** Invalid deadlines cannot consume resources. */
    @Test void deadline() {
        int before=book.amount("Mana");
        assertThrows(ArithmeticException.class,()->book.spend("cast","Mana",1,2,Long.MAX_VALUE-1));
        assertThrows(IllegalArgumentException.class,()->book.spend("cast","Mana",1,-1,1));
        assertEquals(before,book.amount("Mana"));
    }

    /** A competing debit in the same scope prevents release and preserves its deadline. */
    @Test @Tag("JADV-93") void sharedDeadline() {
        var grant=new Grant("learned","Feuerball",2,false,Map.of("Mana",18000),"fire",500,false);
        book.learn(grant);
        book.prepare(request,grant.key(),0,8);
        book.spend("fire","Mana",1000,5000,100);
        assertNull(book.release(8,400));
        assertEquals(119000,book.available("Mana"));
        assertThrows(IllegalArgumentException.class,()->book.prepare(request,grant.key(),5000,9));
    }
}
