package de.jadventure.world.content.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.WorldDocuments;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Editing the shipped authored definitions through the independent offline authoring workflow. */
@Tag("JADV-179") @Tag("JADV-180") @Tag("JADV-200")
final class WorldEditorDefinitionsFlowTest {
    private static final Path SHIPPED=Path.of("..","content","JAdventure");
    private static final String HARE="NPCs/Settlements/Hare.json";
    private static final String WOLF="NPCs/Settlements/Wolf.json";
    private static final String ALPHA="NPCs/Settlements/Alpha.json";
    private static final String SOUP="Quests/Kitchen/Soup.json";
    private static final String HUMAN="Levels/Humans/StartingVillage.json";
    private static final String ORC="Levels/Orcs/StartingVillage.json";

    /** A local override, inherited list and missing standard translation follow actual project validation. */
    @Test void overridesAndResetsAlphaWithOriginsListsAndTranslations(@TempDir Path temp) throws Exception {
        var folder=fixture(temp.resolve("editor"));
        var documents=WorldDocuments.open(folder);
        UUID alpha=id(documents,ALPHA),hare=id(documents,HARE);
        var inherited=field(documents,alpha,"/helpers");
        assertNull(inherited.authored());
        assertEquals(1,inherited.effective().intValue());
        assertTrue(inherited.origin().contains(WOLF),inherited::toString);
        assertTrue(documents.field(alpha,"/helpers",WorldProject.JSON.getNodeFactory().numberNode(2)));
        var local=field(documents,alpha,"/helpers");
        assertEquals(2,local.authored().intValue());
        assertEquals(2,local.effective().intValue());
        assertTrue(local.origin().contains(ALPHA),local::toString);
        assertTrue(documents.reset(alpha,"/helpers"));
        assertEquals(inherited,field(documents,alpha,"/helpers"));

        var terrain=WorldProject.JSON.createObjectNode().put("extends","terrain:Path");
        terrain.putObject("lists").putObject("allowedDecoration").putArray("append").add("LEAF");
        UUID variant=documents.add(WorldProject.Kind.TERRAIN,"Terrain/Drafts/PathVariant.json",terrain);
        assertEquals(List.of("PEBBLE","LEAF"),strings(field(documents,variant,"/allowedDecoration").effective()));
        var operation=WorldProject.JSON.createObjectNode();
        operation.putArray("remove").add("PEBBLE");
        operation.putArray("append").add("STONE");
        assertTrue(documents.field(variant,"/lists/allowedDecoration",operation));
        assertEquals(List.of("STONE"),strings(field(documents,variant,"/allowedDecoration").effective()));

        var name=field(documents,hare,"/name");
        assertTrue(name.localized());
        var incomplete=((ObjectNode)name.authored()).deepCopy();
        incomplete.remove("de");
        assertTrue(documents.field(hare,"/name",incomplete));
        var checked=documents.validate();
        assertFalse(checked.valid());
        assertTrue(problems(checked).stream().anyMatch(problem->problem.contains(HARE) && problem.contains("name")),
                checked::toString);
        assertTrue(documents.field(hare,"/name",name.authored()));
        assertTrue(documents.validate().valid(),documents.validate()::toString);
        documents.save();
        assertEquals(List.of("STONE"),strings(field(WorldDocuments.open(folder),variant,"/allowedDecoration").effective()));
    }

    /** Every direct hare use changes with the typed path and the same UUID remains in the next edition. */
    @Test void renamesReferencedHareAcrossBothVillagesAndSoup(@TempDir Path temp) throws Exception {
        var folder=fixture(temp.resolve("editor"));
        var documents=WorldDocuments.open(folder);
        UUID hare=id(documents,HARE);
        var uses=documents.uses(hare).stream().filter(WorldDocuments.Use::direct)
                .collect(Collectors.groupingBy(WorldDocuments.Use::path));
        assertEquals(Set.of(HUMAN,ORC,SOUP),uses.keySet());
        assertTrue(uses.get(HUMAN).stream().anyMatch(use->use.field().contains("areas")));
        assertTrue(uses.get(ORC).stream().anyMatch(use->use.field().contains("areas")));
        assertTrue(uses.get(SOUP).stream().anyMatch(use->use.field().contains("objectives")));
        assertThrows(IOException.class,()->documents.delete(hare));
        assertFalse(documents.dirty());
        byte[] untouched=Files.readAllBytes(folder.resolve(WOLF));

        String renamed="NPCs/Settlements/FieldHare.json";
        assertTrue(documents.rename(hare,renamed));
        documents.save();
        assertFalse(Files.exists(folder.resolve(HARE)));
        assertArrayEquals(untouched,Files.readAllBytes(folder.resolve(WOLF)));
        var restored=WorldDocuments.open(folder);
        assertEquals(hare,id(restored,renamed));
        assertTrue(restored.validate().valid(),restored.validate()::toString);
        for (String level:List.of(HUMAN,ORC)) assertTrue(json(folder.resolve(level)).path("areas").valueStream()
                .anyMatch(area->area.path("npc").asText().equals("npc:Settlements/FieldHare")),level);
        assertEquals("npc:Settlements/FieldHare",json(folder.resolve(SOUP)).path("objectives").get(0).path("source").asText());
        assertFalse(restored.undo(),"a freshly opened document has no previous process's history");
        System.out.println("DEFINITION_FLOW exact-use-paths=3 rename-stable-id referenced-delete-denied");
    }

