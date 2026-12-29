package org.jadv.editor.model;

import de.jadventure.world.adapter.file.WorldCatalog.Offer;
import de.jadventure.world.adapter.file.WorldCatalog.Placement;
import de.jadventure.world.adapter.file.WorldCatalog;
import de.jadventure.world.simulation.facade.Zone;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import org.jadv.protocol.terrain.FieldEdge;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.editor.model.WorldDraft.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises editing with the same world data as the packaged application. */
final class WorldDraftTest {
    /** Disposable files. */
    @TempDir Path temp;
    /** Original template. */
    private static final Path TEMPLATE=Path.of("../docs/examples/muehlenweg.json");
    /** Fresh mutable document. */
    private final WorldDraft draft=new WorldDraft(TEMPLATE,true);

    /** Fresh fixture. */
    WorldDraftTest() {}

    /** A brush edit is shared and reversible. */
    @Test @Tag("JADV-31")
    void paint() {
        assertNull(draft.file);
        draft.paint(new Point(1,1),"wiese");
        draft.active="frei";
        assertEquals("wiese",draft.map().layout().getFirst().getFirst());
        draft.history(false);
        assertEquals("wald",draft.map().layout().getFirst().getFirst());
        assertFalse(draft.dirty());
        draft.history(true);
        assertTrue(draft.dirty());
        assertEquals("wiese",draft.map().layout().getFirst().getFirst());
        assertThrows(IllegalArgumentException.class, () -> draft.create("new","Neu","insel","wald",13,2));
    }

    /** Moving one reference leaves the original named point for sibling levels.
     * @throws IOException on write failure
     */
    @Test @Tag("JADV-32") @Tag("JADV-33")
    void sibling() throws IOException {
        var robin=new Pin(Kind.START,"Robin");
        var loot=new Pin(Kind.SITE,"beute");
        draft.move(robin,new Point(9.25,12.25));
        draft.move(loot,new Point(21.75,12.25));
        draft.remove(new Pin(Kind.OBJECT,"schranke"));
        Path file=temp.resolve("welt.json");
        draft.save(file);
        var world=WorldCatalog.load(file);
        assertEquals(new Point(9,12.5),world.level("frei").starts().get("Robin"));
        assertEquals(new Point(21.5,12.5),world.level("frei").spawns().get("beute").position());
        assertEquals(new Point(9.25,12.25),world.level("gesperrt").starts().get("Robin"));
        assertEquals(new Point(21.75,12.25),world.level("gesperrt").spawns().get("beute").position());
        assertFalse(world.level("gesperrt").objects().containsKey("schranke"));
        assertEquals(draft.data,new WorldDraft(file,false).data);
    }

    /** New levels may be unfinished in memory. Publication requires all starts and valid collision data.
     * @throws IOException on fixture failure
     */
    @Test @Tag("JADV-31") @Tag("JADV-32") @Tag("JADV-33")
    void newLevel() throws IOException {
        Path path=Files.copy(TEMPLATE,temp.resolve("target.json"));
        draft.create("hafen","Hafen","bucht","wiese",4,2);
        assertThrows(IllegalArgumentException.class,() -> draft.save(path));
        assertEquals(-1,Files.mismatch(path,TEMPLATE));
        for (int i=0;i<3;i++) draft.move(new Pin(Kind.START,ACTORS.get(i)),new Point(2+i*4,2));
        var chest=new Pin(Kind.SITE,"schatz");
        draft.set(chest,new Point(15,3),new Offer("legs",null,37L),null);
        var wall=new Pin(Kind.OBJECT,"mauer");
        draft.set(wall,new Point(2,2),null,new Placement(null,"rock",1,false,true));
        assertThrows(IllegalArgumentException.class,() -> draft.save(path));
        assertEquals(-1,Files.mismatch(path,TEMPLATE));
        draft.move(wall,new Point(5,6));
        draft.save(path);
        assertFalse(draft.dirty());
        var level=WorldCatalog.load(path).level("hafen");
        assertEquals(20,level.map().width());
        assertEquals(10,level.map().height());
        assertEquals(37L,level.spawns().get("schatz").respawnSeconds());
        assertTrue(level.publicMap().obstacles().isEmpty());
        assertEquals(1,level.collisionMap().obstacles().size());
        try (var zone=new Zone(temp.resolve("save"),12,Clock.systemUTC(),level)) {
            zone.join("Robin");
            assertEquals("hafen",zone.welcome("Robin").levelId());
            assertEquals("legs",zone.items().values().iterator().next().typeId());
        }
    }

    /** Preserve rotations on a shared map across save, reopening and undo.
     * @throws IOException if the disposable document cannot be saved */
    @Test @Tag("JADV-164")
    void wallLayout() throws IOException {
        draft.placeEdge(new FieldEdge("preview",10,8,1,"straight-wall",true,true));
        draft.placeEdge(new FieldEdge("preview",11,8,1,"straight-wall",true,true));
        draft.placeEdge(new FieldEdge("preview",11,9,0,"wall-corner",true,true));
        draft.placeEdge(new FieldEdge("preview",10,7,0,"passage",false,false));
        var edges = draft.map().edges();
        draft.removeEdge(edges.getFirst().id());
        draft.history(false);
        assertEquals(edges,draft.map().edges());
        var path = temp.resolve("courtyard.json");
        draft.save(path);
        assertEquals(edges,new WorldDraft(path,false).map().edges());
        var world = WorldCatalog.load(path);
        for (String id : java.util.List.of("frei","gesperrt")) {
            var level = world.level(id);
            assertEquals(edges,level.publicMap().edges());
            assertEquals(edges,level.collisionMap().edges());
            assertEquals(level.map().rows(),level.collisionMap().rows());
        }
    }

    /** A bad map edit must be caught even when only another level is affected.
     * @throws IOException on write failure
     */
    @Test @Tag("JADV-33") @Tag("JADV-30")
    void validateEveryLevel() throws IOException {
        var path=temp.resolve("file.json");
        draft.save(path);
        byte[] before=Files.readAllBytes(path);
        draft.active="frei";
        draft.move(new Pin(Kind.START,"Robin"),new Point(6,12.5));
        draft.paint(new Point(9,12.5),"wald");
        assertTrue(draft.problem().contains("gesperrt"),draft::problem);
        assertThrows(IllegalArgumentException.class,() -> draft.save(path));
        assertArrayEquals(before,Files.readAllBytes(path));
    }
}
