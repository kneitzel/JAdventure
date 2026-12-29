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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises authoring validation and the exact geometry available to the simulation. */
@Tag("JADV-184")
final class AuthoredSafetyTest {
    /** Files written for each example are entirely synthetic. */
    @TempDir Path temp;

    /** Constructed by JUnit. */
    AuthoredSafetyTest() {}

    /**
     * Circle, rectangle and a concave polygon protect closed points and swept movement.
     * @throws IOException on invalid fixture files
     */
    @Test
    void projectsAnExactUnionAndSweptFootprint() throws IOException {
        var root=fixture("shapes","""
                "safeArea":{"center":[6,6],"radius":4},"reviveAt":"Revival",
                "safeAreas":[{"rect":[40,3,44,7]},
                {"polygon":[[15,5],[25,5],[25,8],[20,8],[20,14],[15,14]]}]
                ""","");
        var startup=check(root);
        var level=startup.start("human");
        assertTrue(level.hasProtection());
        assertEquals(new Point(7,6),level.revival());
        assertTrue(level.protectedAt(new Point(2,6)));
        assertFalse(level.protectedAt(new Point(1.99,6)));
        assertTrue(level.protectedAt(new Point(44,7)));
        assertTrue(level.protectedAt(new Point(17,12)));
        assertFalse(level.protectedAt(new Point(23,12)));
        assertTrue(level.protectedSegment(new Point(39,7.6),new Point(45,7.6),.61));
        assertFalse(level.protectedSegment(new Point(39,7.6),new Point(45,7.6),.59));
        assertTrue(level.protectedSegment(new Point(14,12),new Point(21,12),0));
        assertFalse(startup.start("orc").hasProtection());
    }

    /**
     * The settlement declares an exact recovery point and central roles stay protected inside its zone.
     * @throws IOException on invalid fixture files
     */
    @Test
    void validatesRecoveryCentralServicesAndMalformedShapes() throws IOException {
        String zone="\"safeArea\":{\"rect\":[3,3,10,10]}";
        assertProblem(fixture("missing",zone,""),"reviveAt: Schutzzone benötigt");
        assertProblem(fixture("wrong-point",zone+",\"reviveAt\":\"Gate\"",""),"reviveAt: Wiederbelebungspunkt liegt außerhalb");
        assertProblem(fixture("invalid-polygon",zone+"""
                ,"reviveAt":"Revival","safeAreas":[{"polygon":[[12,12],[13,13],[14,14]]}]
                """,""),"safeAreas[0]: Polygon ohne Fläche");
        String protectedLevel=zone+",\"reviveAt\":\"Revival\"";
        assertProblem(fixture("central",protectedLevel+"""
                ,"services":[{"key":"Provider","npc":"npc:Merchant","position":[12,12]}]
                """,""),"services.Provider: Zentraler Dienst liegt außerhalb");
        var outpost=fixture("outpost",protectedLevel+"""
                ,"services":[{"key":"Outpost","npc":"npc:Lookout","position":[12,12]}]
                ""","");
        assertFalse(check(outpost).start("human").protectedAt(new Point(12,12)));
        assertProblem(fixture("unprotected",protectedLevel+"""
                ,"services":[{"key":"Helper","npc":"npc:Helper","position":[9,9]}]
                """,""),"services.Helper: Siedlungsdienst muss friedlich und geschützt sein");
    }

    /**
     * Confined ordinary movement and placement overrides distinguish hostile reach from a later pursuit.
     * @throws IOException on invalid fixture files
     */
    @Test
    void validatesHostileRoamingWithoutTreatingPursuitAsOrdinaryAcquisition() throws IOException {
        String zone="""
                "safeArea":{"rect":[3,3,10,10]},"reviveAt":"Revival",
                "areas":[{"key":"WolfGround","npc":"npc:Wolf","center":[13,10],"radius":1,
                "overrides":{"aggro":"RETALIATE","roam":2.5},"confined":%s,"count":1,"levels":[1],
                "respawn":{"dynamic":false,"seconds":30}}]
                """;
        check(fixture("confined",zone.formatted(true),""));
        assertProblem(fixture("roaming",zone.formatted(false),""),"areas.WolfGround: Gegner-Aufenthaltsbereich berührt");
    }

