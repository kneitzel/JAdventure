package de.jadventure.world.inventory;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises initial grade limits and separate permanent upgrades. */
@Tag("JADV-195")
final class ItemUpgradesTest {
    /** All established creation ranges and original enchantment counts are inclusive. */
    @Test
    void checksEveryQualityAndAnExplicitExtendedRange() throws Exception {
        var rules=ItemUpgrades.qualityRules(Game.JSON.readTree("{}"));
        var order=List.of(Craft.Quality.values());
        assertEquals(List.of(0,0,1,2,3,4),order.stream().map(grade->rules.get(grade).intrinsic()).toList());
        assertEquals(List.of(1,1,3,5,10,15),order.stream().map(grade->rules.get(grade).minimum()).toList());
        assertEquals(List.of(10,40,70,100,150,200),order.stream().map(grade->rules.get(grade).maximum()).toList());
        for (var grade:order) {
            var rule=rules.get(grade);
            rule.check(grade,rule.minimum(),rule.intrinsic());
            rule.check(grade,rule.maximum(),rule.intrinsic());
            assertThrows(IllegalArgumentException.class,()->rule.check(grade,rule.maximum()+1,rule.intrinsic()));
            assertThrows(IllegalArgumentException.class,()->rule.check(grade,rule.minimum(),rule.intrinsic()+1));
        }
        var custom=ItemUpgrades.qualityRules(Game.JSON.readTree("""
                {"qualityRanges":{"GOLD":{"min":15,"max":201}}}
                """));
        custom.get(Craft.Quality.LEGENDARY).check(Craft.Quality.LEGENDARY,201,4);
    }

    /** The weapon keeps its own requirements, capacity, identity and origin through a later addition. */
    @Test
    void separatesWearerRequirementsReplacementAndSocketFromTimedCoating() throws Exception {
        var profile=ItemBudget.fromProfile(Game.JSON.readTree("""
                {"effects":{"damagePerSecond":1,"requirementReduction":{"kind":"REGISTERED",
                    "rule":"requirementReduction","factor":1},"primaryAttribute":1,"dexterity":1,"socket":1},
                    "pricePerPoint":{"dagger":0.5}}
                """));
        var allocation=profile.appraisal(UUID.randomUUID(),2,ItemBudget.Slot.ONE_HAND,10,Map.of(),
                Map.of("damagePerSecond",BigDecimal.valueOf(81),"requirementReduction",BigDecimal.valueOf(4),
                        "socket",BigDecimal.ONE,"primaryAttribute",BigDecimal.ONE,"dexterity",BigDecimal.ONE));
        var installed=state("Dolch",Craft.Quality.EPIC,allocation).withUpgradeBase(new ItemUpgrades.Base(6,14,1,
                List.of("requirementReduction","primaryAttribute","dexterity")));
        var owner=UUID.randomUUID().toString();
        var item=new ItemInstance(UUID.randomUUID().toString(),"dagger",null,null,owner,false).crafted(installed);
        assertEquals(6,Gear.minimumLevel(item));
        assertEquals(10,Gear.itemLevel(item));
        var denied=Gear.assess(new Gear.Wearer(Gear.Profession.ROGUE,6,13),item,List.of());
        assertFalse(denied.usable());
        assertTrue(denied.reason().contains("Hauptattribut 14"));
        var green=profile.appraisal(UUID.randomUUID(),1,ItemBudget.Slot.RING,5,Map.of(),
                Map.of("primaryAttribute",BigDecimal.valueOf(20)));
        var gem=new ItemInstance(UUID.randomUUID().toString(),"ring",null,null,owner,false)
                .crafted(state("Stein",Craft.Quality.UNCOMMON,green).withUpgradeBase(new ItemUpgrades.Base(1,0,0,
                        List.of("primaryAttribute"))));
        assertEquals(12,ItemUpgrades.totalLevel(installed,gem));
        var old=new ItemUpgrades.Recipe(UUID.randomUUID(),1,"Erster Zusatz",10,5,100,12,16,
                Map.of("primaryAttribute",BigDecimal.valueOf(20)));
        var other=new ItemUpgrades.Recipe(UUID.randomUUID(),2,"Zweiter Zusatz",10,5,100,12,17,
                Map.of("primaryAttribute",BigDecimal.valueOf(30)));
        assertThrows(IllegalArgumentException.class,()->installed.upgrade(old,4,100));
        assertThrows(IllegalArgumentException.class,()->installed.upgrade(old,5,99));
        var upgraded=installed.upgrade(old,5,100).upgrade(other,5,100);
        assertEquals(other,upgraded.additional());
        assertEquals(installed.upgradeBase(),upgraded.upgradeBase());
        assertEquals(installed.origin(),upgraded.origin());
        assertEquals(12,ItemUpgrades.usableLevel(upgraded,gem,12,16));
        assertEquals(15,ItemUpgrades.usableLevel(upgraded,gem,12,17));
        var coated=upgraded.coat(new Craft.Coating(3,10_000)).spend(1,0).repair();
        assertEquals(15,ItemUpgrades.totalLevel(coated,gem));
        assertEquals(upgraded.additional(),coated.additional());
        assertEquals(upgraded.upgradeBase(),coated.upgradeBase());
        assertEquals(0,BigDecimal.valueOf(150).compareTo(ItemUpgrades.totalBudget(coated,gem)));
        assertEquals(0,BigDecimal.valueOf(75).compareTo(profile.price("dagger",
                ItemUpgrades.totalBudget(coated,gem)).orElseThrow()));
    }

    /** @param label named sample @param quality expected visible grade @param appraisal checked original budget
     * @return detached, individual base for the tests */
    private static Craft.State state(String label,Craft.Quality quality,ItemBudget.Appraisal appraisal) {
        return new Craft.State(label,quality,1,0,100,100,-1,Craft.Clock.REAL,0,
                new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),null,Map.of(),null,appraisal.level(),appraisal.origin());
    }
}
