package de.jadventure.world.content.authoring;

import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises ordinary offline editing and controlled failures of the same durable save path. */
@Tag("JADV-200")
final class WorldDocumentsTest {
    /** Distinct private workspace per test. */
    @TempDir Path directory;
    /** First existing NPC identity in the small fixture. */
    private static final UUID HARE=new UUID(37,1);
    /** Second existing NPC identity in the small fixture. */
    private static final UUID RAT=new UUID(37,2);
    /** First editable NPC file. */
    private static final String HARE_PATH="NPCs/Animals/Hare.json";
    /** Second editable NPC file. */
    private static final String RAT_PATH="NPCs/Animals/Rat.json";
    /** Private active transaction directory, observed only for recovery evidence. */
    private static final String PENDING=".jadv-save-pending";
    /** File proving that a cooperating editor has used batch writes. */
    private static final String LOCK=".jadv-save.lock";

    /** Create and reopen portable projects directly, through a verified package and through a working copy.
     * @throws Exception on failed storage, package verification or copy */
    @Test @Tag("JADV-180")
    void createsCopiesAndImportsIndependentEditingFolders() throws Exception {
        var root=directory.resolve("source");
        var source=sample(root);
        assertFalse(Files.exists(root.resolve(LOCK)));
        assertEquals(source.definitions(),WorldDocuments.open(root.resolve("World.json")).definitions());
        assertFalse(Files.exists(root.resolve(LOCK)));
        assertEquals(WorldDocuments.Status.UNCHANGED,source.refresh().status());
        assertTrue(source.validate().valid(),source.validate()::toString);

        var asset=root.resolve("Assets/Own/readme.txt");
        Files.createDirectories(asset.getParent());
        Files.writeString(asset,"Eigene Testnotiz");
        var active=source.document(HARE).orElseThrow().data();
        source.edit(HARE,rename(active,"Junger Hase"));
        var copy=source.copyTo(directory.resolve("copy"));
        assertEquals("Junger Hase",name(copy,HARE));
        assertEquals("Testhase",name(WorldDocuments.open(root),HARE));
        assertTrue(source.dirty());
        assertEquals(2,copy.document(HARE).orElseThrow().revision());
        assertEquals("Eigene Testnotiz",Files.readString(copy.root().resolve("Assets/Own/readme.txt")));
        assertThrows(IOException.class,()->source.copyTo(root.resolve("inside")));
        assertThrows(IOException.class,()->source.copyTo(copy.root()));

        var export=directory.resolve("export");
        var edition=ContentPackage.export(root,export,null,Set.of(),Map.of());
        var imported=WorldDocuments.fromPackage(export,directory.resolve("imported"),Map.of());
        assertEquals(WorldDocuments.open(root).definitions(),imported.definitions());
        assertFalse(Files.exists(imported.root().resolve("Manifest.json")));
        assertEquals(edition,ContentPackage.read(export));
        assertThrows(IOException.class,()->WorldDocuments.fromPackage(export,export.resolve("inside"),Map.of()));
        var partial=directory.resolve("partial");
        ContentPackage.export(root,partial,edition.fingerprint(),Set.of(HARE),Map.of());
        var denied=directory.resolve("denied");
        assertThrows(IOException.class,()->WorldDocuments.fromPackage(partial,denied,Map.of()));
        assertFalse(Files.exists(denied));
        assertNotEquals(header(source).id(),header(WorldDocuments.create(directory.resolve("new"),"Welt","de")).id());
    }

