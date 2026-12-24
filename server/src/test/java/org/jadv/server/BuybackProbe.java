package org.jadv.server;

import de.jadventure.world.Craft;
import de.jadventure.world.Gear;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.Packing;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.jadv.protocol.Wizard.*;
import static org.jadv.server.MarketProbe.*;
import static org.junit.jupiter.api.Assertions.*;

/** Stable assignments and exclusive expiry across storage profiles. */
final class BuybackProbe {
    /** Test only. */
    private BuybackProbe() {}

    /** @param db open profile
     * @param hero seller
     * @return exact originals
     * @throws SQLException on write failure */
    static List<ItemInstance> sell(Database db,UUID hero) throws SQLException {
        var named=Craft.create("sword",Gear.Profession.WARRIOR,Map.of(Craft.Quality.COMMON,"Tauwind"),
                Craft.Quality.COMMON,2,new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null))
                .enchant(UUID.randomUUID(),new Craft.Enchantment("Kraft",1,5,0));
        var blade=new ItemInstance(UUID.randomUUID().toString(),"sword",null,null,hero.toString(),false).crafted(named);
        var arrows=db.transaction(c->{
            var old=ItemLedger.load(c);
            var proposed=new Merchandise(old.stock(),hero,CatalogStore.current(c));
            var lot=new ItemInstance(UUID.randomUUID().toString(),"arrow",null,null,hero.toString(),false,
                    new Packing.Lot(proposed.edition,5,"standard"));
            proposed.add(lot);
            proposed.add(blade);
            ItemLedger.update(c,old,proposed.result());
            Market.put(c,"meadow/arrow",new Market.Supply(3,100000));
            return lot;
        });
        var m=new Accounts(db).market;
        var offer=m.respond(hero,"barter",preview(line(blade.id(),1),line(arrows.id(),5)),100000);
        assertTrue(text(offer,"message").contains("Bestand 2 für 2 · Rückkauf 3 für 3"));
        var paid=m.respond(hero,"barter",pay(offer),100001);
        assertEquals("paid",text(paid,"state"));
        db.transaction(c->{
            var reserved=new Buyback(c,hero,"barter",100002);
            assertEquals(2,reserved.active.size());
            assertEquals(5,Market.supply(c,Market.OFFERS.get(1),hero,100002).units());
            assertEquals(3,reserved.active.stream().filter(e->e.piece().typeId().equals("arrow")).findFirst().orElseThrow().piece().units());
            return null;
        });
        return List.of(blade,arrows);
    }

    /** @param db reopened database
     * @param hero original seller
     * @param other second character
     * @param items exact originals
     * @throws SQLException on read failure */
    static void restore(Database db,UUID hero,UUID other,List<ItemInstance> items) throws SQLException {
        var accounts=new Accounts(db);
        var m=accounts.market;
        accounts.dialogue.respawn();
        accounts.dialogue.attitude(hero,Conditions.Grade.FRIENDLY_III);
        var buy=preview(line("back/"+items.getFirst().id(),1));
        assertThrows(IllegalArgumentException.class,()->m.respond(other,"barter",buy,100010));
        assertThrows(IllegalArgumentException.class,()->m.respond(hero,"smith",buy,100010));
        var approval=pay(m.respond(hero,"barter",buy,3699999));
        var result=m.respond(hero,"barter",approval,3700000);
        assertEquals("paid",text(result,"state"));
        assertTrue(text(result,"message").contains("600 und 1 Erz"));
        assertEquals(result,m.respond(hero,"barter",approval,3700000));
        assertThrows(IllegalArgumentException.class,()->m.respond(hero,"barter",buy,3700000));
        var arrow=preview(line("back/"+items.getLast().id(),1));
        var second=pay(m.respond(hero,"barter",arrow,3700000));
        assertThrows(IllegalArgumentException.class,()->m.respond(hero,"barter",second,3700001));
        assertTrue(rows(m.respond(hero,"barter",data("mode","menu"),3700002),"offers").stream()
                .noneMatch(r->text(r,"id").startsWith("back/")));
        var pieces=new Possessions(db).load().pieces();
        assertEquals(items.getFirst(),pieces.get(items.getFirst().id()));
        assertFalse(pieces.containsKey(items.getLast().id()));
    }
}
