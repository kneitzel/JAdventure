package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.WorldDocuments;
import de.jadventure.world.encounter.EncounterPlan;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.BundledWorldFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Encounter definitions are bound to checked local slots before release or level activation. */
@Tag("JADV-190") @Tag("JADV-204")
final class AuthoredEncountersTest {
    private static final String VILLAGE="Levels/Humans/StartingVillage.json";
    private static final String PRIVATE="Levels/Humans/PrivateHunt.json";
    private static final String ENCOUNTERS="Encounters/";
    private static final UUID PUBLIC_ID=UUID.fromString("0ae55775-95a5-5730-93e8-abb1c10b09ef");
    private static final UUID PRIVATE_ID=UUID.fromString("aa462000-0000-4000-8000-000000000001");
    private static final UUID AREA_ID=UUID.fromString("aa462000-0000-4000-8000-000000000002");
    private static final UUID INSTANCE_ID=UUID.fromString("aa462000-0000-4000-8000-000000000003");
    private static final UUID EXAMPLE_ID=UUID.fromString("aa462000-0000-4000-8000-000000000004");

    @TempDir Path temp;
    private List<WorldProject.Definition> baseline;

    @BeforeEach
    void checkedSample() throws IOException {
        baseline=BundledWorldFixture.snapshot(temp.resolve("world")).edition().definitions();
    }

    @Test
    void bindsLocalSlotsAndRetainsClosedAreaSeparatelyFromPrivateAccess() throws Exception {
        var area=areaPlan("Area",AREA_ID,config->{});
        var privatePlan=encounter("Inside",INSTANCE_ID,config->{
            config.put("lock","INSTANCE_WHILE_ACTIVE");
            anchor(config,"AlphaGround",0);
        });
        var edited=withPublic(area,fields->fields.withArray("encounters").add("encounter:Area"));
        edited.add(privatePlan);
        edited.add(privateLevel(fields->fields.withArray("encounters").add("encounter:Inside")));
        var startup=AuthoredStartup.check(WorldProject.fromDefinitions(edited));
        var publicLevel=startup.level(key(PUBLIC_ID));
        var privateLevel=startup.privateLevel(key(PRIVATE_ID));
        assertNull(startup.level(key(PRIVATE_ID)));
        assertNull(startup.privateLevel(key(PUBLIC_ID)));
        assertEquals(publicLevel.encounters(),startup.start("human","warrior").encounters());
        assertTrue(startup.huntingLevels().stream().noneMatch(level->level.key().equals(key(PRIVATE_ID))));

        var plan=publicLevel.encounters().getFirst();
        assertEquals(AREA_ID,plan.id());
        assertEquals(EncounterPlan.Scope.AREA_WHILE_ACTIVE,plan.scope());
        assertEquals(EncounterPlan.Reset.RECREATE,plan.reset());
        assertEquals(EncounterPlan.Draws.NEVER,plan.draws());
        assertEquals(EncounterPlan.SummonReward.NONE,plan.summonReward());
        assertEquals(2,plan.rescueSteps());
        assertEquals(0,plan.preparationSteps());
        assertEquals(new EncounterPlan.Slot("AlphaGround",1),plan.anchor());
        assertEquals(List.of(new EncounterPlan.Slot("AlphaGround",0)),plan.participants());
        assertTrue(plan.area().contains(new Point(94,103)));
        assertFalse(plan.area().contains(new Point(93,110.5)));
        assertTrue(plan.area().crosses(new Point(91,110.5),new Point(93.5,110.5),.5));
        assertFalse(plan.area().crosses(new Point(91,110.5),new Point(93.5,110.5),.49));

        var indoor=privateLevel.encounters().getFirst();
        assertEquals(INSTANCE_ID,indoor.id());
        assertEquals(EncounterPlan.Scope.INSTANCE_WHILE_ACTIVE,indoor.scope());
        assertNull(indoor.area());
        assertEquals(EncounterPlan.Reset.RETURN_HOME,indoor.reset());
        assertEquals(EncounterPlan.Draws.WITHIN_RUN,indoor.draws());
        assertEquals(300,indoor.rescueSteps());
        assertEquals(200,indoor.preparationSteps());
        assertTrue(privateLevel.population().stream().anyMatch(slot->slot.placement().equals("AlphaGround") && slot.slot()==0));
    }

