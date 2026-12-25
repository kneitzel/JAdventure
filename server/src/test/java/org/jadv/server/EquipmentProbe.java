package org.jadv.server;

import de.jadventure.world.Gear;
import de.jadventure.world.ItemInstance;
import de.jadventure.world.ItemStock;
import de.jadventure.world.Packing;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise saved gear configurations inside a disposable account database. */
final class EquipmentProbe {
    /** Test utility. */
    private EquipmentProbe() {}

    /** @param db fresh isolated database
     * @throws Exception on storage failure */
    static void exercise(Database db) throws Exception {
        var accounts=new Accounts(db);
        var account=accounts.create("equipper","only-for-local-tests",false,false,false);
        var hero=accounts.heroes.create(account.id(),"Sammler","human").id();
        var owner=hero.toString();
        var repo=accounts.possessions;
        var original=repo.load();
        var entries=new HashMap<>(original.pieces());
        long version=db.transaction(CatalogStore::current);
        String bag=UUID.randomUUID().toString(), arrow=UUID.randomUUID().toString(), sword=UUID.randomUUID().toString();
        var charm=UUID.randomUUID().toString();
        entries.put(charm,new ItemInstance(charm,"ring",null,null,owner,false));
        entries.put(bag,new ItemInstance(bag,"quiver",null,null,owner,false));
        entries.put(sword,new ItemInstance(sword,"sword",null,null,owner,false));
        entries.put(arrow,new ItemInstance(arrow,"arrow",null,null,owner,false,new Packing.Lot(version,12,"")));
        var plain=new ItemStock(original.spawns(),entries,original.vacant());
        assertTrue(repo.commit(plain,null,null));
        var preset=new Equipment.Preset(List.of(new Gear.Selection(bag,"bag4"),new Gear.Selection(sword,"main")));
        db.transaction(c->{
            Equipment.save(c,hero,"Wache",preset,plain);
            return null;
        });
        Equipment.Preset saved=db.transaction(c->Equipment.load(c,hero,"Wache"));
        assertEquals(preset,saved);
        assertThrows(IllegalArgumentException.class,()->db.transaction(c->Equipment.load(c,UUID.randomUUID(),"Wache")));
        var worn=Gear.equip(plain,owner,saved.choices(),Packing.DEFAULT,Map.of(),false);
        var filled=Gear.move(worn,owner,arrow,bag,Packing.DEFAULT);
        assertTrue(repo.commit(filled,null,null));
        var fresh=new Possessions(db).load();
        assertEquals(filled,fresh);
        assertEquals(32000,repo.limits(fresh,owner).capacity());
        assertEquals(32000,new Possessions(db).limits(new Possessions(db).load(),owner).capacity());
        assertEquals("bag4",fresh.pieces().get(bag).place());
        assertEquals(12,Gear.open(fresh,owner,bag).getFirst().units());
        assertThrows(IllegalArgumentException.class,()->Gear.move(fresh,owner,arrow,sword,Packing.DEFAULT));
        assertEquals(fresh,repo.load());
        assertTrue(repo.commit(original,null,null));
        assertThrows(IllegalArgumentException.class,()->Gear.equip(repo.load(),owner,saved.choices(),Packing.DEFAULT,Map.of(),false));
    }
}
