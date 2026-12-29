package de.jadventure.world.content.authoring;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.ContentSchema;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** An offline authoring session sharing one saved base, draft and undo history across documents. */
public final class WorldDocuments {
    /** Prevent a long editing session from retaining unbounded history. */
    private static final int HISTORY_LIMIT=60;

    /** @param structural schema, field and identity problems @param references resolved graph problems */
    public record Validation(List<String> structural,List<String> references) {
        /** Freeze diagnostics from the current draft. */
        public Validation { structural=List.copyOf(structural); references=List.copyOf(references); }
        /** @return whether the files can be stored as an editable project */
        public boolean saveable() { return structural.isEmpty(); }
        /** @return whether both structure and the graph are valid */
        public boolean valid() { return saveable() && references.isEmpty(); }
    }

    /** Outcome of comparing the local editing base with the project on disk. */
    public enum Status {
        /** Exact same source files. */ UNCHANGED,
        /** Adopted a separately edited project while no local drafts were pending. */ RELOADED,
        /** Kept the local base and all drafts for explicit resolution. */ CONFLICT
    }

    /** @param status source comparison outcome @param paths affected paths or a read diagnostic */
    public record Refresh(Status status,List<String> paths) {
        /** Freeze the independent details. */
        public Refresh { paths=List.copyOf(paths); }
    }

    /** The checked base was replaced elsewhere while the local editor had an outstanding intent. */
    public static final class Conflict extends IOException {
        /** Paths or source diagnostics that prevented the save or recovery. */
        private final List<String> paths;

        /** @param paths affected files or an external read diagnostic */
        Conflict(List<String> paths) {
            super("Projektdateien wurden extern geändert: "+String.join(", ",paths));
            this.paths=List.copyOf(paths);
        }

        /** @return the paths or external diagnostics that prevented the save */
        public List<String> paths() { return paths; }
    }

    /** @param pointer editable JSON pointer @param name shared diagnostic path @param authored local value
     * @param effective resolved value @param origin source file or defaults @param schema applicable constraints
     * @param required declared requirement @param localized whether this field is a translation object */
    public record Field(String pointer,String name,JsonNode authored,JsonNode effective,
                        String origin,JsonNode schema,boolean required,boolean localized) {}

    /** @param owner source definition UUID @param path source document @param field diagnostic location
     * @param pointer actual authored address @param direct whether the source names this target itself */
    public record Use(UUID owner,String path,String field,String pointer,boolean direct) {}

    /** @param id imported definition UUID @param path source path @param reusable target already contains it */
    public record ImportEntry(UUID id,String path,boolean reusable) {}

    /** A frozen, checked proposal to insert one definition and its required source files. */
    public static final class ImportPreview {
        /** Selected definition in the source package. */
        private final UUID selected;
        /** Visible dependency list. */
        private final List<ImportEntry> entries;
        /** Verified runtime media needed by the selected definition and its dependencies. */
        private final List<String> media;
        /** Conflicts or validation errors. */
        private final List<String> problems;
        /** Exact independently checked package retained for confirmation. */
        private final ContentPackage.Snapshot snapshot;
        /** Project that checked source media and conflicts. */
        private final WorldDocuments owner;

        /** @param owner destination session @param selected requested UUID @param entries visible dependencies
         * @param media verified dependency media @param problems found conflicts @param snapshot verified package bytes */
        private ImportPreview(WorldDocuments owner,UUID selected,List<ImportEntry> entries,List<String> media,
                              List<String> problems,ContentPackage.Snapshot snapshot) {
            this.owner=owner;
            this.selected=selected;
            this.entries=List.copyOf(entries);
            this.media=List.copyOf(media);
            this.problems=List.copyOf(problems);
            this.snapshot=snapshot;
        }

        /** @return selected source definition */
        public UUID selected() { return selected; }
        /** @return exact dependency list in portable path order */
        public List<ImportEntry> entries() { return entries; }
        /** @return verified runtime media included in this selection */
        public List<String> media() { return media; }
        /** @return errors preventing import */
        public List<String> problems() { return problems; }
        /** @return whether the proposal meets import checks */
        public boolean applicable() { return problems.isEmpty(); }
    }

    /** @param id stable definition @param before past definition, or null when absent
     * @param after next definition, or null when removed */
    private record Mutation(UUID id,WorldProject.Definition before,WorldProject.Definition after) {}

    /** @param bytes reviewed package payload @param present whether this path previously reused a local file */
    private record Media(byte[] bytes,boolean present) {}

    /** @param changes mutations sharing one history step @param media approved asset intents */
    private record Edit(List<Mutation> changes,Map<String,Media> media) {}

    /** @param preview visible proposal @param changes verified new definitions @param media verified asset intents */
    private record ImportPlan(ImportPreview preview,List<Mutation> changes,Map<String,Media> media) {}

    /** Canonical folder containing World.json. */
    private final Path root;
    /** Exact last successfully opened or saved project. */
    private ProjectFiles.Snapshot base;
    /** Current local changes, separate from the last saved revisions. */
    private final Map<UUID,Optional<WorldProject.Definition>> drafts=new LinkedHashMap<>();
    /** Approved media awaiting checked reuse or installation in the same save as its definitions. */
    private final Map<String,Media> media=new LinkedHashMap<>();
    /** Stable read views for the current draft. Mutations invalidate the projected graphs. */
    private final Map<UUID,QuestFlow.Preview> questViews=new LinkedHashMap<>();
    /** Logical actions, each possibly changing multiple files. */
    private final Deque<Edit> undo=new ArrayDeque<>();
    /** Traversed actions that may be repeated until a new edit. */
    private final Deque<Edit> redo=new ArrayDeque<>();

