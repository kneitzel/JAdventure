package de.jadventure.world.inventory;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Complete slot comparisons use the same available alternatives as ordinary equipment changes. */
@Tag("JADV-196")
final class EquipmentComparisonTest {
    private static final UUID OWNER=UUID.randomUUID();
    private static final Gear.Wearer WARRIOR=new Gear.Wearer(Gear.Profession.WARRIOR,250,100);

    /** Each ring has its own layout, and equip chooses the same weakest occupied ring. */
    @Test
    void ringThreeReplacesTwoBeforeFiveAndOffersBothChoices() {
        var two=piece("ring",2).placed(true,"left");
        var five=piece("ring",5).placed(true,"right");
        var three=piece("ring",3);
        var view=Gear.compare(WARRIOR,three,null,List.of(two,five),null);
        assertEquals(1,view.improvement());
        assertEquals("left",view.preferredSlot());
        assertEquals(List.of(List.of(two.id()),List.of(five.id())),view.changes().stream().map(Gear.Change::displaced).toList());
        var stock=new ItemStock(Map.of(),Map.of(two.id(),two,five.id(),five,three.id(),three),Map.of());
        var confirmed=Gear.equip(stock,OWNER.toString(),List.of(new Gear.Selection(three.id(),"")),Packing.DEFAULT,Map.of(),false,WARRIOR);
        assertEquals("left",confirmed.pieces().get(three.id()).place());
        assertFalse(confirmed.pieces().get(two.id()).equipped());
        assertTrue(confirmed.pieces().get(five.id()).equipped());
        var free=Gear.compare(WARRIOR,three,null,List.of(two),null);
        assertEquals("right",free.preferredSlot());
        assertEquals(List.of(),free.changes().get(1).displaced());
    }

    /** Single-hand comparison uses the overlapping two-hander once, while both hands use occupied members only. */
    @Test
    void comparesTwoHandLayoutsAndFullDisplacement() {
        var two=piece("greatsword",200).placed(true,null);
        var equal=Gear.compare(WARRIOR,piece("sword",200),null,List.of(two),null);
        assertEquals(0,equal.improvement());
        var single=Gear.compare(WARRIOR,piece("sword",201),null,List.of(two),null);
        assertEquals(1,single.improvement());
        assertEquals(List.of(two.id()),single.changes().getFirst().displaced());
        var strong=piece("sword",210).placed(true,null);
        var shield=piece("shield",170).placed(true,null);
        var both=piece("greatsword",200);
        var yes=Gear.compare(WARRIOR,both,null,List.of(strong,shield),null);
        assertEquals(1,yes.improvement());
        assertEquals(List.of(strong.id(),shield.id()),yes.changes().getFirst().displaced());
        var no=Gear.compare(WARRIOR,both,null,List.of(strong),null);
        assertEquals(-1,no.improvement());
        assertEquals(List.of(strong.id()),no.changes().getFirst().displaced());
        var shieldView=Gear.compare(WARRIOR,piece("shield",201),null,List.of(two),null);
        assertEquals("off",shieldView.preferredSlot());
    }

    /** An authored 201 sword needs an expanded gold creation range before its comparison is available. */
    @Test
    void comparesAnAuthoredLevel201SwordOnlyAfterExpandingTheGoldRange() throws IOException {
        var world=definition(WorldProject.Kind.WORLD,"World.json","""
                {"name":{"de":"Vergleich"},"defaultLocale":"de","currency":"COPPER","balance":"balancing:Probe"}
                """);
        var profile=definition(WorldProject.Kind.BALANCING,"Balancing/Probe.json","""
                {"items":{"effects":{"strength":1,"dexterity":1,"constitution":1,"wisdom":1}}}
                """);
        var sword=gold("Single","sword","ONE_HAND",201);
        var greatsword=gold("Both","greatsword","TWO_HAND",200);
        var standard=ContentGraph.check(WorldProject.fromDefinitions(List.of(world,profile,sword,greatsword)));
        assertTrue(standard.problems().stream().anyMatch(problem->problem.contains("Items/Single.json")
                && problem.contains("Qualität")),standard.problems()::toString);

        var expanded=profile.data();
        expanded.withObjectProperty("items").withObjectProperty("qualityRanges").putObject("GOLD").put("min",15).put("max",201);
        var acceptedProfile=new WorldProject.Definition(profile.kind(),profile.id(),profile.revision(),profile.path(),expanded);
        var accepted=ContentGraph.check(WorldProject.fromDefinitions(List.of(world,acceptedProfile,sword,greatsword)));
        assertTrue(accepted.problems().isEmpty(),accepted.problems()::toString);
        var single=issuedGold(accepted,sword);
        var twoHanded=issuedGold(accepted,greatsword).placed(true,null);
        assertEquals(201,Gear.minimumLevel(single));
        assertEquals(Craft.Quality.LEGENDARY,single.craft().quality());
        var comparison=Gear.compare(WARRIOR,single,null,List.of(twoHanded),accepted.itemBudget());
        assertEquals(201,comparison.usableLevel());
        assertEquals(1,comparison.improvement());
        assertEquals(List.of(twoHanded.id()),comparison.changes().getFirst().displaced());
    }

