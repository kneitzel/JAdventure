package de.jadventure.world.inventory;

import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Covers the actual start profile and exact author-defined decimal factors. */
@Tag("JADV-194")
final class ItemBudgetTest {
    /** @throws IOException if the bundled profile cannot be read */
    @Test
    void usesTheActualEffectiveStartingFactors() throws IOException {
        var budget=ItemBudget.fromProfile(profile());
        int[] points={10,20,10,10,8,7,5,4};
        for (var slot:ItemBudget.Slot.values()) {
            assertEquals(0,BigDecimal.valueOf(points[slot.ordinal()]).compareTo(budget.points(1,slot)),slot.name());
        }
        assertEquals(0,new BigDecimal("40").compareTo(budget.points(2,ItemBudget.Slot.TWO_HAND)));
    }

    /** @throws IOException if the independent test inputs cannot be read */
    @Test
    void retainsDecimalPrecisionAndKeepsOmittedFactorsCompatible() throws IOException {
        var profile=profile();
        profile.put("pointsPerLevel",new BigDecimal("7.25"));
        var factors=(com.fasterxml.jackson.databind.node.ObjectNode)profile.path("slotFactor");
        factors.put("BOOTS",new BigDecimal("0.125"));
        var exact=ItemBudget.fromProfile(profile);
        assertEquals(new BigDecimal("2.71875"),exact.points(3,ItemBudget.Slot.BOOTS));
        assertThrows(IllegalArgumentException.class,()->exact.points(0,ItemBudget.Slot.BOOTS));
        factors.remove("BOOTS");
        assertEquals(new BigDecimal("3.625"),ItemBudget.fromProfile(profile).points(1,ItemBudget.Slot.BOOTS));
        factors.put("BOOTS",0);
        assertEquals(0,ItemBudget.fromProfile(profile).points(3,ItemBudget.Slot.BOOTS).signum());
        factors.put("BOOTS",-1);
        assertThrows(IllegalArgumentException.class,()->ItemBudget.fromProfile(profile));
        assertEquals(0,BigDecimal.valueOf(40).compareTo(ItemBudget.fromProfile(null).points(2,ItemBudget.Slot.TWO_HAND)));
    }

    /** The same global rank has the same weighted budget and quote even when the direct effects differ.
     * @throws IOException if the numerical example cannot be read */
    @Test
    void differentLegAllocationsKeepTheSameValueWithoutPricingAttributeConsequences() throws IOException {
        var profile=budget("""
                {"effects":{"armor":0.5,"secondaryAttribute1":0.25,"criticalChance":0.125,"health":1},
                 "pricePerPoint":{"legs":0.25}}
                """);
        var green=profile.appraisal(UUID.randomUUID(),1,ItemBudget.Slot.LEGS,20,
                Map.of("armor",decimal("80"),"secondaryAttribute1",decimal("20")),Map.of());
        var gold=profile.appraisal(UUID.randomUUID(),1,ItemBudget.Slot.LEGS,20,
                Map.of("armor",decimal("40"),"secondaryAttribute1",decimal("30"),"criticalChance",decimal("30")),Map.of());
        var owner=UUID.randomUUID();
        var greenLegs=legs(owner,"Grüne Hose",Craft.Quality.UNCOMMON,green,true);
        var goldLegs=legs(owner,"Goldene Hose",Craft.Quality.LEGENDARY,gold,false);
        var wearer=new Gear.Wearer(Gear.Profession.WARRIOR,20);
        assertEquals(0,Gear.assess(wearer,goldLegs,List.of(greenLegs)).improvement());
        assertEquals(0,Gear.assess(wearer,greenLegs.placed(false,null),List.of(goldLegs.placed(true,null))).improvement());
        assertEquals(20,green.level());
        assertEquals(green.level(),gold.level());
        assertNumber("160",green.origin().totalBudget());
        assertNumber("160",gold.origin().totalBudget());
        assertNumber("40",profile.price("legs",green.origin()).orElseThrow());
        assertNumber("40",profile.price("legs",gold.origin()).orElseThrow());
        var greenEffects=profile.effects(green.origin(),Gear.Profession.WARRIOR);
        var goldEffects=profile.effects(gold.origin(),Gear.Profession.WARRIOR);
        assertNumber("64",greenEffects.value("armor"));
        assertNumber("32",goldEffects.value("armor"));
        assertNumber("8",greenEffects.value("constitution"));
        assertNumber("12",goldEffects.value("constitution"));
        int baseLife=50+10*10;
        int equippedLife=50+10*(10+goldEffects.value("constitution").intValueExact());
        assertEquals(120,equippedLife-baseLife);
        assertNumber("0",goldEffects.value("health"));
        assertNumber("48",gold.origin().points().get("secondaryAttribute1"));
        assertEquals(3,gold.origin().points().size());
    }

