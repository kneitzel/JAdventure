package de.jadventure.world.content.authoring;

import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

/** Coordinates complete offline saves while preserving the original files for recovery. */
final class ProjectFiles {
    /** Reserved path used only while an editor is applying a checked batch. */
    private static final String PENDING=".jadv-save-pending";
    /** Advisory lock held by cooperating editors while replacing their documents. */
    private static final String LOCK=".jadv-save.lock";
    /** Identifies an editor-owned stage before recovery or cleanup may touch it. */
    private static final String SIGNATURE="JAdventure/editor-save/1\n";
    /** Complete staged inputs. Live replacement starts only after this file has been published. */
    private static final String PLAN="changes.json";
    /** Complete live writes. A later opener retires the stage instead of rolling it back. */
    private static final String COMMITTED="committed";

    /** @param project checked source definitions @param bytes corresponding byte images for conflict checks */
    record Snapshot(WorldProject project,Map<String,byte[]> bytes) {}

    /** @param path checked portable path @param before whether the original existed @param after whether it will exist */
    private record Change(String path,boolean before,boolean after) {}

    /** @param paths original replacement-only journal entries @param changes current addition/removal-aware entries */
    private record Plan(List<String> paths,List<Change> changes) {}

    /** Checked filesystem operation under the editor's advisory lock. @param <T> materialized result */
    @FunctionalInterface interface Operation<T> {
        /** @return completed result @throws IOException on an unsuccessful filesystem operation */
        T run() throws IOException;
    }

    /** One atomic replacement, also used to verify rollback after a controlled write failure. */
    @FunctionalInterface interface Replacement {
        /** @param file checked current file @param bytes complete new bytes @throws IOException on failure */
        void write(Path file,byte[] bytes) throws IOException;
    }

    /** Utility. */
    private ProjectFiles() {}

    /** @param root canonical directory @return exact structurally valid working project
     * @throws IOException on an unfinished or unreadable project */
    static Snapshot open(Path root) throws IOException { return open(root,()->capture(root)); }

    /** @param root canonical directory @param source reader of exact current source files
     * @return one coherent batch even when its first save overlaps a formerly untouched project
     * @throws IOException on an unfinished or unreadable project */
    static Snapshot open(Path root,Operation<Snapshot> source) throws IOException {
        if (hasWriter(root)) return readLocked(root,source);
        Snapshot snapshot;
        try { snapshot=source.run(); }
        catch (IOException failure) {
            if (hasWriter(root)) return readLocked(root,source);
            throw failure;
        }
        return hasWriter(root)?readLocked(root,source):snapshot;
    }

    /** @param root canonical project @return whether the first writer has already reserved this project */
    private static boolean hasWriter(Path root) {
        return Files.exists(root.resolve(LOCK),NOFOLLOW_LINKS) || Files.exists(root.resolve(PENDING),NOFOLLOW_LINKS);
    }

    /** @param root canonical project @param source current snapshot reader
     * @return coherent definitions under the same advisory lock used by a batch
     * @throws IOException if a writer has not finished or the disk data are invalid */
    private static Snapshot readLocked(Path root,Operation<Snapshot> source) throws IOException {
        return locked(root,()->{
            recover(root);
            return source.run();
        });
    }

    /** @param root canonical directory @return one checked parse and its exact original bytes
     * @throws IOException on external syntax, shape or read errors */
    static Snapshot capture(Path root) throws IOException {
        var bytes=new LinkedHashMap<String,byte[]>();
        var project=WorldProject.read(root,bytes);
        WorldProject.fromDefinitions(project.definitions());
        return new Snapshot(project,Map.copyOf(bytes));
    }

    /** @param before previously confirmed byte image @param after current byte image
     * @return sorted paths changed, added or removed on disk */
    static List<String> differences(Map<String,byte[]> before,Map<String,byte[]> after) {
        var paths=new TreeSet<>(before.keySet());
        paths.addAll(after.keySet());
        paths.removeIf(path->Arrays.equals(before.get(path),after.get(path)));
        return List.copyOf(paths);
    }

    /** @param root canonical project @param operation work that needs exclusive save access
     * @param <T> operation result type @return completed operation
     * @throws IOException if a different editor owns the lock or the operation fails */
    static <T> T locked(Path root,Operation<T> operation) throws IOException {
        try (var channel=FileChannel.open(root.resolve(LOCK),CREATE,WRITE,NOFOLLOW_LINKS)) {
            try (var lock=channel.tryLock()) {
                if (lock==null) throw new IOException("Das Projekt wird gerade gespeichert.");
                return operation.run();
            } catch (OverlappingFileLockException busy) {
                throw new IOException("Das Projekt wird gerade gespeichert.",busy);
            }
        }
    }

