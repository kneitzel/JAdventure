package de.jadventure.world.encounter;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.encounter.model.NpcBudget;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests reference combat projection, movement tradeoffs and bounded combinations. */
@Tag("JADV-197")
final class NpcBudgetTest {
    /** @throws IOException if the published sample cannot be read */
    @Test
    void allFiveStarterReferencesRetainTheOriginalCombatValues() throws IOException {
        var profile=NpcBudget.fromProfile(profile());
        assertNotNull(profile);
        var hare=new NpcBudget.Behavior("ROAM_MELEE","HARE",6,20,0,1,0,0);
        var rat=new NpcBudget.Behavior("ROAM_MELEE","RAT",4,15,0,1,0,0);
        var wolf=new NpcBudget.Behavior("ROAM_MELEE","WOLF",12,30,10,1.5,1,5);
        var alpha=new NpcBudget.Behavior("ROAM_MELEE","ALPHA",12,30,10,1.5,2,5);
        assertEquals(NpcBudget.Stats.legacy(1),profile.assess(1,shares(),hare).stats());
        assertEquals(NpcBudget.Stats.legacy(1),profile.assess(2,shares(),hare).stats());
        assertEquals(NpcBudget.Stats.legacy(1),profile.assess(1,shares(),rat).stats());
        assertEquals(NpcBudget.Stats.legacy(1.5),profile.assess(3,shares(),wolf).stats());
        assertEquals(NpcBudget.Stats.legacy(1.5),profile.assess(4,shares(),wolf).stats());
        assertEquals(NpcBudget.Stats.legacy(1.5),profile.assess(5,shares(),alpha).stats());
        assertTrue(profile.assess(5,shares(),alpha).behaviorPoints().compareTo(profile.assess(4,shares(),wolf).behaviorPoints())>0);
    }

    /** @throws IOException if the published sample cannot be read */
    @Test
    void movementRequiresARealOffsetAndProducesCheckedSimulationValues() throws IOException {
        var profile=NpcBudget.fromProfile(profile());
        var hare=new NpcBudget.Behavior("ROAM_MELEE","HARE",6,20,0,1,0,0);
        var revised=shares();
        revised.put("movement",BigDecimal.valueOf(20));
        assertTrue(assertThrows(IllegalArgumentException.class,()->profile.assess(1,revised,hare)).getMessage().contains("100 Prozent"));
        revised.put("health",BigDecimal.valueOf(25));
        var paid=profile.assess(1,revised,hare).stats();
        assertEquals(130,paid.health());
        assertEquals(1.955,paid.walking());
        assertEquals(3.45,paid.running());
        assertEquals(10000,paid.damageBasisPoints());
    }

    /** @throws IOException if the published sample cannot be read */
    @Test
    void rejectsBothOverpoweredAndUnderpoweredCombinationsWithinIndividualBounds() throws IOException {
        var profile=NpcBudget.fromProfile(profile());
        var hare=new NpcBudget.Behavior("ROAM_MELEE","HARE",6,20,0,1,0,0);
        var over=shares();
        Map.of("health",20,"damage",37,"attackSpeed",20,"movement",8,"reach",9,"behavior",6)
                .forEach((key,value)->over.put(key,BigDecimal.valueOf(value)));
        assertTrue(assertThrows(IllegalArgumentException.class,()->profile.assess(1,over,hare)).getMessage().contains("offence"));
        var under=shares();
        Map.of("health",20,"damage",12,"attackSpeed",3,"armor",14,"resistance",12,"movement",20,"dodge",4,"reach",5,"behavior",10)
                .forEach((key,value)->under.put(key,BigDecimal.valueOf(value)));
        assertTrue(assertThrows(IllegalArgumentException.class,()->profile.assess(1,under,hare)).getMessage().contains("offence"));
    }

    /** @throws IOException if the published sample cannot be read */
    @Test
    void appliesLevelSpecificReferencesAndRejectsAnUnbalancedReachCombination() throws IOException {
        var values=profile();
        ((ObjectNode)values.path("npcLevels").path("2")).put("strength",120).putObject("reference").put("health",170);
        var budget=NpcBudget.fromProfile(values);
        var hare=new NpcBudget.Behavior("ROAM_MELEE","HARE",6,20,0,1,0,0);
        assertEquals(150,budget.assess(1,shares(),hare).stats().health());
        assertEquals(156,budget.assess(2,shares(),hare).stats().health());
        var excessiveReach=new NpcBudget.Behavior("ROAM_MELEE","HARE",6,20,0,3.5,0,0);
        assertTrue(assertThrows(IllegalArgumentException.class,()->budget.assess(1,shares(),excessiveReach))
                .getMessage().contains("engagement"));
    }

    /** @throws IOException if the published sample cannot be read */
    @Test
    void refusesMissingCapabilityPricesAndExcessivePackCalls() throws IOException {
        var values=profile();
        var wolf=new NpcBudget.Behavior("ROAM_MELEE","WOLF",12,30,10,1.5,1,5);
        var tooMany=new NpcBudget.Behavior("ROAM_MELEE","WOLF",12,30,10,1.5,2,5);
        var mayCast=new NpcBudget.Behavior("HEALING_BITE","WOLF",12,30,10,1.5,1,5);
        var budget=NpcBudget.fromProfile(values);
        assertTrue(assertThrows(IllegalArgumentException.class,()->budget.assess(3,shares(),tooMany)).getMessage().contains("Rudelhelfer"));
        assertTrue(assertThrows(IllegalArgumentException.class,()->budget.assess(3,shares(),mayCast)).getMessage().contains("HEALING_BITE"));
        ((ObjectNode)values.path("npcCombat").path("behaviorCosts")).remove("packHelper");
        var unpaid=NpcBudget.fromProfile(values);
        assertTrue(assertThrows(IllegalArgumentException.class,()->unpaid.assess(3,shares(),wolf)).getMessage().contains("packHelper"));
        assertTrue(assertThrows(IllegalArgumentException.class,()->unpaid.assess(7,shares(),wolf)).getMessage().contains("Stufenreferenz"));
    }

    /** @return mutable independent copy of the exact bundled balance @throws IOException on an unavailable definition */
    private static ObjectNode profile() throws IOException {
        var world=WorldProject.read(Path.of("..","content","JAdventure"));
        var root=world.definitions().getFirst().data();
        var definition=world.resolve(WorldProject.Kind.BALANCING,root.path("balance").asText()).definition();
        return ContentGraph.check(world).effective(definition.id()).values().deepCopy();
    }

    /** @return editable copy of the four starter species' common allocation */
    private static Map<String,BigDecimal> shares() {
        var result=new HashMap<String,BigDecimal>();
        Map.of("health",30,"damage",20,"attackSpeed",10,"armor",0,"resistance",0,"movement",15,"dodge",0,"reach",10,"behavior",15)
                .forEach((key,value)->result.put(key,BigDecimal.valueOf(value)));
        return result;
    }
}
