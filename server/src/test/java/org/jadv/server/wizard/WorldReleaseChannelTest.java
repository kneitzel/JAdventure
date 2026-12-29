package org.jadv.server.wizard;

import com.google.protobuf.Struct;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.jadv.protocol.codec.Roster;
import org.jadv.protocol.message.Game;
import org.jadv.server.BundledWorldFixture;
import org.jadv.server.account.Accounts;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.release.WorldActivation;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.content.release.WorldReleases;
import org.jadv.server.session.facade.Sessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The authored release protocol uses the wizard's actual account and visit authority. */
public final class WorldReleaseChannelTest {
    /** Temporary H2 store for this protocol session. */
    @TempDir Path temp;
    /** Original login fixture used only with these disposable stores. */
    private static final String PASSWORD = "world-author-test-only";
    /** One unreferenced test item eligible for explicit removal. */
    private static final UUID EXTRA = UUID.fromString("882c0000-0000-4000-8000-000000000001");

    /** Created by JUnit. */
    WorldReleaseChannelTest() {}

    /** A frozen export never includes actor IDs and rejects a different visit or token. */
    @Test @Tag("JADV-188") @Tag("JADV-200")
    void pagesAnonymousCorrectionSnapshots() {
        var cells=new ArrayList<de.jadventure.world.encounter.NpcCorrections.HourCell>();
        for (int x=0;x<257;x++) cells.add(new de.jadventure.world.encounter.NpcCorrections.HourCell(0,x,2,2,1));
        var report=new de.jadventure.world.encounter.NpcCorrections.Report(cells,List.of(new de.jadventure.world.encounter.NpcCorrections.Hour(0,514,1)));
        var key=UUID.randomUUID();
        var level=UUID.randomUUID();
        var export=new CorrectionExport("visit",key,level,report);
        var first=export.page("visit",data());
        assertEquals(level.toString(),text(first,"level"));
        assertEquals(514,index(rows(first,"hours").getFirst(),"count"));
        assertEquals("256",text(first,"next"));
        assertEquals(256,rows(first,"cells").size());
        var next=data("key",key.toString(),"offset",256);
        var rest=export.page("visit",next);
        assertEquals(List.of(),rows(rest,"hours"));
        assertEquals(256,index(rows(rest,"cells").getFirst(),"x"));
        assertEquals("",text(rest,"next"));
        assertEquals(java.util.Set.of("hour","x","y","count","actors"),rows(rest,"cells").getFirst().getFieldsMap().keySet());
        assertThrows(IllegalArgumentException.class,()->export.page("other",next));
        assertThrows(IllegalArgumentException.class,()->export.page("visit",data("key","other","offset",256)));
    }

