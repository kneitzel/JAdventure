package de.jadventure.world.content.authoring;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static de.jadventure.world.content.WorldProject.Kind;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies typed source changes and the durable boundaries of editor document batches. */
@Tag("JADV-179")
@Tag("JADV-180")
@Tag("JADV-200")
final class DocumentMutationsTest {
    /** Each scenario uses original definitions and media in a separate workspace. */
    @TempDir Path directory;

    /** Make the JUnit constructor available. */
    DocumentMutationsTest() {}

    /** Typed fragments, feature operands and object keys preserve their source spelling after a rename.
     * @throws Exception on invalid fixture or unsuccessful save */
    @Test
    void rewritesTypedSourceAddressesWithoutReplacingIdenticalText() throws Exception {
        var documents=WorldDocuments.create(directory.resolve("scope"),"Testwelt","de");
        var cook=documents.add(Kind.NPCS,"NPCs/Cook.json",json("""
                {"name":{"de":"Koch"}, "protected":true}
                """));
        var level=documents.add(Kind.LEVELS,"Levels/Wald.json",json("""
                {"name":{"de":"Wald"},"points":{"Park":[9,10]},
                  "services":[{"key":"Cook","npc":"npc:Cook","position":[8,9]}]}
                """));
        var calling=documents.add(Kind.CLASSES,"Classes/Scout.json",json("""
                {"name":{"de":"Späher"}}
                """));
        var race=documents.add(Kind.RACES,"Races/Scoutfolk.json",json("""
                {"name":{"de":"Wald#Park"},"start":{"default":"Wald#Park","byClass":{"class:Scout":"level:Wald#52.5,20.0"}}}
                """));
        var quest=documents.add(Kind.QUESTS,"Quests/Meal.json",json("""
                {"name":{"de":"Wald#Cook"},"offerAndReturn":["level:Wald#Cook"]}
                """));
        var feature=documents.add(Kind.FEATURES,"Features/Trail.json",json("""
                {"kind":"level",
                 "values":{"exit":{"rect":[1,2,3,4],"to":"Wald#Park","trigger":"OWN_ENTRY"}},
                 "lists":{"exits":{"append":[{"rect":[2,3,4,5],"to":"level:Wald#52.5,20.0","trigger":"OWN_ENTRY"}],
                                   "remove":[{"rect":[1,2,3,4],"to":"Wald#Park","trigger":"OWN_ENTRY"}]}}}
                """));
        var valley=documents.add(Kind.LEVELS,"Levels/Valley.json",json("""
                {"name":{"de":"Tal"},"features":["feature:Trail"]}
                """));
        assertTrue(documents.validate().valid(),documents.validate()::toString);
        documents.save();
        assertTrue(documents.uses(level).contains(new WorldDocuments.Use(feature,"Features/Trail.json",
                "lists.exits.remove.exits[0].to","/lists/exits/remove/0/to",true)));
        assertTrue(documents.uses(level).stream().anyMatch(use->use.owner().equals(valley) && !use.direct()));
        assertTrue(documents.uses(calling).stream().anyMatch(use->use.pointer().equals("/start/byClass/class:Scout")));
        assertThrows(IOException.class,()->documents.delete(cook));
        assertThrows(IOException.class,()->documents.delete(level));
        assertTrue(documents.rename(level,"Levels/wald.json"));
        assertEquals("wald#Park",value(documents,race,"/start/default"));
        assertEquals("level:wald#52.5,20.0",value(documents,race,"/start/byClass/class:Scout"));
        assertEquals("level:wald#Cook",value(documents,quest,"/offerAndReturn/0"));
        assertEquals("Wald#Cook",value(documents,quest,"/name/de"));
        assertEquals("wald#Park",value(documents,feature,"/values/exit/to"));
        assertEquals("wald#Park",value(documents,feature,"/lists/exits/remove/0/to"));
        assertEquals("level:wald#52.5,20.0",value(documents,feature,"/lists/exits/append/0/to"));
        assertTrue(documents.undo());
        assertEquals("Wald#Park",value(documents,race,"/start/default"));
        assertTrue(documents.redo());
        assertTrue(documents.rename(calling,"Classes/New/Scout Two.json"));
        assertEquals("level:wald#52.5,20.0",value(documents,race,"/start/byClass/class:New~1Scout Two"));
        assertEquals("Wald#Park",value(documents,race,"/name/de"));
        assertTrue(documents.validate().valid(),documents.validate()::toString);
        documents.save();

        var reopened=WorldDocuments.open(documents.root());
        assertEquals(documents.definitions(),reopened.definitions());
        assertEquals("Levels/wald.json",reopened.document(level).orElseThrow().path());
        assertEquals(2,reopened.document(level).orElseThrow().revision());
        assertEquals(2,reopened.document(race).orElseThrow().revision());
        assertEquals(2,reopened.document(quest).orElseThrow().revision());
        try (var files=Files.list(documents.root().resolve("Levels"))) {
            assertEquals(List.of("wald.json"),files.map(Path::getFileName).map(Path::toString)
                    .filter(file->file.equalsIgnoreCase("Wald.json")).toList());
        }
        assertTrue(reopened.validate().valid(),reopened.validate()::toString);
    }