    @Test
    void checksBadSlotsScopesAndDurationsAtTheReferringLevel() throws Exception {
        rejects(config->config.remove("anchor"),"anchor:");
        rejects(config->anchor(config,"AlphaGround",9),"Unbekannter Platz");
        rejects(config->anchor(config,"Cook",0),"Geschützter NPC");
        rejects(config->config.remove("area"),"Bereichssperre benötigt");
        rejects(config->config.putObject("area").putArray("rect").add(2).add(2).add(7).add(7),"außerhalb der Begegnungsfläche");
        rejects(config->config.put("lock","INSTANCE_WHILE_ACTIVE"),"privates Gebiet");
        rejects(config->config.put("rescueSeconds",200_000_000),"Schrittzählung");
        rejects(config->config.put("summonReward","BUDGETED"),"BUDGETED benötigt");
        rejects(config->config.put("behavior","unregistered"),"Unbekanntes Begegnungsverhalten");
        rejects(config->config.putArray("participantSlots").addObject().put("placement","AlphaGround").put("slot",1),
                "doppelt belegt");
        rejects(config->config.putArray("participants").add("npc:Settlements/Alpha"),"exakten Slot");
    }

    @Test
    void acceptsAnUnambiguousLegacyHelperAndKeepsExamplesInactive() throws Exception {
        var active=encounter("Area",AREA_ID,config->{
            anchor(config,"WolfGround",0);
            config.putArray("participants").add("npc:Settlements/Alpha");
        });
        var edits=withPublic(active,fields->{
            fields.withArray("encounters").add("encounter:Area").add("encounter:Example");
            for (var area:fields.withArray("areas")) {
                if ("AlphaGround".equals(area.path("key").asText())) ((ObjectNode)area).put("count",1);
            }
        });
        edits.add(encounter("Example",EXAMPLE_ID,config->config.put("exampleOnly",true).put("lock","AREA_WHILE_ACTIVE")));
        var startup=AuthoredStartup.check(WorldProject.fromDefinitions(edits));
        var plans=startup.level(key(PUBLIC_ID)).encounters();
        assertEquals(1,plans.size());
        assertEquals(List.of(new EncounterPlan.Slot("AlphaGround",0)),plans.getFirst().participants());
    }

    @Test
    void refusesToShareAnEncounterSlotOrExposeAPrivateBirth() throws Exception {
        var area=areaPlan("Area",AREA_ID,config->{});
        var edits=withPublic(area,fields->fields.putArray("encounters").add("encounter:Area").add("encounter:Second"));
        edits.add(encounter("Second",INSTANCE_ID,fields->anchor(fields,"AlphaGround",0)));
        var source=WorldProject.fromDefinitions(edits);
        assertTrue(ContentGraph.check(source).problems().stream().anyMatch(problem->problem.contains("bereits einer Begegnung")));
        var duplicate=assertThrows(IOException.class,()->AuthoredStartup.check(source));
        assertTrue(duplicate.getMessage().contains("bereits einer Begegnung"),duplicate.getMessage());

        var birth=new ArrayList<>(baseline);
        birth.add(privateLevel(fields->{}));
        change(birth,"Races/Human.json",fields->fields.withObject("/start").put("default","level:Humans/PrivateHunt#Arrival"));
        var publicOnly=assertThrows(IOException.class,()->AuthoredStartup.check(WorldProject.fromDefinitions(birth)));
        assertTrue(publicOnly.getMessage().contains("Öffentlicher Level mit Startpunkt erforderlich"),publicOnly.getMessage());
    }