    /** The slot multiplier is applied once to a complete budget and its comparable baseline price.
     * @throws IOException if the numerical example cannot be read */
    @Test
    void twoHandsCostTheSameAsTwoOneHandPieces() throws IOException {
        var profile=budget("""
                {"effects":{"damagePerSecond":0.25},"pricePerPoint":{"sword":0.04,"greatsword":0.04}}
                """);
        var template=UUID.randomUUID();
        var percentages=Map.of("damagePerSecond",decimal("100"));
        var one=profile.appraisal(template,1,ItemBudget.Slot.ONE_HAND,200,percentages,Map.of());
        var both=profile.appraisal(template,1,ItemBudget.Slot.TWO_HAND,200,percentages,Map.of());
        assertNumber("2000",one.origin().totalBudget());
        assertNumber("4000",both.origin().totalBudget());
        var onePrice=profile.price("sword",one.origin()).orElseThrow();
        var twoPrice=profile.price("greatsword",both.origin()).orElseThrow();
        assertEquals(0,onePrice.add(onePrice).compareTo(twoPrice));
        assertTrue(profile.price("wand",one.origin()).isEmpty());
    }

    /** Direct values determine a minimum level, and the declared budget can preserve an unused reserve.
     * @throws IOException if the numerical example cannot be read */
    @Test
    void minimumLevelRejectsUndercostAndIncludesTheUnusedReserveInTheQuote() throws IOException {
        var profile=budget("""
                {"effects":{"armor":0.5,"regeneration":3},"pricePerPoint":{"legs":1}}
                """);
        var template=UUID.randomUUID();
        var values=Map.of("armor",decimal("79"),"regeneration",decimal("7"));
        assertThrows(IllegalArgumentException.class,()->profile.appraisal(template,2,ItemBudget.Slot.LEGS,20,Map.of(),values));
        var required=profile.appraisal(template,2,ItemBudget.Slot.LEGS,null,Map.of(),values);
        assertEquals(21,required.level());
        assertNumber("168",required.origin().totalBudget());
        assertNumber("158",required.origin().points().get("armor"));
        assertTrue(required.origin().points().get("regeneration").multiply(decimal("3")).compareTo(decimal("7"))>=0);
        var assigned=profile.appraisal(template,2,ItemBudget.Slot.LEGS,22,Map.of(),values);
        assertEquals(required.origin().points(),assigned.origin().points());
        assertNumber("176",profile.price("legs",assigned.origin()).orElseThrow());
    }

    /** Re-resolving one serialized allocation changes the relative bonuses and leaves the fixed ones intact.
     * @throws IOException if an allocation or reference cannot be serialized or read */
    @Test
    void theWearerResolvesAttributesWithoutChangingTheOriginOrBasePrice() throws IOException {
        var profile=budget("""
                {"effects":{"primaryAttribute":1,"secondaryAttribute1":1,"secondaryAttribute2":1,"strength":1},
                 "pricePerPoint":{"ring":0.5}}
                """);
        var template=UUID.randomUUID();
        var values=new HashMap<>(Map.of("primaryAttribute",decimal("8"),"secondaryAttribute1",decimal("4"),
                "secondaryAttribute2",decimal("2"),"strength",decimal("6")));
        var appraisal=profile.appraisal(template,12,ItemBudget.Slot.RING,null,Map.of(),values);
        var origin=Game.JSON.readValue(Game.JSON.writeValueAsString(appraisal.origin()),ItemBudget.Origin.class);
        assertEquals(appraisal.origin(),origin);
        values.clear();
        assertEquals(4,origin.points().size());
        assertThrows(UnsupportedOperationException.class,()->origin.points().put("health",decimal("1")));
        assertEquals(5,appraisal.level());
        assertEquals(template,origin.templateId());
        assertEquals(12,origin.revision());
        assertEquals(Map.of("strength",decimal("14"),"constitution",decimal("4"),"dexterity",decimal("2")),
                profile.effects(origin,Gear.Profession.WARRIOR).values());
        assertEquals(Map.of("strength",decimal("6"),"intellect",decimal("8"),"wisdom",decimal("4"),"constitution",decimal("2")),
                profile.effects(origin,Gear.Profession.MAGE).values());
        assertNumber("8",profile.effects(origin,Gear.Profession.PRIEST).value("wisdom"));
        assertNumber("8",profile.effects(origin,Gear.Profession.ROGUE).value("dexterity"));
        assertNumber("2",profile.effects(origin,Gear.Profession.PALADIN).value("wisdom"));
        assertNumber("10",profile.price("ring",origin).orElseThrow());
    }

