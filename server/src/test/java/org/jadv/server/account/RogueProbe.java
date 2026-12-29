package org.jadv.server.account;

import de.jadventure.world.inventory.ItemInstance;
import java.time.Clock;
import java.util.UUID;
import org.jadv.protocol.model.Race;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.inventory.Possessions;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.social.Groups;

import static org.junit.jupiter.api.Assertions.*;

/** Poison belongs to the individual blade and cannot duplicate its input material. */
final class RogueProbe {
    /** Test fixture only. */
    private RogueProbe() {}

    /** @param db isolated running profile
     * @return blade including its exact UTC deadline */
    static ItemInstance write(Database db) {
        var accounts=new Accounts(db);
        var account=accounts.create("nightwatch","nightwatch-test-only",false,false,false);
        var hero=accounts.getHeroes().create(account.id(),"Nachtwache","human","rogue");
        var clock=Clock.systemUTC();
        var groups=new Groups(clock,6);
        groups.enter(hero);
        var worlds=new Worlds(accounts,groups,clock,8,2);
        worlds.enter(hero,new Race("human","Mensch","",180,43,100,100,"human",true));
        var world=worlds.party(hero.id());
        world.train(hero.id(),"ROGUE",10,"",accounts.getClasses().read(hero.id()).stats());
        java.util.function.IntSupplier poison=()->world.inventoryState(hero.id()).pieces().values().stream()
                .filter(p->hero.id().toString().equals(p.owner()) && p.typeId().equals("poison"))
                .mapToInt(ItemInstance::units).sum();
        assertEquals(1,poison.getAsInt());
        var request=UUID.randomUUID();
        world.technique(hero.id(),request,"Giftauftrag","","",false);
        assertEquals(0,poison.getAsInt());
        assertEquals("Bereits ausgeführt",world.technique(hero.id(),request,"Giftauftrag","","",false));
        assertEquals(0,poison.getAsInt());
        assertEquals(90000,world.abilities(hero.id()).amount("Energie"));
        var items=world.inventoryState(hero.id()).pieces().values();
        var blade=items.stream().filter(p->hero.id().toString().equals(p.owner()) && "main".equals(p.place())).findFirst().orElseThrow();
        assertEquals(20,blade.craft().coating().charges());
        return blade;
    }

    /** @param db reopened profile
     * @param expected exactly one treated blade */
    static void read(Database db,ItemInstance expected) {
        var pieces=new Possessions(db).load().pieces();
        assertEquals(expected,pieces.get(expected.id()));
        assertFalse(pieces.values().stream().anyMatch(i->expected.owner().equals(i.owner()) && i.typeId().equals("poison")));
        assertEquals(1,pieces.values().stream().filter(i->expected.owner().equals(i.owner())
                && i.craft()!=null && i.craft().coating()!=null).count());
    }
}