    /** Approved dependency assets participate in preview, undo, batch save and safe collision handling.
     * @throws Exception on invalid source or failed package check */
    @Test
    void confirmsOnlyCheckedClosureAndNewMedia() throws Exception {
        var source=WorldDocuments.create(directory.resolve("source"),"Quelle","de");
        var texture=source.root().resolve("Assets/Textures/Grass.png");
        Files.createDirectories(texture.getParent());
        var image=new BufferedImage(8,8,BufferedImage.TYPE_INT_ARGB);
        image.setRGB(1,1,0xFF689943);
        assertTrue(ImageIO.write(image,"PNG",texture.toFile()));
        var digests=Map.of("Assets/Textures/Grass.png",ContentPackage.checksum(Files.readAllBytes(texture)));
        var terrain=source.add(Kind.TERRAIN,"Terrain/Grass.json",json("""
                {"walkable":true}
                """));
        source.add(Kind.TERRAIN,"Terrain/Independent.json",json("""
                {"walkable":false}
                """));
        var map=source.add(Kind.MAPS,"Maps/Parcel.json",json("""
                {"size":[4,4],"terrain":"terrain:Grass","path":{"terrain":"Grass","texture":"Assets/Textures/Grass.png"}}
                """));
        source.save();
        Path exported=directory.resolve("selection");
        ContentPackage.export(source.root(),exported,null,Set.of(map),digests);

        var destination=WorldDocuments.create(directory.resolve("target"),"Ziel","de");
        var root=destination.definitions().getFirst();
        assertThrows(IOException.class,()->destination.previewImport(exported,map,Map.of()));
        var checked=ContentPackage.snapshot(exported,digests);
        assertThrows(IOException.class,()->destination.previewImport(checked,map));
        var preview=destination.previewImport(exported,map,digests);
        assertTrue(preview.applicable(),preview.problems()::toString);
        assertEquals(List.of(map,terrain),preview.entries().stream().map(WorldDocuments.ImportEntry::id).toList());
        assertEquals(List.of("Assets/Textures/Grass.png"),preview.media());
        assertFalse(destination.dirty());
        assertTrue(destination.applyImport(preview));
        assertTrue(destination.undo());
        assertFalse(destination.dirty());
        assertTrue(destination.redo());
        assertTrue(destination.document(terrain).isPresent());
        destination.save();

        var reopened=WorldDocuments.open(destination.root());
        assertEquals(root,reopened.definitions().getFirst());
        assertEquals(Set.of("World.json","Balancing/Default.json","Terrain/Grass.json","Maps/Parcel.json"),
                reopened.definitions().stream().map(WorldProject.Definition::path).collect(java.util.stream.Collectors.toSet()));
        assertArrayEquals(Files.readAllBytes(texture),Files.readAllBytes(destination.root().resolve("Assets/Textures/Grass.png")));
        assertFalse(reopened.applyImport(reopened.previewImport(exported,map,digests)));
        assertThrows(IOException.class,()->reopened.delete(terrain));
        assertTrue(reopened.delete(map));
        assertTrue(reopened.delete(terrain));
        reopened.save();
        assertFalse(Files.exists(destination.root().resolve("Terrain/Grass.json")));
        var existing=destination.root().resolve("Assets/Textures/Grass.png");
        assertTrue(Files.exists(existing));
        var reimport=reopened.previewImport(exported,map,digests);
        assertTrue(reopened.applyImport(reimport));
        Files.writeString(existing,"Foreign asset");
        assertEquals(List.of("Assets/Textures/Grass.png"),assertThrows(WorldDocuments.Conflict.class,reopened::save).paths());
        assertEquals("Foreign asset",Files.readString(existing));
        assertTrue(reopened.dirty());
        assertFalse(Files.exists(destination.root().resolve("Maps/Parcel.json")));
    }

    /** An interrupted first move restores the exact source while a foreign replacement remains untouched.
     * @throws Exception on invalid fixture or filesystem failure */
    @Test
    void recoversAnInterruptedMoveAndPreservesForeignAdditions() throws Exception {
        var documents=WorldDocuments.create(directory.resolve("recover"),"Welt","de");
        Path root=documents.root();
        String old="Balancing/Default.json";
        String next="Balancing/Changed.json";
        var before=ProjectFiles.capture(root).bytes();
        var affected=Map.of(old,before.get(old),"World.json",before.get("World.json"));
        var data=documents.definitions().getFirst().data().put("balance","balancing:Changed");
        var proposed=Map.of(next,before.get(old),"World.json",WorldProject.canonical(data)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThrows(AssertionError.class,()->ProjectFiles.locked(root,()->{
            ProjectFiles.commitChanges(root,affected,proposed,(path,bytes)->{ throw new AssertionError("power loss"); });
            return null;
        }));
        assertFalse(Files.exists(root.resolve(old)));
        assertTrue(Files.exists(root.resolve(next)));
        assertEquals(documents.definitions(),WorldDocuments.open(root).definitions());
        assertFalse(Files.exists(root.resolve(next)));
        assertArrayEquals(before.get(old),Files.readAllBytes(root.resolve(old)));

        assertThrows(AssertionError.class,()->ProjectFiles.locked(root,()->{
            ProjectFiles.commitChanges(root,affected,proposed,(path,bytes)->{ throw new AssertionError("power loss"); });
            return null;
        }));
        var foreign=documents.definitions().get(1).data().put("revision",7);
        Files.writeString(root.resolve(old),WorldProject.canonical(foreign));
        var conflict=assertThrows(WorldDocuments.Conflict.class,()->WorldDocuments.open(root));
        assertEquals(List.of(old),conflict.paths());
        assertFalse(Files.exists(root.resolve(next)));
        assertEquals(foreign,WorldDocuments.open(root).definitions().get(1).data());
    }

    /** @param documents source project @param id current definition @param pointer JSON pointer @return string value */
    private static String value(WorldDocuments documents,UUID id,String pointer) {
        return documents.document(id).orElseThrow().data().at(pointer).textValue();
    }

    /** @param source original synthetic JSON @return editor fields @throws IOException on invalid fixture */
    private static ObjectNode json(String source) throws IOException {
        return (ObjectNode)WorldProject.JSON.readTree(source);
    }
}