    /**
     * The portal exception is per exit, and only the authored local margin can relax ordinary acquisition.
     * @throws IOException on invalid fixture files
     */
    @Test
    void checksPerExitClearanceOverridesAndStaticPlacement() throws IOException {
        String enemy="""
                "areas":[{"key":"WolfGround","npc":"npc:Wolf","center":[33,12],"radius":3,
                "confined":true,"count":1,"levels":[1],"respawn":{"dynamic":false,"seconds":30}}]
                """;
        String portal="""
                {"rect":[30,30,31,31],"to":"level:Destination#%s","trigger":"OWN_ENTRY","allowDangerousArrival":%s}
                """;
        String ordinary="\"exit\":"+portal.formatted("Gate",false);
        String accepted="\"exit\":"+portal.formatted("Gate",true);
        var unmarked=fixture("unmarked",ordinary,enemy);
        assertProblem(unmarked,"exit.to: level:Destination#Gate: Levels/Destination.json areas.WolfGround");
        assertProblem(unmarked,"erforderlich sind 10 m");
        check(fixture("exception",accepted,enemy));
        var flat=fixture("named-flat","\"exit\":"+portal.formatted("Arrival",true),enemy);
        write(flat,"Races/Orc.json",6,"\"name\":{\"de\":\"Ork\"},\"start\":{\"default\":\"level:Source#Arrival\"}");
        write(flat,"Levels/Destination.json",8,level("Ziel",enemy).replace("\"Arrival\":[6,6]","\"Arrival\":[23,12]"));
        check(flat);
        assertProblem(fixture("wrong-exit",accepted+",\"exits\":["+portal.formatted("Gate",false)+"]",enemy),"exits[0].to");
        assertProblem(fixture("unwalkable","\"exit\":"+portal.formatted("0,0",true),enemy),
                "exit.to: Ankunftspunkt außerhalb begehbarer Karte");
        check(fixture("closer",ordinary,"\"arrivalClearance\":1.5,"+enemy));
        assertProblem(fixture("farther",ordinary,"\"arrivalClearance\":3.25,"+enemy),"erforderlich sind 3.25 m");
        assertProblem(fixture("flat-default","","\"arrivalClearance\":25,"+enemy),"erforderlich sind 25 m");
        assertProblem(fixture("invalid-clearance",ordinary,"\"arrivalClearance\":0,"+enemy),"arrivalClearance");
        String nearDeparture=enemy.replace("[33,12]","[32,32]");
        assertProblem(fixture("departure",accepted+","+nearDeparture,enemy),"exit.rect: Ausgang berührt den Aggressionsbereich");
    }

    /** @param root synthetic source @return the checked runtime projection @throws IOException if invalid */
    private static AuthoredStartup check(Path root) throws IOException {
        return AuthoredStartup.check(WorldProject.read(root));
    }

    /** @param root synthetic source @param text expected diagnostic fragment */
    private static void assertProblem(Path root,String text) {
        var failure=assertThrows(IOException.class,()->check(root));
        assertTrue(failure.getMessage().contains(text),failure.getMessage());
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
                "name":{"de":"Schutzprobe"},"defaultLocale":"de","balance":"balancing:Start","currency":"COPPER"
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
        write(root,"NPCs/Wolf.json",9,"""
                "name":{"de":"Wolf"},"behavior":"ROAM_MELEE","aggro":"PROXIMITY","radius":5,"roam":2,"chase":20
                """);
        write(root,"NPCs/Merchant.json",10,"\"name\":{\"de\":\"Händler\"},\"role\":\"MERCHANT\",\"protected\":true,\"aggro\":\"PASSIVE\"");
        write(root,"NPCs/Lookout.json",11,"\"name\":{\"de\":\"Wache\"},\"role\":\"LOOKOUT\",\"protected\":true,\"aggro\":\"PASSIVE\"");
        write(root,"NPCs/Helper.json",12,"\"name\":{\"de\":\"Hilfe\"},\"aggro\":\"PASSIVE\"");
        return root;
    }

    /** @param name local label @param extra optional fields @return the authored level fields */
    private static String level(String name,String extra) {
        return """
                "name":{"de":"%s"},"map":"map:Shared","visibility":"PUBLIC",
                "points":{"Arrival":[6,6],"Revival":[7,6],"Gate":[23,12]}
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
        UUID id=new UUID(0xa119000000004000L,Long.MIN_VALUE | key);
        Files.writeString(file,"{\"format\":1,\"id\":\"%s\",\"revision\":1,%s}".formatted(id,fields));
    }
}