    /**
     * Confirms bounded ordered bytes, verifies the active base, and tests session privacy,
     * revocation, explicit removal and history lookup against the normal account service.
     * @throws Exception on test world or account setup failure
     */
    @Test @Tag("JADV-180") @Tag("JADV-181") @Tag("JADV-197") @Tag("JADV-198")
    void confirmsOnlyCurrentPrivatePreview() throws Exception {
        var database = new Database(Map.of("JADV_MODE","STANDALONE","JADV_DB_PROFILE","h2",
                "JADV_ACCOUNT_LEVEL","jadventure","JADV_DB_PATH",temp.resolve("world").toString()));
        database.migrate();
        var reviewed=BundledWorldFixture.snapshot(temp.resolve("sample"));
        var original=WorldProject.fromDefinitions(reviewed.edition().definitions());
        var definitions = new ArrayList<>(original.definitions());
        definitions.add(new WorldProject.Definition(WorldProject.Kind.ITEMS,EXTRA,1,"Items/Spare.json",
                Game.JSON.createObjectNode().put("format",1).put("id",EXTRA.toString()).put("revision",1)
                        .set("name",Game.JSON.createObjectNode().put("de","Probestück"))));
        var active = ContentPackage.compose(WorldProject.fromDefinitions(definitions),null,reviewed);
        database.transaction(connection -> WorldContentStore.initialize(connection,active));
        String base = active.edition().fingerprint();
        var candidate = ContentPackage.compose(original,base,reviewed);
        var accounts = new Accounts(database);
        accounts.create("release-admin",PASSWORD,false,true,false);
        var author = accounts.create("release-author",PASSWORD,false,false,true);
        accounts.create("release-peer",PASSWORD,false,false,true);
        accounts.create("release-player",PASSWORD,false,false,false);

        var sessions = new Sessions(accounts);
        database.retain();
        try {
            sessions.start();
            String admin = sessions.login("release-admin",PASSWORD,true).token();
            String wizard = join(sessions,"release-author","Alo",true);
            String peer = join(sessions,"release-peer","Tom",true);
            String player = join(sessions,"release-player","Lea",false);
            assertThrows(IllegalArgumentException.class, () -> action(sessions,player,"status","offset",0));
            var diagnostics=sessions.wizard(wizard,data("action","corrections-hourly"));
            assertEquals("corrections-hourly",text(diagnostics,"action"));
            assertEquals(original.resolve(WorldProject.Kind.LEVELS,"Humans/StartingVillage").definition().id().toString(),
                    text(diagnostics,"level"));
            assertEquals(List.of(),rows(diagnostics,"cells"));
            assertThrows(IllegalArgumentException.class,()->sessions.wizard(player,data("action","corrections-hourly")));
            assertThrows(IllegalArgumentException.class,()->sessions.wizard(peer,data("action","corrections-hourly",
                    "key",text(diagnostics,"key"),"offset",1)));

            String wrong="0".repeat(64);
            assertEquals("error",text(upload(sessions,wizard,candidate,wrong),"mode"));
            var transfer=action(sessions,wizard,"begin","base",base);
            String uploadKey=text(transfer,"transfer");
            assertEquals(0,index(transfer,"offset"));
            assertEquals("error",text(action(sessions,wizard,"part","transfer",uploadKey,
                    "offset",1,"part","{}"),"mode"));
            assertEquals("error",text(action(sessions,wizard,"preview","transfer",uploadKey),"mode"));
            var second=action(sessions,wizard,"begin","base",base);
            assertEquals("error",text(action(sessions,wizard,"part","transfer",text(second,"transfer"),
                    "offset",0,"part","a".repeat(3001)),"mode"));
            assertEquals(0,index(action(sessions,wizard,"status","offset",0),"total"));

            var first=upload(sessions,wizard,candidate,base);
            assertEquals("preview",text(first,"mode"));
            assertEquals("SKIPPED",text(first,"fightState"));
            assertEquals(0,index(first,"fightTotal"));
            assertEquals(1,index(first,"removals"));
            assertEquals(EXTRA.toString(),text(rows(first,"rows").getFirst(),"id"));
            assertEquals("REMOVE",text(rows(first,"rows").getFirst(),"change"));
            String firstKey=text(first,"preview");
            assertTrue(index(first,"yieldTotal")>0);
            assertEquals("error",text(action(sessions,peer,"preview-yields","preview",firstKey,"offset",0),"mode"));
            var yields=action(sessions,wizard,"preview-yields","preview",firstKey,"offset",0);
            var hare=rows(yields,"rows").stream().filter(entry->"HareGround".equals(text(entry,"placement")))
                    .findFirst().orElseThrow();
            assertEquals("0.36",text(hare,"expected"));
            assertEquals("4.32",text(hare,"baseCopperPerHour"));
            assertEquals("21.6",text(hare,"minCopperPerHour"));
            assertEquals("error",text(action(sessions,peer,"confirm","preview",firstKey,
                    "base",base,"remove",true),"mode"));
            assertEquals("error",text(action(sessions,wizard,"confirm","preview",firstKey,
                    "base",base),"mode"));
            assertEquals(base,text(action(sessions,wizard,"status","offset",0),"base"));

            var report=upload(sessions,peer,candidate,base,true);
            String reportKey=text(report,"preview");
            assertEquals("error",text(action(sessions,wizard,"preview-fights","preview",reportKey,"offset",0),"mode"));
            assertThrows(IllegalArgumentException.class,
                    () -> action(sessions,player,"preview-fights","preview",reportKey,"offset",0));
            var fightRows=fightReport(sessions,peer,reportKey,base);
            assertEquals("summary",text(fightRows.getFirst(),"kind"));
            assertEquals(text(report,"fingerprint"),text(fightRows.getFirst(),"fingerprint"));
            assertTrue(fightRows.stream().anyMatch(row->"case".equals(text(row,"kind"))));
            assertTrue(fightRows.stream().anyMatch(row->"yield".equals(text(row,"kind"))));

            var revoked=upload(sessions,wizard,candidate,base,true);
            sessions.flags(admin,author.id(),true,false,false);
            assertThrows(IllegalArgumentException.class, () -> action(sessions,wizard,"preview-fights",
                    "preview",text(revoked,"preview"),"offset",0));
            assertThrows(IllegalArgumentException.class, () -> action(sessions,wizard,"confirm",
                    "preview",text(revoked,"preview"),"base",base,"remove",true));
            sessions.flags(admin,author.id(),true,false,true);
            sessions.wizard(wizard,data("action","enable"));
            assertEquals("error",text(action(sessions,wizard,"confirm","preview",text(revoked,"preview"),
                    "base",base,"remove",true),"mode"));
            assertEquals(0,index(action(sessions,wizard,"status","offset",0),"total"));

            var accepted=upload(sessions,wizard,candidate,base);
            assertNotEquals(firstKey,text(accepted,"preview"));
            var result=action(sessions,wizard,"confirm","preview",text(accepted,"preview"),"base",base,"remove",true);
            assertEquals("confirmed",text(result,"mode"),result::toString);
            var states=action(sessions,wizard,"status","offset",0);
            assertEquals(1,index(states,"total"));
            assertEquals(text(result,"release"),text(rows(states,"rows").getFirst(),"release"));
            boolean persisted = database.transaction(c -> WorldReleases.status(c).stream()
                    .anyMatch(state -> state.release()==Long.parseLong(text(result,"release"))));
            assertTrue(persisted);
            // Apply the restart boundary in storage while the old wizard still holds its private token.
            var restarted=database.transaction(c->WorldReleases.advance(c,WorldActivation.Point.RESTART));
            assertNotEquals(base,restarted.edition().fingerprint());
            var stale=action(sessions,peer,"preview-fights","preview",reportKey,"offset",0);
            assertEquals("error",text(stale,"mode"));
            assertTrue(text(stale,"message").contains("Ausgangsfassung"),stale::toString);
        } finally {
            try { sessions.halt(); }
            finally { database.release(); }
        }
    }