    /** @param root canonical project @param base checked editable source */
    private WorldDocuments(Path root,ProjectFiles.Snapshot base) {
        this.root=root;
        this.base=base;
    }

    /** Create a minimal structurally valid project with its own default balance definition.
     * @param destination new directory in an existing parent @param name displayed world name
     * @param locale default authoring locale @return opened project with fresh identities
     * @throws IOException on invalid fields or storage conflicts */
    public static WorldDocuments create(Path destination,String name,String locale) throws IOException {
        Objects.requireNonNull(name,"name");
        Objects.requireNonNull(locale,"locale");
        var first=WorldProject.JSON.createObjectNode().put("format",1).put("id",UUID.randomUUID().toString()).put("revision",1)
                .put("defaultLocale",locale).put("balance","balancing:Default").put("currency","COPPER");
        first.putObject("name").put(locale,name);
        var balance=WorldProject.JSON.createObjectNode().put("format",1).put("id",UUID.randomUUID().toString()).put("revision",1);
        var files=Map.of(WorldProject.MANIFEST,encode(first),"Balancing/Default.json",encode(balance));
        return publish(destination,files);
    }

    /** Open World.json directly or select the directory containing it.
     * @param selection entry file or project root @return independently editable project
     * @throws IOException if the world is absent, invalid or requires recovery */
    public static WorldDocuments open(Path selection) throws IOException {
        Path selected=selection.toAbsolutePath().normalize();
        if (selected.getFileName()!=null && selected.getFileName().toString().equals(WorldProject.MANIFEST)) {
            selected=selected.getParent();
        }
        if (!Files.isDirectory(selected,NOFOLLOW_LINKS)) throw new IOException("Bitte den Weltordner oder World.json auswählen.");
        Path root=selected.toRealPath();
        return new WorldDocuments(root,ProjectFiles.open(root));
    }

    /** Import the definitions and independently approved files from a full package as a new editing folder.
     * @param exportedDirectory existing checked export @param destination new authoring folder
     * @param approvals explicitly reviewed media indexed by exact package path
     * @return new project with the exported identities and revisions
     * @throws IOException on partial selection, missing media approval, invalid data or existing destination */
    public static WorldDocuments fromPackage(Path exportedDirectory,Path destination,Map<String,String> approvals) throws IOException {
        var snapshot=ContentPackage.snapshot(exportedDirectory,approvals);
        if (snapshot.edition().mode()!=ContentPackage.Mode.FULL)
            throw new IOException("Ein Teilpaket kann nicht als eigene Welt geöffnet werden.");
        var files=new LinkedHashMap<String,byte[]>();
        var checked=snapshot.files();
        for (var definition:snapshot.edition().definitions()) files.put(definition.path(),checked.get(definition.path()));
        for (var media:snapshot.edition().media()) files.put(media.path(),checked.get(media.path()));
        return publish(outside(exportedDirectory.toRealPath(),destination),files);
    }

    /** Create a separate working copy of the current draft and its local Assets.
     * @param destination new authoring directory outside this project
     * @return opened copy with the same world and definition identities
     * @throws IOException on incomplete drafts, stale source, unsafe assets or an existing destination */
    public synchronized WorldDocuments copyTo(Path destination) throws IOException {
        var output=outside(root,destination);
        var current=ProjectFiles.open(root);
        requireUnchanged(current);
        var candidate=WorldProject.fromDefinitions(proposed());
        var files=new LinkedHashMap<String,byte[]>();
        for (var definition:candidate.definitions()) {
            var bytes=drafts.containsKey(definition.id())?encode(definition.data()):current.bytes().get(definition.path());
            files.put(definition.path(),bytes);
        }
        ContentPackage.publish(output,stage->{
            writeDefinitions(stage,files);
            copyAssets(stage);
            for (var asset:media.entrySet()) {
                if (!reuse(asset.getKey(),asset.getValue()))
                    ContentPackage.writeFile(stage,asset.getKey(),asset.getValue().bytes());
            }
            requireUnchanged(ProjectFiles.open(root));
            return null;
        });
        return open(output);
    }

