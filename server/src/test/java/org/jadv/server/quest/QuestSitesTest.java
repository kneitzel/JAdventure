package org.jadv.server.quest;

import de.jadventure.world.adapter.file.WorldCatalog;
import de.jadventure.world.simulation.facade.Zone;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.QuestFlower;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.TestProfiles;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises authoring, personal views and durable quest collection without touching item stock. */
@Tag("JADV-162")
final class QuestSitesTest {
    /** Test fixture story name. */
    private static final String STORY="blumenweg";
    /** Normal form of a site checked by the authoring parser. */
    private static final String OBJECTIVE="GATHER:rose";
    /** The site anchor next to both collectors. */
    private static final Point FLOWER=new Point(9,12.5);
    /** Local place of the public map entrance. */
    private static final Point ENTRANCE=new Point(17.5,20);

    /** Created by JUnit. */
    QuestSitesTest() {}

    /** @param temp disposable database location
     * @throws Exception on test setup or storage failure */
    @Test void personalAccountOffer(@TempDir Path temp) throws Exception {
        TestProfiles.run(temp,"JADV_TEST_QUEST_SITE_PORT",this::account);
    }

    /** @return an original flower fixture based on the shipped editable Mill Road
     * @throws Exception on unavailable fixture */
    private static String world() throws Exception {
        var path=Path.of("..","docs","examples","muehlenweg.json");
        return Files.readString(path).replace("\"spawns\": {\"beute\":", """
                "spawns": {"rose": {"typeId": "quest-flower", "at": "west", "personal": {
                    "quest": "blumenweg", "phase": "sammeln", "action": "rose"}},
                    "rose-zwei": {"typeId": "quest-flower", "at": "sued", "personal": {
                    "quest": "blumenweg", "phase": "sammeln", "action": "rose"}}, "beute":
                """);
    }

    /** @param settings one verified isolated database profile
     * @throws Exception on loss of persistence or fixture */
    private void account(Map<String,String> settings) throws Exception {
        var db=new Database(settings);
        db.initialize();
        try {
            var accounts=new Accounts(db);
            var user=accounts.create("author","flower-test-author",false,false,true);
            accounts.create("robin","personal-robin-fixture",false,false,false);
            accounts.create("mira","personal-mira-fixture",false,false,false);
            accounts.create("tess","personal-tess-fixture",false,false,false);
            var sessions=new Sessions(accounts);
            var maps=sessions.getWorlds().getMaps();
            var document=world();
            assertThrows(IllegalArgumentException.class,()->maps.check("blumenhof","frei","drachenwiese",ENTRANCE,
                    document.replace("blumenweg","unbekannt")));
            maps.apply(user,maps.check("blumenhof","frei","drachenwiese",ENTRANCE,document),System.currentTimeMillis());
            var robin=entrant(sessions,"robin","Robin",new Point(8,12.5));
            var mira=entrant(sessions,"mira","Mira",new Point(9.8,12.5));
            var nobody=entrant(sessions,"tess","Tess",new Point(10.8,12.5));
            sessions.social(robin.token,org.jadv.protocol.extension.Wizard.data("action","invite","name","Tess"));
            var invite=org.jadv.protocol.extension.Wizard.rows(sessions.social(nobody.token,org.jadv.protocol.extension.Wizard.data("action","read")),"offers").getFirst();
            sessions.social(nobody.token,org.jadv.protocol.extension.Wizard.data("action","accept","key",org.jadv.protocol.extension.Wizard.text(invite,"key")));
            assertNull(flower(frame(sessions,nobody)));
            assertTrue(sessions.belongings(robin.token,org.jadv.protocol.extension.Wizard.data("action","journal","page",0))
                    .getFieldsOrThrow("flowerWalk").getBoolValue());
            var first=accept(db,sessions,robin);
            var second=accept(db,sessions,mira);
            var before=frame(sessions,robin);
            var robinFlower=flower(before);
            var miraFlower=flower(frame(sessions,mira));
            assertNotNull(robinFlower);
            assertNotNull(miraFlower);
            assertNotEquals(robinFlower,miraFlower);
            assertFalse(frame(sessions,mira).ground().containsKey(robinFlower));
            assertFalse(frame(sessions,nobody).ground().containsKey(robinFlower));
            assertThrows(IllegalArgumentException.class,()->take(sessions,mira,robinFlower));
            assertEquals(0,run(db,mira.id).count(OBJECTIVE));
            take(sessions,robin,robinFlower);
            take(sessions,robin,robinFlower);
            assertNull(flower(frame(sessions,robin)));
            assertEquals(miraFlower,flower(frame(sessions,mira)));
            assertEquals(1,run(db,robin.id).count(OBJECTIVE));
            assertEquals(second.id(),run(db,mira.id).id());
            assertEquals(0,run(db,mira.id).count(OBJECTIVE));
            assertEquals(before.inventory(),frame(sessions,robin).inventory());
            assertTrue(db.transaction(ItemLedger::load).stock().pieces().values().stream()
                    .noneMatch(item->QuestFlower.TYPE.equals(item.typeId())));

            sessions.roster(robin.token,"leave",Roster.EMPTY);
            sessions.roster(robin.token,"enter",Roster.command("","",robin.id));
            assertNull(flower(frame(sessions,robin)));
            assertEquals(first.id(),run(db,robin.id).id());
            db.transaction(c->Quests.save(c,Quests.open(c,robin.id,STORY).end(Quests.Status.ABANDONED)));
            accept(db,sessions,robin);
            sessions.roster(robin.token,"leave",Roster.EMPTY);
            sessions.roster(robin.token,"enter",Roster.command("","",robin.id));
            assertNotEquals(robinFlower,flower(frame(sessions,robin)));
            assertThrows(IllegalArgumentException.class,()->take(sessions,robin,robinFlower));
            assertEquals(0,run(db,robin.id).count(OBJECTIVE));
            take(sessions,robin,flower(frame(sessions,robin)));
            sessions.getWorlds().party(robin.id).intervene("teleport",robin.id.toString(),new Point(8.4,14.1),"",change->{});
            String other=frame(sessions,robin).types().entrySet().stream()
                    .filter(row->QuestFlower.TYPE.equals(row.getValue())).map(Map.Entry::getKey).findFirst().orElseThrow();
            take(sessions,robin,other);
            var finished=run(db,robin.id);
            assertEquals(Quests.Status.READY,finished.status());
            var order=org.jadv.protocol.extension.Wizard.data("action","journal","page",0,"mode","finish-flower-walk","key",finished.id().toString());
            assertTrue(sessions.belongings(robin.token,order).getFieldsOrThrow("flowerWalk").getBoolValue());
            sessions.belongings(robin.token,order);
            assertNull(run(db,robin.id));
        } finally {
            db.release();
        }
    }