    @Test
    void derivesAnInternalPrivateEntryFromTheFirstCheckedIncomingPassage() throws Exception {
        var edited=new ArrayList<>(baseline);
        edited.add(privateLevel(fields->{
            var points=fields.withObject("/points");
            points.remove("Arrival");
            points.putObject("FromHuman").put("facing",77.5).putArray("position").add(24.5).add(60.5);
            points.putArray("FromLater").add(23.5).add(59.5);
        }));
        change(edited,VILLAGE,fields->{
            var exits=fields.withArray("exits");
            exits.addObject().put("trigger","OWN_ENTRY").put("to","level:Humans/PrivateHunt#FromHuman")
                    .putArray("rect").add(42).add(61).add(44).add(63);
            exits.addObject().put("trigger","OWN_ENTRY").put("to","level:Humans/PrivateHunt#FromLater")
                    .putArray("rect").add(45).add(61).add(47).add(63);
        });
        var startup=AuthoredStartup.check(WorldProject.fromDefinitions(edited));
        var passage=startup.level(key(PUBLIC_ID)).passage(new Point(41,62),new Point(43,62));
        assertEquals(key(PRIVATE_ID),passage.target());
        assertEquals(new Point(24.5,60.5),startup.privateLevel(key(PRIVATE_ID)).start());
        assertEquals(77.5,startup.privateLevel(key(PRIVATE_ID)).facing());
        assertNull(startup.level(key(PRIVATE_ID)));
        assertEquals(key(PUBLIC_ID),startup.start("human","warrior").key());

        change(edited,PRIVATE,fields->fields.withObject("/points").putObject("Arrival").put("facing",90)
                .putArray("position").add(25.5).add(60.5));
        var explicit=AuthoredStartup.check(WorldProject.fromDefinitions(edited)).privateLevel(key(PRIVATE_ID));
        assertEquals(new Point(25.5,60.5),explicit.start());
        assertEquals(90,explicit.facing());
    }

    @Test
    @Tag("JADV-197")
    void projectsFiveAttemptBodiesWithoutSeparateRewardsOrOrdinarySlots() throws Exception {
        var source=summonProject(config->{
            config.put("summonReward","BUDGETED");
            addSummon(config,"childA","first",96.5,114.5);
            addSummon(config,"first",null,99.5,116.5).put("delaySeconds",.051)
                    .putArray("obstacles").addObject().put("radius",.5).putArray("position").add(95).add(117);
            addSummon(config,"second",null,102.5,116.5)
                    .putArray("pulses").addObject().put("radius",1).put("periodSeconds",1.01).put("count",3)
                    .putArray("position").add(101).add(111);
            addSummon(config,"childB","first",105.5,116.5);
            addSummon(config,"childC","second",107,110.5);
        });
        var graph=ContentGraph.check(source);
        assertTrue(graph.problems().isEmpty(),graph.problems().toString());
        var rat=source.resolve(WorldProject.Kind.NPCS,"npc:Settlements/Rat").definition();
        assertTrue(graph.uses(rat.id()).contains(ENCOUNTERS+"Area.json summons[0].npc"));
        assertTrue(graph.directDependencies(AREA_ID).contains(rat.id()));
        var level=AuthoredStartup.check(source).level(key(PUBLIC_ID));
        var plan=level.encounters().getFirst();
        assertEquals(EncounterPlan.SummonReward.BUDGETED,plan.summonReward());
        assertEquals(List.of("childA","first","second","childB","childC"),
                plan.summons().stream().map(EncounterPlan.Summon::key).toList());
        assertEquals("first",plan.summons().getFirst().parent());
        var first=plan.summons().get(1);
        assertNull(first.parent());
        assertEquals(2,first.delaySteps());
        assertEquals("rock",first.obstacles().getFirst().kind());
        var pulse=plan.summons().get(2).pulses().getFirst();
        assertEquals(new Point(101,111),pulse.point());
        assertEquals(21,pulse.periodSteps());
        assertEquals(3,pulse.count());
        for (var summon:plan.summons()) {
            assertEquals(rat.id(),summon.placement().kind().blueprint());
            assertNull(summon.placement().kind().reward());
            assertEquals(1,summon.placement().levels().getFirst().level());
            assertEquals(0,summon.placement().respawnMillis());
            assertTrue(level.population().stream().noneMatch(body->body.placement().equals(summon.placement().placement())));
        }
    }

