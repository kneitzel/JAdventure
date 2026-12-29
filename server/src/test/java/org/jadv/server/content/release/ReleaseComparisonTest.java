package org.jadv.server.content.release;

import com.google.protobuf.Struct;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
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
import org.jadv.server.content.projection.AuthoredLootH2Test;
import org.jadv.server.session.facade.Sessions;
import org.jadv.server.wizard.WorldReleaseChannelTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.rows;
import static org.jadv.protocol.extension.Wizard.text;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checked export, independent changes and exact publication/rollback via the privileged account entry point. */
@Tag("JADV-180")
@Tag("JADV-181")
@Tag("JADV-200")
final class ReleaseComparisonTest {
    /** Disposable portable packages and database. */
    @TempDir Path temp;
    /** Test credentials only. */
    private static final String PASSWORD="world-comparison-test";
    /** One unused authored piece for explicit removal. */
    private static final UUID SPARE=UUID.fromString("882c0000-0000-4000-8000-000000000043");

    /** Make the JUnit constructor available. */
    ReleaseComparisonTest() {}

    /** Exports the archived bytes, combines independent edits, chooses a conflict and separately publishes a rollback.
     * @throws Exception on an invalid account, package or world transaction */
    @Test
    void exportsExactArchiveAndRebasesConflictAndRollbackAtCheckedHead() throws Exception {
        var reviewed=BundledWorldFixture.snapshot(temp.resolve("reviewed"));
        var exported=withSpare(reviewed);
        var db=AuthoredLootH2Test.database(temp.resolve("world"),exported);
        var accounts=new Accounts(db);
        var author=accounts.create("comparison-author",PASSWORD,false,false,true);
        accounts.create("comparison-peer",PASSWORD,false,false,true);
        accounts.create("comparison-player",PASSWORD,false,false,false);
        var sessions=new Sessions(accounts);
        db.retain();
        try {
            sessions.start();
            String wizard=join(sessions,"comparison-author","Alo",true);
            String peer=join(sessions,"comparison-peer","Mara",true);
            String player=join(sessions,"comparison-player","Mira",false);
            assertThrows(IllegalArgumentException.class,()->call(sessions,player,"export"));
            var export=call(sessions,wizard,"export");
            String key=text(export,"key"),base=text(export,"base");
            assertEquals(exported.edition().fingerprint(),base);
            assertEquals(Long.toString(revision(exported)),text(export,"revision"));
            assertEquals("error",text(call(sessions,peer,"export","key",key,"file",0,"offset",0),"mode"));
            var files=download(sessions,wizard,export);
            assertEquals(exported.files().keySet(),files.keySet());
            for (var entry:exported.files().entrySet()) assertArrayEquals(entry.getValue(),files.get(entry.getKey()));
            assertEquals(base,ContentPackage.restore(files).edition().fingerprint());
            assertFalse(files.keySet().stream().anyMatch(path->path.contains("account") || path.startsWith("Assets/Sources/")));

            var liveDraft=variant(exported,"Live greeting","Live-only active",null,false);
            long parallel=db.transaction(c->WorldReleases.confirm(c,author.id(),WorldReleases.preview(c,liveDraft)));
            var waiting=group(sessions,wizard,base,parallel);
            assertEquals("WAITING",text(waiting,"status"));
            assertTrue(rows(waiting,"dependencies").stream().anyMatch(row->text(row,"path").equals("Quests/Kitchen/Soup.json")));
            var live=db.transaction(c->WorldReleases.advance(c,WorldActivation.Point.NEXT_DIALOGUE));
            String head=live.edition().fingerprint();
            assertNotEquals(base,head);
            assertEquals("ACTIVE",text(group(sessions,wizard,head,parallel),"status"));
            assertEquals("Live greeting",line(live,"greeting"));

            var offline=variant(exported,"Local greeting",null,"Local decline",true);
            var compare=compare(sessions,wizard,offline);
            String comparison=text(compare,"key");
            assertEquals(base,text(compare,"base"));
            assertEquals(head,text(compare,"active"));
            assertEquals(1,index(compare,"conflictTotal"));
            assertEquals(1,index(compare,"removalTotal"));
            assertEquals("error",text(call(sessions,peer,"compare-page","key",comparison,"section","conflicts","offset",0),"mode"));
            var conflicts=call(sessions,wizard,"compare-page","key",comparison,"section","conflicts","offset",0);
            var conflict=rows(conflicts,"rows").getFirst();
            assertEquals("Dialogs/Humans/Cook.json",text(conflict,"path"));
            assertEquals("texts.de.greeting",text(conflict,"field"));
            String conflictId=text(conflict,"id");
            assertEquals("\"Live greeting\"",readSide(sessions,wizard,comparison,conflictId,"current"));
            assertEquals("\"Local greeting\"",readSide(sessions,wizard,comparison,conflictId,"incoming"));
            var unresolved=call(sessions,wizard,"compare-apply","key",comparison,"removals",List.of());
            assertEquals("error",text(unresolved,"mode"));
            assertEquals(comparison,text(unresolved,"comparison"));
            var chosen=call(sessions,wizard,"compare-choice","key",comparison,"id",conflictId,"choice","incoming");
            assertEquals(0,index(chosen,"unresolved"));
            var deletions=rows(call(sessions,wizard,"compare-page","key",comparison,"section","removals","offset",0),"rows");
            assertEquals(SPARE.toString(),text(deletions.getFirst(),"id"));
            var preview=call(sessions,wizard,"compare-apply","key",comparison,"removals",List.of(data("id",SPARE.toString())));
            assertEquals("preview",text(preview,"mode"),preview::toString);
            assertEquals(1,index(preview,"removals"));
            assertEquals(head,db.transaction(WorldContentStore::activeFingerprint));
            var dependencies=call(sessions,wizard,"preview-dependencies","preview",text(preview,"preview"),"offset",0);
            assertTrue(rows(dependencies,"rows").stream().anyMatch(row->text(row,"dependencyPath").equals("Quests/Kitchen/Soup.json")));
            var published=call(sessions,wizard,"confirm","preview",text(preview,"preview"),"base",head,"remove",true);
            assertEquals("confirmed",text(published,"mode"),published::toString);
            long release=Long.parseLong(text(published,"release"));
            var merged=db.transaction(c->WorldReleases.advance(c,WorldActivation.Point.RESTART));
            assertEquals("Local greeting",line(merged,"greeting"));
            assertEquals("Live-only active",line(merged,"active"));
            assertEquals("Local decline",line(merged,"declined"));
            assertFalse(merged.edition().definitions().stream().anyMatch(definition->definition.id().equals(SPARE)));
            assertTrue(dialogue(merged).revision()>dialogue(live).revision());
            assertTrue(Long.parseLong(text(published,"release"))>parallel);

            String mergedHead=merged.edition().fingerprint();
            assertEquals("error",text(call(sessions,wizard,"rollback","base",mergedHead,"revision",Long.toString(release)),"mode"));
            long oldRevision=revision(exported);
            var rollback=call(sessions,wizard,"rollback","base",mergedHead,"revision",Long.toString(oldRevision));
            assertEquals("preview",text(rollback,"mode"),rollback::toString);
            assertEquals(mergedHead,db.transaction(WorldContentStore::activeFingerprint));
            var restored=call(sessions,wizard,"confirm","preview",text(rollback,"preview"),"base",mergedHead,"remove",false);
            assertEquals("confirmed",text(restored,"mode"),restored::toString);
            var finalEdition=db.transaction(c->WorldReleases.advance(c,WorldActivation.Point.RESTART));
            assertEquals(line(exported,"greeting"),line(finalEdition,"greeting"));
            assertTrue(revision(finalEdition)>revision(merged));
            assertTrue(dialogue(finalEdition).revision()>dialogue(merged).revision());
        } finally {
            try { sessions.halt(); }
            finally { db.release(); }
        }
    }

