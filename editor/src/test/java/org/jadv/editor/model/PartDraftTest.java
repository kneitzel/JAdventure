package org.jadv.editor.model;

import de.jadventure.world.adapter.file.WorldCatalog.Offer;
import de.jadventure.world.adapter.file.WorldCatalog.Part;
import de.jadventure.world.adapter.file.WorldCatalog;
import de.jadventure.world.inventory.ItemSpawn;
import de.jadventure.world.simulation.facade.Zone;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.terrain.BuildKit;
import org.jadv.protocol.terrain.Obstacle;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Tests local part edits, format boundaries and actual item lifetimes in the game. */
final class PartDraftTest {
    /** Temporary source and save folder. */
    @TempDir Path temp;
    /** Template with two scenarios on the same terrain. */
    private final WorldDraft world=new WorldDraft(Path.of("../docs/examples/muehlenweg.json"),true);
    /** New part with no live references. */
    private final PartDraft local=new PartDraft(PartDraft.blank(5,5));
    /** Centre of the reusable offer. */
    private static final Point HERE=new Point(2.5,2.5);

    /** Fresh editor state. */
    PartDraftTest() {}

    /** All tools retain the same file identifiers without requiring a window. */
    @Test @Tag("JADV-34") void typedBrushes() {
        var before=local.part();
        Brush.Selection.ONLY.apply(local,HERE);
        assertEquals(before,local.part());
        var ground=new Brush.Ground('w');
        assertTrue(ground.continuous());
        ground.apply(local,new Point(.5,.5));
        local.endStroke();
        assertEquals('w',local.part().rows().getFirst().charAt(0));
        var item=new Brush.Item("sword");
        assertFalse(item.continuous());
        item.apply(local,HERE);
        assertEquals("sword",local.part().items().values().iterator().next().typeId());
        new Brush.Scenery("rock").apply(local,new Point(4.5,4.5));
        assertEquals("rock",local.part().obstacles().getFirst().kind());
    }

    /** An entire drag is reversible, even across skipped mouse events. */
    @Test @Tag("JADV-34") @Tag("JADV-36")
    void strokeAndResize() {
        local.paint(new Point(.5,.5),'w');
        local.paint(new Point(4.5,.5),'w');
        local.endStroke();
        assertEquals("wwwww",local.part.rows().getFirst());
        local.history(false);
        assertEquals(PartDraft.blank(5,5),local.part);
        local.history(true);
        local.paint(new Point(1.5,1.5),'~');
        local.endStroke();
        local.paint(new Point(1.5,2.5),'=');
        local.endStroke();
        local.resize(4,3);
        assertEquals(List.of("wwww","g~gg","g=gg"),local.part.rows());
        local.resize(5,4);
        assertEquals("wwwwg",local.part.rows().getFirst());
        assertThrows(IllegalArgumentException.class,() -> local.resize(65,1));
        local.item("site",new ItemSpawn("legs",HERE,null));
        assertThrows(IllegalArgumentException.class,() -> local.resize(2,2));
        assertEquals(5,local.width());
    }

    /** Inconsistent drafts can be fixed without publishing an invalid part. */
    @Test @Tag("JADV-35")
    void placements() {
        local.item("site",new ItemSpawn("shield",HERE,null));
        local.obstacle(-1,new Obstacle("pine",2.5,2.5,.5));
        assertThrows(IllegalArgumentException.class,() -> world.applyPart(null,"new",local.part));
        assertFalse(world.dirty());
        local.obstacle(0,new Obstacle("pine",1.3,1.4,.7));
        local.paint(HERE,'~');
        local.endStroke();
        assertThrows(IllegalArgumentException.class,local.part::validateSites);
        local.item("site",new ItemSpawn("chest",new Point(4.4,1.1),12L));
        local.part.validateSites();
        local.obstacle(0,null);
        local.item("site",null);
        assertTrue(local.part.items().isEmpty());
        assertTrue(local.part.obstacles().isEmpty());
        assertThrows(IllegalArgumentException.class,() -> local.obstacle(-1,new Obstacle("rock",5,0,.7)));
    }

    /** One edit changes all uses. A new ID forks a template and undo restores the entire library. */
    @Test @Tag("JADV-36") @Tag("JADV-28")
    void reuseAndCopy() {
        Part old=world.data.parts().get("wald");
        var copy=new PartDraft(old);
        copy.paint(HERE,'w');
        copy.endStroke();
        world.applyPart("wald","lichtwald",copy.part);
        assertEquals(old,world.data.parts().get("wald"));
        assertEquals('g',world.data.resolve().level("frei").map().cell(2,2));
        assertThrows(IllegalArgumentException.class,() -> world.applyPart("wald","weg",copy.part));
        assertThrows(IllegalArgumentException.class,() -> world.applyPart("wald","wald",PartDraft.blank(2,3)));
        world.applyPart("wald","wald",copy.part);
        for (var level:world.data.resolve().levels().values()) {
            assertEquals('w',level.map().cell(2,2));
            assertEquals('w',level.map().cell(12,2));
        }
        world.history(false);
        assertEquals(old,world.data.parts().get("wald"));
        world.history(false);
        assertFalse(world.dirty());
    }