    /** A published three-attribute order can change a profession without changing any committed allocation.
     * @throws IOException if the numerical example cannot be read */
    @Test
    void copiesAndValidatesPublishedProfessionAssignments() throws IOException {
        var data=Game.JSON.readTree("{\"effects\":{\"primaryAttribute\":1,\"secondaryAttribute1\":1,\"secondaryAttribute2\":1}}");
        var order=new ArrayList<>(List.of("charisma","intellect","wisdom"));
        var profile=ItemBudget.fromProfile(data,Map.of(Gear.Profession.WARRIOR,order));
        order.clear();
        var appraisal=profile.appraisal(UUID.randomUUID(),1,ItemBudget.Slot.RING,null,Map.of(),
                Map.of("primaryAttribute",decimal("9"),"secondaryAttribute1",decimal("4"),"secondaryAttribute2",decimal("2")));
        assertEquals(Map.of("charisma",decimal("9"),"intellect",decimal("4"),"wisdom",decimal("2")),
                profile.effects(appraisal.origin(),Gear.Profession.WARRIOR).values());
        assertEquals(Map.of("intellect",decimal("9"),"wisdom",decimal("4"),"constitution",decimal("2")),
                profile.effects(appraisal.origin(),Gear.Profession.MAGE).values());
        assertThrows(IllegalArgumentException.class,()->ItemBudget.fromProfile(data,
                Map.of(Gear.Profession.WARRIOR,List.of("strength","strength","dexterity"))));
        assertThrows(IllegalArgumentException.class,()->ItemBudget.fromProfile(data,
                Map.of(Gear.Profession.WARRIOR,List.of("strength","luck","dexterity"))));
        assertThrows(IllegalArgumentException.class,()->ItemBudget.fromProfile(data,
                Map.of(Gear.Profession.WARRIOR,List.of("wisdom","dexterity"))));
    }

    /** Exercises both directions of interpolation, a fixed reference and the registered whole-level cost.
     * @throws IOException if the numerical profile cannot be read */
    @Test
    void supportsReversibleCurvesRelativeEffectsAndRegisteredCosts() throws IOException {
        var profile=budget("""
                {"references":{"standardHealth":160},"effects":{
                  "armor":{"kind":"CURVE","points":[{"points":0,"value":0},{"points":100,"value":50},{"points":160,"value":65}]},
                  "health":{"kind":"RELATIVE","reference":"standardHealth","percentPerPoint":1.25},
                  "requirementReduction":{"kind":"REGISTERED","rule":"requirementReduction","factor":2},
                  "cooldownReduction":1,"ability":1}}
                """);
        var template=UUID.randomUUID();
        var item=profile.appraisal(template,2,ItemBudget.Slot.LEGS,null,Map.of(),Map.of("armor",decimal("57.5")));
        assertEquals(17,item.level());
        assertNumber("130",item.origin().points().get("armor"));
        assertNumber("57.5",profile.effects(item.origin(),null).value("armor"));
        var percent=profile.appraisal(template,2,ItemBudget.Slot.LEGS,20,Map.of("armor",decimal("100")),Map.of());
        assertNumber("65",profile.effects(percent.origin(),null).value("armor"));
        assertThrows(IllegalArgumentException.class,()->profile.appraisal(template,2,ItemBudget.Slot.LEGS,21,
                Map.of("armor",decimal("100")),Map.of()));
        var assorted=profile.appraisal(template,2,ItemBudget.Slot.ONE_HAND,null,Map.of(),Map.of("health",decimal("16"),
                "requirementReduction",decimal("3"),"cooldownReduction",decimal("0.5"),"ability",decimal("1")));
        assertNumber("8",assorted.origin().points().get("health"));
        assertNumber("18",assorted.origin().points().get("requirementReduction"));
        assertNumber("3",profile.effects(assorted.origin(),null).value("requirementReduction"));
        assertThrows(IllegalArgumentException.class,()->profile.appraisal(template,2,ItemBudget.Slot.ONE_HAND,null,
                Map.of(),Map.of("requirementReduction",decimal("2.5"))));
        var over=profile.appraisal(template,2,ItemBudget.Slot.ONE_HAND,2,Map.of("requirementReduction",decimal("100")),Map.of());
        assertNumber("3",profile.effects(over.origin(),null).value("requirementReduction"));
    }