    /** Revocation invalidates private export blocks, prevents a queued activation and exposes a durable failure.
     * @throws Exception on an invalid test-world or invalid administrative transaction */
    @Test
    void revocationClosesPrivateDownloadAndMarksWaitingDefinitionsFailed() throws Exception {
        var original=BundledWorldFixture.snapshot(temp.resolve("initial"));
        var db=AuthoredLootH2Test.database(temp.resolve("events"),original);
        var accounts=new Accounts(db);
        accounts.create("failure-admin",PASSWORD,false,true,false);
        var author=accounts.create("failure-author",PASSWORD,false,false,true);
        accounts.create("failure-peer",PASSWORD,false,false,true);
        var sessions=new Sessions(accounts);
        db.retain();
        try {
            sessions.start();
            String admin=sessions.login("failure-admin",PASSWORD,true).token();
            String wizard=join(sessions,"failure-author","Alo",true);
            String peer=join(sessions,"failure-peer","Mara",true);
            var exported=call(sessions,wizard,"export");
            var proposed=variant(original,"Never activated",null,null,false);
            long release=db.transaction(c->WorldReleases.confirm(c,author.id(),WorldReleases.preview(c,proposed)));
            String base=original.edition().fingerprint();
            assertEquals("WAITING",text(group(sessions,peer,base,release),"status"));

            sessions.flags(admin,author.id(),true,false,false);
            assertThrows(IllegalArgumentException.class,()->call(sessions,wizard,"export","key",text(exported,"key"),"file",0,"offset",0));
            db.transaction(c->WorldReleases.advance(c,WorldActivation.Point.NEXT_DIALOGUE));
            var failed=group(sessions,peer,base,release);
            assertEquals("FAILED",text(failed,"status"));
            assertFalse(text(failed,"reason").isBlank());
            assertEquals(base,db.transaction(WorldContentStore::activeFingerprint));

            sessions.flags(admin,author.id(),true,false,true);
            sessions.wizard(wizard,data("action","enable"));
            assertEquals("error",text(call(sessions,wizard,"export","key",text(exported,"key"),"file",0,"offset",0),"mode"));
        } finally {
            try { sessions.halt(); }
            finally { db.release(); }
        }
    }