    /** @param root checked project under its save lock @param before precise old bytes
     * @param after new canonical bytes for the changed existing paths
     * @throws IOException on conflict, incomplete write or failed rollback */
    static void commit(Path root,Map<String,byte[]> before,Map<String,byte[]> after) throws IOException {
        commit(root,before,after,ProjectFiles::replace);
    }

    /** @param root checked project under its save lock @param before precise old bytes
     * @param after new canonical bytes @param replacement atomic file operation
     * @throws IOException on an unsuccessful batch */
    static void commit(Path root,Map<String,byte[]> before,Map<String,byte[]> after,Replacement replacement) throws IOException {
        var current=new LinkedHashMap<String,byte[]>();
        for (String path:after.keySet()) current.put(path,before.get(path));
        commitChanges(root,current,after,replacement);
    }

    /** @param root currently locked project @param before affected original file images @param after future images
     * @throws IOException if a batch cannot be committed or an independently edited file conflicts */
    static void commitChanges(Path root,Map<String,byte[]> before,Map<String,byte[]> after) throws IOException {
        commitChanges(root,before,after,ProjectFiles::replace);
    }

    /** @param root locked project @param before original files @param after future files
     * @param replacement replacement hook for existing files @throws IOException on an unsuccessful batch */
    static void commitChanges(Path root,Map<String,byte[]> before,Map<String,byte[]> after,Replacement replacement)
            throws IOException {
        if (before.isEmpty() && after.isEmpty()) return;
        var paths=new TreeSet<>(before.keySet());
        paths.addAll(after.keySet());
        var changes=paths.stream().map(path->new Change(path,before.containsKey(path),after.containsKey(path)))
                .sorted(Comparator.comparing((Change change)->change.path().equals(WorldProject.MANIFEST))
                        .thenComparing(change->change.after())).toList();
        for (var change:changes) requireSame(root,change.path(),before.get(change.path()));
        Path stage=prepare(root,changes,before,after);
        try {
            for (int i=0;i<changes.size();i++) {
                var change=changes.get(i);
                String path=change.path();
                requireSame(root,path,before.get(path));
                Path file=resolve(root,path);
                if (!change.after()) Files.move(file,removed(stage,i),ATOMIC_MOVE);
                else if (change.before()) replacement.write(file,after.get(path));
                else {
                    createParents(root,file.getParent());
                    Files.createLink(file,part(stage,i,true));
                }
            }
            for (var change:changes) requireSame(root,change.path(),after.get(change.path()));
            force(stage.resolve(COMMITTED),new byte[0]);
        } catch (IOException failure) {
            try { recover(root); }
            catch (IOException incomplete) { failure.addSuppressed(incomplete); }
            throw failure;
        }
        retire(stage);
    }

    /** @param root project under an exclusive save lock @param changes precise affected files
     * @param before old file images @param after proposed images
     * @return active recovery directory made visible after its contents are complete
     * @throws IOException if preparation or activation of the recovery plan fails */
    private static Path prepare(Path root,List<Change> changes,Map<String,byte[]> before,Map<String,byte[]> after)
            throws IOException {
        var staging=Files.createTempDirectory(root,".jadv-save-prepare-");
        try {
            force(staging.resolve("owner"),SIGNATURE.getBytes(StandardCharsets.UTF_8));
            for (int i=0;i<changes.size();i++) {
                var change=changes.get(i);
                if (change.before()) force(part(staging,i,false),before.get(change.path()));
                if (change.after()) force(part(staging,i,true),after.get(change.path()));
                if (!change.before()) force(installed(staging,i),after.get(change.path()));
            }
            force(staging.resolve(PLAN),WorldProject.JSON.writeValueAsBytes(new Plan(null,changes)));
            return Files.move(staging,root.resolve(PENDING),ATOMIC_MOVE);
        } finally {
            if (Files.exists(staging,NOFOLLOW_LINKS)) removeTree(staging);
        }
    }

    /** @param root canonical project under its save lock
     * @throws IOException if an interrupted save overlaps independent external changes or cannot be restored */
    static void recover(Path root) throws IOException {
        Path stage=root.resolve(PENDING);
        if (!Files.exists(stage,NOFOLLOW_LINKS)) return;
        if (!Files.isDirectory(stage,NOFOLLOW_LINKS)) throw new IOException("Ungültiger Speicherbereich des Editors.");
        Path signature=stage.resolve("owner");
        if (!Files.isRegularFile(signature,NOFOLLOW_LINKS) || !SIGNATURE.equals(Files.readString(signature)))
            throw new IOException("Unbekannter Speicherbereich des Editors.");
        Path planFile=stage.resolve(PLAN);
        if (!Files.isRegularFile(planFile,NOFOLLOW_LINKS)) throw new IOException("Unvollständiges Speicherprotokoll.");
        var conflicts=Files.isRegularFile(stage.resolve(COMMITTED),NOFOLLOW_LINKS)?List.<String>of():restore(root,stage,planFile);
        retire(stage);
        if (!conflicts.isEmpty()) throw new WorldDocuments.Conflict(conflicts);
    }

