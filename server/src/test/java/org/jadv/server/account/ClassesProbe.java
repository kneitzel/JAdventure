package org.jadv.server.account;

import de.jadventure.world.combat.model.Abilities;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.model.Vocation;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Classes;
import org.jadv.server.character.Progress;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** All five permanent classes, growth order, independent training and legacy adoption. */
final class ClassesProbe {
    /** Test utility. */
    private ClassesProbe() {}

    /** @param db disposable store
     * @throws Exception on storage failure */
    static void run(Database db) throws Exception {
        var accounts=new Accounts(db);
        var owner=accounts.create("students","class-test-only",false,false,false);
        var names=List.of("Klara","Ida","Thora","Angela","Dori");
        int[] life={190,130,160,150,180};
        int[] stamina={148,102,119,120,139};
        int[] mana={0,172,138,0,98};
        var expected=List.of("002012022012","334234133234","244234034234","011123112012","024024023024");
        int i=0;
        for (var definition:Vocation.HUMAN) {
            var key=definition.key();
            var hero=accounts.getHeroes().create(owner.id(),names.get(i),"human",key);
            var id=hero.id();
            assertEquals(key,accounts.getHeroes().require(owner.id(),id).vocation());
            assertFalse(accounts.get(owner.id()).wizard());
            var state=accounts.getClasses().read(id);
            assertEquals(60,state.stats().stream().mapToInt(Integer::intValue).sum());
            var book=new Abilities(10,10,10,10);
            state.resize(book,false);
            assertEquals(life[i]*1000,book.maximum("Leben"));
            assertEquals(stamina[i]*1000,book.maximum("Ausdauer"));
            if (mana[i]>0) assertEquals(mana[i]*1000,book.maximum("Mana"));
            else {
                assertFalse(book.save(0,false).pools().containsKey("Mana"));
                assertEquals(i==0?0:100000,book.amount(i==0?"Wut":"Energie"));
                if (i==3) assertEquals(0,book.amount("Kombopunkte"));
            }
            var stats=state;
            for (int step=0;step<4;step++) {
                var raised=stats.advance((step+1)*100,Progress.DEFAULT);
                var digits=expected.get(i).substring(step*3,step*3+3);
                for (int k=0;k<6;k++) {
                    int digit='0'+k;
                    assertEquals(digits.chars().filter(x->x==digit).count(),raised.stats().get(k)-stats.stats().get(k));
                }
                stats=raised;
            }
            var inventory=accounts.getPossessions().load();
            long worn=inventory.pieces().values().stream().filter(x->id.toString().equals(x.owner()) && x.equipped()).count();
            assertEquals(i==1 || i==2?4:5,worn);
            var chosen=definition.paths().getFirst();
            var request=data("action","specialise","path",chosen);
            assertThrows(IllegalArgumentException.class,()->accounts.getClasses().respond(id,key,request,false));
            db.transaction(c->{
                Progress.store(c,id,state.advance(4500,Progress.DEFAULT));
                Classes.path(c,id,new Classes.Path("",Set.copyOf(definition.paths())));
                return null;
            });
            assertThrows(IllegalArgumentException.class,()->accounts.getClasses().respond(id,key,request,true));
            assertEquals(chosen,text(accounts.getClasses().respond(id,key,request,false),"current"));
            assertEquals("",text(accounts.getClasses().respond(id,key,data("action","specialise","path",""),false),"current"));
            var allocate=data("action","allocate","attribute",0,"remaining",18,"atLevel",10);
            assertThrows(IllegalArgumentException.class,()->accounts.getClasses().respond(id,key,allocate,true));
            accounts.getClasses().respond(id,key,allocate,false);
            assertEquals(17,accounts.getClasses().read(id).free());
            assertThrows(IllegalArgumentException.class,()->accounts.getClasses().respond(id,key,allocate,false));
            assertEquals(3,db.transaction(c->Classes.path(c,id)).learned().size());
            i++;
        }
        var previous=accounts.create("returning","class-test-only",false,false,false);
        var old=accounts.getHeroes().create(previous.id(),"Alva","human");
        var id=old.id();
        var repo=accounts.getPossessions();
        var stock=repo.load();
        var pieces=new HashMap<>(stock.pieces());
        var token=UUID.randomUUID().toString();
        pieces.put(token,new ItemInstance(token,"ring",null,null,id.toString(),false));
        assertTrue(repo.commit(new ItemStock(stock.spawns(),pieces,stock.vacant()),null,null));
        assertThrows(SQLException.class,()->db.transaction(c->{
            Classes.assign(c,id,"mage",true);
            throw new SQLException("after gifts");
        }));
        assertNull(accounts.getClasses().read(id));
        var selected=accounts.getHeroes().adopt(previous.id(),old,"mage");
        assertEquals(old.name(),selected.name());
        assertEquals(id,selected.id());
        assertEquals(old.race(),selected.race());
        assertEquals(7,rows(accounts.getRewards().respond(id,data("action","loot"),0),"items").size());
        assertEquals(selected,accounts.getHeroes().adopt(previous.id(),old,"mage"));
        assertEquals(7,rows(accounts.getRewards().respond(id,data("action","loot"),0),"items").size());
        assertThrows(IllegalArgumentException.class,()->accounts.getHeroes().adopt(previous.id(),old,"priest"));
        assertEquals(pieces.get(token),repo.load().pieces().get(token));
    }
}