    /** Change the project's locale together with every affected document in one logical action.
     * @throws Exception on failed fixture storage or invalid canonical project output */
    @Test @Tag("JADV-179") @Tag("JADV-180")
    void savesAValidCombinedCandidateAndKeepsUndoAfterSave() throws Exception {
        var source=sample(directory.resolve("language"));
        var before=ProjectFiles.capture(source.root());
        var manifest=header(source);
        var english=translated(manifest.data(),"Meadow").put("defaultLocale","en");
        assertTrue(source.edit(manifest.id(),english));
        assertFalse(source.validate().saveable());
        assertThrows(IOException.class,source::save);
        assertEquals(List.of(),ProjectFiles.differences(before.bytes(),ProjectFiles.capture(source.root()).bytes()));
        assertTrue(source.undo());
        assertFalse(source.dirty());
        assertTrue(source.canRedo());

        var hare=translated(source.document(HARE).orElseThrow().data(),"Hare");
        var rat=translated(source.document(RAT).orElseThrow().data(),"Rat");
        assertTrue(source.edit(Map.of(manifest.id(),english,HARE,hare,RAT,rat)));
        hare.withObject("name").put("en","A later external change to the caller's node");
        assertEquals("Hare",source.document(HARE).orElseThrow().data().path("name").path("en").asText());
        assertTrue(source.validate().valid(),source.validate()::toString);
        assertFalse(source.canRedo());
        assertTrue(source.undo());
        assertFalse(source.dirty());
        assertTrue(source.redo());
        source.save();
        assertFalse(source.dirty());
        var disk=WorldDocuments.open(source.root());
        assertEquals(source.definitions(),disk.definitions());
        assertEquals("en",header(disk).data().path("defaultLocale").textValue());
        for (var id:List.of(manifest.id(),HARE,RAT)) assertEquals(2,disk.document(id).orElseThrow().revision());
        var canonical=Files.readString(source.root().resolve(HARE_PATH));
        assertEquals(source.text(HARE).orElseThrow(),canonical);
        assertTrue(canonical.endsWith("\n"));
        assertTrue(canonical.indexOf("\"aggro\"")<canonical.indexOf("\"format\""));
        assertTrue(canonical.contains("Testhase"));
        assertTrue(source.undo());
        assertTrue(source.dirty());
        assertEquals("de",header(source).data().path("defaultLocale").textValue());
        assertEquals(2,source.document(HARE).orElseThrow().revision());
        assertTrue(source.redo());
        assertFalse(source.dirty());
        assertTrue(source.undo());
        source.save();
        assertEquals(3,WorldDocuments.open(source.root()).document(HARE).orElseThrow().revision());
        assertEquals("de",header(WorldDocuments.open(source.root())).data().path("defaultLocale").textValue());
    }

    /** Keep an invalid editor buffer and several drafts through both valid and malformed external changes.
     * @throws Exception if a competing editor or source I/O fails */
    @Test
    void detectsExternalChangesWithoutDiscardingTheLocalDraft() throws Exception {
        var first=sample(directory.resolve("conflict"));
        var second=WorldDocuments.open(first.root());
        var pendingBuffer=WorldDocuments.open(first.root());
        first.edit(HARE,rename(first.document(HARE).orElseThrow().data(),"Örtlicher Hase"));
        first.edit(RAT,rename(first.document(RAT).orElseThrow().data(),"Örtliche Ratte"));
        second.edit(header(second).id(),rename(header(second).data(),"Anderes Projektfenster"));
        second.save();
        assertEquals(new WorldDocuments.Refresh(WorldDocuments.Status.CONFLICT,List.of("World.json")),pendingBuffer.refresh(true));
        assertEquals("Meadow",header(pendingBuffer).data().path("name").path("de").textValue());
        assertEquals(WorldDocuments.Status.RELOADED,pendingBuffer.refresh().status());
        assertEquals("Anderes Projektfenster",header(pendingBuffer).data().path("name").path("de").textValue());
        assertEquals(List.of("World.json"),assertThrows(WorldDocuments.Conflict.class,first::save).paths());
        assertEquals("Örtlicher Hase",name(first,HARE));
        assertEquals("Örtliche Ratte",name(first,RAT));
        assertEquals("Testhase",name(WorldDocuments.open(first.root()),HARE));

        var external=first.root().resolve(RAT_PATH);
        Files.writeString(external,"{ invalid");
        assertEquals(WorldDocuments.Status.CONFLICT,first.refresh().status());
        assertTrue(first.canUndo());
        assertEquals("{ invalid",Files.readString(external));
        assertThrows(IOException.class,first::reload);
        assertEquals("Örtliche Ratte",name(first,RAT));
    }

