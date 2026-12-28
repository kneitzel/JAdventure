package org.jadv.server;

import de.jadventure.world.WorldCatalog;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.AccountPacket;
import org.jadv.protocol.FieldEdge;
import org.jadv.protocol.Game;
import org.jadv.protocol.Point;
import org.jadv.protocol.Roster;
import org.jadv.protocol.Updates;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises a released offline level using real account authority, travel and stock. */
@Tag("JADV-160") @Tag("JADV-163") @Tag("JADV-164")
final class MapReleaseTest {
    /** Created by JUnit. */
    MapReleaseTest() {}

    /** @param temp disposable database location
     * @throws Exception on test setup or storage failure */
    @Test void released(@TempDir Path temp) throws Exception {
        TestProfiles.run(temp, "JADV_TEST_MAP_PORT", this::run);
    }

    /** @param settings one known isolated storage profile
     * @throws Exception on failed storage or world decoding */
    private void run(Map<String,String> settings) throws Exception {
        Path fixture = Path.of("..", "docs", "examples", "muehlenweg.json");
        var source = WorldCatalog.read(fixture);
        var plan = source.maps().get("ufer");
        var wall = new FieldEdge("hofmauer",10,12,1,"straight-wall",true,true);
        var hidden = new FieldEdge("dahinter",11,12,0,"banner",false,false);
        source.maps().put("ufer",new WorldCatalog.Plan(plan.layout(),plan.anchors(),List.of(wall,hidden)));
        String world = Game.JSON.writeValueAsString(source);
        var db = new Database(settings);
        db.initialize();
        try {
            var accounts = new Accounts(db);
            accounts.create("root", "root-test-password", false, true, false);
            var editor = accounts.create("writer", "editor-test-password", false, false, true);
            var sessions = new Sessions(accounts);
            String author = sessions.login("writer", "editor-test-password", true).token();
            String admin = sessions.login("root", "root-test-password", true).token();
            var map = Map.of("action","check","map","hof","level","frei","source","drachenwiese",
                    "x","17.5","y","20","document",world);
            assertThrows(SecurityException.class, () -> sessions.authorMap(admin, map));
            var checked = sessions.authorMap(author, map);
            assertEquals(1, checked.get("edition"));
            assertNull(sessions.worlds.maps.latest("hof"));
            sessions.authorMap(author, Map.of("action","cancel"));
            assertThrows(IllegalArgumentException.class, () -> sessions.authorMap(author,
                    Map.of("action","apply","draft",checked.get("draft").toString())));
            assertNull(sessions.worlds.maps.latest("hof"));

            var contender = sessions.worlds.maps.check("hof","frei","drachenwiese",new Point(17.5,20),world);
            var second = sessions.authorMap(author,map);
            sessions.authorMap(author,Map.of("action","apply","draft",second.get("draft").toString()));
            assertThrows(IllegalArgumentException.class, () -> sessions.worlds.maps.apply(editor,contender,2L));
            assertEquals(1,sessions.worlds.maps.latest("hof").revision());
            assertThrows(IllegalArgumentException.class, () -> sessions.worlds.maps.check(
                    "bad", "absent", "drachenwiese", new Point(17.5,20), world));
            assertTrue(sessions.worlds.maps.entrances("drachenwiese").stream().noneMatch(entry -> entry.map().equals("bad")));

            String game = sessions.login("writer","editor-test-password",false).token();
            var hero = sessions.roster(game,"create",Roster.command("Mira","human",null).choose("mage")).heroes().getFirst();
            sessions.roster(game,"enter",Roster.command("","",hero.id()));
            var area = sessions.worlds.area(hero.id());
            area.party().intervene("teleport",hero.id().toString(),new Point(17.5,20),"",change -> {});
            sessions.roster(game,"journey",Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero.id()));
            var loaded = sessions.worlds.area(hero.id());
            assertEquals("hof",loaded.party().level());
            assertEquals(new Point(9,12.5),sessions.worlds.location(hero.id()).point());
            var request = AccountPacket.command(1,"frame","","","","");
            var fresh = sessions.play(game,request,new Updates());
            var viewer = new Updates();
            viewer.apply(AccountPacket.decode(request.withPlay(fresh).encode(),true).play());
            assertEquals(List.of(wall),viewer.terrain().edges());
            assertFalse(viewer.terrain().live(10,12));
            assertTrue(db.transaction(ItemLedger::load).stock().spawns().containsKey("@map/hof/beute"));

            var revised = sessions.authorMap(author,map);
            assertEquals(2,revised.get("edition"));
            sessions.authorMap(author,Map.of("action","apply","draft",revised.get("draft").toString()));
            assertSame(loaded,sessions.worlds.load("hof"));
            assertEquals(1,loaded.authored().revision());
            sessions.roster(game,"journey",Roster.command(UUID.randomUUID().toString(),"hof",hero.id()));
            assertEquals("drachenwiese",sessions.worlds.location(hero.id()).level());
            assertEquals(2,sessions.worlds.maps.latest("hof").revision());
        } finally {
            db.release();
        }
    }
}
