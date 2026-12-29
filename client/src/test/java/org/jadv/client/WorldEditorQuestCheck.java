package org.jadv.client;

import de.jadventure.world.content.authoring.WorldDocuments;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;

/** Native desktop acceptance of the authored soup workflow and its two local dialogues. */
public final class WorldEditorQuestCheck extends EditorNativeDriver {
    private static final String QUEST="Quests/Kitchen/Soup.json";
    private static final String HUMAN="Dialogs/Humans/Cook.json";
    private static final String ORC="Dialogs/Orcs/Cook.json";
    private final Path project;

    private WorldEditorQuestCheck(Path evidence,Path project) {
        super(evidence,project);
        this.project=project;
    }

    /** @param args disposable output directory and checked starting world */
    public static void main(String[] args) throws Exception {
        requirePrivateProfile();
        if (args.length!=2) throw new IllegalArgumentException("output and bundled world source");
        var output=Files.createDirectories(Path.of(args[0]));
        var project=output.resolve("world");
        copyWorld(Path.of(args[1]),project);
        new WorldEditorQuestCheck(output,project).launch();
    }

    @Override void scenario() throws Exception {
        var quest=id(QUEST);
        var human=id(HUMAN);
        var orc=id(ORC);
        var before=Files.readAllBytes(project.resolve(QUEST));
        chooseQuest(quest);
        click("quest-transition:ACTIVE");
        click("quest-transition:READY");
        required("quest-collect:ears");
        require(control("quest-transition:DONE")==null,"incomplete collection permits delivery");
        click("quest-collect:ears");
        click("quest-transition:READY");
        click("quest-transition:DONE");
        required("quest-reset-run");
        capture("quest-completed");
        click("quest-reset-run");
        click("quest-transition:ACTIVE");
        click("quest-transition:ABANDONED");
        required("quest-reset-run");
        capture("quest-abandoned");

        click("quest-dialogues");
        click("quest-dialogue:"+human);
        update(human,"/texts/de/offer","Die Suppe in Erlenbrunn braucht jetzt frische Ohren.");
        click("quest-dialogue:"+orc);
        update(orc,"/texts/de/offer","Der Topf in Lehmspeer wartet auf deine Hasenohren.");
        capture("quest-dialogues");
        click("quest-goals");
        update(quest,"/objectives/0/source","npc:Settlements/Missing");
        click("quest-preview");
        required("quest-issues");
        require(control("quest-apply")==null,"an invalid quest can be applied");
        require(Arrays.equals(before,Files.readAllBytes(project.resolve(QUEST))),"preview saved the world");
        click("quest-goals");
        update(quest,"/objectives/0/source","npc:Settlements/Hare");

        click("quest-reward");
        update(quest,"/reward/copper","11");
        click("quest-preview");
        click("quest-apply");
        click("save");
        await("quest and both dialogues saved",()->json(project.resolve(QUEST)).path("reward").path("copper").asInt()==11
                && offer(HUMAN).contains("Erlenbrunn") && offer(ORC).contains("Lehmspeer"));
        rendered(()->null);
        var checked=WorldDocuments.open(project).quest(UUID.fromString(quest)).orElseThrow();
        require(checked.applicable() && checked.contacts().size()==2,"reopened quest has two valid receivers");
        require(checked.reward().xp()==75 && checked.reward().copper()==11,"saved reward projection");
        require(checked.objectives().size()==1 && checked.objectives().getFirst().key().equals("ears"),"saved collection target");
        System.out.println("QUEST_EDITOR_NATIVE accept collect deliver abandon two-dialogues invalid-source blocked reward atomic-reopen");
    }

    private void chooseQuest(String id) throws Exception {
        replace("filter",QUEST);
        click("node:"+id);
        click("quest-editor");
    }

    private void update(String owner,String pointer,String value) throws Exception {
        replace("quest-field:"+owner+pointer,value);
        click("quest-set:"+owner+pointer);
    }

    private String id(String file) throws Exception { return json(project.resolve(file)).path("id").asText(); }

    private String offer(String file) throws Exception { return json(project.resolve(file)).path("texts").path("de").path("offer").asText(); }
}
