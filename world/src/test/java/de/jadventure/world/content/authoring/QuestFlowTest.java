package de.jadventure.world.content.authoring;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static de.jadventure.world.content.WorldProject.Kind;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises checked quest-graph changes against the two published settlement dialogues. */
@Tag("JADV-178")
@Tag("JADV-191")
@Tag("JADV-200")
final class QuestFlowTest {
    /** Published starter quest and stable UUID used by both local dialogues. */
    private static final UUID SOUP=UUID.fromString("a1180000-0000-4000-8000-000000000032");

    /** Each case uses disposable package and authoring trees. */
    @TempDir Path temp;

    /** Make the JUnit constructor available. */
    QuestFlowTest() {}

    /** One explicit confirmation edits the connected quest and both dialogues and can be undone or reopened.
     * @throws Exception on source, comparison or storage failure */
    @Test
    void previewsBothContactsAndConfirmsOneUndoableDefinitionBatch() throws Exception {
        var documents=copy();
        var original=documents.quest(SOUP).orElseThrow();
        assertTrue(original.applicable(),original.problems()::toString);
        assertEquals(List.of("Dialogs/Humans/Cook.json","Dialogs/Orcs/Cook.json"),original.contacts().stream()
                .map(QuestFlow.Contact::dialoguePath).toList());
        assertTrue(original.transitions().stream().anyMatch(edge->edge.from()==QuestFlow.Step.READY
                && edge.to()==QuestFlow.Step.ABANDONED));
        assertTrue(original.transitions().stream().anyMatch(edge->edge.from()==QuestFlow.Step.READY
                && edge.to()==QuestFlow.Step.DONE));
        assertEquals(new QuestFlow.Reward(75,10,List.of()),original.reward());
        assertEquals("npc:Settlements/Hare",original.objectives().getFirst().source());

        var human=original.contacts().getFirst().dialogue();
        var orc=original.contacts().getLast().dialogue();
        var quest=source(documents,SOUP);
        quest.withObject("/reward").put("copper",12);
        var first=source(documents,human);
        first.withObject("/texts/de").put("offer","Neue Worte am Herd");
        var second=source(documents,orc);
        second.withObject("/texts/en").put("done","A test meal at the fire");
        var preview=documents.previewQuest(SOUP,Map.of(SOUP,quest,human,first,orc,second));
        assertTrue(preview.applicable(),preview.problems()::toString);
        assertEquals(12,preview.reward().copper());
        assertEquals(10,documents.quest(SOUP).orElseThrow().reward().copper());
        assertFalse(documents.dirty());
        assertTrue(documents.applyQuest(preview));
        assertTrue(documents.undo());
        assertFalse(documents.dirty());
        assertTrue(documents.redo());
        assertThrows(IOException.class,()->documents.applyQuest(preview));
        documents.save();

        var reloaded=WorldDocuments.open(documents.root()).quest(SOUP).orElseThrow();
        assertTrue(reloaded.applicable(),reloaded.problems()::toString);
        assertEquals(12,reloaded.reward().copper());
        assertEquals("Neue Worte am Herd",reloaded.contacts().getFirst().texts().get("de").get("offer"));
        assertEquals("A test meal at the fire",reloaded.contacts().getLast().texts().get("en").get("done"));
        assertEquals(original.contacts().stream().map(QuestFlow.Contact::dialogue).toList(),
                reloaded.contacts().stream().map(QuestFlow.Contact::dialogue).toList());
    }

