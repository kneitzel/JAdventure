package org.jadv.server.content.projection;

import de.jadventure.world.content.WorldProject;
import de.jadventure.world.encounter.model.Population;
import de.jadventure.world.movement.Navigation;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises deterministic, complete authoring placement independent of the runtime draw. */
@Tag("JADV-173")
final class AuthoredPlacementTest {
    /** All temporary authoring source files are synthetic. */
    @TempDir Path temp;

    /** Constructed by JUnit. */
    AuthoredPlacementTest() {}

    /**
     * Fixed roles, level draw weights, exact homes and dwell policy survive release projection.
     * @throws IOException on invalid test content
     */
    @Test
    void projectsIndependentStableSlotsWithConfinementAndTiming() throws IOException {
        var root=fixture("population","""
                "safeArea":{"rect":[3,3,12,12]},"reviveAt":"Revival",
                "services":[{"key":"Provider","npc":"npc:Merchant","position":{"position":[9.25,8.5],"facing":123.5}}],
                "areas":[
                  {"key":"Grove","npc":"npc:Hare","center":[22,10],"radius":5,"count":4,"spacing":3,"confined":true,
                   "overrides":{"roam":6},"levels":[{"level":1,"weight":70},{"level":2,"weight":30}],
                   "respawn":{"seconds":30.125,"dynamic":true,"minSeconds":7.25}},
                  {"key":"Field","npc":"npc:Hare","rect":[30,18,38,25],"count":2,"spacing":2,"levels":[3,4],
                   "respawn":{"seconds":60,"dynamic":false}}
                ]
                ""","");
        var startup=read(root);
        var level=startup.start("human");
        var slots=level.population();
        assertEquals(7,slots.size());
        assertEquals(slots.stream().map(Population.Slot::home).toList(),
                read(root).start("human").population().stream().map(Population.Slot::home).toList());
        assertEquals(slots.stream().map(Population.Slot::home).toList(),
                startup.level(level.key()).population().stream().map(Population.Slot::home).toList());
        var merchant=slots.stream().filter(slot->slot.placement().equals("Provider")).findFirst().orElseThrow();
        assertEquals(0,merchant.slot());
        assertEquals("MERCHANT",merchant.kind().role());
        assertEquals("civilian",merchant.kind().species());
        assertTrue(merchant.kind().protectedBody());
        assertEquals(new Point(9.25,8.5),merchant.home());
        assertEquals(123.5,merchant.facing().doubleValue());
        assertEquals(0,merchant.respawnMillis());
        var hares=slots.stream().filter(slot->slot.placement().equals("Grove")).toList();
        assertEquals(List.of(0,1,2,3),hares.stream().map(Population.Slot::slot).toList());
        for (int i=0;i<hares.size();i++) {
            var hare=hares.get(i);
            assertEquals(id(10),hare.kind().blueprint());
            assertEquals("hare",hare.kind().species());
            assertEquals(6,hare.kind().roam());
            assertEquals(List.of(new Population.LevelWeight(1,70),new Population.LevelWeight(2,30)),hare.levels());
            assertEquals(30125,hare.respawnMillis());
            assertEquals(7250,hare.minRespawnMillis());
            assertTrue(hare.dynamicRespawn());
            assertNotNull(hare.confinement());
            assertTrue(hare.confinement().permits(hare.home(),hare.home(),hare.kind().footprint()));
            assertFalse(hare.confinement().permits(hare.home(),new Point(30,10),hare.kind().footprint()));
            assertTrue(Navigation.supportsPlacement(level.newTerrain(),hare.home(),hare.kind().footprint()));
            for (int j=0;j<i;j++) {
                var other=hares.get(j).home();
                assertTrue(Math.hypot(hare.home().x()-other.x(),hare.home().y()-other.y())+1e-8>=3);
            }
        }
        var fields=slots.stream().filter(slot->slot.placement().equals("Field")).toList();
        assertEquals(List.of(new Population.LevelWeight(3,1),new Population.LevelWeight(4,1)),fields.getFirst().levels());
        assertNull(fields.getFirst().confinement());

        // The reference follows a rename, while the declared role and blueprint identity stay intact.
        Files.move(root.resolve("NPCs/Hare.json"),root.resolve("NPCs/MeadowAnimal.json"));
        var source=root.resolve("Levels/Source.json");
        Files.writeString(source,Files.readString(source).replace("npc:Hare","npc:MeadowAnimal"));
        var renamed=read(root).start("human").population().stream().filter(slot->slot.placement().equals("Grove"))
                .findFirst().orElseThrow();
        assertEquals(id(10),renamed.kind().blueprint());
        assertEquals("hare",renamed.kind().species());
    }

    /**
     * Neither a partial herd nor a conflicting fixed arrival can enter a released projection.
     * @throws IOException on invalid fixture files
     */
    @Test
    void rejectsImpossiblePackingAndReservedAuthoredArrivals() throws IOException {
        var packed=fixture("impossible","""
                "areas":[{"key":"TooMany","npc":"npc:Hare","center":[20,20],"radius":1,"count":5,"spacing":3,
                  "confined":true,"levels":[1],"respawn":{"seconds":30,"dynamic":false}}]
                ""","");
        assertProblem(packed,"Levels/Source.json areas.TooMany: Nur 1 von 5 freien Plätzen");
        var overlap=fixture("overlap","""
                "services":[{"key":"Provider","npc":"npc:Merchant","position":[4.5,5]}]
                ""","");
        assertProblem(overlap,"Levels/Source.json services.Provider: Fester Platz");
        var landing=fixture("portal","""
                "exit":{"rect":[20,20,21,21],"to":"level:Destination#Gate","trigger":"OWN_ENTRY"}
                ""","""
                "services":[{"key":"Provider","npc":"npc:Merchant","position":[15,15]}]
                """);
        assertProblem(landing,"Levels/Destination.json services.Provider: Fester Platz");
        var sheltered=fixture("sheltered-wildlife","""
                "safeArea":{"rect":[3,3,12,12]},"reviveAt":"Revival",
                "areas":[{"key":"Wild","npc":"npc:Hare","center":[9,9],"radius":1,"count":1,"confined":true,
                  "levels":[1],"respawn":{"seconds":30,"dynamic":false}}]
                ""","");
        assertProblem(sheltered,"Levels/Source.json areas.Wild: Nur 0 von 1 freien Plätzen");
    }

