package org.jadv.server.inventory;

import de.jadventure.world.inventory.Craft;
import de.jadventure.world.inventory.Gear;
import de.jadventure.world.inventory.ItemInstance;
import de.jadventure.world.inventory.ItemStock;
import de.jadventure.world.inventory.Packing;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.server.VisitClock;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.character.Attributes;
import org.jadv.server.content.CatalogStore;
import org.jadv.server.simulation.Worlds;
import org.jadv.server.social.Groups;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise saved gear configurations inside a disposable account database. */
public final class EquipmentProbe {
    /** Test utility. */
    private EquipmentProbe() {}

    /**
     * Check the persisted equipment fixture against an independent full scan.
     * @param stock loaded state
     * @param owner checked hero
     */
    public static void compare(ItemStock stock,String owner) {
        long grams=0;
        boolean lucky=false;
        int slots=0;
        for (var piece:stock.pieces().values()) {
            if (!owner.equals(piece.owner()) || "bank".equals(piece.place())) continue;
            if (!piece.equipped() && piece.place()==null) slots++;
            grams+=switch (piece.typeId()) {
                case "ring" -> 20;
                case "quiver" -> 500;
                case "sword" -> 1500;
                case "arrow" -> 20L*piece.lot().units();
                case "shield" -> 3000;
                case "potion" -> 250L*piece.lot().units();
                default -> throw new AssertionError(piece);
            };
            lucky|="ring".equals(piece.typeId()) && !piece.equipped();
        }
        assertEquals(grams,Packing.grams(stock,owner));
        assertEquals(slots,Packing.occupied(stock,owner));
        assertEquals(lucky?11:10,Attributes.limits(stock,owner).strength());
    }

    /** @param db fresh isolated database
     * @throws Exception on storage failure */
    public static void exercise(Database db) throws Exception {
        var accounts=new Accounts(db);
        var account=accounts.create("equipper","only-for-local-tests",false,false,false);
        var player=accounts.getHeroes().create(account.id(),"Sammler","human");
        var hero=player.id();
        var owner=hero.toString();
        var repo=accounts.getPossessions();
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
        var bank=de.jadventure.world.inventory.Custody.bank(fresh,hero,charm,true,true,false,80,Packing.DEFAULT);
        assertTrue(repo.commit(bank,null,null));
        for (var snapshot:List.of(plain,worn,filled,fresh,bank,new Possessions(db).load())) compare(snapshot,owner);
        assertEquals(10,Attributes.limits(bank,owner).strength());
        assertTrue(repo.commit(original,null,null));
        compare(new Possessions(db).load(),owner);
        assertThrows(IllegalArgumentException.class,()->Gear.equip(repo.load(),owner,saved.choices(),Packing.DEFAULT,Map.of(),false));
        deadline(accounts,player,version);
    }

    /**
     * Advance real time after freezing the step. Both strength sources must survive until the next step.
     * @param accounts isolated repository
     * @param player empty-handed test actor
     * @param version validated catalog
     */
    private static void deadline(Accounts accounts,org.jadv.protocol.model.Hero player,long version) {
        var clock=new VisitClock(99);
        var repo=accounts.getPossessions();
        var before=repo.load();
        var pieces=new HashMap<>(before.pieces());
        var id=player.id();
        var owner=id.toString();
        String blade=UUID.randomUUID().toString(),ore=UUID.randomUUID().toString();
        var binding=new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null);
        var state=new Craft.State("Klinge",Craft.Quality.UNCOMMON,1,1,0,0,-1,Craft.Clock.REAL,100,binding,null,Map.of())
                .enchant(UUID.randomUUID(),new Craft.Enchantment("Kraft",1,1,100));
        pieces.put(blade,new ItemInstance(blade,"sword",null,null,owner,true).crafted(state));
        pieces.put(ore,new ItemInstance(ore,"ore",null,null,owner,false,new Packing.Lot(version,95,"")));
        assertTrue(repo.commit(new ItemStock(before.spawns(),pieces,before.vacant()),null,null));
        var groups=new Groups(clock,6);
        var worlds=new Worlds(accounts,groups,clock,2,2);
        var race=new org.jadv.protocol.model.Race("human","Mensch","",180,43,100,100,"human",true);
        worlds.enter(player,race);
        groups.enter(player);
        var party=worlds.party(id);
        var start=party.point(id);
        var pickup=UUID.randomUUID().toString();
        pieces.put(pickup,new ItemInstance(pickup,"sword",start,null,null,false));
        assertTrue(repo.commit(new ItemStock(before.spawns(),pieces,before.vacant()),null,null));
        party.reconcile();
        worlds.advance(worlds.area(id),true,()->{
            clock.advance(1);
            party.command(id,new org.jadv.protocol.message.Command("take","collect",pickup,0,0));
            assertEquals(owner,repo.load().pieces().get(pickup).owner(),party.view(id).notice());
            party.command(id,new org.jadv.protocol.message.Command("move","walk","",start.x()+3,start.y()));
        });
        var first=party.point(id);
        assertTrue(first.x()>start.x(),party.view(id).notice());
        de.jadventure.world.simulation.facade.Party.Store local=worlds.area(id).store();
        var npc=UUID.randomUUID().toString();
        var guard=new Craft.State("Schild",Craft.Quality.UNCOMMON,1,1,0,0,-1,Craft.Clock.INSTANCE,100,binding,null,Map.of());
        var shield=UUID.randomUUID().toString();
        var kit=new ItemStock(Map.of(),Map.of(shield,new ItemInstance(shield,"shield",null,null,npc,true).crafted(guard)),Map.of());
        assertEquals(11,local.limits(kit,npc).strength());
        worlds.tick(true);
        assertEquals(10,local.limits(kit,npc).strength());
        assertEquals(first,party.point(id));
        assertEquals("Zu schwer",party.view(id).notice());
        worlds.leave(id);
        worlds.enter(player,race);
        assertEquals(100,repo.capacity(id).instance());
        var equipped=new ItemStock(Map.of(),Map.of(shield,new ItemInstance(shield,"shield",null,null,owner,true).crafted(guard)),Map.of());
        assertEquals(10,local.limits(equipped,owner).strength());
        worlds.leave(id);
        groups.leave(id);
        assertTrue(repo.commit(before,null,null));
    }
}
