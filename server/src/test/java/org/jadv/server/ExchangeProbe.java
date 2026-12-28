package org.jadv.server;

import com.google.protobuf.Struct;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.jadv.protocol.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Two full backpacks, revised terms, one atomic offer and a partial gift. */
final class ExchangeProbe {
    /** Fixtures only. */
    private ExchangeProbe() {}

    /** @param exchange live state
     * @param hero visitor
     * @param other invited peer
     * @param mode intent
     * @param old prior view
     * @param coins amount
     * @param id item
     * @param n quantity
     * @return updated agreement */
    static Struct send(Exchange exchange,UUID hero,UUID other,String mode,Struct old,int coins,String id,int n) {
        return exchange.respond(hero,other,data("mode",mode,"key",old==null?"":text(old,"key"),
                "revision",old==null?0:index(old,"revision"),"copper",""+coins,
                "pieces",id==null?List.of():List.of(MarketProbe.line(id,n))),1000,UUID::toString);
    }

    /** @param db open profile
     * @throws SQLException on write failure */
    static void run(Database db) throws SQLException {
        var accounts=new Accounts(db);
        var user=accounts.create("exchange","exchange-test-only",false,false,false);
        var a=accounts.heroes.create(user.id(),"Anton","human").id();
        var b=accounts.heroes.create(user.id(),"Berta","human").id();
        var witness=accounts.heroes.create(user.id(),"Carla","human").id();
        String[] keys=db.transaction(c->{
            var old=ItemLedger.load(c);
            var stock=old.stock();
            var keys0=new String[2];
            int i=0;
            for (var id:List.of(a,b)) {
                var proposed=new Merchandise(stock,id,CatalogStore.current(c));
                for (int j=0;j<40;j++) proposed.give("arrow",j==0?4:1,"standard");
                keys0[i++]=proposed.pieces.values().stream().filter(p->id.toString().equals(p.owner()) && p.units()==4).findFirst().orElseThrow().id();
                stock=proposed.result();
                Rewards.money(c,id,100);
            }
            ItemLedger.update(c,old,stock);
            return keys0;
        });
        var x=accounts.exchange;
        var reserved=accounts.possessions.events.reserved;
        reserved.add(keys[0]);
        var blocked=send(x,a,b,"invite",null,0,null,0);
        assertTrue(rows(blocked,"items").stream().noneMatch(row->text(row,"id").equals(keys[0])));
        assertThrows(IllegalArgumentException.class,()->send(x,a,null,"edit",blocked,0,keys[0],1));
        send(x,a,null,"cancel",blocked,0,null,0);
        assertTrue(reserved.remove(keys[0]));
        var first=send(x,a,b,"invite",null,0,null,0);
        var offered=send(x,a,null,"edit",first,10,keys[0],4);
        send(x,a,null,"sign",offered,0,null,0);
        var awaiting=send(x,b,null,"receipt",offered,0,null,0);
        assertEquals("unsigned",text(awaiting,"result"));
        assertEquals("pending",text(send(x,a,null,"receipt",offered,0,null,0),"result"));
        assertEquals(index(offered,"revision"),index(awaiting,"receiptRevision"));
        assertEquals(text(offered,"key"),text(awaiting,"receipt"));
        assertTrue(text(send(x,a,null,"view",null,0,null,0),"message").contains("✓"));
        var edited=send(x,b,null,"edit",offered,20,keys[1],4);
        assertThrows(IllegalArgumentException.class,()->send(x,a,null,"sign",offered,0,null,0));
        assertEquals("revised",text(send(x,a,null,"receipt",offered,0,null,0),"result"));
        var one=send(x,b,null,"sign",edited,0,null,0);
        assertEquals(3,index(one,"revision"));
        assertTrue(accounts.possessions.events.reserved.contains(keys[0]));
        assertThrows(IllegalArgumentException.class,()->db.transaction(c->{
            var old=ItemLedger.load(c);
            var proposed=new Merchandise(old.stock(),a,CatalogStore.current(c));
            proposed.remove(keys[0],1);
            return ItemActions.apply(c,old,proposed.result(),new de.jadventure.world.Party.Order(a,
                    "external","manage",keys[0],-1),1001,"Konflikt",accounts.possessions.events,
                    de.jadventure.world.Packing.DEFAULT);
        }));
        var both=send(x,a,null,"sign",one,0,null,0);
        assertTrue(text(both,"message").contains("Tausch gebucht"));
        assertEquals(both,send(x,a,null,"sign",one,0,null,0));
        assertEquals(both,send(new Accounts(db).exchange,a,null,"receipt",one,0,null,0));
        assertEquals("paid",text(send(x,b,null,"receipt",one,0,null,0),"result"));
        assertEquals("absent",text(send(x,witness,null,"receipt",one,0,null,0),"result"));
        var absent=send(x,a,null,"receipt",one.toBuilder()
                .putAllFields(data("key",UUID.randomUUID().toString()).getFieldsMap()).build(),0,null,0);
        assertEquals("absent",text(absent,"result"));
        var history=send(new Accounts(db).exchange,a,null,"view",null,0,null,0);
        assertEquals("Letzter abgeschlossener Tausch · "+text(both,"message"),text(history,"message"));
        var nextOffer=send(x,a,b,"invite",null,0,null,0);
        var cancelled=send(x,a,null,"cancel",nextOffer,0,null,0);
        assertEquals("Tausch nicht gebucht",text(cancelled,"message"));
        assertEquals(cancelled,send(x,a,null,"sign",nextOffer,0,null,0));
        var items=new Possessions(db).load();
        assertEquals(b.toString(),items.pieces().get(keys[0]).owner());
        assertEquals(a.toString(),items.pieces().get(keys[1]).owner());
        db.transaction(c->{
            assertEquals(110,Rewards.money(c,a,0));
            assertEquals(90,Rewards.money(c,b,0));
            var state=ItemLedger.load(c);
            var less=new Merchandise(state.stock(),a,CatalogStore.current(c));
            var spare=less.pieces.values().stream().filter(p->a.toString().equals(p.owner()) && p.units()==1).findFirst().orElseThrow();
            less.remove(spare.id(),1);
            ItemLedger.update(c,state,less.result());
            return null;
        });
        for (int i=0;i<3;i++) {
            var next=send(x,b,a,"invite",null,0,null,0);
            var gift=send(x,b,null,"edit",next,0,keys[0],2);
            if (i==0) x.sweep(61000,(u,v)->true);
            else if (i==1) x.cancel(b);
            else {
                send(x,b,null,"sign",gift,0,null,0);
                send(x,a,null,"sign",gift,0,null,0);
            }
            if (i<2) assertEquals("Tausch nicht gebucht",text(send(x,b,null,"sign",gift,0,null,0),"message"));
            assertTrue(accounts.possessions.events.reserved.isEmpty());
        }
        var result=new Possessions(db).load();
        assertEquals(2,result.pieces().get(keys[0]).units());
        assertEquals(2,result.pieces().values().stream().filter(p->a.toString().equals(p.owner()) && p.units()==2).mapToInt(p->p.units()).sum());
    }
}