    /** @param token account session
     * @param id verified hero */
    private record Visitor(String token,UUID id) {}

    /** @param sessions world service
     * @param login test account name
     * @param name test character name
     * @param at standing point near the test flower
     * @return the controlling visit */
    private static Visitor entrant(Sessions sessions,String login,String name,Point at) {
        String token=sessions.login(login,"personal-"+login+"-fixture",false).token();
        var hero=sessions.roster(token,"create",Roster.command(name,"human",null).choose("mage")).heroes().getFirst();
        sessions.roster(token,"enter",Roster.command("","",hero.id()));
        sessions.getWorlds().party(hero.id()).intervene("teleport",hero.id().toString(),ENTRANCE,"",change->{});
        sessions.roster(token,"journey",Roster.command(UUID.randomUUID().toString(),"drachenwiese",hero.id()));
        sessions.getWorlds().party(hero.id()).intervene("teleport",hero.id().toString(),at,"",change->{});
        return new Visitor(token,hero.id());
    }

    /** @param db world database
     * @param sessions controlling service
     * @param visitor authenticated journal user
     * @return started test run
     * @throws Exception on storage failure */
    private static Quests.Run accept(Database db,Sessions sessions,Visitor visitor) throws Exception {
        var key=UUID.randomUUID();
        var order=org.jadv.protocol.extension.Wizard.data("action","journal","page",0,"mode","accept-flower-walk","key",key.toString());
        assertFalse(sessions.belongings(visitor.token,order).getFieldsOrThrow("flowerWalk").getBoolValue());
        sessions.belongings(visitor.token,order);
        var accepted=run(db,visitor.id);
        assertEquals(key,accepted.id());
        return accepted;
    }

    /** @param db world database
     * @param hero owner
     * @return current confirmed personal progress
     * @throws Exception on storage failure */
    private static Quests.Run run(Database db,UUID hero) throws Exception {
        return db.transaction(c->Quests.open(c,hero,STORY));
    }

    /** @param sessions world authority
     * @param who controlled visit
     * @return freshly filtered personal projection */
    private static Frame frame(Sessions sessions,Visitor who) {
        return sessions.play(who.token,AccountPacket.command(1,"frame","","","",""),new Updates()).frame();
    }

    /** @param frame personal projection
     * @return released reference at the fixture location */
    private static String flower(Frame frame) {
        return frame.ground().entrySet().stream().filter(entry->FLOWER.equals(entry.getValue())
                && QuestFlower.TYPE.equals(frame.types().get(entry.getKey()))).map(Map.Entry::getKey).findFirst().orElse(null);
    }

    /** @param sessions world authority
     * @param who controlled visit
     * @param site chosen reference */
    private static void take(Sessions sessions,Visitor who,String site) {
        var gather=new Command("gather",UUID.randomUUID().toString(),site,0,0);
        sessions.play(who.token,AccountPacket.command(1,"play","","","","").withPlay(Play.request(gather,0)),new Updates());
    }

    /** @param temp local preview save
     * @throws Exception on authoring or local save failure */
    @Test void localPreview(@TempDir Path temp) throws Exception {
        var level=WorldCatalog.parse(world()).resolve().level("frei");
        try (var zone=new Zone(temp,1937,Clock.systemUTC(),level,"Robin=blumenweg:sammeln")) {
            zone.join("Robin");
            zone.join("Mira");
            var id=flower(zone.view("Robin"));
            assertNotNull(id);
            assertNull(flower(zone.view("Mira")));
            zone.command("Mira",new Command("gather",UUID.randomUUID().toString(),id,0,0));
            assertNotNull(flower(zone.view("Robin")));
            zone.command("Robin",new Command("gather",UUID.randomUUID().toString(),id,0,0));
            assertNull(flower(zone.view("Robin")));
            assertTrue(zone.view("Robin").inventory().isEmpty());
            assertNull(zone.findItem(id).orElse(null));
        }
    }
}