    /** @param root checked live files @param stage owned recovery area @param planFile staged manifest
     * @return foreign changes that were preserved while restoring this editor's writes
     * @throws IOException if a recovery file is unreadable or an owned change could not be restored */
    private static List<String> restore(Path root,Path stage,Path planFile) throws IOException {
        var plan=WorldProject.JSON.readValue(stageBytes(planFile),Plan.class);
        if (plan==null || plan.changes()==null && plan.paths()==null) throw invalidPlan();
        if (plan.changes()==null && plan.paths().stream().anyMatch(java.util.Objects::isNull)) throw invalidPlan();
        var changes=plan.changes()!=null?plan.changes():plan.paths().stream().map(path->new Change(path,true,true)).toList();
        var distinct=new TreeSet<String>();
        if (changes.isEmpty()) throw invalidPlan();
        for (var change:changes) {
            if (change==null || change.path()==null || !distinct.add(change.path()) || !change.before() && !change.after())
                throw invalidPlan();
            resolve(root,change.path());
        }
        var conflicts=new ArrayList<String>();
        for (int i=changes.size()-1;i>=0;i--) {
            var change=changes.get(i);
            String path=change.path();
            var target=resolve(root,path);
            byte[] old=change.before()?stageBytes(part(stage,i,false)):null;
            byte[] current;
            try { current=contents(root,path,-1); }
            catch (WorldDocuments.Conflict unsafe) { conflicts.add(path); continue; }
            if (Arrays.equals(current,old)) continue;
            if (change.before() && change.after() && Arrays.equals(current,stageBytes(part(stage,i,true)))) {
                replace(target,old);
            } else if (change.before() && !change.after() && current==null
                    && Files.isRegularFile(removed(stage,i),NOFOLLOW_LINKS)
                    && Arrays.equals(old,stageBytes(removed(stage,i)))) {
                try { Files.createLink(target,removed(stage,i)); }
                catch (FileAlreadyExistsException otherWriter) { conflicts.add(path); }
            } else if (!change.before() && current!=null && Files.isSameFile(target,part(stage,i,true))
                    && Arrays.equals(current,stageBytes(installed(stage,i)))) {
                Files.delete(target);
            } else conflicts.add(path);
        }
        return conflicts.stream().sorted().toList();
    }

    /** @return consistent journal corruption diagnostic */
    private static IOException invalidPlan() { return new IOException("Ungültiges Speicherprotokoll."); }

    /** @param stage durable recovery area @param index deterministic path index @return moved original file path */
    private static Path removed(Path stage,int index) { return stage.resolve("removed-"+index); }

    /** @param stage private recovery directory @param index path index @return immutable original bytes of a new file */
    private static Path installed(Path stage,int index) { return stage.resolve("installed-"+index); }

    /** @param stage journal directory @param index deterministic path index @param next replacement version
     * @return exact private staging filename */
    private static Path part(Path stage,int index,boolean next) { return stage.resolve((next?"new-":"old-")+index); }

    /** @param file private stage entry @return exact saved bytes @throws IOException when unsafe or missing */
    private static byte[] stageBytes(Path file) throws IOException {
        if (!Files.isRegularFile(file,NOFOLLOW_LINKS)) throw new IOException("Unvollständiges Speicherprotokoll.");
        return read(file);
    }

    /** @param root canonical project @param path proposed file name
     * @return safe lexical path @throws IOException on an invalid persisted path */
    static Path resolve(Path root,String path) throws IOException {
        if (!WorldProject.MANIFEST.equals(path)) {
            int slash=path.indexOf('/');
            boolean definition=slash>0 && path.endsWith(".json") && Arrays.stream(WorldProject.Kind.values()).anyMatch(kind->
                    kind!=WorldProject.Kind.WORLD && kind.getDirectory().equals(path.substring(0,slash)));
            String portable=path.toLowerCase(Locale.ROOT);
            boolean asset=path.startsWith("Assets/") && !portable.equals("assets/sources") && !portable.startsWith("assets/sources/");
            if (!definition && !asset) throw new IOException(path+": ungültiger Projektpfad.");
        }
        if (path.indexOf('\\')>=0 || path.indexOf('#')>=0 || path.indexOf(':')>=0
                || path.chars().anyMatch(Character::isISOControl))
            throw new IOException(path+": ungültiger Projektpfad.");
        Path file=root.resolve(path).normalize();
        if (!file.startsWith(root) || !root.relativize(file).toString().replace(file.getFileSystem().getSeparator(),"/").equals(path))
            throw new IOException(path+": ungültiger Projektpfad.");
        return file;
    }