    /**
     * @param sessions account service
     * @param login test account name
     * @param name test character name
     * @param inspect whether to enter the wizard mode
     * @return session token
     */
    private static String join(Sessions sessions,String login,String name,boolean inspect) {
        String token=sessions.login(login,PASSWORD,false).token();
        var hero=sessions.roster(token,"create",Roster.command(name,"human",null).choose("warrior")).heroes().getFirst();
        sessions.roster(token,"enter",Roster.command("","",hero.id()).choose("warrior"));
        if (inspect) sessions.wizard(token,data("action","enable"));
        return token;
    }

    /**
     * @param sessions account service
     * @param token authenticated visit credential
     * @param mode command of the authored release exchange
     * @param fields alternating wire keys and values
     * @return result from the production server channel
     */
    public static Struct action(Sessions sessions,String token,String mode,Object... fields) {
        var arguments=new ArrayList<>(List.of((Object)"action","world-release","mode",mode));
        arguments.addAll(List.of(fields));
        return sessions.wizard(token,data(arguments.toArray()));
    }

    /**
     * @param sessions account service
     * @param token authenticated wizard visit credential
     * @param candidate checked payload which is sent as independently bounded requests
     * @param base displayed active fingerprint
     * @return preview or stale-base diagnostic
     * @throws Exception if the local JSON cannot be encoded
     */
    public static Struct upload(Sessions sessions,String token,ContentPackage.Snapshot candidate,String base)
            throws Exception {
        return upload(sessions,token,candidate,base,false);
    }

    /** @param sessions account service @param token wizard visit @param candidate checked payload
     * @param base displayed active fingerprint @param fights explicitly request the report
     * @return checked proposal @throws Exception if the local JSON cannot be encoded */
    private static Struct upload(Sessions sessions,String token,ContentPackage.Snapshot candidate,String base,boolean fights)
            throws Exception {
        var files=new TreeMap<String,String>();
        candidate.files().forEach((path,bytes) -> files.put(path,Base64.getEncoder().encodeToString(bytes)));
        String payload=Game.JSON.writeValueAsString(files);
        String transfer=text(action(sessions,token,"begin","base",base),"transfer");
        int offset=0;
        for (int i=0;i<payload.length();i+=2_500) {
            String part=payload.substring(i,Math.min(i+2_500,payload.length()));
            var result=action(sessions,token,"part","transfer",transfer,"offset",offset,"part",part);
            offset+=part.getBytes(StandardCharsets.UTF_8).length;
            assertEquals(offset,index(result,"offset"));
        }
        return action(sessions,token,"preview","transfer",transfer,"fights",fights);
    }

    /** @param sessions account service @param wizard current wizard visit @param key private preview key
     * @param base its exact active fingerprint @return all ordered bounded pages
     * @throws InterruptedException if the test is interrupted while the worker runs */
    private static List<Struct> fightReport(Sessions sessions,String wizard,String key,String base)
            throws InterruptedException {
        long deadline=System.nanoTime()+Duration.ofSeconds(90).toNanos();
        var page=action(sessions,wizard,"preview-fights","preview",key,"offset",0);
        while ("PENDING".equals(text(page,"fightState")) && System.nanoTime()<deadline) {
            assertTrue(rows(page,"rows").isEmpty());
            Thread.sleep(100);
            page=action(sessions,wizard,"preview-fights","preview",key,"offset",0);
        }
        var result=new ArrayList<Struct>();
        assertEquals("READY",text(page,"fightState"),page::toString);
        int total=index(page,"fightTotal");
        assertTrue(total>16,()->"the inspected report must cover more than one page; got "+total);
        for (;;) {
            assertEquals("READY",text(page,"fightState"),page::toString);
            assertEquals(base,text(page,"base"));
            assertEquals(key,text(page,"preview"));
            assertEquals(total,index(page,"fightTotal"));
            var block=rows(page,"rows");
            assertTrue(block.size()<=16);
            result.addAll(block);
            String next=text(page,"next");
            if (next.isEmpty()) break;
            assertFalse(block.isEmpty());
            assertEquals(Integer.toString(result.size()),next);
            page=action(sessions,wizard,"preview-fights","preview",key,"offset",result.size());
        }
        assertEquals(total,result.size());
        return result;
    }
}
