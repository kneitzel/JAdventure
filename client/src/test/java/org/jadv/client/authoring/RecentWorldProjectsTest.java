package org.jadv.client.authoring;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JADV-200 · The editor resumes previously opened source projects in a fresh process. */
@Tag("JADV-200")
final class RecentWorldProjectsTest {
    @TempDir Path temp;

    /** @throws IOException if temporary project fixtures cannot be created */
    @Test
    void reopensRecentWorldsInOrderAndSkipsMissingProjects() throws IOException {
        var preferences=temp.resolve("profile/editor/recent.json");
        var first=world("Erlenbrunn");
        var second=world("Neues Land");
        var list=new RecentWorldProjects(preferences);
        list.opened(first);
        list.opened(second);
        list.opened(first.getParent().resolve("./World.json"));
        assertEquals(List.of(first,second),new RecentWorldProjects(preferences).entries());
        Files.delete(second);
        assertEquals(List.of(first),new RecentWorldProjects(preferences).entries());
        assertThrows(IOException.class,()->list.opened(second));
    }

    /** @throws IOException if temporary editor settings are unavailable */
    @Test
    void boundsHistoryAndRecoversFromCorruptPreferences() throws IOException {
        var preferences=temp.resolve("profile/editor/recent.json");
        var list=new RecentWorldProjects(preferences);
        for (int i=0;i<11;i++) list.opened(world("Welt "+i));
        assertEquals(10,list.entries().size());
        assertEquals("Welt 10",list.entries().getFirst().getParent().getFileName().toString());
        assertEquals("Welt 1",list.entries().getLast().getParent().getFileName().toString());
        Files.writeString(preferences,"[");
        assertTrue(list.entries().isEmpty());
        var next=world("Weitere Welt");
        list.opened(next);
        assertEquals(List.of(next),new RecentWorldProjects(preferences).entries());
    }

    /** @param name directory name @return actual source entry */
    private Path world(String name) throws IOException {
        var directory=Files.createDirectory(temp.resolve(name));
        return Files.writeString(directory.resolve("World.json"),"{}").toRealPath();
    }
}
