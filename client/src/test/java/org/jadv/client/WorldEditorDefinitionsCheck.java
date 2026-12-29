package org.jadv.client;

import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.WorldDocuments;
import de.jadventure.world.content.exchange.ContentPackage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Native authoring workflow for the shipped wolf family and all three direct hare users. */
public final class WorldEditorDefinitionsCheck extends EditorNativeDriver {
    private static final String ALPHA="NPCs/Settlements/Alpha.json";
    private static final String WOLF="NPCs/Settlements/Wolf.json";
    private static final String HARE="NPCs/Settlements/Hare.json";
    private static final String PATH="Terrain/Path.json";
    private static final String SOUP="Quests/Kitchen/Soup.json";
    private static final String HUMAN="Levels/Humans/StartingVillage.json";
    private static final String ORC="Levels/Orcs/StartingVillage.json";
    private final Path project;
    private final Path exported;
    private final Path destination;

    private WorldEditorDefinitionsCheck(Path evidence,Path project,Path exported,Path destination) {
        super(evidence,project);
        this.project=project;
        this.exported=exported;
        this.destination=destination;
    }

    /** @param args disposable evidence directory and checked bundled world source */
    public static void main(String[] args) throws Exception {
        requirePrivateProfile();
        if (args.length!=2) throw new IllegalArgumentException("output and bundled world source");
        Path evidence=Files.createDirectories(Path.of(args[0]));
        Path folder=evidence.resolve("world"), exported=evidence.resolve("selected-export"),
                destination=evidence.resolve("destination");
        copyWorld(Path.of(args[1]),folder);
        var alphaPath=folder.resolve(ALPHA);
        var alpha=json(alphaPath).put("extends","npc:Settlements/Wolf");
        alpha.remove("helpers");
        write(alphaPath,alpha);
        ContentPackage.export(folder,exported,null,Set.of(UUID.fromString(alpha.path("id").asText())),Map.of());
        WorldDocuments.create(destination,"Einzelimport Probe","de");
        new WorldEditorDefinitionsCheck(evidence,folder,exported,destination).launch();
    }

    @Override void scenario() throws Exception {
        overrides();
        references();
        importOne();
        System.out.println("DEFINITIONS_NATIVE inherited override reset list three-uses rename refused-delete single-import");
    }

    private void overrides() throws Exception {
        choose(ALPHA);
        form("helpers");
        capture("alpha-inherited-origin");
        replace("field:/helpers","2");
        click("field-apply:/helpers");
        click("save");
        await("local helpers saved",()->json(project.resolve(ALPHA)).path("helpers").asInt()==2);
        click("field-reset:/helpers");
        click("save");
        await("reset deleted the local field",()->!json(project.resolve(ALPHA)).has("helpers"));
        var alpha=UUID.fromString(id(project,ALPHA));
        var effective=ContentGraph.check(WorldProject.read(project)).effective(alpha);
        require(effective.values().path("helpers").asInt()==1 && effective.origins().get("helpers").contains(WOLF),
                "the reloaded field came from the wolf definition");

        choose(PATH);
        form("allowedDecoration");
        replace("field:/allowedDecoration","[\"PEBBLE\",\"LEAF\"]");
        click("field-apply:/allowedDecoration");
        click("save");
        await("authored list saved",()->json(project.resolve(PATH)).path("allowedDecoration").valueStream()
                .map(com.fasterxml.jackson.databind.JsonNode::asText).toList().equals(List.of("PEBBLE","LEAF")));
    }

    private void references() throws Exception {
        for (String usedBy:List.of(HUMAN,ORC,SOUP)) {
            choose(HARE);
            form(usedBy);
            String owner=id(project,usedBy);
            click("use:"+owner);
            required("tab:"+owner);
        }
        choose(HARE);
        form("");
        click("definition-delete");
        click("definition-confirm");
        await("referenced document remains in the workspace",()->control("definition-rename")!=null);
        click("save");
        require(Files.isRegularFile(project.resolve(HARE)),"referenced hare was deleted");

        String oldIdentity=id(project,HARE);
        String renamed="NPCs/Settlements/FieldHare.json";
        click("definition-rename");
        replace("definition-path",renamed);
        click("definition-confirm");
        click("save");
        await("renamed hare saved",()->Files.isRegularFile(project.resolve(renamed)) && !Files.exists(project.resolve(HARE)));
        require(id(project,renamed).equals(oldIdentity),"renaming changed the definition UUID");
        for (String level:List.of(HUMAN,ORC)) require(json(project.resolve(level)).path("areas").valueStream()
                .anyMatch(area->area.path("npc").asText().equals("npc:Settlements/FieldHare")),level);
        require(json(project.resolve(SOUP)).path("objectives").get(0).path("source").asText().equals("npc:Settlements/FieldHare"),
                "renamed quest reference");
    }

    private void importOne() throws Exception {
        click("projects");
        click("start-open");
        replace("source",destination.resolve("World.json").toString());
        click("start-apply");
        String world=id(destination,"World.json");
        required("node:"+world);
        form("");
        click("definition-import");
        String alpha=id(project,ALPHA),wolf=id(project,WOLF);
        replace("import-source",exported.toString());
        replace("import-selection",alpha);
        click("import-preview");
        required("import-entry:"+alpha);
        required("import-entry:"+wolf);
        require(!Files.exists(destination.resolve(ALPHA)),"preview committed a definition");
        capture("single-import-dependencies");
        click("import-apply");
        click("save");
        await("imported alpha and inherited wolf saved",()->Files.isRegularFile(destination.resolve(ALPHA))
                && Files.isRegularFile(destination.resolve(WOLF)));
        require(!Files.exists(destination.resolve(HUMAN)) && !Files.exists(destination.resolve("NPCs/Settlements/FieldHare.json")),
                "selected import carried unrelated definitions");
    }

    private void choose(String path) throws Exception {
        replace("filter",path);
        click("node:"+id(project,path));
    }

    private void form(String filter) throws Exception {
        if (control("definition-filter")==null) {
            if (control("definition-fields")!=null) click("definition-fields");
            else click("definition-form");
        }
        replace("definition-filter",filter);
    }

    private static String id(Path root,String path) throws Exception { return json(root.resolve(path)).path("id").asText(); }
}