    /** Edit valid text with incomplete fields without dropping the only draft or rewriting the file.
     * @throws IOException on invalid fixture or unavailable source */
    @Test
    void keepsStructuralProblemsAndPreservesCanonicalArrayOrder() throws IOException {
        var root=directory.resolve("canonical");
        var source=sample(root);
        var terrain=new UUID(37,3);
        Files.createDirectories(root.resolve("Terrain"));
        Files.writeString(root.resolve("Terrain/Example.json"),"""
                {"revision": 1,"id":"%s","format":1,"allowedDecoration":["z","a"]}
                """.formatted(terrain));
        assertEquals(WorldDocuments.Status.RELOADED,source.refresh().status());
        var original=source.text(terrain).orElseThrow();
        assertThrows(IOException.class,()->source.editText(terrain,original+" {}"));
        assertFalse(source.dirty());
        source.editText(terrain,original.replace("\"z\", \"a\"","\"a\", \"z\"")
                .replace("\"format\" : 1","\"format\" : 999"));
        assertFalse(source.validate().saveable());
        assertThrows(IOException.class,source::save);
        assertTrue(source.undo());
        var complete=source.document(terrain).orElseThrow().data();
        complete.put("walkable",true).putArray("allowedDecoration").add("z").add("a").add("m");
        assertTrue(source.edit(terrain,complete));
        source.save();
        var saved=WorldDocuments.open(root).document(terrain).orElseThrow().data().path("allowedDecoration");
        var order=new ArrayList<String>();
        saved.forEach(value->order.add(value.textValue()));
        assertEquals(List.of("z","a","m"),order);
    }

    /** Verifies rollback on an ordinary second-file write failure and restart recovery after an interrupted process.
     * @throws Exception on fixture or recovery I/O */
    @Test @Tag("JADV-180")
    void restoresAnUncommittedBatchAfterFailureAndOnReopen() throws Exception {
        var source=sample(directory.resolve("recovery"));
        var old=ProjectFiles.capture(source.root());
        var next=twoReplacements(source);
        var writes=new AtomicInteger();
        assertThrows(IOException.class,()->ProjectFiles.locked(source.root(),()->{
            ProjectFiles.commit(source.root(),old.bytes(),next,(file,contents)->{
                if (writes.incrementAndGet()==2) throw new IOException("controlled second-file write failure");
                Files.write(file,contents);
            });
            return null;
        }));
        assertEquals(2,writes.get());
        assertEquals(List.of(),ProjectFiles.differences(old.bytes(),ProjectFiles.capture(source.root()).bytes()));
        assertFalse(Files.exists(source.root().resolve(PENDING)));

        interruptAfterFirst(source,old,next);
        assertTrue(Files.exists(source.root().resolve(PENDING)));
        assertEquals("Changed hare",nameDirectly(source.root(),HARE));
        var restarted=WorldDocuments.open(source.root());
        assertEquals("Testhase",name(restarted,HARE));
        assertEquals("Testratte",name(restarted,RAT));
        assertFalse(Files.exists(source.root().resolve(PENDING)));
        assertEquals(List.of(),ProjectFiles.differences(old.bytes(),ProjectFiles.capture(source.root()).bytes()));
    }

    /** A competing program's actual source content survives in the middle of recovery.
     * @throws Exception if a fixture or storage operation fails */
    @Test
    void recoveryPreservesAThirdPartyFileVersion() throws Exception {
        var source=sample(directory.resolve("foreign"));
        var old=ProjectFiles.capture(source.root());
        interruptAfterFirst(source,old,twoReplacements(source));
        var external=rename(source.document(RAT).orElseThrow().data(),"Separater externer Entwurf").put("revision",5);
        Files.writeString(source.root().resolve(RAT_PATH),WorldProject.canonical(external));
        var conflict=assertThrows(WorldDocuments.Conflict.class,()->WorldDocuments.open(source.root()));
        assertEquals(List.of(RAT_PATH),conflict.paths());
        assertEquals("Separater externer Entwurf",nameDirectly(source.root(),RAT));
        assertEquals("Testhase",nameDirectly(source.root(),HARE));
        assertFalse(Files.exists(source.root().resolve(PENDING)));
        assertEquals("Separater externer Entwurf",name(WorldDocuments.open(source.root()),RAT));
    }