    /** The gate reports the same source locations for schema, cycle and missing-reference errors as the CLI. */
    @Test void matchesCliDiagnosticsForSchemaAndGraphFailures(@TempDir Path temp) throws Exception {
        var folder=fixture(temp.resolve("editor"));
        var documents=WorldDocuments.open(folder);
        var wolfPath=folder.resolve(WOLF);
        var wolf=json(wolfPath);
        var invalid=wolf.deepCopy().put("helpers","kein Zahlenwert");
        assertTrue(documents.edit(id(documents,WOLF),invalid));
        var invalidSchema=documents.validate().structural();
        assertFalse(invalidSchema.isEmpty());
        write(wolfPath,invalid);
        assertEquals(invalidSchema,cliErrors(folder));
        assertTrue(invalidSchema.stream().anyMatch(issue->issue.contains(WOLF) && issue.contains("helpers")));
        write(wolfPath,wolf);
        documents.reload();

        assertTrue(documents.field(id(documents,WOLF),"/extends",WorldProject.JSON.getNodeFactory().textNode("npc:Settlements/Alpha")));
        var missing=json(folder.resolve(SOUP));
        ((ObjectNode)missing.path("objectives").get(0)).put("source","npc:Settlements/NichtVorhanden");
        assertTrue(documents.edit(id(documents,SOUP),missing));
        var invalidReferences=documents.validate().references();
        assertTrue(invalidReferences.stream().anyMatch(issue->issue.contains("cycle") && issue.contains(ALPHA) && issue.contains(WOLF)),
                invalidReferences::toString);
        assertTrue(invalidReferences.stream().anyMatch(issue->issue.contains(SOUP) && issue.contains("objectives[0]")),
                invalidReferences::toString);
        documents.save();
        assertEquals(invalidReferences,cliErrors(folder));
        System.out.println("DEFINITION_FLOW cli-diagnostics=identical schema cycle missing-reference");
    }

    /** Selected import previews the parent and dependencies before opening any new definition. */
    @Test void importsAlphaWithOnlyItsCheckedDependencies(@TempDir Path temp) throws Exception {
        var from=fixture(temp.resolve("from"));
        var source=WorldDocuments.open(from);
        UUID alpha=id(source,ALPHA),wolf=id(source,WOLF);
        var archive=temp.resolve("single-export");
        ContentPackage.export(from,archive,null,Set.of(alpha),Map.of());
        var destination=WorldDocuments.create(temp.resolve("destination"),"Einzelimport Probe","de");
        var original=destination.definitions();
        var preview=destination.previewImport(archive,alpha,Map.of());
        assertEquals(alpha,preview.selected());
        assertTrue(preview.applicable(),preview::toString);
        var paths=preview.entries().stream().map(WorldDocuments.ImportEntry::path).collect(Collectors.toSet());
        assertTrue(paths.containsAll(List.of(ALPHA,WOLF)),paths::toString);
        assertFalse(paths.contains(HARE));
        assertFalse(paths.contains(HUMAN));
        assertEquals(original,destination.definitions(),"preview changed draft");
        assertTrue(destination.applyImport(preview));
        destination.save();
        var reopened=WorldDocuments.open(destination.root());
        assertEquals(alpha,id(reopened,ALPHA));
        assertEquals(wolf,id(reopened,WOLF));
        assertEquals(1,field(reopened,alpha,"/helpers").effective().intValue());
        assertFalse(Files.exists(reopened.root().resolve(HARE)));
        System.out.println("DEFINITION_FLOW single-import-dependencies="+paths.size());
    }

    private static List<String> problems(WorldDocuments.Validation validation) {
        return java.util.stream.Stream.concat(validation.structural().stream(),validation.references().stream()).toList();
    }

    private static List<String> cliErrors(Path project) throws IOException {
        try (var err=new ByteArrayOutputStream(); var empty=new ByteArrayOutputStream();
             var console=new PrintStream(err,true,StandardCharsets.UTF_8); var out=new PrintStream(empty,true,StandardCharsets.UTF_8)) {
            assertEquals(1,ContentCommand.run(new String[]{"check",project.toString()},out,console));
            assertEquals(0,empty.size());
            return err.toString(StandardCharsets.UTF_8).lines().toList();
        }
    }

    private static WorldDocuments.Field field(WorldDocuments documents,UUID id,String pointer) {
        return documents.fields(id).stream().filter(field->field.pointer().equals(pointer)).findFirst().orElseThrow();
    }

    private static UUID id(WorldDocuments documents,String path) {
        return documents.definitions().stream().filter(file->file.path().equals(path)).findFirst().orElseThrow().id();
    }

    private static List<String> strings(JsonNode list) { return list.valueStream().map(JsonNode::asText).toList(); }

    private static ObjectNode json(Path path) throws IOException { return (ObjectNode)WorldProject.JSON.readTree(path.toFile()); }

    private static void write(Path path,JsonNode data) throws IOException { Files.writeString(path,WorldProject.JSON.writeValueAsString(data)); }

    /** Work exclusively on a disposable disk copy. This variant explicitly models the required published inheritance case. */
    private static Path fixture(Path destination) throws IOException {
        try (var files=Files.walk(SHIPPED)) {
            for (var source:files.filter(Files::isRegularFile).toList()) {
                var target=destination.resolve(SHIPPED.relativize(source));
                Files.createDirectories(target.getParent());
                Files.copy(source,target);
            }
        }
        var alphaPath=destination.resolve(ALPHA);
        var alpha=json(alphaPath).put("extends","npc:Settlements/Wolf");
        alpha.remove("helpers");
        write(alphaPath,alpha);
        return destination;
    }
}