    /** @param stage private destination @throws IOException if a local asset cannot be copied safely */
    private void copyAssets(Path stage) throws IOException {
        Path assets=root.resolve("Assets");
        if (!Files.exists(assets,NOFOLLOW_LINKS)) return;
        if (!Files.isDirectory(assets,NOFOLLOW_LINKS)) throw new IOException("Ungültiger Assets-Ordner.");
        try (var entries=Files.walk(assets)) {
            for (Path asset:entries.sorted().toList()) {
                if (Files.isDirectory(asset,NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(asset,NOFOLLOW_LINKS) || !asset.toRealPath().equals(asset))
                    throw new IOException("Kein reguläres lokales Asset: "+root.relativize(asset));
                var target=stage.resolve(root.relativize(asset));
                Files.createDirectories(target.getParent());
                try (var input=Files.newInputStream(asset,NOFOLLOW_LINKS)) { Files.copy(input,target); }
            }
        }
    }

    /** @param source canonical existing project or export @param destination selected destination
     * @return normalized safe destination @throws IOException if the copy would edit its own source tree */
    private static Path outside(Path source,Path destination) throws IOException {
        var output=destination.toAbsolutePath().normalize();
        if (output.getParent()==null || output.startsWith(source) || output.getParent().toRealPath().startsWith(source))
            throw new IOException("Der Zielordner muss außerhalb der Quelle liegen.");
        return output;
    }

    /** @param destination new local project folder @param files checked contents without an export inventory
     * @return newly opened project @throws IOException on an invalid candidate or failed publication */
    private static WorldDocuments publish(Path destination,Map<String,byte[]> files) throws IOException {
        Path output=destination.toAbsolutePath().normalize();
        ContentPackage.publish(output,stage->{
            writeDefinitions(stage,files);
            return null;
        });
        return open(output);
    }

    /** @param stage private stage before publication @param files exact contents of the new project
     * @throws IOException if any file cannot be installed or its candidate is invalid */
    private static void writeDefinitions(Path stage,Map<String,byte[]> files) throws IOException {
        for (var entry:files.entrySet()) ContentPackage.writeFile(stage,entry.getKey(),entry.getValue());
        ProjectFiles.capture(stage.toRealPath());
    }

    /** @return canonical authoring directory */
    public Path root() { return root; }

    /** @param path checked portable runtime asset @param limit maximum bytes for the local renderer
     * @param declared effective definition checksum, or empty when absent
     * @param approvals independently reviewed assets outside the built-in inventory
     * @return bounded approved snapshot, including pending imported media
     * @throws IOException if the asset is absent, unapproved or unusable */
    public synchronized byte[] previewAsset(String path,int limit,String declared,Map<String,String> approvals)
            throws IOException {
        if (path==null || !path.startsWith("Assets/") || limit<1)
            throw new IOException("Ungültiger Modellpfad.");
        var pending=media.get(path);
        var bytes=pending==null?ProjectFiles.asset(root,path,limit):pending.bytes().clone();
        if (bytes==null) throw new IOException(path+": Datei fehlt.");
        if (bytes.length>limit) throw new IOException(path+": Datei ist zu groß.");
        var world=base.project().definitions().stream().filter(entry->entry.kind()==WorldProject.Kind.WORLD)
                .findFirst().orElseThrow().id();
        String digest=ContentPackage.checksum(bytes);
        if (!ContentPackage.mediaApproved(world,path,digest,approvals)) throw new IOException(path+": Medienfreigabe fehlt.");
        ContentPackage.checkMedia(world,path,digest,declared,bytes);
        return bytes;
    }

    /** @return independent definitions as displayed, including all pending structural edits */
    public synchronized List<WorldProject.Definition> definitions() {
        var current=new LinkedHashMap<UUID,WorldProject.Definition>();
        base.project().definitions().forEach(entry->current.put(entry.id(),entry));
        drafts.forEach((id,entry)->{
            if (entry.isPresent()) current.put(id,entry.get());
            else current.remove(id);
        });
        return current.values().stream().sorted(Comparator.comparing((WorldProject.Definition entry)->entry.kind()!=WorldProject.Kind.WORLD)
                        .thenComparing(WorldProject.Definition::path)).toList();
    }

    /** @param id stable definition identity @return current editor document if still in the project */
    public synchronized Optional<WorldProject.Definition> document(UUID id) {
        return drafts.getOrDefault(id,base.project().definition(id));
    }

    /** @param id stable definition identity @return canonical document text if present */
    public synchronized Optional<String> text(UUID id) {
        return document(id).map(definition->{
            try { return WorldProject.canonical(definition.data()); }
            catch (IOException failure) { throw new UncheckedIOException(failure); }
        });
    }

    /** @param id existing definition @param source complete editor text
     * @return whether this action changed the draft
     * @throws IOException on syntactically invalid text or a nonobject JSON value */
    public synchronized boolean editText(UUID id,String source) throws IOException {
        if (!(WorldProject.JSON.readTree(source) instanceof ObjectNode data))
            throw new IOException("Eine Definition muss ein JSON-Objekt sein.");
        return edit(id,data);
    }

    /** @param id existing definition @param source complete new authoring fields
     * @return whether this action changed the draft */
    public synchronized boolean edit(UUID id,ObjectNode source) { return edit(Map.of(id,source)); }

    /** Store several draft changes as one undoable operation. The caller retains independent JSON objects.
     * @param sources complete new fields by existing definition identity
     * @return whether at least one draft was changed
     * @throws IllegalArgumentException on unknown or exchanged document identities */
    public synchronized boolean edit(Map<UUID,ObjectNode> sources) {
        var changes=new ArrayList<Mutation>();
        for (var entry:sources.entrySet()) {
            UUID id=entry.getKey();
            var original=required(id);
            var source=Objects.requireNonNull(entry.getValue());
            if (source.has("id") && !id.toString().equalsIgnoreCase(source.path("id").asText()))
                throw new IllegalArgumentException("Die UUID einer geöffneten Definition bleibt erhalten.");
            var next=revision(original,source,original.revision());
            if (!next.equals(original)) changes.add(new Mutation(id,original,next));
        }
        return remember(changes,Map.of());
    }

    /** @param id definition UUID @return schema-informed fields and their currently resolved provenance */
    public synchronized List<Field> fields(UUID id) {
        var definition=document(id).orElse(null);
        if (definition==null) return List.of();
        ContentGraph.Effective effective=null;
        try { effective=ContentGraph.check(WorldProject.fromDefinitions(definitions())).effective(id); }
        catch (IOException invalidDraft) {
            // Local fields stay available while the author corrects a structurally invalid draft.
        }
        return DocumentFields.fields(definition,effective);
    }

    /** @param id definition UUID @param pointer structured field location @param value new local JSON value
     * @return whether the source changed */
    public synchronized boolean field(UUID id,String pointer,JsonNode value) {
        if (value==null) return reset(id,pointer);
        var definition=required(id);
        var visible=fields(id);
        if (visible.stream().noneMatch(entry->entry.pointer().equals(pointer))) return false;
        var source=definition.data();
        // An inherited array is replaced as a unit, unlike individual keys in an inherited object.
        for (var entry:visible) if (pointer.startsWith(entry.pointer()+"/") && entry.authored()==null
                && entry.effective()!=null && entry.effective().isArray() && source.at(entry.pointer()).isMissingNode()) {
            DocumentFields.change(source,entry.pointer(),entry.effective());
        }
        return DocumentFields.change(source,pointer,value) && edit(id,source);
    }

    /** @param id definition UUID @param pointer field to return to its inherited or default value
     * @return whether a local override was removed */
    public synchronized boolean reset(UUID id,String pointer) {
        var definition=required(id);
        if (fields(id).stream().noneMatch(entry->entry.pointer().equals(pointer))) return false;
        var source=definition.data();
        boolean changed=DocumentFields.change(source,pointer,null);
        var top=JsonPointer.compile(pointer);
        if (definition.kind()==WorldProject.Kind.FEATURES && "values".equals(top.getMatchingProperty())) top=top.tail();
        if (!top.matches() && top.tail().matches() && source.path("lists").has(top.getMatchingProperty())) {
            changed|=DocumentFields.change(source,ContentSchema.pointer("/lists",top.getMatchingProperty()),null);
        }
        return changed && edit(id,source);
    }

    /** @param id selected quest UUID @return authored quest, workflow and source diagnostics */
    public synchronized Optional<QuestFlow.Preview> quest(UUID id) {
        if (document(id).filter(definition->definition.kind()==WorldProject.Kind.QUESTS).isEmpty()) return Optional.empty();
        return Optional.of(questViews.computeIfAbsent(id,quest->previewQuest(quest,Map.of())));
    }

    /** @param id selected quest UUID @param replacements complete source fields for the quest and its local dialogues
     * @return a checked preview that leaves both the shared draft and local files untouched */
    public synchronized QuestFlow.Preview previewQuest(UUID id,Map<UUID,ObjectNode> replacements) {
        if (required(id).kind()!=WorldProject.Kind.QUESTS) throw new IllegalArgumentException("Eine Questdefinition auswählen.");
        var sources=definitions();
        var before=new LinkedHashMap<UUID,WorldProject.Definition>();
        var next=new LinkedHashMap<UUID,WorldProject.Definition>();
        var blocked=new ArrayList<QuestFlow.Problem>();
        replacements.forEach((key,data)->{
            var definition=required(key);
            if (!key.equals(id) && definition.kind()!=WorldProject.Kind.DIALOGS) {
                blocked.add(new QuestFlow.Problem(key,"","Nur den Auftrag und seine lokalen Dialoge zusammen bearbeiten."));
            } else if (data.has("id") && !key.toString().equalsIgnoreCase(data.path("id").asText())) {
                blocked.add(new QuestFlow.Problem(key,"/id","Die UUID einer geöffneten Definition bleibt erhalten."));
            } else {
                before.put(key,definition);
                next.put(key,revision(definition,data,definition.revision()));
            }
        });

        var candidate=sources.stream().map(source->next.getOrDefault(source.id(),source)).toList();
        var proposal=new QuestFlow.Draft(this,before,next);
        try {
            var project=WorldProject.fromDefinitions(candidate);
            var graph=ContentGraph.check(project);
            var model=QuestFlow.inspect(project,graph,id);
            var checkpoints=new LinkedHashSet<UUID>();
            model.contacts().forEach(contact->checkpoints.add(contact.dialogue()));
            if (!replacements.isEmpty()) {
                try {
                    var baseline=WorldProject.fromDefinitions(sources);
                    QuestFlow.inspect(baseline,ContentGraph.check(baseline),id).contacts().forEach(contact->
                            checkpoints.add(contact.dialogue()));
                } catch (IOException incompleteDraft) {
                    // The corrected prospective source is sufficient for checking newly linked dialogues.
                }
            }
            for (var key:next.keySet()) if (!key.equals(id) && !checkpoints.contains(key))
                blocked.add(new QuestFlow.Problem(key,"/quest","Der lokale Dialog gehört nicht zu diesem Auftrag."));

            checkpoints.add(id);
            model.contacts().forEach(contact->checkpoints.add(contact.level()));
            model.objectives().forEach(goal->{
                if (goal.sourceId()!=null) checkpoints.add(goal.sourceId());
                if (goal.itemId()!=null) checkpoints.add(goal.itemId());
            });
            model.reward().items().forEach(item->{ if (item.id()!=null) checkpoints.add(item.id()); });
            blocked.addAll(questProblems(candidate,checkpoints,id,graph.problems(),false));
            return model.edit(proposal,blocked);
        } catch (IOException invalid) {
            blocked.addAll(questProblems(candidate,Set.of(),id,diagnostic(invalid),true));
            String language=sources.getFirst().data().path("defaultLocale").asText();
            return QuestFlow.unavailable(id,language,blocked);
        }
    }

    /** @param preview proposed definitions and diagnostics @return whether the shared draft changed
     * @throws IOException if the proposal is invalid, stale or belongs to a different project */
    public synchronized boolean applyQuest(QuestFlow.Preview preview) throws IOException {
        var checked=preview.draft;
        if (!preview.applicable() || checked==null || checked.owner()!=this)
            throw new IOException("Keine anwendbare Questvorschau.");
        var conflicts=checked.before().values().stream().filter(old->document(old.id()).filter(old::equals).isEmpty())
                .map(WorldProject.Definition::path).toList();
        if (!conflicts.isEmpty()) throw new Conflict(conflicts);

        var changes=new LinkedHashMap<UUID,ObjectNode>();
        checked.after().forEach((key,value)->changes.put(key,value.data()));
        var current=previewQuest(preview.quest(),changes);
        if (!current.applicable()) throw new IOException(current.problems().getFirst().message());
        return edit(changes);
    }

    /** @param sources authoring definitions @param scope relevant definitions @param quest selected quest
     * @param problems shared validation output @param all whether every structural failure prevents checking
     * @return findings with definition UUIDs and the closest schema address */
    private static List<QuestFlow.Problem> questProblems(List<WorldProject.Definition> sources,Set<UUID> scope,UUID quest,
                                                         List<String> problems,boolean all) {
        var results=new ArrayList<QuestFlow.Problem>();
        for (String message:problems) {
            var owner=sources.stream().filter(source->message.startsWith(source.path()+" ")
                    || message.startsWith(source.path()+":")).findFirst().orElse(null);
            if (owner==null) {
                if (all) results.add(new QuestFlow.Problem(quest,"",message));
                continue;
            }
            if (!all && !scope.contains(owner.id())) continue;
            String detail=message.substring(owner.path().length()).stripLeading();
            String pointer=DocumentFields.fields(owner,null).stream().filter(field->detail.startsWith(field.name()+":")
                    || detail.startsWith(field.name()+".") || detail.startsWith(field.name()+"["))
                    .max(Comparator.comparingInt(field->field.name().length())).map(Field::pointer).orElse("");
            results.add(new QuestFlow.Problem(owner.id(),pointer,message));
        }
        return results;
    }

    /** @param id definition UUID @return usages with navigable source documents, directly and through dependencies */
    public synchronized List<Use> uses(UUID id) {
        if (document(id).isEmpty()) return List.of();
        try { return DocumentFields.uses(WorldProject.fromDefinitions(definitions()),id); }
        catch (IOException invalidDraft) { return List.of(); }
    }

    /** @param kind requested file kind @param path new portable relative path @param source initial local fields
     * @return fresh definition identity
     * @throws IOException if the file, metadata or kind is unavailable or invalid */
    public synchronized UUID add(WorldProject.Kind kind,String path,ObjectNode source) throws IOException {
        var id=UUID.randomUUID();
        var data=source.deepCopy().put("format",1).put("id",id.toString()).put("revision",1);
        var definition=new WorldProject.Definition(kind,id,1,path,data);
        var changes=List.of(new Mutation(id,null,definition));
        checkMutation(changes);
        remember(changes,Map.of());
        return id;
    }

    /** @param id source UUID @param newPath new file path in the same kind
     * @return whether the definition and its authored references moved
     * @throws IOException on an invalid path, conflicting document or invalid authoring structure */
    public synchronized boolean rename(UUID id,String newPath) throws IOException {
        var original=required(id);
        if (original.path().equals(newPath)) return false;
        var project=WorldProject.fromDefinitions(definitions());
        var changes=new ArrayList<Mutation>();
        var next=new WorldProject.Definition(original.kind(),id,original.revision(),newPath,original.data());
        var target=newPath.substring(Math.min(newPath.length(),original.kind().getDirectory().length()+1));
        if (original.kind()==WorldProject.Kind.WORLD || !newPath.startsWith(original.kind().getDirectory()+"/")
                || !target.endsWith(".json") || target.length()<=5)
            throw new IOException("Der Pfad muss in derselben Definitionsart liegen.");
        target=target.substring(0,target.length()-5);
        for (var owner:project.definitions()) {
            var source=owner.data();
            boolean renamed=owner.id().equals(id);
            boolean changed=renamed;
            var links=DocumentFields.links(owner,project).stream().filter(link->link.target().definition().id().equals(id))
                    .sorted(Comparator.comparing(DocumentFields.Link::key)
                            .thenComparing(link->-link.pointer().length())).toList();
            for (var link:links) {
                String optionalPrefix=original.kind().getPrefix()+":";
                String prefix=link.literal().startsWith(optionalPrefix)?optionalPrefix:"";
                String fragment=link.target().fragment();
                changed|=DocumentFields.rewrite(source,link,prefix+target+(fragment==null?"":"#"+fragment));
            }
            if (changed) changes.add(new Mutation(owner.id(),owner,revision(renamed?next:owner,source,owner.revision())));
        }
        checkMutation(changes);
        return remember(changes,Map.of());
    }

    /** @param id definition UUID @return whether the unused definition was removed
     * @throws IOException if the root or a definition still named in another source would be removed */
    public synchronized boolean delete(UUID id) throws IOException {
        var original=required(id);
        var project=WorldProject.fromDefinitions(definitions());
        var uses=DocumentFields.uses(project,id).stream().filter(use->use.direct() && !use.owner().equals(id)).toList();
        if (!uses.isEmpty()) throw new IOException("Die Definition wird verwendet: "+uses.stream()
                .map(use->use.path()+" "+use.field()).collect(java.util.stream.Collectors.joining(", ")));
        var changes=List.of(new Mutation(id,original,null));
        checkMutation(changes);
        return remember(changes,Map.of());
    }

    /** @param exportedDirectory existing checked authoring export @param selected requested definition UUID
     * @param approvals independently reviewed media digests @return visible dependency and conflict preview
     * @throws IOException if package bytes or destination cannot be checked */
    public synchronized ImportPreview previewImport(Path exportedDirectory,UUID selected,Map<String,String> approvals)
            throws IOException {
        return importPlan(ContentPackage.snapshot(exportedDirectory,approvals),selected).preview();
    }

    /** @param snapshot archived package bytes @param selected requested definition UUID
     * @return preview for packages containing only bundled approved media
     * @throws IOException if package verification or media approval fails */
    public synchronized ImportPreview previewImport(ContentPackage.Snapshot snapshot,UUID selected) throws IOException {
        return previewImport(snapshot,selected,Map.of());
    }

    /** @param snapshot archived package bytes @param selected requested definition UUID
     * @param approvals exact reviewed media digests @return visible proposal
     * @throws IOException if package verification or media approval fails */
    public synchronized ImportPreview previewImport(ContentPackage.Snapshot snapshot,UUID selected,
                                                    Map<String,String> approvals) throws IOException {
        var checked=ContentPackage.restore(snapshot.files());
        for (var asset:checked.edition().media()) {
            if (!ContentPackage.mediaApproved(checked.edition().world(),asset.path(),asset.sha256(),approvals))
                throw new IOException(asset.path()+": Medienfreigabe fehlt.");
        }
        return importPlan(checked,selected).preview();
    }

    /** @param preview previous checked proposal @return whether definitions or media were newly staged
     * @throws IOException if the preview belongs to another project or conflicts with current state */
    public synchronized boolean applyImport(ImportPreview preview) throws IOException {
        if (preview.owner!=this || !preview.applicable()) throw new IOException("Keine anwendbare Importvorschau.");
        var plan=importPlan(preview.snapshot,preview.selected);
        if (!plan.preview().applicable()) throw new Conflict(plan.preview().problems());
        return remember(plan.changes(),plan.media());
    }

    /** @param snapshot checked package @param selected requested definition UUID
     * @return dependency closure prepared against the current destination
     * @throws IOException if source or asset data cannot be verified */
    private ImportPlan importPlan(ContentPackage.Snapshot snapshot,UUID selected) throws IOException {
        var project=WorldProject.fromDefinitions(snapshot.edition().definitions());
        var selectedFile=project.definition(selected).orElseThrow(()->new IOException("Definition nicht im Paket."));
        if (selectedFile.kind()==WorldProject.Kind.WORLD) throw new IOException("World.json wird beim Einzelimport beibehalten.");
        var graph=ContentGraph.check(project);
        var pending=new ArrayDeque<UUID>();
        var included=new LinkedHashSet<UUID>();
        pending.add(selected);
        while (!pending.isEmpty()) {
            var id=pending.removeFirst();
            if (included.add(id)) pending.addAll(graph.directDependencies(id));
        }
        var closure=project.definitions().stream().filter(file->included.contains(file.id())
                && file.kind()!=WorldProject.Kind.WORLD).toList();
        var changes=new ArrayList<Mutation>();
        var entries=new ArrayList<ImportEntry>();
        var problems=new ArrayList<String>();
        for (var file:closure) {
            var local=document(file.id()).orElse(null);
            entries.add(new ImportEntry(file.id(),file.path(),file.equals(local)));
            if (local==null) changes.add(new Mutation(file.id(),null,file));
            else if (!file.equals(local)) problems.add(file.path()+": UUID bereits mit einem anderen Stand vorhanden.");
        }
        var files=snapshot.files();
        var assets=new LinkedHashMap<String,Media>();
        var dependencies=ContentPackage.mediaReferences(closure,graph).keySet();
        for (var path:dependencies) {
            var bytes=files.get(path);
            if (bytes==null) throw new IOException(path+": Geprüfte Mediendatei fehlt.");
            var staged=media.get(path);
            if (staged!=null) {
                if (!Arrays.equals(staged.bytes(),bytes)) problems.add(path+": Andere Mediendatei bereits vorgemerkt.");
                continue;
            }
            var existing=ProjectFiles.asset(root,path,bytes.length);
            if (existing==null) assets.put(path,new Media(bytes,false));
            else if (!Arrays.equals(existing,bytes)) problems.add(path+": Andere Mediendatei bereits vorhanden.");
            else if (!changes.isEmpty()) assets.put(path,new Media(bytes,true));
        }
        if (problems.isEmpty()) try {
            var candidate=checkMutation(changes);
            var known=ContentGraph.check(WorldProject.fromDefinitions(definitions())).problems();
            for (var problem:ContentGraph.check(candidate).problems()) if (!known.contains(problem)) problems.add(problem);
        } catch (IOException invalid) { problems.addAll(diagnostic(invalid)); }
        return new ImportPlan(new ImportPreview(this,selected,entries,List.copyOf(dependencies),problems,snapshot),changes,assets);
    }

    /** @param id requested local identity @return current definition */
    private WorldProject.Definition required(UUID id) {
        return document(id).orElseThrow(()->new IllegalArgumentException("Unbekannte Definition: "+id));
    }

    /** @param changes prospective actions @return structurally checked candidate
     * @throws IOException if any definition path or structure conflicts */
    private WorldProject checkMutation(List<Mutation> changes) throws IOException {
        var candidate=new LinkedHashMap<UUID,WorldProject.Definition>();
        definitions().forEach(entry->candidate.put(entry.id(),entry));
        for (var change:changes) {
            if (change.after()==null) candidate.remove(change.id());
            else {
                ProjectFiles.resolve(root,change.after().path());
                candidate.put(change.id(),change.after());
            }
        }
        return WorldProject.fromDefinitions(List.copyOf(candidate.values()));
    }

    /** @param changes new actions @param assets new media payload @return whether a history step was recorded */
    private boolean remember(List<Mutation> changes,Map<String,Media> assets) {
        if (changes.isEmpty() && assets.isEmpty()) return false;
        var step=new Edit(List.copyOf(changes),Map.copyOf(assets));
        apply(step,true);
        undo.push(step);
        if (undo.size()>HISTORY_LIMIT) undo.removeLast();
        redo.clear();
        return true;
    }

    /** @return whether a local action was restored */
    public synchronized boolean undo() {
        var action=undo.pollFirst();
        if (action==null) return false;
        apply(action,false);
        redo.push(action);
        return true;
    }

    /** @return whether a previously undone action could be re-applied */
    public synchronized boolean redo() {
        var action=redo.pollFirst();
        if (action==null) return false;
        apply(action,true);
        undo.push(action);
        return true;
    }

    /** @return whether any definition differs from its last confirmed saved content */
    public synchronized boolean dirty() { return !drafts.isEmpty() || !media.isEmpty(); }
    /** @return whether the preceding local action is available */
    public synchronized boolean canUndo() { return !undo.isEmpty(); }
    /** @return whether the last undone action is available */
    public synchronized boolean canRedo() { return !redo.isEmpty(); }

    /** @return structural diagnostics and, for structurally valid sources, resolved reference diagnostics */
    public synchronized Validation validate() {
        try {
            var candidate=WorldProject.fromDefinitions(definitions());
            return new Validation(List.of(),ContentGraph.check(candidate).problems());
        } catch (IOException invalid) {
            return new Validation(invalid.getMessage().lines().toList(),List.of());
        }
    }

    /** @return whether an external change was applied or remains in conflict @throws IOException on unavailable storage */
    public synchronized Refresh refresh() throws IOException { return refresh(false); }

    /** @param pendingEditorChanges true when a UI retains text that is not yet a parsed draft
     * @return fresh clean project state or the conflict without discarding editor work
     * @throws IOException on unavailable storage */
    public synchronized Refresh refresh(boolean pendingEditorChanges) throws IOException {
        ProjectFiles.Snapshot snapshot;
        try { snapshot=ProjectFiles.open(root); }
        catch (Conflict changed) { return new Refresh(Status.CONFLICT,changed.paths()); }
        catch (IOException changed) { return new Refresh(Status.CONFLICT,diagnostic(changed)); }
        var delta=ProjectFiles.differences(base.bytes(),snapshot.bytes());
        if (delta.isEmpty()) return new Refresh(Status.UNCHANGED,List.of());
        if (dirty() || pendingEditorChanges) return new Refresh(Status.CONFLICT,delta);
        adopt(snapshot);
        return new Refresh(Status.RELOADED,delta);
    }

    /** Explicitly discard local changes and history after obtaining a valid replacement base.
     * @throws IOException if the current project cannot be adopted */
    public synchronized void reload() throws IOException { adopt(ProjectFiles.open(root)); }

    /** Save every pending definition together, after checking the exact authoring base.
     * @throws Conflict if an external editor changed the files
     * @throws IOException if the project is structurally invalid or the batch cannot commit */
    public synchronized void save() throws IOException {
        if (!dirty()) return;
        var candidate=WorldProject.fromDefinitions(proposed());
        base=ProjectFiles.locked(root,()->{
            ProjectFiles.recover(root);
            ProjectFiles.Snapshot current;
            try { current=ProjectFiles.capture(root); }
            catch (IOException changed) { throw new Conflict(diagnostic(changed)); }
            requireUnchanged(current);
            var before=new LinkedHashMap<String,byte[]>();
            var next=new LinkedHashMap<String,byte[]>();
            var all=new LinkedHashMap<>(current.bytes());
            for (var id:drafts.keySet()) current.project().definition(id).ifPresent(old->{
                before.put(old.path(),current.bytes().get(old.path()));
                all.remove(old.path());
            });
            for (var definition:candidate.definitions()) if (drafts.containsKey(definition.id())) {
                byte[] bytes=encode(definition.data());
                next.put(definition.path(),bytes);
                all.put(definition.path(),bytes);
            }
            for (var asset:media.entrySet()) {
                if (!reuse(asset.getKey(),asset.getValue())) next.put(asset.getKey(),asset.getValue().bytes());
            }
            ProjectFiles.commitChanges(root,before,next);
            return new ProjectFiles.Snapshot(candidate,Map.copyOf(all));
        });
        drafts.clear();
        questViews.clear();
        if (!media.isEmpty()) {
            // Once saved, a package asset can be shared by other definitions and stays in the project.
            retainDefinitions(undo);
            retainDefinitions(redo);
            media.clear();
        }
    }

    /** @param path intended local media @param approval exact validated source bytes
     * @return whether the existing file can be reused safely @throws IOException on an external change or read error */
    private boolean reuse(String path,Media approval) throws IOException {
        var existing=ProjectFiles.asset(root,path,approval.bytes().length);
        if (existing==null && !approval.present()) return false;
        if (!Arrays.equals(existing,approval.bytes())) throw new Conflict(List.of(path));
        return true;
    }

    /** @param history history retaining source mutations after their shared assets were saved */
    private static void retainDefinitions(Deque<Edit> history) {
        var definitions=history.stream().map(edit->new Edit(edit.changes(),Map.of())).toList();
        history.clear();
        history.addAll(definitions);
    }

    /** @param snapshot approved replacement base to adopt after a reload */
    private void adopt(ProjectFiles.Snapshot snapshot) {
        base=snapshot;
        drafts.clear();
        media.clear();
        questViews.clear();
        undo.clear();
        redo.clear();
    }

    /** @param failure underlying external read error @return safe description when the files cannot be compared */
    private static List<String> diagnostic(IOException failure) {
        return Objects.requireNonNullElse(failure.getMessage(),"Projektdateien konnten nicht gelesen werden.").lines().toList();
    }

    /** @param snapshot checked current disk state @throws Conflict on external changes */
    private void requireUnchanged(ProjectFiles.Snapshot snapshot) throws Conflict {
        var delta=ProjectFiles.differences(base.bytes(),snapshot.bytes());
        if (!delta.isEmpty()) throw new Conflict(delta);
    }

    /** @param edit stable history step @param forward whether to apply its newer definitions and media */
    private void apply(Edit edit,boolean forward) {
        questViews.clear();
        for (var change:edit.changes()) {
            var id=change.id();
            var original=base.project().definition(id).orElse(null);
            var direction=forward?change.after():change.before();
            var current=direction;
            if (direction!=null && original!=null) {
                current=revision(currentWithMetadata(direction,original),direction.data(),original.revision());
            }
            if (Objects.equals(current,original)) drafts.remove(id);
            else drafts.put(id,Optional.ofNullable(current));
        }
        if (forward) media.putAll(edit.media());
        else edit.media().keySet().forEach(media::remove);
    }

    /** @param pathOwner current draft location @param metadata owner of the persisted metadata
     * @return source metadata with the intended current file location */
    private static WorldProject.Definition currentWithMetadata(WorldProject.Definition pathOwner,
                                                               WorldProject.Definition metadata) {
        return new WorldProject.Definition(metadata.kind(),metadata.id(),metadata.revision(),pathOwner.path(),metadata.data());
    }

    /** @return all sources with one new revision for each semantically changed, existing definition
     * @throws IOException if an individual revision cannot advance */
    private List<WorldProject.Definition> proposed() throws IOException {
        var result=new ArrayList<WorldProject.Definition>();
        for (var definition:definitions()) {
            var original=base.project().definition(definition.id()).orElse(null);
            if (original==null || !drafts.containsKey(definition.id())) result.add(definition);
            else {
                if (original.revision()==Long.MAX_VALUE) throw new IOException(original.path()+": Keine weitere Revision verfügbar.");
                result.add(revision(definition,definition.data(),original.revision()+1));
            }
        }
        return result;
    }

    /** @param original stable identity and file kind @param data new authored fields @param revision correct revision
     * @return independent document with protected identity metadata */
    private static WorldProject.Definition revision(WorldProject.Definition original,ObjectNode data,long revision) {
        var metadata=original.data();
        var contents=data.deepCopy();
        contents.set("id",metadata.get("id"));
        if (revision==original.revision()) contents.set("revision",metadata.get("revision"));
        else if (revision<=Integer.MAX_VALUE) contents.put("revision",(int)revision);
        else contents.put("revision",revision);
        return new WorldProject.Definition(original.kind(),original.id(),revision,original.path(),contents);
    }

    /** @param data validated authored fields @return canonical UTF-8 bytes @throws IOException on serialization failure */
    private static byte[] encode(ObjectNode data) throws IOException {
        return WorldProject.canonical(data).getBytes(StandardCharsets.UTF_8);
    }
}