    /** @param root project root @param path exact approved media path @param expected size of package payload
     * @return existing bytes, or null if absent @throws IOException on unsafe paths or read failure */
    static byte[] asset(Path root,String path,int expected) throws IOException {
        var bytes=contents(root,path,expected);
        if (bytes==null && Files.exists(resolve(root,path),NOFOLLOW_LINKS)) throw new WorldDocuments.Conflict(List.of(path));
        return bytes;
    }

    /** @param root canonical project @param path source entry @param expected exact checked contents
     * @throws IOException when its contents have changed since validation */
    private static void requireSame(Path root,String path,byte[] expected) throws IOException {
        if (!Arrays.equals(expected,contents(root,path,expected==null?0:expected.length)))
            throw new WorldDocuments.Conflict(List.of(path));
    }

    /** @param root canonical project @param path checked durable file @param limit size bound, or -1 for exact journal recovery
     * @return exact active file or null for a missing leaf @throws IOException on a conflicting path or corrupt file */
    private static byte[] contents(Path root,String path,int limit) throws IOException {
        Path target=resolve(root,path);
        if (!parents(root,target.getParent(),false)) return null;
        if (!Files.exists(target,NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(target,NOFOLLOW_LINKS)) throw new WorldDocuments.Conflict(List.of(path));
        if (!exactName(target)) return null;
        try (var input=Files.newInputStream(target,NOFOLLOW_LINKS)) {
            return limit<0?input.readAllBytes():input.readNBytes(limit+1);
        }
    }

    /** @param root project root @param parent new leaf's parent @throws IOException if a parent could not be created */
    private static void createParents(Path root,Path parent) throws IOException { parents(root,parent,true); }

    /** @param root project root @param parent requested enclosing directory @param create whether to create missing folders
     * @return true when all parents are present @throws IOException on links, incompatible spelling or entries */
    private static boolean parents(Path root,Path parent,boolean create) throws IOException {
        for (Path dir:root.relativize(parent)) {
            if (dir.toString().isEmpty()) continue;
            Path next=root.resolve(dir);
            if (!Files.exists(next,NOFOLLOW_LINKS)) {
                if (!create) return false;
                Files.createDirectory(next);
            }
            if (!Files.isDirectory(next,NOFOLLOW_LINKS) || !exactName(next))
                throw new WorldDocuments.Conflict(List.of(next.toString()));
            root=next;
        }
        return true;
    }

    /** @param path existing lexical location @return whether the file is stored under this portable spelling
     * @throws IOException if the entry cannot be listed */
    private static boolean exactName(Path path) throws IOException {
        String expected=Normalizer.normalize(path.getFileName().toString(),Normalizer.Form.NFC);
        try (var children=Files.newDirectoryStream(path.getParent())) {
            for (var child:children) if (expected.equals(Normalizer.normalize(child.getFileName().toString(),Normalizer.Form.NFC)))
                return true;
        }
        return false;
    }

    /** @param file normal source @return complete bytes without following its last path component
     * @throws IOException on unreadable contents */
    private static byte[] read(Path file) throws IOException {
        try (var input=Files.newInputStream(file,NOFOLLOW_LINKS)) { return input.readAllBytes(); }
    }

    /** @param file new entry @param bytes complete content @throws IOException on write or force failure */
    private static void force(Path file,byte[] bytes) throws IOException {
        try (var out=FileChannel.open(file,WRITE,CREATE_NEW,NOFOLLOW_LINKS)) {
            var data=ByteBuffer.wrap(bytes);
            while (data.hasRemaining()) out.write(data);
            out.force(true);
        }
    }

    /** @param file checked existing source @param bytes authored replacement
     * @throws IOException when the filesystem cannot replace the file atomically */
    private static void replace(Path file,byte[] bytes) throws IOException {
        var temp=Files.createTempDirectory(file.getParent(),".jadv-write-");
        try {
            var output=temp.resolve("definition.tmp");
            force(output,bytes);
            Files.move(output,file,ATOMIC_MOVE,REPLACE_EXISTING);
        } finally { removeTree(temp); }
    }

    /** @param stage finished stage whose data may now be discarded independently of the commit */
    private static void retire(Path stage) {
        var retired=stage.resolveSibling(".jadv-save-retired-"+UUID.randomUUID());
        try {
            Files.move(stage,retired,ATOMIC_MOVE);
            removeTree(retired);
        } catch (IOException ignored) {
            // The checked live state is already committed or restored. A remaining marked stage is recoverable.
        }
    }

    /** @param tree owned temporary directory @throws IOException if its files cannot be removed */
    private static void removeTree(Path tree) throws IOException {
        try (var paths=Files.walk(tree)) {
            for (Path path:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
}