    /** @param original checked bundled assets and world @return active basis with an unused item @throws Exception on invalid files */
    private static ContentPackage.Snapshot withSpare(ContentPackage.Snapshot original) throws Exception {
        var files=new ArrayList<>(original.edition().definitions());
        files.add(new WorldProject.Definition(WorldProject.Kind.ITEMS,SPARE,1,"Items/Spare.json",
                Game.JSON.createObjectNode().put("format",1).put("id",SPARE.toString()).put("revision",1)
                        .set("name",Game.JSON.createObjectNode().put("de","Probestück"))));
        return ContentPackage.compose(WorldProject.fromDefinitions(files),null,original);
    }

    /** @param base authoritative ancestor @param greeting locally edited greeting @param active edited active text or null
     * @param declined edited decline text or null @param omit whether the spare item is absent from a full offer
     * @return checked offline or competing edition @throws Exception on invalid sources */
    private static ContentPackage.Snapshot variant(ContentPackage.Snapshot base,String greeting,String active,String declined,
                                                    boolean omit) throws Exception {
        var previous=dialogue(base);
        var files=new ArrayList<>(base.edition().definitions());
        var document=previous.data().put("revision",previous.revision()+1);
        var german=document.withObject("/texts/de").put("greeting",greeting);
        if (active!=null) german.put("active",active);
        if (declined!=null) german.put("declined",declined);
        files.removeIf(entry->entry.id().equals(previous.id()) || omit && entry.id().equals(SPARE));
        files.add(new WorldProject.Definition(previous.kind(),previous.id(),previous.revision()+1,previous.path(),document));
        return ContentPackage.compose(WorldProject.fromDefinitions(files),base.edition().fingerprint(),base);
    }

    /** @param snapshot checked edition @return human settlement's dialogue definition */
    private static WorldProject.Definition dialogue(ContentPackage.Snapshot snapshot) {
        return snapshot.edition().definitions().stream().filter(entry->entry.path().equals("Dialogs/Humans/Cook.json"))
                .findFirst().orElseThrow();
    }

    /** @param snapshot checked edition @return world manifest revision */
    private static long revision(ContentPackage.Snapshot snapshot) {
        return snapshot.edition().definitions().stream().filter(entry->entry.kind()==WorldProject.Kind.WORLD)
                .findFirst().orElseThrow().revision();
    }

