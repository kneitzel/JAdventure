package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject.Definition;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.encounter.model.Population;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.message.Game;
import org.jadv.server.BundledWorldFixture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves the authored behavior and level factors used to construct an ordinary simulation. */
@Tag("JADV-175")
final class AuthoredBehaviorTest {
    /** Disposable workspace for exact approved package fixtures. */
    @TempDir Path temp;

    /** @throws IOException if the reviewed sample cannot be exported or projected */
    @Test @Tag("JADV-193") @Tag("JADV-197") void projectsBothBundledSettlementProfiles() throws IOException {
        var startup=AuthoredStartup.load(BundledWorldFixture.snapshot(temp.resolve("sample")));
        for (String race:List.of("human","orc")) {
            var units=startup.start(race).population();
            var hares=species(units,"HARE");
            var rats=species(units,"RAT");
            var wolves=species(units,"WOLF");
            var alphas=species(units,"ALPHA");
            assertEquals(15,hares.size());
            assertEquals(6,rats.size());
            assertEquals(5,wolves.size());
            assertEquals(2,alphas.size());
            assertTrue(hares.stream().allMatch(slot->slot.levels().equals(List.of(new Population.LevelWeight(1,70),
                    new Population.LevelWeight(2,30)))));
            assertTrue(rats.stream().allMatch(slot->slot.levels().equals(List.of(new Population.LevelWeight(1,1)))));
            assertTrue(wolves.stream().allMatch(slot->slot.levels().equals(List.of(new Population.LevelWeight(3,1),
                    new Population.LevelWeight(4,1)))));
            assertTrue(alphas.stream().allMatch(slot->slot.levels().equals(List.of(new Population.LevelWeight(5,1)))));
            verify(hares,Population.Aggression.PASSIVE,6,20,0,1,0,0);
            verify(rats,Population.Aggression.PASSIVE,4,15,0,1,0,0);
            verify(wolves,Population.Aggression.PROXIMITY,12,30,10,1.5,1,5);
            verify(alphas,Population.Aggression.PROXIMITY,12,30,10,1.5,2,5);
        }
        assertEquals(11_000,startup.combatLevels().basisPoints(5,3));
        assertEquals(9_000,startup.combatLevels().basisPoints(3,5));
    }

    /** Overrides change the placement limits without moving any homes or removing legacy authoring fields.
     * @throws IOException if packaged definitions or their revisions cannot be projected */
    @Test void appliesPlacementOverridesAndRetainsLegacyRelayData() throws IOException {
        var sample=BundledWorldFixture.snapshot(temp.resolve("source"));
        var before=AuthoredStartup.load(sample);
        var definitions=new ArrayList<>(sample.edition().definitions());
        var wolf=definition(definitions,"NPCs/Settlements/Wolf.json");
        replace(definitions,wolf,((ObjectNode)wolf.data().deepCopy()).put("relay",true));
        var village=definition(definitions,"Levels/Humans/StartingVillage.json");
        var updated=(ObjectNode)village.data().deepCopy();
        for (var area:updated.path("areas")) if (area.path("key").asText().equals("WolfGround"))
            ((ObjectNode)area).withObject("/overrides").put("helpers",3).put("callRadius",4.5);
        replace(definitions,village,updated);
        var profile=definition(definitions,"Balancing/Start.json");
        var rating=(ObjectNode)profile.data().deepCopy();
        rating.withObject("/npcCombat/maxPackHelpers").put("WOLF",3);
        replace(definitions,profile,rating);
        var edited=ContentPackage.compose(WorldProject.fromDefinitions(definitions),null,sample);
        assertTrue(definition(edited.edition().definitions(),wolf.path()).data().path("relay").asBoolean());

        var after=AuthoredStartup.load(edited);
        var wolves=species(after.start("human").population(),"WOLF");
        verify(wolves,Population.Aggression.PROXIMITY,12,30,10,1.5,3,4.5);
        assertEquals(species(before.start("human").population(),"WOLF").stream().map(Population.Slot::home).toList(),
                wolves.stream().map(Population.Slot::home).toList());
        verify(species(after.start("orc").population(),"WOLF"),Population.Aggression.PROXIMITY,12,30,10,1.5,1,5);
    }

    /** @throws IOException if the released sample cannot be exported or projected */
    @Test @Tag("JADV-193") void keepsUnprofiledLegacyCombatNeutral() throws IOException {
        var definitions=new ArrayList<>(BundledWorldFixture.snapshot(temp.resolve("legacy")).edition().definitions());
        var existing=definition(definitions,"Balancing/Start.json");
        var updated=(ObjectNode)existing.data().deepCopy();
        updated.remove("combat");
        replace(definitions,existing,updated);
        assertNull(AuthoredStartup.check(WorldProject.fromDefinitions(definitions)).combatLevels());
        var legacy=new Population.Kind(new UUID(0,7),"Wache","","civilian",false,.43,
                Population.Aggression.PASSIVE,0,0,0,1,true);
        assertEquals(Population.Behavior.ROAM_MELEE,legacy.behavior());
        assertEquals(0,legacy.helpers());
        assertEquals(0,legacy.callRadius());
    }

