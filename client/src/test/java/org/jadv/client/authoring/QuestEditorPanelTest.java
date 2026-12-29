package org.jadv.client.authoring;

import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.authoring.QuestFlow;
import de.jadventure.world.content.authoring.WorldDocuments;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jadv.client.workspace.tools.EntryField;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Clean quest forms follow the shared project history. */
@Tag("JADV-200")
final class QuestEditorPanelTest {
    /** @param temp private project copy
     * @throws Exception on fixture or editor failures */
    @Test void refreshAndUndo(@TempDir Path temp) throws Exception {
        var source=Path.of("..","content","JAdventure");
        for (var definition:WorldProject.read(source).definitions()) {
            var output=temp.resolve(definition.path());
            Files.createDirectories(output.getParent());
            Files.copy(source.resolve(definition.path()),output);
        }
        var id=UUID.fromString("a1180000-0000-4000-8000-000000000032");
        var project=WorldDocuments.open(temp);
        var panel=new QuestEditorPanel();
        panel.project(project);
        panel.open(id,new ProjectEditorWorkspace(new RecentWorldProjects(temp.resolveSibling("recent")),null,()->{},getClass()));
        var fields=new HashMap<String,EntryField>();
        fields.put("quest-field:"+id+"/reward/copper",new EntryField(false,20));
        var data=project.document(id).orElseThrow().data();
        data.withObject("/reward").put("copper",12);
        assertTrue(project.applyQuest(project.previewQuest(id,Map.of(id,data))));
        panel.changed(fields);
        assertTrue(fields.isEmpty());
        assertEquals(12,preview(panel).reward().copper());
        assertTrue(project.undo());
        panel.changed(fields);
        assertEquals(10,preview(panel).reward().copper());
        assertTrue(project.redo());
        project.save();
        var second=WorldDocuments.open(temp);
        data=second.document(id).orElseThrow().data();
        data.withObject("/reward").put("copper",14);
        assertTrue(second.applyQuest(second.previewQuest(id,Map.of(id,data))));
        second.save();
        project.refresh();
        panel.changed(fields);
        assertEquals(14,preview(panel).reward().copper());
    }

    /** @param panel editor under test
     * @return the actual current form rather than a new query for the quest
     * @throws ReflectiveOperationException on incompatible fixture layout */
    private static QuestFlow.Preview preview(QuestEditorPanel panel) throws ReflectiveOperationException {
        var active=QuestEditorPanel.class.getDeclaredField("active");
        active.setAccessible(true);
        var draft=active.get(panel);
        var value=draft.getClass().getDeclaredField("preview");
        value.setAccessible(true);
        return (QuestFlow.Preview)value.get(draft);
    }
}
