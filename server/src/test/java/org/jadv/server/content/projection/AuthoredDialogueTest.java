package org.jadv.server.content.projection;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.quest.Quests;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Release preflight for two published dialogue stops and type-safe task evidence. */
@Tag("JADV-178")
final class AuthoredDialogueTest {
    /** Temporary approved sample and derived fixtures. */
    @TempDir Path temp;

    /** Project both local dialogues and carry the exact shared quest and acquisition policy.
     * @throws IOException on an invalid bundled world */
    @Test void installsBothDifferentCookDialoguesForOneQuest() throws IOException {
        var snapshot=BundledWorldFixture.snapshot(temp.resolve("sample"));
        var projection=AuthoredStartup.load(snapshot);
        var human=projection.dialogues().stop(projection.start("human").key(),"Cook");
        var orc=projection.dialogues().stop(projection.start("orc").key(),"Cook");
        assertNotNull(human);
        assertNotNull(orc);
        assertEquals(human.quest(),orc.quest());
        assertEquals(2,human.quest().dialogues().size());
        assertNotEquals(human.text().id(),orc.text().id());
        assertNotEquals(human.text().line("greeting"),orc.text().line("greeting"));
        assertTrue(human.dependencies().contains(human.quest().id()));
        assertFalse(human.dependencies().contains(orc.text().id()));
        var objective=human.quest().objectives().getFirst();
        assertEquals(AuthoredDialogue.ObjectiveKind.EXCLUSIVE,objective.kind());
        assertEquals("GATHER:hare-ear#ears",objective.evidence());
        assertEquals(10,objective.required());
        assertEquals(List.of(new AuthoredDialogue.Quantity(7500,1),new AuthoredDialogue.Quantity(2500,2)),objective.quantities());
        assertEquals(75,human.quest().xp());
        assertEquals(10,human.quest().copper());
    }

    /** Drop the second local dialogue deliberately, then check a pure objective without a material reference.
     * @throws IOException on invalid test-world construction */
    @Test @Tag("JADV-191") void rejectsMissingCookAndSupportsInventoryFreeEvidence() throws IOException {
        var sample=BundledWorldFixture.snapshot(temp.resolve("variants"));
        var definitions=new ArrayList<>(sample.edition().definitions());
        var village=definition(definitions,"Levels/Orcs/StartingVillage.json");
        var broken=(ObjectNode)village.data().deepCopy();
        for (var service:broken.path("services")) if (service.path("key").asText().equals("Cook"))
            ((ObjectNode)service).remove("dialog");
        replace(definitions,village,broken);
        var incomplete=ContentPackage.compose(WorldProject.fromDefinitions(definitions),null,sample);
        assertTrue(assertThrows(IOException.class,()->AuthoredStartup.load(incomplete)).getMessage().contains("Kein eindeutiger Koch"));

        definitions=new ArrayList<>(sample.edition().definitions());
        var existing=definition(definitions,"Quests/Kitchen/Soup.json");
        var progress=(ObjectNode)existing.data().deepCopy();
        progress.putArray("objectives").addObject().put("key","stir").put("kind","ACTION").put("required",2);
        replace(definitions,existing,progress);
        var updated=AuthoredStartup.load(ContentPackage.compose(WorldProject.fromDefinitions(definitions),null,sample));
        var local=updated.dialogues().stop(updated.start("human").key(),"Cook");
        var objective=local.quest().objectives().getFirst();
        assertEquals(AuthoredDialogue.ObjectiveKind.PROGRESS,objective.kind());
        assertNull(objective.item());
        assertEquals(Map.of("ACTION:stir#stir",2),Quests.definition(local.quest(),1).stages().get(AuthoredDialogue.PHASE).tasks());
    }

    /** @param definitions package contents @param path canonical file @return exact definition for a fixture */
    private static WorldProject.Definition definition(List<WorldProject.Definition> definitions,String path) {
        return definitions.stream().filter(definition->definition.path().equals(path)).findFirst().orElseThrow();
    }

    /** @param definitions package to modify @param original exact prior definition @param replacement synthetic changes */
    private static void replace(List<WorldProject.Definition> definitions,WorldProject.Definition original,ObjectNode replacement) {
        long revision=original.revision()+1;
        replacement.put("revision",revision);
        definitions.set(definitions.indexOf(original),new WorldProject.Definition(original.kind(),original.id(),revision,
                original.path(),replacement));
    }
}