    /** Unreachable placements, wrong source kinds, missing recipients and untranslated lines block checked adoption.
     * @throws Exception on source, comparison or storage failure */
    @Test
    void rejectsUnreachableSourceAndInvalidConnectedFieldsWithoutReplacingDraft() throws Exception {
        var documents=copy();
        var original=documents.quest(SOUP).orElseThrow();
        documents.add(Kind.NPCS,"NPCs/Settlements/Unplaced.json",json("""
                {"extends":"npc:Settlements/Hare","name":{"de":"Unplatzierter Hase"}}
                """));
        documents.save();
        var quest=source(documents,SOUP);
        ((ObjectNode)quest.at("/objectives/0")).put("source","npc:Settlements/Unplaced");
        var unreachable=documents.previewQuest(SOUP,Map.of(SOUP,quest));
        assertProblem(unreachable,SOUP,"/objectives/0/source","keine spielbare Platzierung");
        assertThrows(IOException.class,()->documents.applyQuest(unreachable));

        ((ObjectNode)quest.at("/objectives/0")).put("source","npc:Settlements/Cook");
        var protectedSource=documents.previewQuest(SOUP,Map.of(SOUP,quest));
        assertProblem(protectedSource,SOUP,"/objectives/0/source","angreifbarer");
        ((ObjectNode)quest.at("/objectives/0")).put("source","item:Quest/Ear");
        var wrongKind=documents.previewQuest(SOUP,Map.of(SOUP,quest));
        assertProblem(wrongKind,SOUP,"/objectives/0/source","Wert entspricht nicht");
        assertThrows(IOException.class,()->documents.applyQuest(wrongKind));

        quest=source(documents,SOUP);
        quest.putArray("offerAndReturn").add("level:Humans/StartingVillage#NotThere");
        var missing=documents.previewQuest(SOUP,Map.of(SOUP,quest));
        assertProblem(missing,SOUP,"/offerAndReturn/0","Empfänger");

        var dialog=original.contacts().getLast().dialogue();
        var noReturn=source(documents,dialog);
        noReturn.withObject("/texts/de").remove("ready");
        var incomplete=documents.previewQuest(SOUP,Map.of(dialog,noReturn));
        assertProblem(incomplete,dialog,"/texts/de/ready","Pflichtzeile");
        assertThrows(IOException.class,()->documents.applyQuest(incomplete));
        assertFalse(documents.dirty());
        assertEquals(original.contacts(),documents.quest(SOUP).orElseThrow().contacts());
    }

    /** A real existing placement can still be unreachable when its directed road is removed.
     * @throws Exception on invalid fixture or unavailable source */
    @Test
    void requiresAnEligibleSourceAndAReachableReturnFromEveryCook() throws Exception {
        var documents=copy();
        assertTrue(documents.quest(SOUP).orElseThrow().applicable());
        var orc=documents.quest(SOUP).orElseThrow().contacts().getLast().level();
        var changes=source(documents,orc);
        var areas=changes.withArray("/areas");
        for (int i=areas.size()-1;i>=0;i--) {
            if ("HareGround".equals(areas.get(i).path("key").asText())) areas.remove(i);
        }
        assertTrue(documents.edit(orc,changes));
        assertTrue(documents.quest(SOUP).orElseThrow().applicable());
        changes.remove("exit");
        changes.remove("exits");
        assertTrue(documents.edit(orc,changes));
        assertTrue(documents.validate().valid(),documents.validate()::toString);
        var isolated=documents.quest(SOUP).orElseThrow();
        assertProblem(isolated,SOUP,"/objectives/0/source","nicht erreichbar");
        assertThrows(IOException.class,()->documents.applyQuest(isolated));
    }

    /** @param preview checked proposal @param owner source UUID @param pointer exact field @param text diagnostic fragment */
    private static void assertProblem(QuestFlow.Preview preview,UUID owner,String pointer,String text) {
        assertFalse(preview.applicable());
        assertTrue(preview.problems().stream().anyMatch(problem->problem.owner().equals(owner)
                        && problem.pointer().equals(pointer) && problem.message().contains(text)),preview.problems()::toString);
    }

    /** @return independently editable copy of the bundled start world @throws IOException on invalid package data */
    private WorldDocuments copy() throws IOException {
        Path source=Path.of("..","content","JAdventure");
        Path target=temp.resolve("source");
        for (var definition:WorldProject.read(source).definitions()) {
            var output=target.resolve(definition.path());
            Files.createDirectories(output.getParent());
            Files.copy(source.resolve(definition.path()),output);
        }
        return WorldDocuments.open(target);
    }

    /** @param documents editor source @param owner stable UUID @return independent local fields */
    private static ObjectNode source(WorldDocuments documents,UUID owner) {
        return documents.document(owner).orElseThrow().data();
    }

    /** @param value original fixture fields @return complete object @throws IOException on malformed test data */
    private static ObjectNode json(String value) throws IOException {
        return (ObjectNode)WorldProject.JSON.readTree(value);
    }
}
