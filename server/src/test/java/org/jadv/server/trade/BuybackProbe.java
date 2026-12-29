package org.jadv.server.trade;

import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.Packing;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.content.model.Catalog;
import org.jadv.server.content.model.Conditions;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.inventory.Possessions;

import static org.jadv.protocol.extension.Wizard.*;
import static org.jadv.server.trade.MarketProbe.*;
import static org.junit.jupiter.api.Assertions.*;

/** Stable assignments and exclusive expiry across storage profiles. */
public final class BuybackProbe {
    /** Test only. */
    private BuybackProbe() {}

    /** @param db open profile
     * @param hero seller
     * @return exact originals
     * @throws SQLException on write failure */
    public static List<ItemInstance> sell(Database db,UUID hero) throws SQLException {
        var named=Craft.create("sword",Gear.Profession.WARRIOR,Map.of(Craft.Quality.COMMON,"Tauwind"),
                Craft.Quality.COMMON,2,new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null))
                .enchant(UUID.randomUUID(),new Craft.Enchantment("Kraft",1,5,0));
        var blade=new ItemInstance(UUID.randomUUID().toString(),"sword",null,null,hero.toString(),false).crafted(named);
        var dagger=new ItemInstance(UUID.randomUUID().toString(),"dagger",null,null,hero.toString(),false);
        var arrows=db.transaction(c->{
            var old=ItemLedger.load(c);
            var proposed=new Merchandise(old.stock(),hero,CatalogStore.current(c));
            var lot=new ItemInstance(UUID.randomUUID().toString(),"arrow",null,null,hero.toString(),false,
                    new Packing.Lot(proposed.getEdition(),6,"standard"));
            proposed.add(lot);
            proposed.add(blade);
            proposed.add(dagger);
            ItemLedger.update(c,old,proposed.result());
            Market.put(c,new Market.Pool(null,"arrow"),new Market.Supply(3,100000));
            return lot;
        });
        var m=new Accounts(db).getMarket();
        var offer=m.respond(hero,"barter",preview(line(blade.id(),1),line(arrows.id(),5),line(dagger.id(),1)),100000);
        assertTrue(text(offer,"message").contains("Bestand 2 für 2 · Rückkauf 3 für 3"));
        var paid=m.respond(hero,"barter",pay(offer),100001);
        var caption=named.name()+" · "+blade.id().substring(0,8);
        assertTrue(text(offer,"message").contains(caption));
        assertTrue(text(paid,"message").contains(caption));
        assertEquals("paid",text(paid,"state"));
        assertTrue(text(offer,"message").contains(arrows.id().substring(0,8)));
        assertTrue(text(paid,"message").contains(arrows.id().substring(0,8)));
        var privateStack=db.transaction(c->{
            assertEquals(1,ItemLedger.load(c).stock().pieces().get(arrows.id()).units());
            var reserved=new Buyback(c,hero,"barter",100002);
            assertEquals(3,reserved.getActive().size());
            var previous=List.copyOf(reserved.getActive());
            reserved.sold.addAll(java.util.Collections.nCopies(51,reserved.getActive().getFirst()));
            assertThrows(IllegalArgumentException.class,()->reserved.commit(c));
            assertEquals(previous,new Buyback(c,hero,"barter",100002).getActive());
            assertEquals(5,Market.supply(c,Market.OFFERS.get(1),hero,100002).units());
            return reserved.getActive().stream().filter(e->e.piece().typeId().equals("arrow")).findFirst().orElseThrow().piece();
        });
        assertEquals(3,privateStack.units());
        assertNotEquals(arrows.id(),privateStack.id());
        db.transaction(c->{
            long current=CatalogStore.current(c);
            var prior=CatalogStore.load(c,current);
            var templates=new java.util.HashMap<>(prior.getContent().templates());
            var sword=templates.get("sword");
            templates.put("sword",new Catalog.Template(sword.kind(),sword.parent(),sword.packs(),
                    Map.of("core.item.name",new Catalog.Value(Catalog.Type.STRING,"Nachfolger"))));
            return CatalogStore.publish(c,current,new Catalog(new Catalog.Content(prior.getContent().groups(),
                    prior.getContent().packs(),templates),prior.getProperties()));
        });
        return List.of(blade,privateStack,dagger);
    }

    /** @param db reopened database
     * @param hero original seller
     * @param other second character
     * @param items exact originals
     * @throws SQLException on read failure */
    public static void restore(Database db,UUID hero,UUID other,List<ItemInstance> items) throws SQLException {
        var accounts=new Accounts(db);
        var m=accounts.getMarket();
        accounts.getDialogue().respawn();
        accounts.getDialogue().attitude(hero,Conditions.Grade.FRIENDLY_III);
        var buy=preview(line("back/"+items.getFirst().id(),1));
        assertThrows(IllegalArgumentException.class,()->m.respond(other,"barter",buy,100010));
        assertThrows(IllegalArgumentException.class,()->m.respond(hero,"smith",buy,100010));
        var approval=pay(m.respond(hero,"barter",buy,3699999));
        var result=m.respond(hero,"barter",approval,3700000);
        assertEquals("paid",text(result,"state"));
        assertTrue(text(result,"message").contains("600 und 1 Erz"));
        assertTrue(text(result,"message").contains("Tauwind · "+items.getFirst().id().substring(0,8)));
        assertEquals(result,m.respond(hero,"barter",approval,3700000));
        assertThrows(IllegalArgumentException.class,()->m.respond(hero,"barter",buy,3700000));
        var arrow=preview(line("back/"+items.get(1).id(),1));
        var redeem=pay(m.respond(hero,"barter",arrow,3700000));
        assertEquals("paid",text(m.respond(hero,"barter",redeem,3700000),"state"));
        var dagger=preview(line("back/"+items.getLast().id(),1));
        var second=pay(m.respond(hero,"barter",dagger,3700000));
        assertThrows(IllegalArgumentException.class,()->m.respond(hero,"barter",second,3700001));
        assertTrue(rows(m.respond(hero,"barter",data("mode","menu"),3700002),"offers").stream()
                .noneMatch(r->text(r,"id").startsWith("back/")));
        var pieces=new Possessions(db).load().pieces();
        assertEquals(items.getFirst(),pieces.get(items.getFirst().id()));
        assertNotSame(items.getFirst(),pieces.get(items.getFirst().id()));
        db.transaction(c->{
            var binding=CatalogStore.binding(c,UUID.fromString(items.getFirst().id()));
            assertTrue(binding.edition()<CatalogStore.current(c));
            var original=CatalogStore.load(c,binding.edition());
            assertNotEquals("Nachfolger",original.read("sword",binding.patch(),
                    new Catalog.PropertyKey<>("core.item.name",String.class)));
            return null;
        });
        assertEquals(items.get(1),pieces.get(items.get(1).id()));
        assertFalse(pieces.containsKey(items.getLast().id()));
    }
}