    /**
     * The installed art follows approved definitions while editions before animal models remain admissible.
     * @throws IOException if a test edition cannot be prepared
     */
    @Test
    @Tag("JADV-174")
    void couplesBundledArtworkToTheEffectiveAnimalRole() throws IOException {
        var source=WorldProject.read(Path.of("..","content","JAdventure"));
        var definitions=new ArrayList<>(source.definitions());
        var hare=source.resolve(WorldProject.Kind.NPCS,"npc:Settlements/Hare").definition();
        var current=AuthoredStartup.check(source).start("human").population().stream()
                .filter(slot->slot.kind().blueprint().equals(hare.id())).findFirst().orElseThrow();
        assertTrue(current.kind().standardArtwork());

        definitions.removeIf(definition->definition.id().equals(hare.id()));
        var old=hare.data();
        old.remove("model");
        definitions.add(new WorldProject.Definition(hare.kind(),hare.id(),hare.revision(),hare.path(),old));
        var legacy=AuthoredStartup.check(WorldProject.fromDefinitions(definitions)).start("human").population().stream()
                .filter(slot->slot.kind().blueprint().equals(hare.id())).findFirst().orElseThrow();
        assertEquals("hare",legacy.kind().species());
        assertFalse(legacy.kind().standardArtwork());

        definitions.removeLast();
        var mismatched=hare.data().put("model","Assets/Animals/wolf.glb");
        definitions.add(new WorldProject.Definition(hare.kind(),hare.id(),hare.revision(),hare.path(),mismatched));
        var invalid=assertThrows(IOException.class,()->AuthoredStartup.check(WorldProject.fromDefinitions(definitions)));
        assertTrue(invalid.getMessage().contains("Das Tiermodell Assets/Animals/wolf.glb passt nicht zur Rolle"),
                invalid.getMessage());
    }

    /** @param root checked fixture root @return the runtime projection @throws IOException if invalid */
    private static AuthoredStartup read(Path root) throws IOException {
        return AuthoredStartup.check(WorldProject.read(root));
    }

    /** @param root fixture root @param expected diagnostic fragment */
    private static void assertProblem(Path root,String expected) {
        var invalid=assertThrows(IOException.class,()->read(root));
        assertTrue(invalid.getMessage().contains(expected),invalid.getMessage());
    }

    /**
     * @param suffix unique folder for one fixture
     * @param source optional extra source-level fields
     * @param destination optional extra destination-level fields
     * @return complete synthetic authoring root
     * @throws IOException when fixture files cannot be written
     */
    private Path fixture(String suffix,String source,String destination) throws IOException {
        var root=temp.resolve(suffix);
        write(root,"World.json",1,"""
                "name":{"de":"Platzprobe"},"defaultLocale":"de","balance":"balancing:Start","currency":"COPPER"
                """);
        write(root,"Balancing/Start.json",2,"\"partyRadius\":30");
        write(root,"Terrain/Ground.json",3,"""
                "walkable":true,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"FIRM"
                """);
        write(root,"Maps/Shared.json",4,"""
                "size":[64,64],"cellMeters":1,"chunkSize":32,"terrain":"terrain:Ground"
                """);
        write(root,"Races/Human.json",5,"\"name\":{\"de\":\"Mensch\"},\"start\":{\"default\":\"level:Source#Arrival\"}");
        write(root,"Races/Orc.json",6,"\"name\":{\"de\":\"Ork\"},\"start\":{\"default\":\"level:Destination#Arrival\"}");
        write(root,"Levels/Source.json",7,level("Quelle",source));
        write(root,"Levels/Destination.json",8,level("Ziel",destination));
        write(root,"NPCs/Merchant.json",9,"\"name\":{\"de\":\"Händler\"},\"role\":\"MERCHANT\",\"protected\":true,\"aggro\":\"PASSIVE\"");
        write(root,"NPCs/Hare.json",10,"\"name\":{\"de\":\"Hase\"},\"role\":\"HARE\",\"behavior\":\"ROAM_MELEE\",\"aggro\":\"PASSIVE\",\"roam\":2");
        return root;
    }

    /** @param name local label @param extra optional fields @return the authored level fields */
    private static String level(String name,String extra) {
        return """
                "name":{"de":"%s"},"map":"map:Shared","visibility":"PUBLIC",
                "points":{"Arrival":[5,5],"Revival":[7,5],"Gate":[15,15]}
                """.formatted(name)+(extra.isBlank()?"":","+extra);
    }

    /**
     * @param root disposable authoring directory
     * @param path relative definition path
     * @param key synthetic identity suffix
     * @param fields JSON fields after the common metadata
     * @throws IOException on unsuccessful writes
     */
    private static void write(Path root,String path,int key,String fields) throws IOException {
        Path file=root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file,"{\"format\":1,\"id\":\"%s\",\"revision\":1,%s}".formatted(id(key),fields));
    }

    /** @param key fixture suffix @return unique synthetic definition identity */
    private static UUID id(int key) { return new UUID(0xa119000000004000L,Long.MIN_VALUE | key); }
}
