package de.jadventure.world.inventory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Layout and prerequisite checks for players and NPCs. */
@Tag("JADV-78")
final class GearTest {
    /** Current test inventory. */
    private final Map<String,ItemInstance> pieces=new HashMap<>();

    /** Created by JUnit. */
    GearTest() {}

    /** @param type template
     * @return exact piece */
    private String add(String type) {
        var id=UUID.randomUUID().toString();
        pieces.put(id,new ItemInstance(id,type,null,null,"owner",false,
                type.equals("arrow") ? new Packing.Lot(1,100,"") : null));
        return id;
    }

    /** @return original inventory */
    private ItemStock stock() { return new ItemStock(Map.of(),pieces,Map.of()); }

    /** @param stock initial pieces
     * @param ids ordered requests
     * @return new equipment */
    private ItemStock equip(ItemStock stock,String... ids) {
        return Gear.equip(stock,"owner",java.util.Arrays.stream(ids).map(id->new Gear.Selection(id,"")).toList(),
                Packing.DEFAULT,Map.of(),false);
    }

    /** Check access, contents, mass, deactivation and simultaneous bag limits. */
    @Test void containers() {
        var quiver=add("quiver");
        var pack=add("pack");
        var arrows=add("arrow");
        var sword=add("sword");
        var third=add("bag");
        var fourth=add("bag");
        var fifth=add("bag");
        assertThrows(IllegalArgumentException.class,()->Gear.move(stock(),"owner",arrows,quiver,Packing.DEFAULT));
        var mounted=equip(stock(),quiver,pack,third,fourth);
        assertThrows(IllegalArgumentException.class,()->equip(stock(),quiver,pack,third,fourth,fifth));
        assertEquals(3,Packing.occupied(mounted,"owner"));
        assertThrows(IllegalArgumentException.class,()->Gear.move(mounted,"owner",sword,quiver,Packing.DEFAULT));
        var filled=Gear.move(mounted,"owner",arrows,quiver,Packing.DEFAULT);
        assertEquals(arrows,Gear.open(filled,"owner",quiver).getFirst().id());
        assertThrows(IllegalArgumentException.class,()->Gear.open(filled,"stranger",quiver));
        assertThrows(IllegalArgumentException.class,()->filled.wear(filled.pieces().get(quiver),false));
        var swapped=equip(filled,fifth);
        assertEquals("bag2",swapped.pieces().get(fifth).place());
        assertTrue(swapped.pieces().get(quiver).equipped());
        var moved=Gear.move(filled,"owner",arrows,pack,Packing.DEFAULT);
        assertEquals(1500,Packing.grams(filled,"owner")-Packing.grams(moved,"owner"));
        assertFalse(moved.wear(moved.pieces().get(quiver),false).pieces().get(quiver).equipped());
        assertThrows(IllegalArgumentException.class,()->Gear.move(moved,"owner",fifth,pack,Packing.DEFAULT));
    }

    /** Training restrictions may further narrow class eligibility. */
    @Test void proficiencies() {
        for (var profession:Gear.Profession.values()) assertTrue(Gear.permits(profession,"cloth"));
        assertTrue(Gear.permits(Gear.Profession.WARRIOR,"plate"));
        assertTrue(Gear.permits(Gear.Profession.PALADIN,"greatsword"));
        assertFalse(Gear.permits(Gear.Profession.MAGE,"leather"));
        assertTrue(Gear.permits(Gear.Profession.PRIEST,"wand"));
        assertFalse(Gear.permits(Gear.Profession.PRIEST,"shield"));
        assertTrue(Gear.permits(Gear.Profession.ROGUE,"dual"));
        assertFalse(Gear.permits(Gear.Profession.ROGUE,"unknown"));
    }

