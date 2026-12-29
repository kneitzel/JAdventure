package org.jadv.server.travel;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jadv.protocol.codec.AccountPacket;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.extension.Wizard;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Command;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.model.BodyForm;
import org.jadv.protocol.model.QuestFlower;
import org.jadv.protocol.sync.Updates;
import org.jadv.protocol.terrain.Point;
import org.jadv.server.TestProfiles;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.inventory.ItemLedger;
import org.jadv.server.quest.Quests;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** The authored courtyard through real local account publication, private travel and command authority. */
@Tag("JADV-157") @Tag("JADV-158") @Tag("JADV-159") @Tag("JADV-160") @Tag("JADV-161") @Tag("JADV-162") @Tag("JADV-163") @Tag("JADV-165") @Tag("JADV-166") @Tag("JADV-167")
final class CourtyardTest {
    /** Controlled real time around the end of the run. */
    private static final class CourtyardClock extends java.time.Clock {
        /** Current wall time. */
        private long now=1_000_000L;
        /** @param elapsed simulated elapsed wall time between commands */
        void advance(long elapsed) { now+=elapsed; }
        @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
        @Override public java.time.Clock withZone(java.time.ZoneId zone) { return java.time.Clock.fixed(instant(),zone); }
        @Override public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(now); }
    }

    /** Same editable file used by the desktop and packaged demo checks. */
    private static final Path FILE = Path.of("..","docs","examples","hofanlage.json");
    /** Existing public departure map. */
    private static final String MEADOW = "drachenwiese";
    /** One ordinary gate into the public courtyard. */
    private static final Point OUTSIDE = new Point(17.5,20);
    /** One ordinary entrance into the private dungeon. */
    private static final Point STAIRS = new Point(9.5,11.5);
    /** A separate entrance on the other side of the hall. */
    private static final Point SPECIAL = new Point(17.5,12.5);
    /** Origin-side position beside the locked door. */
    private static final Point APPROACH = new Point(10.43,7.5);
    /** First personally collectible flower south of the last chamber. */
    private static final Point FLOWER = new Point(13.5,7.5);
    /** Expected stable quest objective. */
    private static final String ROSES = "GATHER:rose";

    /** Created by JUnit. */
    CourtyardTest() {}

    /**
     * @param data new private world directory
     * @throws Exception on failed storage, travel or use of the authored map
     */
    @Test void firstCourtyardVisit(@TempDir Path data) throws Exception {
        TestProfiles.run(data,"JADV_TEST_COURTYARD_PORT",this::account);
    }

    /**
     * @param settings one verified empty account store
     * @throws Exception on failed account scenario
     */
    private void account(Map<String,String> settings) throws Exception {
        var document = Files.readString(FILE);
        var db = new Database(settings);
        db.initialize();
        try {
            var accounts = new Accounts(db);
            accounts.create("hofmeister","courtyard-editor-fixture",false,false,true);
            var visitors = List.of(
                    new Visitor("robin","Robin",BodyForm.HUMAN_FEMALE,"mage"),
                    new Visitor("mira","Mira",BodyForm.ORC_MALE,"warrior"),
                    new Visitor("jasmin","Jasmin",BodyForm.HUMAN_MALE,"warrior"),
                    new Visitor("enja","Enja",BodyForm.ORC_FEMALE,"mage"));
            for (var visitor : visitors) accounts.create(visitor.login,visitor.password(),false,false,false);
            var time=new CourtyardClock();
            var sessions = new Sessions(accounts,time);
            String author = sessions.login("hofmeister","courtyard-editor-fixture",true).token();
            release(sessions,author,document,"hof","hof",MEADOW,OUTSIDE,false);
            release(sessions,author,document,"hof-verlies","verlies","hof",STAIRS,true);
            for (var visitor : visitors) visitor.enter(sessions);
            var robin = visitors.get(0);
            var mira = visitors.get(1);
            var jasmin = visitors.get(2);
            var enja = visitors.get(3);
            group(sessions,robin,mira);
            group(sessions,jasmin,enja);

            enterCourtyard(sessions,robin,OUTSIDE);
            enterCourtyard(sessions,mira,new Point(18.5,20));
            enterCourtyard(sessions,jasmin,OUTSIDE);
            enterCourtyard(sessions,enja,new Point(18.5,20));
            enterDungeon(sessions,robin,STAIRS);
            enterDungeon(sessions,mira,SPECIAL);
            enterDungeon(sessions,jasmin,STAIRS);
            enterDungeon(sessions,enja,SPECIAL);

            var first = sessions.getWorlds().area(robin.id()).run();
            var other = sessions.getWorlds().area(jasmin.id()).run();
            assertEquals(first.id(),sessions.getWorlds().area(mira.id()).run().id());
            assertEquals(other.id(),sessions.getWorlds().area(enja.id()).run().id());
            assertNotEquals(first.id(),other.id());
            assertEquals(STAIRS,sessions.getWorlds().getRuns().bound(robin.id(),"hof-verlies").entry().point());
            assertEquals(SPECIAL,sessions.getWorlds().getRuns().bound(mira.id(),"hof-verlies").entry().point());
            assertAppearance(frame(sessions,robin),robin,mira);
            assertAppearance(frame(sessions,mira),mira,robin);
            assertTrue(frame(sessions,robin).actors().stream().noneMatch(a -> a.name().equals(jasmin.name)));

            String key = item(frame(sessions,robin),"ornate-key",null);
            String separateKey = item(frame(sessions,jasmin),"ornate-key",null);
            assertNotNull(key);
            assertNotNull(separateKey);
            assertNotEquals(key,separateKey);
            command(sessions,robin,"take",key,null);
            settle(sessions,() -> frame(sessions,robin).inventory().contains(key));
            move(sessions,robin,APPROACH);
            var beyond = new Point(11.5,7.5);
            assertFalse(sessions.getWorlds().party(robin.id()).portalReachable(robin.id(),beyond,2));
            command(sessions,robin,"open-door","verliestuer",null);
            assertFalse(frame(sessions,robin).inventory().contains(key));
            assertTrue(sessions.getWorlds().party(robin.id()).portalReachable(robin.id(),beyond,2));
            assertFalse(door(sessions,mira).blocksMovement());
            assertTrue(door(sessions,jasmin).blocksMovement());
            assertTrue(frame(sessions,jasmin).ground().containsKey(separateKey));

            accept(sessions,robin);
            accept(sessions,mira);
            move(sessions,robin,FLOWER);
            move(sessions,mira,new Point(12.5,7.5));
            var firstFlower = item(frame(sessions,robin),QuestFlower.TYPE,FLOWER);
            var secondFlower = item(frame(sessions,mira),QuestFlower.TYPE,FLOWER);
            assertNotNull(firstFlower);
            assertNotNull(secondFlower);
            assertNotEquals(firstFlower,secondFlower);
            assertFalse(frame(sessions,mira).ground().containsKey(firstFlower));
            assertThrows(IllegalArgumentException.class,() -> command(sessions,mira,"gather",firstFlower,null));
            command(sessions,robin,"gather",firstFlower,null);
            assertNull(item(frame(sessions,robin),QuestFlower.TYPE,FLOWER));
            assertEquals(secondFlower,item(frame(sessions,mira),QuestFlower.TYPE,FLOWER));
            assertEquals(1,db.transaction(c -> Quests.open(c,robin.id(),"blumenweg")).count(ROSES));
            assertEquals(0,db.transaction(c -> Quests.open(c,mira.id(),"blumenweg")).count(ROSES));
            command(sessions,mira,"gather",secondFlower,null);
            assertEquals(1,db.transaction(c -> Quests.open(c,mira.id(),"blumenweg")).count(ROSES));
            assertTrue(db.transaction(ItemLedger::load).stock().pieces().values().stream()
                    .noneMatch(piece -> QuestFlower.TYPE.equals(piece.typeId())));
            rememberedDoor(sessions,db,robin,first.id(),other.id());
            move(sessions,robin,FLOWER);
            assertTrue(stage(sessions,mira,"verliestuer"));
            assertFalse(stage(sessions,jasmin,"verliestuer"));
            var loot=Wizard.rows(sessions.belongings(robin.token,Wizard.data("action","loot")),"items");
            assertEquals(1,loot.size());
            String claim=Wizard.text(loot.getFirst(),"key");
            String claimLabel=Wizard.text(loot.getFirst(),"name");
            assertTrue(Wizard.rows(sessions.belongings(mira.token,Wizard.data("action","loot")),"items").isEmpty());

            var next=org.jadv.protocol.message.Game.JSON.readTree(document);
            var dungeon=(com.fasterxml.jackson.databind.node.ObjectNode)next.path("levels").path("verlies");
            var goals=(com.fasterxml.jackson.databind.node.ObjectNode)dungeon.path("milestones");
            goals.set("tor-geoeffnet",goals.remove("verliestuer"));
            dungeon.putObject("aliases").put("verliestuer","tor-geoeffnet");
            release(sessions,author,org.jadv.protocol.message.Game.JSON.writeValueAsString(next),"hof-verlies","verlies","hof",STAIRS,true,2);
            assertEquals(1,sessions.getWorlds().area(robin.id()).authored().revision());

            var reopened=new Sessions(new Accounts(db),time);
            robin.reenter(reopened);
            mira.reenter(reopened);
            assertEquals(first.id(),reopened.getWorlds().area(robin.id()).run().id());
            assertEquals(first.id(),reopened.getWorlds().area(mira.id()).run().id());
            assertEquals(2,reopened.getWorlds().area(robin.id()).authored().revision());
            assertTrue(stage(reopened,mira,"tor-geoeffnet"));
            assertFalse(stage(reopened,mira,"zielhalle"));
            move(reopened,robin,new Point(11.45,7.5));
            assertFalse(door(reopened,robin).blocksMovement());
            assertNull(item(frame(reopened,robin),QuestFlower.TYPE,FLOWER));
            assertFalse(frame(reopened,robin).inventory().contains(key));
            assertEquals(claim,Wizard.text(Wizard.rows(reopened.belongings(robin.token,Wizard.data("action","loot")),"items").getFirst(),"key"));

            move(reopened,robin,new Point(16.5,13.5));
            assertTrue(stage(reopened,mira,"zielhalle"));
            time.advance(RunLifetime.Policy.DEFAULT.exit());
            settle(reopened,()->"hof".equals(reopened.getWorlds().location(robin.id()).level())
                    && "hof".equals(reopened.getWorlds().location(mira.id()).level()));
            assertEquals(STAIRS,reopened.getWorlds().location(robin.id()).point());
            assertEquals(SPECIAL,reopened.getWorlds().location(mira.id()).point());
            assertNull(reopened.getWorlds().getRuns().bound(robin.id(),"hof-verlies"));
            assertTrue(db.transaction(c -> DoorMemories.read(c,robin.id(),"@"+first.id())).isEmpty());
            var request=Wizard.data("action","collect","item",claim,"request",UUID.randomUUID().toString());
            assertTrue(reopened.belongings(robin.token,request).getFieldsOrThrow("confirmed").getBoolValue());
            assertTrue(reopened.belongings(robin.token,request).getFieldsOrThrow("confirmed").getBoolValue());
            var piece=db.transaction(ItemLedger::load).stock().pieces().get(claim);
            assertEquals(robin.id().toString(),piece.owner());
            assertEquals("dagger",piece.typeId());
            assertTrue(claimLabel.contains(piece.grade().display()));
            assertTrue(Wizard.rows(reopened.belongings(robin.token,Wizard.data("action","loot")),"items").isEmpty());
        } finally { db.release(); }
    }

    /**
     * @param sessions controlling game service
     * @param db world store
     * @param visitor first group member who used the door
     * @param own durable run containing the observed door
     * @param other unrelated private instance on the same map
     * @throws Exception on storage failure
     */
    private static void rememberedDoor(Sessions sessions,Database db,Visitor visitor,UUID own,UUID other) throws Exception {
        var door = door(sessions,visitor);
        var beyondCover = new Point(12.5,14.5);
        sessions.getWorlds().party(visitor.id()).intervene("teleport",visitor.id().toString(),beyondCover,"",change -> {});
        var hidden = view(sessions,visitor).patch();
        assertTrue(hidden.edges().stream().noneMatch(edge -> edge.id().equals(door.id())));
        assertEquals(door.segments(),hidden.rememberedDoors());
        sessions.roster(visitor.token,"leave",Roster.EMPTY);
        assertEquals(door.segments(),db.transaction(c -> DoorMemories.read(c,visitor.id(),"@"+own)));
        assertTrue(db.transaction(c -> DoorMemories.read(c,visitor.id(),"@"+other)).isEmpty());
        assertTrue(db.transaction(c -> DoorMemories.read(c,visitor.id(),"hof")).isEmpty());
        sessions.roster(visitor.token,"enter",Roster.command("","",visitor.id()));
        assertEquals(own,sessions.getWorlds().area(visitor.id()).run().id());
        var reentry = view(sessions,visitor).patch();
        assertEquals(door.segments(),reentry.rememberedDoors());
        assertTrue(reentry.edges().stream().noneMatch(edge -> edge.id().equals(door.id())));
    }

    /**
     * @param sessions authorized map editor
     * @param token separate authenticated author
     * @param document checked authored JSON
     * @param map issued public identifier
     * @param level selected local layout
     * @param source origin map
     * @param at public entrance location
     * @param privateMap whether travel should create a bound instance
     */
    private static void release(Sessions sessions,String token,String document,String map,String level,String source,
                                Point at,boolean privateMap) {
        release(sessions,token,document,map,level,source,at,privateMap,1);
    }

    /** @param sessions authorized map editor
     * @param token separate authenticated author
     * @param document checked authored JSON
     * @param map issued key
     * @param level selected local layout
     * @param source origin map
     * @param at public entrance
     * @param privateMap whether travel creates a bound run
     * @param revision expected immutable version */
    private static void release(Sessions sessions,String token,String document,String map,String level,String source,
                                Point at,boolean privateMap,int revision) {
        var form = new java.util.HashMap<>(Map.of("action","check","map",map,"level",level,"source",source,
                "x",Double.toString(at.x()),"y",Double.toString(at.y()),"document",document,
                "access",privateMap?"private":"public"));
        if (privateMap) {
            form.put("alternate",source);
            form.put("alternate-x",Double.toString(at.x()));
            form.put("alternate-y",Double.toString(at.y()));
            assertThrows(IllegalArgumentException.class,()->sessions.authorMap(token,form));
            form.put("alternate-x",Double.toString(SPECIAL.x()));
            form.put("alternate-y",Double.toString(SPECIAL.y()));
        }
        var checked = sessions.authorMap(token,form);
        assertEquals(revision,checked.get("edition"));
        if (privateMap) assertEquals(source+" bei 17.5 / 12.5",checked.get("alternate"));
        sessions.authorMap(token,Map.of("action","apply","draft",checked.get("draft").toString()));
    }

    /** @param sessions current authority
     * @param visitor verified viewer
     * @param id stage in the loaded edition
     * @return whether the shared journal marks the stage achieved */
    private static boolean stage(Sessions sessions,Visitor visitor,String id) {
        var journal=sessions.belongings(visitor.token,Wizard.data("action","journal","page",0));
        return Wizard.rows(journal,"milestones").stream().filter(row->id.equals(Wizard.text(row,"id")))
                .findFirst().orElseThrow().getFieldsOrThrow("done").getBoolValue();
    }

    /** Test credentials and selected character for one independent game connection. */
    @lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PRIVATE)
    private static final class Visitor {
        /** Disposable account name. */ private final String login;
        /** Public character name. */ private final String name;
        /** Selected body form. */ private final BodyForm form;
        /** Selected class catalogue key. */ private final String vocation;
        /** Current game session. */ private String token;
        /** Confirmed roster row. */ private org.jadv.protocol.model.Hero hero;

        /** @return password used only inside the private temporary H2 test profile */
        String password() { return "courtyard-"+login+"-fixture"; }

        /** @return confirmed character identity */ UUID id() { return hero.id(); }

        /** @param sessions game authority */
        void enter(Sessions sessions) {
            token = sessions.login(login,password(),false).token();
            hero = sessions.roster(token,"create",Roster.command(name,form.race(),null).choose(vocation).withForm(form))
                    .heroes().getFirst();
            assertEquals(form,hero.form());
            assertEquals(vocation,hero.vocation());
            sessions.roster(token,"enter",Roster.command("","",id()));
        }

        /** @param sessions reconstructed service owning the same database */
        void reenter(Sessions sessions) {
            token=sessions.login(login,password(),false).token();
            sessions.roster(token,"enter",Roster.command("","",id()));
        }
    }

    /**
     * @param sessions ordered game service
     * @param leader group founder
     * @param guest accepting account
     */
    private static void group(Sessions sessions,Visitor leader,Visitor guest) {
        sessions.social(leader.token,Wizard.data("action","invite","name",guest.name));
        var entries = Wizard.rows(sessions.social(guest.token,Wizard.data("action","read")),"offers");
        sessions.social(guest.token,Wizard.data("action","accept","key",Wizard.text(entries.getFirst(),"key")));
    }

    /**
     * @param sessions live authority
     * @param visitor active character
     * @param start point beside the original courtyard gate
     */
    private static void enterCourtyard(Sessions sessions,Visitor visitor,Point start) {
        sessions.getWorlds().party(visitor.id()).intervene("teleport",visitor.id().toString(),start,"",change -> {});
        sessions.roster(visitor.token,"journey",Roster.command(UUID.randomUUID().toString(),MEADOW,visitor.id()));
        assertEquals("hof",sessions.getWorlds().location(visitor.id()).level());
    }

    /**
     * @param sessions live authority
     * @param visitor active character
     * @param start separate point at the same entrance
     */
    private static void enterDungeon(Sessions sessions,Visitor visitor,Point start) {
        sessions.getWorlds().party(visitor.id()).intervene("teleport",visitor.id().toString(),start,"",change -> {});
        sessions.roster(visitor.token,"journey",Roster.command(UUID.randomUUID().toString(),"hof",visitor.id()));
        assertEquals("hof-verlies",sessions.getWorlds().location(visitor.id()).level());
    }

    /**
     * @param frame private observation after ordered admission
     * @param own viewer
     * @param other group member close enough for appearance detail
     */
    private static void assertAppearance(Frame frame,Visitor own,Visitor other) {
        var self = frame.actors().stream().filter(a -> a.observation()==0).findFirst().orElseThrow();
        assertEquals(own.form,self.form());
        assertEquals(own.vocation,self.vocation());
        Actor peer = frame.actors().stream().filter(a -> a.name().equals(other.name)).findFirst().orElseThrow();
        assertEquals(other.form,peer.form());
        assertEquals(other.vocation,peer.vocation());
    }

    /**
     * @param sessions controller
     * @param viewer active visitor
     * @return last authorized frame
     */
    private static Frame frame(Sessions sessions,Visitor viewer) { return view(sessions,viewer).frame(); }

    /**
     * @param sessions controller
     * @param viewer active visitor
     * @return full release, including cell edges
     */
    private static Play view(Sessions sessions,Visitor viewer) {
        return sessions.play(viewer.token,AccountPacket.command(1,"frame","","","",""),new Updates());
    }

    /**
     * @param sessions authority
     * @param who visitor near the door
     * @return current personally released door state
     */
    private static org.jadv.protocol.terrain.FieldEdge door(Sessions sessions,Visitor who) {
        return view(sessions,who).patch().edges().stream().filter(e -> e.id().equals("verliestuer")).findFirst().orElseThrow();
    }

    /**
     * @param frame authorized release
     * @param type visible offer type
     * @param point optional exact site
     * @return ordinary or private instance reference, absent when unreleased
     */
    private static String item(Frame frame,String type,Point point) {
        return frame.ground().entrySet().stream().filter(e -> type.equals(frame.types().get(e.getKey()))
                && (point==null || point.equals(e.getValue()))).map(Map.Entry::getKey).findFirst().orElse(null);
    }

    /**
     * @param sessions authenticated backend
     * @param visitor current hero
     */
    private static void accept(Sessions sessions,Visitor visitor) {
        var request = Wizard.data("action","journal","page",0,"mode","accept-flower-walk","key",UUID.randomUUID().toString());
        sessions.belongings(visitor.token,request);
        sessions.belongings(visitor.token,request);
    }

    /**
     * @param sessions command authority
     * @param visitor current hero
     * @param op normal game gesture
     * @param item optional item or edge identifier
     * @param point optional destination
     */
    private static void command(Sessions sessions,Visitor visitor,String op,String item,Point point) {
        var gesture = new Command(op,UUID.randomUUID().toString(),item,point==null?0:point.x(),point==null?0:point.y());
        sessions.play(visitor.token,AccountPacket.command(1,"play","","","","").withPlay(Play.request(gesture,0)),new Updates());
    }

    /**
     * @param sessions real account simulation
     * @param visitor current hero
     * @param destination requested point
     */
    private static void move(Sessions sessions,Visitor visitor,Point destination) {
        command(sessions,visitor,"move","",destination);
        settle(sessions,() -> {
            var end = sessions.getWorlds().location(visitor.id()).point();
            return Math.hypot(end.x()-destination.x(),end.y()-destination.y())<.06;
        });
    }

    /**
     * @param sessions active local authority
     * @param done observable outcome
     */
    private static void settle(Sessions sessions,java.util.function.BooleanSupplier done) {
        for (int i=0;i<200;i++) {
            if (done.getAsBoolean()) return;
            sessions.tick();
        }
        fail("No confirmation after 200 simulation ticks");
    }
}