    @Test
    void rejectsUnboundOrCyclicSummonsAndInfeasibleGeometry() throws Exception {
        rejectsSummons(config->addSummon(config,"helper","missing",96.5,114.5),"Unbekannte Elternbeschwörung");
        rejectsSummons(config->{
            addSummon(config,"first","next",96.5,114.5);
            addSummon(config,"next","first",99.5,116.5);
        },"Zyklische Beschwörung");
        rejectsSummons(config->{
            addSummon(config,"same",null,96.5,114.5);
            addSummon(config,"same",null,99.5,116.5);
        },"Beschwörungsschlüssel doppelt");
        rejectsSummons(config->addSummon(config,"helper",null,96.5,114.5).put("npc","npc:Settlements/Cook"),
                "konkrete, ungeschützte NPC-Vorlage");
        rejectsSummons(config->addSummon(config,"helper",null,19.5,61.5),"Beschwörungsfläche außerhalb");
        rejectsSummons(config->{
            addSummon(config,"first",null,96.5,114.5);
            addSummon(config,"next",null,96.5,114.5);
        },"Fester Beschwörungsplatz ist blockiert oder belegt");
        rejectsSummons(config->{
            for (int i=0;i<9;i++) {
                var obstacles=addSummon(config,"helper"+i,null,96.5,114.5).putArray("obstacles");
                for (int j=0;j<4;j++) obstacles.addObject().put("radius",1).putArray("position").add(95).add(117);
            }
        },"höchstens 32 Hindernisse");
    }

    @Test
    void refusesToReleaseAPulseWhoseCentreWouldFailRuntimeAdmission() throws Exception {
        var source=withPublic(areaPlan("Area",AREA_ID,config->
                addSummon(config,"helper",null,96.5,114.5).putArray("pulses").addObject()
                        .put("radius",1).put("periodSeconds",1).put("count",1)
                        .putArray("position").add(101.5).add(111.5)),
                fields->fields.putArray("encounters").add("encounter:Area"));
        change(source,"Chunks/Humans/StartingVillage/3-3.json",fields->fields.putArray("objects").addObject()
                .put("key","TestBoulder").put("model","model:Scenery/Boulder").put("collides",true)
                .putArray("position").add(101.5).add(111.5));
        var project=WorldProject.fromDefinitions(source);
        var failure=assertThrows(IOException.class,()->AuthoredStartup.check(project));
        assertTrue(failure.getMessage().contains("Pulszentrum liegt im blockierten Gelände"),failure.getMessage());
    }

    @Test
    void editorUsesTheSameSummonFieldsAndDiagnosesTheExactParent() throws Exception {
        var documents=WorldDocuments.fromPackage(temp.resolve("world"),temp.resolve("draft"),Map.of());
        var fields=Game.JSON.createObjectNode();
        addSummon(fields,"helper",null,96.5,114.5);
        var id=documents.add(WorldProject.Kind.ENCOUNTERS,"Encounters/Editor.json",fields);
        assertTrue(documents.fields(id).stream().anyMatch(field->field.pointer().equals("/summons/0/npc")));
        assertTrue(documents.field(id,"/summons/0/parent",Game.JSON.getNodeFactory().textNode("helper")));
        assertTrue(documents.validate().references().stream().anyMatch(problem->problem.contains("summons[0].parent")
                && problem.contains("Zyklische Beschwörung")));
    }

