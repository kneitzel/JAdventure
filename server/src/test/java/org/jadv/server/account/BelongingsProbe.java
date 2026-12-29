package org.jadv.server.account;

import com.google.protobuf.Struct;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import de.jadventure.world.simulation.facade.Party;
import java.time.Clock;
import java.util.HashMap;
import java.util.UUID;
import org.jadv.protocol.model.Race;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Effects;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.inventory.Belongings;
import org.jadv.server.inventory.Possessions;

import static org.jadv.protocol.extension.Wizard.*;
import static org.junit.jupiter.api.Assertions.*;

/** Two active characters sharing one simulation and no private tool records. */
final class BelongingsProbe {
    /** Test utility. */
    private BelongingsProbe() {}

    /** @param op inventory action
     * @param id verified piece key
     * @param target optional bag
     * @param rev last private revision
     * @return request without a client-selected owner */
    private static Struct act(String op,String id,String target,int rev) {
        return data("action",op,"id",id,"target",target,"units",1,"request",UUID.randomUUID().toString(),
                "version",""+rev,"consent","NONE");
    }

    /** @param db disposable store
     * @throws Exception on storage failure */
    static void exercise(Database db) throws Exception {
        var accounts=new Accounts(db);
        var account=accounts.create("privatebag","only-for-local-tests",false,false,false);
        var first=accounts.getHeroes().create(account.id(),"Elin","human");
        var second=accounts.getHeroes().create(account.id(),"Jochen","human");
        var repo=accounts.getPossessions();
        var stock=repo.load();
        var pieces=new HashMap<>(stock.pieces());
        var owner=first.id().toString();
        String bag=UUID.randomUUID().toString(), arrow=UUID.randomUUID().toString();
        pieces.put(bag,new ItemInstance(bag,"quiver",null,null,owner,true,null,"bag2"));
        pieces.put(arrow,new ItemInstance(arrow,"arrow",null,null,owner,false,
                new Packing.Lot(db.transaction(CatalogStore::current),2,"secret-lot"),bag));
        String ring="";
        for (int i=0;i<40;i++) {
            ring=UUID.randomUUID().toString();
            pieces.put(ring,new ItemInstance(ring,"ring",null,null,owner,false));
        }
        assertTrue(repo.commit(new ItemStock(stock.spawns(),pieces,stock.vacant()),null,null));
        var world=new Party(Clock.systemUTC(),repo);
        var race=new Race("human","Mensch","",180,43,100,100,"human",true);
        world.enter(first,race,null);
        world.enter(second,race,null);
        UUID hidden=UUID.randomUUID();
        var effects=repo.effects(first.id(),100);
        effects.apply(new Effects.Rule("secret-cause",1,"unreleased","heal",Effects.Basis.PLAY,3000,1000,7,
                Effects.Repeat.REFRESH,Effects.Scope.PER_CASTER,1,false,true,false),hidden,hidden);
        var read=data("action","read","owner",owner);
        var a=Belongings.respond(world,repo,first.id(),read,false);
        var b=Belongings.respond(world,repo,second.id(),read,false);
        assertEquals(42,rows(a,"items").size());
        assertEquals(0,rows(b,"items").size());
        assertTrue(text(a,"effects").contains("3 s"));
        assertTrue(text(a,"sources").contains("Ring"));
        assertEquals("",text(b,"effects"));
        assertFalse(a.toString().contains("secret"));
        assertFalse(a.toString().contains(hidden.toString()));
        assertFalse(b.toString().contains(arrow));
        assertTrue(a.toString().contains("Tasche 2"));
        assertThrows(IllegalArgumentException.class,()->Belongings.respond(world,repo,second.id(),act("move",arrow,"",0),false));
        var full=assertThrows(IllegalArgumentException.class,()->Belongings.respond(world,repo,first.id(),act("move",arrow,"",0),false));
        assertEquals("Inventar voll",full.getMessage());
        var equip=act("toggle",ring,"",0);
        Belongings.respond(world,repo,first.id(),equip,false);
        assertEquals("1",text(Belongings.respond(world,repo,first.id(),equip,false),"version"));
        assertThrows(IllegalArgumentException.class,()->Belongings.respond(world,repo,first.id(),act("move",arrow,"",0),false));
        Belongings.respond(world,repo,first.id(),act("move",arrow,"",1),false);
        Belongings.respond(world,repo,first.id(),act("move",arrow,bag,2),false);
        assertEquals(bag,new Possessions(db).load().pieces().get(arrow).place());
        assertEquals(3,repo.revision(first.id()));
        var current=repo.load();
        var updated=new HashMap<>(current.pieces());
        var sword=UUID.randomUUID().toString();
        updated.put(sword,new ItemInstance(sword,"sword",null,null,second.id().toString(),false));
        assertTrue(repo.commit(new ItemStock(current.spawns(),updated,current.vacant()),null,null));
        world.reconcile();
        var change=act("toggle",sword,"",0);
        Belongings.respond(world,repo,second.id(),change,true);
        for (int i=0;i<19;i++) world.tick();
        assertFalse(repo.load().pieces().get(sword).equipped());
        world.tick(false);
        assertEquals(0,repo.revision(second.id()));
        Belongings.respond(world,repo,second.id(),change,true);
        for (int i=0;i<20;i++) world.tick();
        assertTrue(repo.load().pieces().get(sword).equipped());
        Belongings.respond(world,repo,second.id(),change,true);
        assertEquals(1,repo.revision(second.id()));
    }
}