    /** Paint every courtyard material and reopen the saved world through the game loader.
     * @throws IOException if the disposable world cannot be saved
     */
    @Test @Tag("JADV-163")
    void courtyardMaterials() throws IOException {
        var brushes = BuildKit.Ground.values();
        var painted = new PartDraft(PartDraft.blank(brushes.length, 4));
        for (int i = 0; i < brushes.length; i++) {
            painted.paint(new Point(i + .5, .5), brushes[i].symbol());
            painted.endStroke();
        }
        world.applyPart(null, "hof", painted.part);
        world.create("hofprobe", "Hofprobe", "garten", "hof", 1, 1);
        world.move(new WorldDraft.Pin(WorldDraft.Kind.START, "Robin"), new Point(.5, 1.5));
        world.move(new WorldDraft.Pin(WorldDraft.Kind.START, "Mira"), new Point(2.5, 1.5));
        world.move(new WorldDraft.Pin(WorldDraft.Kind.START, "Drache"), new Point(5.5, 2));

        Path saved = temp.resolve("hofprobe.json");
        world.save(saved);
        assertEquals(painted.part, new WorldDraft(saved, false).data.parts().get("hof"));
        var terrain = WorldCatalog.load(saved).level("hofprobe").map();
        for (int i = 0; i < brushes.length; i++) {
            assertEquals(brushes[i].symbol(), terrain.cell(i, 0), brushes[i].id());
            assertFalse(terrain.solid(i, 0), brushes[i].id());
        }
    }

    /** Duplicate a timed offer across both axes and set all required starts. */
    private void repeat() {
        local.item("box",new ItemSpawn("shield",HERE,5L));
        local.obstacle(-1,new Obstacle("rock",1.25,4.25,.4));
        world.applyPart(null,"block",local.part);
        world.create("test","Probe","square","block",2,2);
        world.move(new WorldDraft.Pin(WorldDraft.Kind.START,"Robin"),new Point(1.5,2.5));
        world.move(new WorldDraft.Pin(WorldDraft.Kind.START,"Mira"),new Point(5.5,1.5));
        world.move(new WorldDraft.Pin(WorldDraft.Kind.START,"Drache"),new Point(8,4));
    }

    /** Independent IDs and deadlines after translation and restart.
     * @throws IOException on fixture failure
     */
    @Test @Tag("JADV-35") @Tag("JADV-27") @Tag("JADV-33")
    void repeatedSites() throws IOException {
        repeat();
        Path file=temp.resolve("world.json");
        world.save(file);
        assertEquals(world.data,new WorldDraft(file,false).data);
        var level=WorldCatalog.load(file).level("test");
        assertEquals(4,level.spawns().size());
        assertEquals(new Point(7.5,7.5),level.spawns().get("part/1/1/box").position());
        assertTrue(level.map().obstacles().contains(new Obstacle("rock",6.25,9.25,.4)));
        String picked;
        Map<String,Point> remaining;
        try (var zone=new Zone(temp,1,Clock.fixed(Instant.ofEpochSecond(100),ZoneOffset.UTC),level)) {
            zone.join("Robin");
            picked=zone.items().values().stream().filter(i -> HERE.equals(i.position())).findFirst().orElseThrow().id();
            zone.command("Robin",new Command("take","one",picked,0,0));
            remaining=zone.view("Robin").ground();
            assertEquals(3,remaining.size());
        }
        try (var zone=new Zone(temp,1,Clock.fixed(Instant.ofEpochSecond(105),ZoneOffset.UTC),level)) {
            zone.join("Robin");
            assertTrue(zone.view("Robin").inventory().contains(picked));
            var after=zone.view("Robin").ground();
            assertEquals(4,after.size());
            assertTrue(after.entrySet().containsAll(remaining.entrySet()));
            assertTrue(after.containsValue(HERE));
            assertFalse(after.containsKey(picked));
        }
    }

    /** Reject name collisions and cross-boundary blockers before replacing a good file.
     * @throws IOException on fixture failure
     */
    @Test @Tag("JADV-35") @Tag("JADV-36")
    void invalidWorld() throws IOException {
        repeat();
        Path file=temp.resolve("target.json");
        world.save(file);
        var bytes=Files.readAllBytes(file);
        world.level().spawns().put("part/0/0/box",new Offer("sword",world.level().starts().get("Mira"),null));
        assertThrows(IllegalArgumentException.class,() -> world.save(file));
        world.level().spawns().clear();
        var wide=new Part(PartDraft.blank(5,5).rows(),List.of(new Obstacle("rock",.1,2.5,2.7)));
        world.applyPart(null,"wide",wide);
        world.paint(new Point(7,7),"wide");
        assertTrue(world.problem().contains("part/0/1/box"),world::problem);
        assertThrows(IllegalArgumentException.class,() -> world.save(file));
        assertArrayEquals(bytes,Files.readAllBytes(file));
    }
}