    /** @throws IOException if the released sample cannot be exported or projected */
    @Test @Tag("JADV-193") void usesTheLinkedEffectiveCombatProfile() throws IOException {
        var definitions=new ArrayList<>(BundledWorldFixture.snapshot(temp.resolve("linked")).edition().definitions());
        var profile=new UUID(0,16);
        var custom=Game.JSON.createObjectNode().put("format",1).put("id",profile.toString()).put("revision",1)
                .put("extends","balancing:Start");
        custom.putObject("combat").put("damageStep",.10);
        definitions.add(new Definition(WorldProject.Kind.BALANCING,profile,1,"Balancing/Alternate.json",custom));
        var world=definition(definitions,"World.json");
        replace(definitions,world,((ObjectNode)world.data().deepCopy()).put("balance","balancing:Alternate"));
        var active=AuthoredStartup.check(WorldProject.fromDefinitions(definitions)).combatLevels();
        assertEquals(12_000,active.basisPoints(5,3));
        assertEquals(13_000,active.basisPoints(8,1));
    }

    /** @throws IOException if the released sample cannot be exported or projected */
    @Test @Tag("JADV-188") void readsRecoveryFromTheLinkedInheritedProfile() throws IOException {
        var definitions=new ArrayList<>(BundledWorldFixture.snapshot(temp.resolve("recovery")).edition().definitions());
        var base=AuthoredStartup.check(WorldProject.fromDefinitions(definitions)).homeRecovery();
        assertEquals(20,base.blockedSteps());
        assertEquals(60,base.restSteps());
        assertEquals(25_000,base.healing(100_000,0,20));

        var profile=new UUID(0,17);
        var custom=Game.JSON.createObjectNode().put("format",1).put("id",profile.toString()).put("revision",1)
                .put("extends","balancing:Start");
        custom.putObject("returnHome").put("blockedSeconds",0.501);
        custom.putObject("spawn").put("restSeconds",0);
        definitions.add(new Definition(WorldProject.Kind.BALANCING,profile,1,"Balancing/Recovery.json",custom));
        var world=definition(definitions,"World.json");
        replace(definitions,world,((ObjectNode)world.data().deepCopy()).put("balance","balancing:Recovery"));
        var active=AuthoredStartup.check(WorldProject.fromDefinitions(definitions)).homeRecovery();
        assertEquals(11,active.blockedSteps());
        assertEquals(0,active.restSteps());
        assertEquals(25_000,active.healing(100_000,0,20));
        assertEquals(25,active.healing(101,0,20));
        assertEquals(25,active.healing(101,20,40));
        assertEquals(26,active.healing(101,60,80));
    }

    /** @throws IOException if the released sample cannot be exported */
    @Test void rejectsAnUnregisteredActionFamily() throws IOException {
        var definitions=new ArrayList<>(BundledWorldFixture.snapshot(temp.resolve("invalid")).edition().definitions());
        var wolf=definition(definitions,"NPCs/Settlements/Wolf.json");
        replace(definitions,wolf,((ObjectNode)wolf.data().deepCopy()).put("behavior","UNREGISTERED"));
        var invalid=assertThrows(IOException.class,()->AuthoredStartup.check(WorldProject.fromDefinitions(definitions)));
        assertTrue(invalid.getMessage().contains("unknown Java behavior UNREGISTERED"),invalid::getMessage);
    }

    /** @param slots published residents @param role stable animal role @return all slots for that role */
    private static List<Population.Slot> species(List<Population.Slot> slots,String role) {
        return slots.stream().filter(slot->slot.kind().role().equals(role)).toList();
    }

    /** @param slots test subjects @param aggression initial target policy @param roam normal radius
     * @param chase pursuit radius @param vision initial acquisition distance @param reach melee distance
     * @param helpers cap on direct requests @param call distance of a direct request */
    private static void verify(List<Population.Slot> slots,Population.Aggression aggression,double roam,double chase,
                               double vision,double reach,int helpers,double call) {
        assertFalse(slots.isEmpty());
        for (var slot:slots) {
            var kind=slot.kind();
            assertEquals(Population.Behavior.ROAM_MELEE,kind.behavior());
            assertEquals(aggression,kind.aggression());
            assertEquals(roam,kind.roam());
            assertEquals(chase,kind.chase());
            assertEquals(vision,kind.aggroRange());
            assertEquals(reach,kind.attackRange());
            assertEquals(helpers,kind.helpers());
            assertEquals(call,kind.callRadius());
        }
    }

    /** @param definitions package contents @param path expected authoring path @return checked definition */
    private static Definition definition(List<Definition> definitions,String path) {
        return definitions.stream().filter(definition->definition.path().equals(path)).findFirst().orElseThrow();
    }

    /** @param definitions package contents @param before original definition @param values modified fields */
    private static void replace(List<Definition> definitions,Definition before,ObjectNode values) {
        definitions.set(definitions.indexOf(before),new Definition(before.kind(),before.id(),before.revision(),before.path(),values));
    }
}
