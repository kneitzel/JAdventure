package org.jadv.server.content.projection;

import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.jadv.protocol.terrain.Point;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests level-local authored exits before handing accepted motion to durable travel. */
@Tag("JADV-185")
@Tag("JADV-186")
final class AuthoredPassagesTest {
    /** All authoring fixtures are synthetic and local. */
    @TempDir Path temp;

    /** Constructed by JUnit. */
    AuthoredPassagesTest() {}

    /**
     * A swept movement from outside can enter, but arrival or departure from inside cannot bounce back.
     * @throws IOException on invalid test content
     */
    @Test
    void selectsOwnEntriesInDeterministicOrderWithExactDestinations() throws IOException {
        var root=fixture("own-entry","\"arrivalQuiet\":{\"waitMillis\":0,\"durationMillis\":4500}");
        var startup=AuthoredStartup.check(WorldProject.read(root));
        var source=startup.start("human");
        var destination=startup.start("orc");
        assertTrue(source.hasPassages());
        assertTrue(startup.level(source.key()).hasPassages());
        assertTrue(destination.hasPassages());
        assertEquals(new AuthoredStartup.Quiet(1000,3000,30000),source.quiet());
        assertEquals(new AuthoredStartup.Quiet(0,4500,30000),destination.quiet());

        var through=source.passage(new Point(9,12),new Point(16,12));
        assertEquals(new AuthoredStartup.Passage(destination.key(),new Point(49.125,48.5),137.5),through);
        assertNull(source.passage(new Point(13.5,12),new Point(16,12)));
        assertNull(source.passage(new Point(12,12),new Point(9,12)));
        assertNull(source.passage(new Point(13,12),new Point(13,12)));
        assertNull(source.passage(new Point(9,9),new Point(16,9)));
        assertEquals(new AuthoredStartup.Passage(destination.key(),new Point(48.875,51.25),null),
                source.passage(new Point(14.5,9),new Point(14.5,15)));

        var outside=new Point(46,48.5);
        assertNull(destination.passage(through.landing(),outside));
        var returnPassage=destination.passage(outside,through.landing());
        assertNotNull(returnPassage);
        assertEquals(new AuthoredStartup.Passage(source.key(),new Point(10.5,12.25),269.875),returnPassage);
    }

    /**
     * Optional interval overrides respect the actual integer range used by the server.
     * @throws IOException when synthetic authoring data cannot be written
     */
    @Test
    void rejectsNegativeFractionalAndUnrepresentableArrivalTiming() throws IOException {
        invalidQuiet("negative","\"waitMillis\":-1","waitMillis");
        invalidQuiet("no-duration","\"durationMillis\":0","durationMillis");
        invalidQuiet("fractional","\"durationMillis\":1.25","durationMillis");
        invalidQuiet("overflow","\"cooldownMillis\":9223372036854775808","cooldownMillis");
    }

    /** A local move cannot be published as a journey back into the same active level.
     * @throws IOException on an unsuccessful fixture write */
    @Test
    void refusesAnExitToTheSameLevelBeforeRuntime() throws IOException {
        var root=fixture("self","\"arrivalQuiet\":{\"waitMillis\":0}");
        var source=root.resolve("Levels/Source.json");
        Files.writeString(source,Files.readString(source).replace("level:Destination#Landing","level:Source#Arrival"));
        var failure=assertThrows(IOException.class,()->AuthoredStartup.check(WorldProject.read(root)));
        assertTrue(failure.getMessage().contains("anderes Zielgebiet"),failure.getMessage());
    }

    /**
     * @param suffix unique folder for one fixture
     * @param interval one invalid timing field
     * @param location the invalid field in the diagnostic
     * @throws IOException when synthetic authoring data cannot be written
     */
    private void invalidQuiet(String suffix,String interval,String location) throws IOException {
        var root=fixture(suffix,"\"arrivalQuiet\":{"+interval+"}");
        var invalid=assertThrows(IOException.class,()->AuthoredStartup.check(WorldProject.read(root)));
        assertTrue(invalid.getMessage().contains(location),invalid.getMessage());
    }

    /**
     * @param name unique fixture directory
     * @param quiet effective destination arrival timing fields
     * @return complete two-level authoring root
     * @throws IOException when the fixture cannot be prepared
     */
    private Path fixture(String name,String quiet) throws IOException {
        var root=temp.resolve(name);
        write(root,"World.json",1,"""
                "name":{"de":"Übergangsprobe"},"defaultLocale":"de","balance":"balancing:Start","currency":"COPPER"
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
        write(root,"Levels/Source.json",7,"""
                "name":{"de":"Quelle"},"map":"map:Shared","visibility":"PUBLIC",
                "points":{"Arrival":[6,6],"Return":{"position":[10.5,12.25],"facing":269.875}},
                "exit":{"rect":[12,10,14,14],"to":"level:Destination#Landing","trigger":"OWN_ENTRY"},
                "exits":[{"rect":[13,10,15,14],"to":"level:Destination#48.875,51.25","trigger":"OWN_ENTRY"}]
                """);
        write(root,"Levels/Destination.json",8,"""
                "name":{"de":"Ziel"},"map":"map:Shared","visibility":"PUBLIC",
                "points":{"Arrival":[6,6],"Landing":{"position":[49.125,48.5],"facing":137.5}},
                "exit":{"rect":[47,47,50,50],"to":"level:Source#Return","trigger":"OWN_ENTRY"},
                """+quiet);
        return root;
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
        UUID id=new UUID(0xa119000000004000L,Long.MIN_VALUE | key);
        Files.writeString(file,"{\"format\":1,\"id\":\"%s\",\"revision\":1,%s}".formatted(id,fields));
    }
}