    private WorldProject summonProject(Consumer<ObjectNode> change) throws IOException {
        return WorldProject.fromDefinitions(withPublic(areaPlan("Area",AREA_ID,change),
                fields->fields.putArray("encounters").add("encounter:Area")));
    }

    private void rejectsSummons(Consumer<ObjectNode> change,String expected) throws IOException {
        var project=summonProject(change);
        var failure=assertThrows(IOException.class,()->AuthoredStartup.check(project));
        assertTrue(failure.getMessage().contains(ENCOUNTERS+"Area.json"),failure.getMessage());
        assertTrue(failure.getMessage().contains(expected),failure.getMessage());
    }

    private static ObjectNode addSummon(ObjectNode fields,String key,String parent,double x,double y) {
        var summon=fields.withArray("summons").addObject().put("key",key).put("npc","npc:Settlements/Rat").put("level",1);
        if (parent!=null) summon.put("parent",parent);
        summon.putArray("position").add(x).add(y);
        return summon;
    }

    private void rejects(Consumer<ObjectNode> change,String expected) {
        var edits=withPublic(areaPlan("Area",AREA_ID,change),fields->fields.putArray("encounters").add("encounter:Area"));
        var failure=assertThrows(IOException.class,()->AuthoredStartup.check(WorldProject.fromDefinitions(edits)));
        assertTrue(failure.getMessage().contains(VILLAGE+" encounters[0]"),failure.getMessage());
        assertTrue(failure.getMessage().contains(expected),failure.getMessage());
    }

    private List<WorldProject.Definition> withPublic(WorldProject.Definition encounter,Consumer<ObjectNode> edits) {
        var definitions=new ArrayList<>(baseline);
        definitions.add(encounter);
        change(definitions,VILLAGE,edits);
        return definitions;
    }

    private WorldProject.Definition privateLevel(Consumer<ObjectNode> edits) {
        var original=baseline.stream().filter(definition->definition.path().equals(VILLAGE)).findFirst().orElseThrow();
        var fields=original.data();
        fields.put("id",PRIVATE_ID.toString()).put("revision",1).put("visibility","PRIVATE");
        fields.remove(List.of("exit","exits"));
        edits.accept(fields);
        return new WorldProject.Definition(WorldProject.Kind.LEVELS,PRIVATE_ID,1,PRIVATE,fields);
    }

    private static void change(List<WorldProject.Definition> definitions,String path,Consumer<ObjectNode> edits) {
        for (int i=0;i<definitions.size();i++) {
            var definition=definitions.get(i);
            if (!definition.path().equals(path)) continue;
            var fields=definition.data();
            edits.accept(fields);
            definitions.set(i,new WorldProject.Definition(definition.kind(),definition.id(),definition.revision(),path,fields));
            return;
        }
        throw new AssertionError(path);
    }

    private static WorldProject.Definition areaPlan(String name,UUID id,Consumer<ObjectNode> edit) {
        return encounter(name,id,fields->{
            fields.put("lock","AREA_WHILE_ACTIVE").put("reset","RECREATE").put("preserveRolls","NEVER")
                    .put("rescueSeconds",.051).put("preparationSeconds",0);
            fields.putObject("area").putArray("rect").add(94).add(103).add(108).add(119);
            anchor(fields,"AlphaGround",1);
            fields.putArray("participantSlots").addObject().put("placement","AlphaGround").put("slot",0);
            edit.accept(fields);
        });
    }

    private static WorldProject.Definition encounter(String name,UUID id,Consumer<ObjectNode> edit) {
        var fields=Game.JSON.createObjectNode().put("format",1).put("id",id.toString()).put("revision",1);
        edit.accept(fields);
        return new WorldProject.Definition(WorldProject.Kind.ENCOUNTERS,id,1,ENCOUNTERS+name+".json",fields);
    }

    private static void anchor(ObjectNode fields,String placement,int slot) {
        fields.putObject("anchor").put("placement",placement).put("slot",slot);
    }

    private static String key(UUID level) { return "authored-"+level; }
}
