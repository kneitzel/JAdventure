package de.jadventure.world.inventory;

import de.jadventure.world.combat.Actions;
import de.jadventure.world.combat.model.Damage;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static de.jadventure.world.inventory.Craft.*;
import static de.jadventure.world.inventory.Craft.Quality.*;
import static org.junit.jupiter.api.Assertions.*;

/** Item quality, modification and identity constraints. */
@Tag("JADV-81")
final class CraftTest {
    /** Created by JUnit. */
    CraftTest() {}

    /** Unbound initially. */
    private final Binding binding=new Binding(Trigger.EQUIP,Target.CHARACTER,null);

    /** Class and variant eligibility precede generation. */
    @Test void generation() {
        var variants=Map.of(COMMON,"Schwert",RARE,"Nachtklinge");
        assertThrows(IllegalArgumentException.class,()->create("sword",Gear.Profession.MAGE,variants,COMMON,1,binding));
        assertThrows(IllegalArgumentException.class,()->create("sword",Gear.Profession.WARRIOR,variants,EPIC,1,binding));
        int last=0;
        for (var tier:Quality.values()) {
            var state=create("wand",Gear.Profession.MAGE,Map.of(tier,"Stab"),tier,10,binding);
            assertTrue(state.rating()>last);
            assertEquals(tier.ordinal()>=2,state.innate()>0);
            last=state.rating();
        }
        assertEquals(6,Quality.values().length);
        var rare=create("wand",Gear.Profession.MAGE,Map.of(RARE,"Stab"),RARE,10,binding);
        var id=UUID.randomUUID();
        assertThrows(IllegalArgumentException.class,()->rare.enchant(id,new Enchantment("Kraft",1,Integer.MAX_VALUE,0)));
        assertEquals(Integer.MAX_VALUE,rare.enchant(id,new Enchantment("Kraft",1,Integer.MAX_VALUE-rare.innate(),0)).strength(0,0,0));
    }

    /** Charges, durability, expiry and enchantments have distinct lifetimes. */
    @Test void use() {
        var id=UUID.randomUUID();
        var state=new State("Schwert",COMMON,20,0,10,9,3,Clock.PLAY,100,binding,Extraction.SMITH,Map.of())
                .enchant(id,new Enchantment("Kraft",1,5,50));
        assertEquals(COMMON,state.quality());
        assertEquals(5,state.strength(49,20,0));
        assertEquals(0,state.strength(50,20,0));
        assertFalse(state.active(0,100,0));
        var broken=state.spend(9,1);
        assertEquals(0,broken.strength(0,10,0));
        assertEquals(2,broken.repair().charges());
        assertEquals(5,broken.repair().strength(0,10,0));
        assertTrue(state.enchant(id,null).enhancements().isEmpty());
        assertThrows(IllegalArgumentException.class,()->state.spend(0,4));
        var bound=state.bind(Trigger.EQUIP,id,null);
        assertThrows(IllegalArgumentException.class,()->bound.bind(Trigger.USE,UUID.randomUUID(),null));
    }

    /** An inlaid accessory cannot also occupy a direct place or be removed without authority. */
    @Test void sockets() {
        var sword=UUID.randomUUID().toString();
        var ring=UUID.randomUUID().toString();
        var variant=create("sword",Gear.Profession.WARRIOR,Map.of(COMMON,"Schwert"),COMMON,10,binding);
        var parent=new ItemInstance(sword,"sword",null,null,"hero",false).crafted(variant);
        var gem=new ItemInstance(ring,"ring",null,null,"hero",false);
        var original=new ItemStock(Map.of(),Map.of(sword,parent,ring,gem),Map.of());
        var stock=socket(original,"hero",sword,ring,false,false,Packing.DEFAULT);
        assertEquals(1,Packing.occupied(stock,"hero"));
        assertTrue(inserted(stock.pieces().get(ring)));
        assertThrows(IllegalArgumentException.class,()->socket(stock,"hero",sword,ring,true,false,Packing.DEFAULT));
        assertThrows(IllegalArgumentException.class,()->Gear.move(stock,"hero",ring,null,Packing.DEFAULT));
        assertThrows(IllegalArgumentException.class,()->socket(stock,"hero",sword,ring,true,true,new Packing.Limits(1,10)));
        assertEquals(original,socket(stock,"hero",sword,ring,true,true,new Packing.Limits(2,10)));
        var fragile=parent.crafted(new State("Schwert",COMMON,20,0,10,9,3,Clock.PLAY,100,binding,
                Extraction.DESTROY,Map.of()));
        var inserted=stock.pieces().get(ring);
        var loss=new ItemStock(Map.of(),Map.of(sword,fragile,ring,inserted),Map.of());
        assertThrows(IllegalArgumentException.class,()->socket(loss,"hero",sword,ring,true,true,Packing.DEFAULT));
        assertFalse(socket(loss,"hero",sword,ring,true,true,Custody.Consent.CONFIRMED,Packing.DEFAULT).pieces().containsKey(ring));
        for (var guard:java.util.List.of(new Custody.Guard(true,false,false,null),
                new Custody.Guard(false,true,false,null),new Custody.Guard(false,false,true,null))) {
            var protectedStock=new ItemStock(Map.of(),Map.of(sword,fragile,ring,inserted.guarded(guard)),Map.of());
            assertThrows(IllegalArgumentException.class,
                    ()->socket(protectedStock,"hero",sword,ring,true,true,Custody.Consent.VALUABLE,Packing.DEFAULT));
        }
    }

    /** Bind the swing to the exact intact main hand, including the paladin starter. */
    @Test @Tag("JADV-89") @Tag("JADV-91") void mainHand() {
        var id=UUID.randomUUID().toString();
        var owner=UUID.randomUUID().toString();
        var state=new State("Keule",COMMON,20,0,10,9,3,Clock.PLAY,100,binding,Extraction.SMITH,Map.of());
        var mace=new ItemInstance(id,"mace",null,null,owner,true).crafted(state);
        var held=Actions.melee(mace);
        var permanent=new State("Keule",COMMON,20,0,0,0,3,Clock.PLAY,100,binding,Extraction.SMITH,Map.of());
        assertEquals(held,Actions.melee(mace.crafted(permanent)));
        assertEquals(id,held.key());
        assertEquals(1.5,held.reach());
        var hit=Damage.melee(mace.typeId(),10,10,false).parts().getFirst();
        assertEquals(17,hit.min());
        assertEquals(25,hit.max());
        assertEquals(Actions.melee(null),Actions.melee(mace.crafted(state.spend(9,0))));
        assertEquals(Actions.melee(null),Actions.melee(new ItemInstance(id,"dagger",null,null,owner,true,null,"off")));
        assertEquals(new Actions.Weapon(id,1.5,8,16,36,0),held);
        var replacement=UUID.randomUUID().toString();
        assertEquals(replacement,Actions.melee(new ItemInstance(replacement,"sword",null,null,owner,true)).key());
    }
}