    private static WorldProject.Definition gold(String name,String type,String slot,int level) throws IOException {
        return definition(WorldProject.Kind.ITEMS,"Items/"+name+".json","""
                {"name":{"de":"%s"},"type":"%s","slot":"%s","quality":"GOLD","itemLevel":%d,
                 "directValues":{"strength":1,"dexterity":1,"constitution":1,"wisdom":1}}
                """.formatted(name,type,slot,level));
    }

    private static WorldProject.Definition definition(WorldProject.Kind kind,String path,String body) throws IOException {
        var id=UUID.randomUUID();
        var data=(ObjectNode)Game.JSON.readTree(body);
        return new WorldProject.Definition(kind,id,1,path,data.put("format",1).put("id",id.toString()).put("revision",1));
    }

    private static ItemInstance issuedGold(ContentGraph graph,WorldProject.Definition source) {
        var appraisal=graph.itemAppraisal(source.id());
        var craft=new Craft.State(source.path(),Craft.Quality.LEGENDARY,1,0,100,100,-1,Craft.Clock.REAL,0,
                new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),null,Map.of(),null,appraisal.level(),appraisal.origin())
                .withUpgradeBase(graph.itemUpgradeBase(source.id()));
        return new ItemInstance(UUID.randomUUID().toString(),source.data().path("type").asText(),null,null,OWNER.toString(),false)
                .crafted(craft);
    }

    /** @throws Exception on malformed setup for permanent and temporary values */
    @Test
    void separatesDormancyClassEligibilityAndRepair() throws Exception {
        var budget=ItemBudget.fromProfile(Game.JSON.readTree("{\"effects\":{\"strength\":1,\"armor\":1}}"));
        var origin=budget.appraisal(UUID.randomUUID(),1,ItemBudget.Slot.ONE_HAND,10,
                Map.of("armor",BigDecimal.valueOf(100)),Map.of()).origin();
        var state=base(10);
        state=new Craft.State(state.name(),state.quality(),state.rating(),state.innate(),state.maximum(),state.durability(),state.charges(),
                state.clock(),state.deadline(),state.binding(),state.extraction(),state.enhancements(),null,10,origin)
                .withUpgradeBase(new ItemUpgrades.Base(10,0,0,List.of()));
        var extra=new ItemUpgrades.Recipe(UUID.randomUUID(),1,"Zusatz",10,1,0,20,0,
                Map.of("strength",BigDecimal.valueOf(30)));
        var target=piece("sword",10).crafted(state.upgrade(extra,10,0));
        var novice=new Gear.Wearer(Gear.Profession.WARRIOR,10,10,Map.of("strength",BigDecimal.TEN));
        var dormant=Gear.compare(novice,target,null,List.of(),budget);
        assertTrue(dormant.dormant());
        assertEquals(13,dormant.itemLevel());
        assertEquals(10,dormant.usableLevel());
        assertEquals(BigDecimal.TEN,dormant.changes().getFirst().after().get("strength"));
        assertEquals(0,BigDecimal.valueOf(40).compareTo(dormant.changes().getFirst().potential().get("strength")));
        var repair=Gear.compare(WARRIOR,target.crafted(target.craft().spend(100,0)),null,List.of(),budget);
        assertNull(repair.improvement());
        assertEquals(0,repair.usableLevel());
        assertTrue(repair.reason().contains("Reparatur"));
        assertEquals(0,new BigDecimal("30").compareTo(repair.changes().getFirst().repaired().get("strength")));
        var mage=Gear.compare(new Gear.Wearer(Gear.Profession.MAGE,50),target,null,List.of(),budget);
        assertNull(mage.improvement());
        assertTrue(mage.reason().contains("Klasse"));
        assertTrue(mage.changes().isEmpty());
        var potion=Gear.compare(WARRIOR,new ItemInstance(UUID.randomUUID().toString(),"potion",null,null,OWNER.toString(),false,
                new Packing.Lot(1,1,"standard")),
                null,List.of(),budget);
        assertEquals("CONSUMABLE",potion.category());
        assertNull(potion.improvement());
    }

    private static ItemInstance piece(String type,int level) {
        return new ItemInstance(UUID.randomUUID().toString(),type,null,null,OWNER.toString(),false).crafted(base(level));
    }

    private static Craft.State base(int level) {
        return new Craft.State("Probe",Craft.Quality.POOR,1,0,100,100,-1,Craft.Clock.REAL,0,
                new Craft.Binding(Craft.Trigger.NEVER,Craft.Target.CHARACTER,null),null,Map.of(),null,level);
    }
}