    /** @param snapshot checked edition @param key translated line @return actual German text */
    private static String line(ContentPackage.Snapshot snapshot,String key) {
        return dialogue(snapshot).data().path("texts").path("de").path(key).textValue();
    }

    /** @param sessions authoritative sessions @param wizard request owner @param head expected active head @param release actual group
     * @return first released definition state */
    private static Struct group(Sessions sessions,String wizard,String head,long release) {
        return rows(call(sessions,wizard,"status-definitions","base",head,"release",Long.toString(release),"group",0,"offset",0),
                "rows").getFirst();
    }

    /** @param sessions authoritative sessions @param wizard request owner @param export opened reference
     * @return exact reassembled archive */
    private static Map<String,byte[]> download(Sessions sessions,String wizard,Struct export) {
        var result=new TreeMap<String,byte[]>();
        for (int file=0;file<index(export,"files");file++) {
            var bytes=new ByteArrayOutputStream();
            Struct block;
            do {
                block=call(sessions,wizard,"export","key",text(export,"key"),"file",file,"offset",bytes.size());
                assertEquals("export-part",text(block,"mode"),block::toString);
                assertEquals(text(export,"base"),text(block,"base"));
                assertEquals(file,index(block,"file"));
                assertEquals(bytes.size(),index(block,"offset"));
                bytes.writeBytes(Base64.getDecoder().decode(text(block,"part")));
            } while (!text(block,"next").isEmpty());
            assertEquals(index(block,"size"),bytes.size());
            assertEquals(text(block,"sha256"),ContentPackage.checksum(bytes.toByteArray()));
            assertNull(result.put(text(block,"path"),bytes.toByteArray()));
        }
        return result;
    }

    /** @param sessions authoritative sessions @param wizard current wizard @param candidate checked offline edition
     * @return server comparison @throws Exception on serialization failure */
    private static Struct compare(Sessions sessions,String wizard,ContentPackage.Snapshot candidate) throws Exception {
        var files=new TreeMap<String,String>();
        candidate.files().forEach((path,bytes)->files.put(path,Base64.getEncoder().encodeToString(bytes)));
        String payload=Game.JSON.writeValueAsString(files);
        String transfer=text(call(sessions,wizard,"begin","base",candidate.edition().baseFingerprint()),"transfer");
        for (int offset=0;offset<payload.length();) {
            int end=Math.min(offset+2_500,payload.length());
            assertEquals(end,index(call(sessions,wizard,"part","transfer",transfer,"offset",offset,"part",
                    payload.substring(offset,end)),"offset"));
            offset=end;
        }
        return call(sessions,wizard,"compare","transfer",transfer);
    }

    /** @param sessions authoritative sessions @param wizard current wizard @param key private comparison
     * @param id visible conflict @param side selected value @return exact JSON text */
    private static String readSide(Sessions sessions,String wizard,String key,String id,String side) {
        var bytes=new ByteArrayOutputStream();
        Struct page;
        do {
            page=call(sessions,wizard,"compare-value","key",key,"id",id,"side",side,"offset",bytes.size());
            bytes.writeBytes(Base64.getDecoder().decode(text(page,"part")));
        } while (!text(page,"next").isEmpty());
        return bytes.toString(StandardCharsets.UTF_8);
    }

    /** @param sessions authoritative sessions @param name test account @param character visitor @param wizard privilege flag
     * @return normal regular account visit token */
    private static String join(Sessions sessions,String name,String character,boolean wizard) {
        String token=sessions.login(name,PASSWORD,false).token();
        var hero=sessions.roster(token,"create",Roster.command(character,"human",null).choose("warrior")).heroes().getFirst();
        assertEquals(hero.id(),sessions.roster(token,"enter",Roster.command("","",hero.id())).selected());
        if (wizard) sessions.wizard(token,data("action","enable"));
        return token;
    }

    /** @param sessions authoritative sessions @param token current visit @param mode command
     * @param fields alternating wire fields @return private response */
    private static Struct call(Sessions sessions,String token,String mode,Object... fields) {
        return WorldReleaseChannelTest.action(sessions,token,mode,fields);
    }
}
