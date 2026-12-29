package org.jadv.server.account;

import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Command;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.inventory.Possessions;
import org.junit.jupiter.api.Assertions;

/** Persist a bound, repaired item and verify it after releasing the pool. */
final class CraftProbe {
    /** Test utility. */
    private CraftProbe() {}

    /** @param db disposable profile
     * @return the committed item to compare after restart */
    static ItemInstance write(Database db) {
        var accounts=new Accounts(db);
        var account=accounts.create("artisan","only-for-local-tests",false,false,false);
        var hero=accounts.getHeroes().create(account.id(),"Wolke","human").id();
        var key=UUID.randomUUID().toString();
        var state=Craft.create("sword",Gear.Profession.WARRIOR,Map.of(Craft.Quality.COMMON,"Schwert"),
                Craft.Quality.COMMON,10,new Craft.Binding(Craft.Trigger.EQUIP,Craft.Target.CHARACTER,null))
                .enchant(UUID.randomUUID(),new Craft.Enchantment("Kraft",1,5,0));
        var blade=new ItemInstance(key,"sword",null,null,hero.toString(),true).crafted(state);
        var repo=accounts.getPossessions();
        var original=repo.load();
        var entries=new HashMap<>(original.pieces());
        entries.put(key,blade);
        var stock=repo.bind(new ItemStock(original.spawns(),entries,original.vacant()),new Command("equip","bind",key,0,0));
        Assertions.assertTrue(repo.commit(stock,null,null));
        Assertions.assertEquals(40000,repo.limits(stock,hero.toString()).capacity());
        var bound=stock.pieces().get(key);
        Assertions.assertEquals(hero,bound.craft().binding().key());
        var broken=bound.crafted(bound.craft().spend(100,0));
        entries.put(key,broken);
        var changed=new ItemStock(original.spawns(),entries,original.vacant());
        Assertions.assertTrue(repo.commit(changed,null,null));
        Assertions.assertEquals(30000,repo.limits(repo.load(),hero.toString()).capacity());
        var repaired=broken.crafted(broken.craft().repair());
        entries.put(key,repaired);
        Assertions.assertTrue(repo.commit(new ItemStock(original.spawns(),entries,original.vacant()),null,null));
        return repaired;
    }

    /** @param db restarted store
     * @param expected same UUID, binding, condition and modifications */
    static void read(Database db,ItemInstance expected) {
        var repo=new Possessions(db);
        var after=repo.load();
        var item=after.pieces().get(expected.id());
        Assertions.assertEquals(expected,item);
        Assertions.assertEquals(Craft.Quality.COMMON,item.craft().quality());
        Assertions.assertEquals(40000,repo.limits(after,item.owner()).capacity());
    }
}