    /** The first complete save can fall between separate reads before a reader notices the project's persistent lock.
     * @throws Exception on fixture or lock failure */
    @Test
    void recapturesTheInitialReadWhenTheFirstWriterAppears() throws Exception {
        var source=sample(directory.resolve("concurrent"));
        assertFalse(Files.exists(source.root().resolve(LOCK)));
        var reads=new AtomicInteger();
        var observed=ProjectFiles.open(source.root(),()->{
            var snapshot=ProjectFiles.capture(source.root());
            if (reads.incrementAndGet()==1) {
                source.edit(Map.of(HARE,rename(source.document(HARE).orElseThrow().data(),"Hase nach Save"),
                        RAT,rename(source.document(RAT).orElseThrow().data(),"Ratte nach Save")));
                source.save();
            }
            return snapshot;
        });
        assertEquals(2,reads.get());
        assertTrue(Files.exists(source.root().resolve(LOCK)));
        assertEquals(2,observed.project().definition(HARE).orElseThrow().revision());
        assertEquals(2,observed.project().definition(RAT).orElseThrow().revision());
        ProjectFiles.locked(source.root(),()->{
            assertThrows(IOException.class,()->ProjectFiles.open(source.root()));
            return null;
        });
    }

    /** @param root isolated fixture root @return a checked portable editable project with two local entities
     * @throws IOException on failed project creation */
    private static WorldDocuments sample(Path root) throws IOException {
        WorldDocuments.create(root,"Meadow","de");
        Files.createDirectories(root.resolve("NPCs/Animals"));
        Files.writeString(root.resolve(HARE_PATH),fixture(HARE,"Testhase"));
        Files.writeString(root.resolve(RAT_PATH),fixture(RAT,"Testratte"));
        return WorldDocuments.open(root);
    }

    /** @param id stable fixture identity @param name displayed authored name @return intentionally unformatted source */
    private static String fixture(UUID id,String name) {
        return """
                {"roam":4,"revision":1,"name":{"de":"%s"},"id":"%s","format":1,
                 "behavior":"ROAM_MELEE","chase":10,"range":1,"aggro":"RETALIATE"}
                """.formatted(name,id);
    }

    /** @param documents checked project @return its root document */
    private static WorldProject.Definition header(WorldDocuments documents) { return documents.definitions().getFirst(); }

    /** @param documents project in its current state @param key exact identity @return German displayed name */
    private static String name(WorldDocuments documents,UUID key) {
        return documents.document(key).orElseThrow().data().path("name").path("de").textValue();
    }

    /** @param root working tree @param key exact identity @return German name without applying pending recovery
     * @throws IOException if the manually edited source is invalid */
    private static String nameDirectly(Path root,UUID key) throws IOException {
        return WorldProject.read(root).definition(key).orElseThrow().data().path("name").path("de").textValue();
    }

    /** @param data source document @param name new German text @return same authored document with that edit */
    private static ObjectNode rename(ObjectNode data,String name) {
        data.withObject("name").put("de",name);
        return data;
    }

    /** @param data source document @param name new English text @return same authored document with that edit */
    private static ObjectNode translated(ObjectNode data,String name) {
        data.withObject("name").put("en",name);
        return data;
    }

    /** @param source fixture with two source files @return exact canonical staged replacements
     * @throws IOException on serialization failure */
    private static Map<String,byte[]> twoReplacements(WorldDocuments source) throws IOException {
        var changed=new LinkedHashMap<String,byte[]>();
        changed.put(HARE_PATH,WorldProject.canonical(rename(source.document(HARE).orElseThrow().data(),"Changed hare")
                .put("revision",2)).getBytes(StandardCharsets.UTF_8));
        changed.put(RAT_PATH,WorldProject.canonical(rename(source.document(RAT).orElseThrow().data(),"Changed rat")
                .put("revision",2)).getBytes(StandardCharsets.UTF_8));
        return changed;
    }

    /** @param source checked fixture @param old authoring base @param next replacement drafts */
    private static void interruptAfterFirst(WorldDocuments source,ProjectFiles.Snapshot old,Map<String,byte[]> next) {
        var writes=new AtomicInteger();
        assertThrows(AssertionError.class,()->ProjectFiles.locked(source.root(),()->{
            ProjectFiles.commit(source.root(),old.bytes(),next,(file,contents)->{
                if (writes.incrementAndGet()==2) throw new AssertionError("simulated process termination");
                Files.write(file,contents);
            });
            return null;
        }));
        assertEquals(2,writes.get());
    }
}