    /** A two-hand replacement needs one additional free place. */
    @Test void displacement() {
        var sword=add("sword");
        var shield=add("shield");
        var great=add("greatsword");
        var worn=equip(stock(),sword,shield);
        var selected=List.of(new Gear.Selection(great,"main"));
        assertThrows(IllegalArgumentException.class,()->Gear.equip(worn,"owner",selected,
                new Packing.Limits(1,10),Map.of(),false));
        var next=Gear.equip(worn,"owner",selected,new Packing.Limits(2,10),Map.of(),false);
        assertTrue(next.pieces().get(great).equipped());
        assertFalse(next.pieces().get(sword).equipped());
        assertFalse(next.pieces().get(shield).equipped());
        assertThrows(IllegalArgumentException.class,()->equip(stock(),great,shield));
        assertThrows(IllegalArgumentException.class,()->equip(stock(),sword,"missing"));
    }

    /** An explicit ring choice must not conflict with a prior automatic selection. */
    @Test void requirements() {
        var one=add("ring");
        var two=add("ring");
        var pair=List.of(new Gear.Selection(one,""),new Gear.Selection(two,"left"));
        var gate=new Gear.Requirement(15,5,true);
        assertThrows(IllegalArgumentException.class,()->Gear.equip(stock(),"owner",pair,Packing.DEFAULT,
                Map.of(one,gate,two,gate),false));
        assertThrows(IllegalArgumentException.class,()->Gear.equip(stock(),"owner",pair,Packing.DEFAULT,Map.of(),true));
        var rules=Map.of(one,gate,two,new Gear.Requirement(10,5,true));
        var next=Gear.equip(stock(),"owner",pair,Packing.DEFAULT,rules,false);
        assertEquals("right",next.pieces().get(one).place());
        assertEquals("left",next.pieces().get(two).place());
        assertTrue(Gear.active(next,"owner",9,rules).isEmpty());
        assertEquals(2,Gear.active(next,"owner",10,rules).size());
        assertThrows(IllegalArgumentException.class,()->Gear.equip(stock(),"owner",pair,Packing.DEFAULT,
                Map.of(one,new Gear.Requirement(0,0,false)),false));
    }

    /** A minimal displacement must leave the required strength active. */
    @Test void validRing() {
        var boost=add("ring");
        var other=add("ring");
        var wanted=add("ring");
        var before=equip(stock(),boost,other);
        var after=Gear.equip(before,"owner",List.of(new Gear.Selection(wanted,"")),Packing.DEFAULT,
                Map.of(boost,new Gear.Requirement(0,5,true),wanted,new Gear.Requirement(15,0,true)),false);
        assertTrue(after.pieces().get(boost).equipped());
        assertFalse(after.pieces().get(other).equipped());
    }

    /** Filling an equipped stack preserves the hand and moving ore out of a pack checks mass. */
    @Test void stacking() {
        var arrows=add("arrow");
        var more=add("arrow");
        var pack=add("pack");
        String a=UUID.randomUUID().toString(),b=UUID.randomUUID().toString();
        pieces.put(a,new ItemInstance(a,"ore",null,null,"owner",false,new Packing.Lot(1,28,"")));
        pieces.put(b,new ItemInstance(b,"ore",null,null,"owner",false,new Packing.Lot(1,10,"")));
        var stock=equip(stock(),arrows,pack);
        var next=Packing.merge(stock,"owner",more,arrows,100);
        assertTrue(next.pieces().get(arrows).equipped());
        var bag=new HashMap<>(next.pieces());
        bag.put(a,bag.get(a).placed(false,pack));
        var before=new ItemStock(Map.of(),bag,Map.of());
        var merged=Packing.merge(before,"owner",a,b,28);
        assertFalse(merged.pieces().containsKey(a));
        assertEquals(38,merged.pieces().get(b).units());
        assertThrows(IllegalArgumentException.class,()->Packing.merge(before,"owner",a,b,28,new Packing.Limits(40,0)));
    }

    /** Reservations protect selected pieces and potential displacement candidates. */
    @Test void trade() {
        var sword=add("sword");
        var great=add("greatsword");
        var guard=new Custody.Guard(false,false,true,null);
        var worn=equip(stock(),sword);
        pieces.put(sword,pieces.get(sword).guarded(guard));
        assertThrows(IllegalArgumentException.class,()->equip(stock(),sword));
        pieces.put(sword,worn.pieces().get(sword).guarded(guard));
        assertThrows(IllegalArgumentException.class,()->equip(stock(),great));
    }
}