    /** Invalid or unpriced advantages do not become active item effects.
     * @throws IOException if a test profile cannot be read */
    @Test
    void rejectsUnpricedEffectsUnsupportedCurvesAndMixedBudgetModes() throws IOException {
        var profile=budget("""
                {"slotFactor":{"LEGS":0},"effects":{"armor":0.5},"blockPointsPerBudgetUnit":0.25}
                """);
        var template=UUID.randomUUID();
        assertNumber("0",profile.points(20,ItemBudget.Slot.LEGS));
        var zero=profile.appraisal(template,1,ItemBudget.Slot.LEGS,20,Map.of("armor",decimal("100")),Map.of());
        assertEquals(20,zero.level());
        assertNumber("0",zero.origin().totalBudget());
        assertNumber("0",zero.origin().points().get("armor"));
        assertNumber("0",profile.effects(zero.origin(),null).value("armor"));
        var automatic=profile.appraisal(template,1,ItemBudget.Slot.LEGS,null,Map.of(),Map.of("armor",decimal("0")));
        assertEquals(1,automatic.level());
        assertNumber("0",automatic.origin().totalBudget());
        assertThrows(IllegalArgumentException.class,()->profile.appraisal(template,1,ItemBudget.Slot.LEGS,null,
                Map.of(),Map.of("armor",decimal("1"))));
        assertThrows(IllegalArgumentException.class,()->profile.appraisal(template,1,ItemBudget.Slot.LEGS,20,
                Map.of(),Map.of("armor",decimal("1"))));
        assertThrows(IllegalArgumentException.class,()->profile.appraisal(template,1,ItemBudget.Slot.CHEST,20,
                Map.of("health",decimal("100")),Map.of()));
        assertThrows(IllegalArgumentException.class,()->profile.appraisal(template,1,ItemBudget.Slot.CHEST,20,
                Map.of("armor",decimal("99.99")),Map.of()));
        assertThrows(IllegalArgumentException.class,()->profile.appraisal(template,1,ItemBudget.Slot.CHEST,20,
                Map.of("armor",decimal("100")),Map.of("armor",decimal("1"))));
        assertThrows(IllegalArgumentException.class,()->budget("""
                {"effects":{"invented":1}}
                """));
        assertThrows(IllegalArgumentException.class,()->budget("""
                {"effects":{"armor":{"kind":"CURVE","points":[{"points":0,"value":0},
                {"points":5,"value":2},{"points":6,"value":2}]}}}
                """));
        assertThrows(IllegalArgumentException.class,()->budget("""
                {"effects":{"health":{"kind":"RELATIVE","reference":"missing","percentPerPoint":1}}}
                """));
        var shield=profile.appraisal(template,1,ItemBudget.Slot.SHIELD,2,Map.of("blockChance",decimal("100")),Map.of());
        assertNumber("5",profile.effects(shield.origin(),null).value("blockChance"));
        var newFactors=budget("""
                {"blockPointsPerBudgetUnit":0.30}
                """);
        assertNumber("6",newFactors.effects(shield.origin(),null).value("blockChance"));
        assertNumber("20",shield.origin().points().get("blockChance"));
    }

    /** @param owner controlling character @param name displayed piece @param quality actual intrinsic grade
     * @param appraisal checked item level and original budget @param equipped whether the owner wears it
     * @return individual legwear with its real persisted crafting state */
    private static ItemInstance legs(UUID owner,String name,Craft.Quality quality,ItemBudget.Appraisal appraisal,boolean equipped) {
        var craft=new Craft.State(name,quality,appraisal.level(),0,100,100,-1,Craft.Clock.REAL,0,
                new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),null,Map.of(),null,appraisal.level(),appraisal.origin());
        return new ItemInstance(UUID.randomUUID().toString(),"legs",null,null,owner.toString(),equipped,null,null,craft);
    }

    /** @param json effective item profile @return checked budget @throws IOException on invalid test JSON */
    private static ItemBudget budget(String json) throws IOException { return ItemBudget.fromProfile(Game.JSON.readTree(json)); }

    /** @param value exact authored decimal @return normalized test amount */
    private static BigDecimal decimal(String value) { return new BigDecimal(value).stripTrailingZeros(); }

    /** @param expected known exact amount @param actual model result, regardless of textual scale */
    private static void assertNumber(String expected,BigDecimal actual) {
        assertEquals(0,decimal(expected).compareTo(actual),()->"Expected "+expected+", got "+actual);
    }

    /** @return mutable independent copy of the active example's equipment factors
     * @throws IOException if the authoring files are unavailable */
    private static com.fasterxml.jackson.databind.node.ObjectNode profile() throws IOException {
        var world=WorldProject.read(Path.of("..","content","JAdventure"));
        var root=world.definitions().getFirst().data();
        var definition=world.resolve(WorldProject.Kind.BALANCING,root.path("balance").asText()).definition();
        return ContentGraph.check(world).effective(definition.id()).values().path("items").deepCopy();
    }
}
