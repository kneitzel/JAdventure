package org.jadv.server.account;

import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import de.jadventure.world.simulation.facade.Party;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.Vocation;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exercises durable offline creation independently of the checkpoint and simulation. */
@Tag("JADV-172")
final class HeroStartsTest {
    /** Disposable authoring trees, packages, and database for each test. */
    @TempDir Path temp;

    /** Constructed by JUnit. */
    HeroStartsTest() {}

    /**
     * Each form and vocation has one start, while old assignments and pre-update defaults survive a release.
     * @throws Exception on test content, database or character setup failure
     */
    @Test
    void persistsEveryCombinationAndKeepsOriginalBirthAfterEditionChange() throws Exception {
        var first=snapshot(1,null,"level:Human#Arrival","\"class:Mage\":\"level:Study#Desk\"");
        var old=AuthoredStartup.load(first);
        var database=new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2",
                "JADV_ACCOUNT_LEVEL","jadventure","JADV_DB_PATH",temp.resolve("births").toString()));
        database.migrate();
        try {
            boolean installed=database.transaction(connection->WorldContentStore.initialize(connection,first));
            assertTrue(installed);
            var accounts=new Accounts(database);
            var births=new HeroStarts(database);
            var earlier=accounts.create("earlier",Passwords.token(),false,false,false).id();
            var migrated=accounts.getHeroes().create(earlier,"EarlierMage","human","mage",BodyForm.HUMAN_FEMALE);
            assertNull(births.load(migrated.id()));
            database.transaction(connection->{ HeroStarts.backfill(connection,old); return null; });
            assertBirth(births.load(migrated.id()),old.start("human"));

            UUID oldMage=null;
            for (var form : BodyForm.values()) {
                var owner=accounts.create("player"+form.ordinal(),Passwords.token(),false,false,false).id();
                for (var vocation : Vocation.HUMAN) {
                    var hero=accounts.getHeroes().create(owner,"Trial"+form.ordinal()+vocation.key(),
                            form.race(),vocation.key(),form,old);
                    var expected=form.race().equals("human") && vocation.key().equals("mage")
                            ? old.start("human","mage") : old.start(form.race());
                    assertEquals(form,hero.form());
                    assertEquals(vocation.key(),hero.vocation());
                    assertBirth(births.load(hero.id()),expected);
                    assertNull(accounts.getPositions().load(hero.id()));
                    if (form==BodyForm.HUMAN_MALE && vocation.key().equals("mage")) oldMage=hero.id();
                }
            }
            assertNotNull(oldMage);
            var original=births.load(oldMage);
            assertEquals(new Point(8.125,7.625),original.point());
            assertEquals(Math.nextDown(360.0),original.facing().doubleValue());
            assertEquals("authored-"+id(8),original.level());
            assertEquals(new Point(4,6),old.start("human").revival());

            var next=snapshot(2,old.fingerprint(),"level:Human#Arrival","\"class:Mage\":\"level:Human#9.25,8.5\"");
            var effective=AuthoredStartup.load(next);
            database.transaction(connection->{
                HeroStarts.lockAndCheck(connection,old);
                WorldContentStore.archive(connection,next);
                WorldContentStore.select(connection,next);
                HeroStarts.backfill(connection,effective);
                return null;
            });
            assertNotNull(effective.level(original.level()));
            assertNull(effective.level(original.level()).start());
            var newcomer=accounts.getHeroes().create(earlier,"NewMage","human","mage",BodyForm.HUMAN_FEMALE,effective);
            assertBirth(births.load(newcomer.id()),effective.start("human","mage"));
            assertEquals(new Point(9.25,8.5),births.load(newcomer.id()).point());
            assertEquals(original,births.load(oldMage));
            assertBirth(births.load(migrated.id()),old.start("human"));
            assertThrows(IllegalStateException.class,()->accounts.getHeroes().create(earlier,"StaleMage","human",
                    "mage",BodyForm.HUMAN_FEMALE,old));
            assertEquals(2,accounts.getHeroes().list(earlier).size());
        } finally {
            database.release();
        }
    }

    /**
     * A figure from a formerly assigned public level can resume there without a historical travel receipt.
     * @throws Exception on test content, database or character setup failure
     */
    @Test
    void migratesOnlyTheOldSavedRouteOfAnExistingCharacter() throws Exception {
        var original=snapshot(1,null,"level:Study#Desk","");
        var oldEdition=AuthoredStartup.load(original);
        var updated=snapshot(2,oldEdition.fingerprint(),"level:Human#Arrival","");
        var active=AuthoredStartup.load(updated);
        var database=new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2",
                "JADV_ACCOUNT_LEVEL","jadventure","JADV_DB_PATH",temp.resolve("previous-level").toString()));
        database.migrate();
        try {
            database.transaction(connection->WorldContentStore.initialize(connection,original));
            var accounts=new Accounts(database);
            var births=new HeroStarts(database);
            String password=Passwords.token();
            var owner=accounts.create("early",password,false,false,false).id();
            var old=accounts.getHeroes().create(owner,"Early","human","warrior");
            var former=oldEdition.start("human");
            var checkpoint=new Party.Location(former.key(),former.start());
            accounts.getPositions().save(Map.of(old.id(),checkpoint));
            assertFalse(accounts.getJourneys().visited(old.id(),former.key()));
            database.transaction(connection->{
                HeroStarts.lockAndCheck(connection,oldEdition);
                WorldContentStore.archive(connection,updated);
                WorldContentStore.select(connection,updated);
                HeroStarts.backfill(connection,active);
                return null;
            });

            assertEquals(checkpoint,accounts.getPositions().load(old.id()));
            assertBirth(births.load(old.id()),active.start("human"));
            assertEquals(former.key(),births.previousLevel(old.id()));
            var newHero=accounts.getHeroes().create(owner,"Later","human","warrior",BodyForm.HUMAN_MALE,active);
            accounts.getPositions().save(Map.of(newHero.id(),checkpoint));
            database.transaction(connection->{ HeroStarts.backfill(connection,active); return null; });
            assertNull(births.previousLevel(newHero.id()));

            var sessions=new Sessions(accounts,Clock.systemUTC());
            sessions.start();
            try {
                var token=sessions.login("early",password,false).token();
                sessions.roster(token,"enter",Roster.command("","",old.id()));
                assertEquals(checkpoint,sessions.getWorlds().location(old.id()));
                sessions.roster(token,"leave",Roster.EMPTY);
                sessions.roster(token,"enter",Roster.command("","",newHero.id()));
                assertEquals(new Party.Location(active.start("human").key(),active.start("human").start()),
                        sessions.getWorlds().location(newHero.id()));
                sessions.roster(token,"leave",Roster.EMPTY);
            } finally {
                sessions.halt();
            }
            assertEquals(former.key(),births.previousLevel(old.id()));
        } finally {
            database.release();
        }
    }

    /**
     * Aliases of the same class must not declare two competing starts, and static invalid starts fail checking.
     * @throws Exception on test content setup failure
     */
    @Test
    void rejectsDuplicateClassAliasesAndStaticInvalidPlacements() throws Exception {
        var duplicate=fixture(1,"level:Human#Arrival","\"class:Mage\":\"level:Study#Desk\",\"Mage\":\"level:Human#4,6\"");
        assertTrue(assertThrows(IOException.class,()->AuthoredStartup.check(WorldProject.read(duplicate)))
                .getMessage().contains("Mehrere Startpunkte für dieselbe Klasse"));
        var blocked=fixture(2,"level:Human#Arrival","\"class:Mage\":\"level:Study#0,0\"");
        assertTrue(assertThrows(IOException.class,()->AuthoredStartup.check(WorldProject.read(blocked)))
                .getMessage().contains("Startpunkt außerhalb begehbarer Karte"));
    }

    /**
     * @param actual persisted decision
     * @param expected effective assignment at creation
     */
    private static void assertBirth(HeroStarts.Start actual,AuthoredStartup.Level expected) {
        assertEquals(new HeroStarts.Start(expected.key(),expected.start(),expected.facing()),actual);
    }

    /**
     * @param revision authored revision
     * @param base preceding active package digest
     * @param humanStart level reference for the human default
     * @param override class map entries for the human start
     * @return checked full package of synthetic content
     * @throws IOException on invalid or unwritable content
     */
    private ContentPackage.Snapshot snapshot(int revision,String base,String humanStart,String override) throws IOException {
        var output=temp.resolve("pack"+revision);
        ContentPackage.export(fixture(revision,humanStart,override),output,base,Set.of(),Map.of());
        return ContentPackage.snapshot(output,Map.of());
    }

    /**
     * @param revision authored revision
     * @param humanStart level reference for the human default
     * @param override class map entries for the human start
     * @return directory with three public levels and alternate points
     * @throws IOException when the fixture cannot be prepared
     */
    private Path fixture(int revision,String humanStart,String override) throws IOException {
        var root=temp.resolve("world"+revision);
        write(root,"World.json",1,revision,"""
                "name":{"de":"Figurenprobe"},"defaultLocale":"de","balance":"balancing:Start","currency":"COPPER"
                """);
        write(root,"Balancing/Start.json",2,1,"\"partyRadius\":30");
        write(root,"Terrain/Ground.json",3,1,"""
                "walkable":true,"speedFactor":1,"blocksVision":false,"noise":1,"surface":"FIRM"
                """);
        write(root,"Maps/Shared.json",4,1,"""
                "size":[16,16],"cellMeters":1,"chunkSize":16,"terrain":"terrain:Ground"
                """);
        write(root,"Races/Human.json",5,revision,"""
                "name":{"de":"Mensch"},"start":{"default":"%s","byClass":{%s}}
                """.formatted(humanStart,override));
        write(root,"Races/Orc.json",6,1,"""
                "name":{"de":"Ork"},"start":{"default":"level:Orc#Arrival"}
                """);
        write(root,"Levels/Human.json",7,1,"""
                "name":{"de":"Dorf"},"map":"map:Shared","visibility":"PUBLIC",
                "points":{"Arrival":[4,5],"Revival":[4,6]},"reviveAt":"Revival"
                """);
        write(root,"Levels/Study.json",8,1,"""
                "name":{"de":"Studierstube"},"map":"map:Shared","visibility":"PUBLIC",
                "points":{"Desk":{"position":[8.125,7.625],"facing":359.9999999999999999}}
                """);
        write(root,"Levels/Orc.json",9,1,"""
                "name":{"de":"Orklager"},"map":"map:Shared","visibility":"PUBLIC","points":{"Arrival":[7,5]}
                """);
        write(root,"Classes/Mage.json",10,1,"\"name\":{\"de\":\"Magier\"}");
        return root;
    }

    /**
     * @param root disposable authoring directory
     * @param path relative definition path
     * @param identity deterministic definition identity suffix
     * @param revision owned definition revision
     * @param fields JSON fields after the common metadata
     * @throws IOException on an unsuccessful write
     */
    private static void write(Path root,String path,int identity,int revision,String fields) throws IOException {
        var file=root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file,"{\"format\":1,\"id\":\"%s\",\"revision\":%d,%s}".formatted(id(identity),revision,fields));
    }

    /** @param key fixture suffix @return stable synthetic identity */
    private static UUID id(int key) { return new UUID(0xa119000000004000L,Long.MIN_VALUE | key); }
}
