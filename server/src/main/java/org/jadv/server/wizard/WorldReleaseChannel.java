package org.jadv.server.wizard;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.google.protobuf.Struct;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.WorldProject.Definition;
import de.jadventure.world.content.WorldProject;
import de.jadventure.world.content.exchange.ContentPackage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jadv.protocol.codec.Wire;
import org.jadv.server.adapter.jdbc.Database;
import org.jadv.server.content.projection.AuthoredStartup;
import org.jadv.server.content.release.ReleaseFightCheck;
import org.jadv.server.content.release.WorldContentImport;
import org.jadv.server.content.release.WorldContentStore;
import org.jadv.server.content.release.WorldReleases;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.text;

/** Session-scoped data exchange for confirmed authoring releases in the in-game wizard channel. */
public final class WorldReleaseChannel {
    /** Content byte limit of an individual request, leaving room for the packet envelope. */
    public static final int PART_LIMIT = 3_000;
    /** Maximum byte count for one encoded JSON file inventory received in a visit. */
    private static final int UPLOAD_LIMIT = 4 * 1024 * 1024;
    /** Maximum number of files including the inventory itself. */
    private static final int FILE_LIMIT = 4_097;
    /** Maximum number of rows in a single response. */
    private static final int PAGE_SIZE = 64;
    /** Fight rows carry more fields than content-change summaries. */
    private static final int FIGHT_PAGE_SIZE = 16;
    /** Exact fingerprint syntax shared by both package revisions and their base. */
    private static final Pattern FINGERPRINT = Pattern.compile("[0-9a-f]{64}");
    /** Strict data-only parser. Duplicate entry names are invalid even with identical contents. */
    private static final JsonFactory JSON = JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(2)
                    .maxNameLength(512).maxStringLength(UPLOAD_LIMIT).build())
            .build();

    /** Identifies the controlling visit in which the channel was created. */
    private final String arrival;
    /** At most one unfinished upload or checked preview is retained. */
    private Upload upload;
    /** Exact archived file bytes of a single explicitly requested export. */
    private Download download;
    /** Detached three-way review tied to the active head at start. */
    private ReleaseComparison comparison;
    /** Immutable confirmation token and proposal for this visit. */
    private Checked checked;

    /**
     * @param arrival controlling visit identifier
     */
    public WorldReleaseChannel(String arrival) {
        this.arrival = arrival;
    }

    /**
     * @param visit current controlling visit identifier
     * @return whether the channel belongs to this visit
     */
    public boolean matches(String visit) {
        return arrival.equals(visit);
    }

    /**
     * Processes one bounded request under the session's wizard epoch.
     * @param database authoritative account world
     * @param author authenticated wizard identifier
     * @param request wizard request
     * @return private transfer, preview, confirmation or status data
     * @throws IllegalStateException on temporary database failure
     * @throws SecurityException if authority changed during the operation
     */
    public Struct respond(Database database, UUID author, Struct request) {
        try {
            return switch (text(request,"mode")) {
                case "export" -> export(database,request);
                case "begin" -> begin(request);
                case "compare" -> compare(database,request);
                case "compare-page" -> database.transaction(connection->currentComparison(connection,request).page(request));
                case "compare-value" -> database.transaction(connection->currentComparison(connection,request).value(request));
                case "compare-choice" -> database.transaction(connection->currentComparison(connection,request).choose(request));
                case "compare-apply" -> compareApply(database,request);
                case "part" -> part(request);
                case "preview" -> preview(database,request);
                case "preview-page" -> previewPage(currentPreview(database,request),index(request,"offset"));
                case "preview-dependencies" -> previewDependencies(currentPreview(database,request),index(request,"offset"));
                case "preview-yields" -> previewYields(currentPreview(database,request),index(request,"offset"));
                case "preview-items" -> previewItems(currentPreview(database,request),index(request,"offset"));
                case "preview-fights" -> previewFights(database,request);
                case "confirm" -> confirm(database,author,request);
                case "rollback" -> rollback(database,request);
                case "status" -> status(database,index(request,"offset"));
                case "status-definitions" -> statusDefinitions(database,request);
                case "discard" -> {
                    clear();
                    yield data("mode","discard","message","Weltentwurf verworfen.");
                }
                default -> throw new IllegalArgumentException("Unbekannte Aktion für Weltfreigaben.");
            };
        } catch (IOException | IllegalArgumentException failure) {
            clear();
            return data("mode","error","message",bounded(failure.getMessage(),2_048));
        } catch (SQLException failure) {
            clear();
            var state = failure.getSQLState();
            if (state!=null && state.matches("JA[0-9]{3}"))
                return data("mode","error","message",bounded(failure.getMessage(),2_048));
            throw new IllegalStateException("Weltfreigabe konnte nicht bestätigt werden.",failure);
        } catch (SecurityException failure) {
            clear();
            throw failure;
        }
    }

    /** @param database authoritative archive @param request first request or exact file and byte offset
     * @return pinned active export metadata or a bounded byte page
     * @throws SQLException if the archive or authority is unavailable */
    private Struct export(Database database,Struct request) throws SQLException {
        if (!request.containsFields("key")) {
            clear();
            return database.transaction(connection->{
                var active=WorldContentStore.load(connection);
                var files=active.files().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(entry->
                        new ExportFile(entry.getKey(),entry.getValue(),ContentPackage.checksum(entry.getValue()))).toList();
                long revision=active.edition().definitions().stream().filter(entry->entry.kind()==WorldProject.Kind.WORLD)
                        .findFirst().orElseThrow().revision();
                download=new Download(UUID.randomUUID().toString(),active.edition().fingerprint(),revision,files);
                return data("mode","export","key",download.key(),"base",download.base(),"revision",
                        Long.toString(download.revision()),"files",files.size(),"partLimit",PART_LIMIT);
            });
        }
        int file=index(request,"file"),start=index(request,"offset");
        if (download==null || !download.key().equals(text(request,"key")) || file>=download.files().size())
            throw new IllegalArgumentException("Export fehlt oder gehört nicht zu diesem Besuch.");
        // Cached bytes have the same revocable authorization as a database-backed preview page.
        return database.transaction(connection->{
            var payload=download.files().get(file);
            byte[] bytes=payload.bytes();
            return data("mode","export-part","key",download.key(),"base",download.base(),"file",file,"path",payload.path(),
                    "size",bytes.length,"sha256",payload.sha256(),"offset",start,"part",part(bytes,start),
                    "next",next(Math.min(bytes.length,start+PART_LIMIT),bytes.length));
        });
    }

    /** @param bytes exact archive or conflict value @param offset raw byte offset @return bounded Base64 block */
    public static String part(byte[] bytes,int offset) {
        if (offset<0 || offset>bytes.length || offset==bytes.length && bytes.length!=0)
            throw new IllegalArgumentException("Ungültige Blockposition.");
        return Base64.getEncoder().encodeToString(Arrays.copyOfRange(bytes,offset,Math.min(bytes.length,offset+PART_LIMIT)));
    }

    /** @param database archive and authority @param request completed upload selector
     * @return current private comparison summary @throws IOException on invalid package or asset
     * @throws SQLException on stale or unknown source history */
    private Struct compare(Database database,Struct request) throws IOException,SQLException {
        var current=requireUpload(request);
        upload=null;
        var incoming=read(current.payload.toString());
        if (!current.base.equals(incoming.edition().baseFingerprint()))
            throw new IllegalArgumentException("Die Basis im Weltpaket stimmt nicht mit der Übertragung überein.");
        var draft=database.transaction(connection->{
            var active=WorldContentStore.load(connection);
            var ancestor=current.base.equals(active.edition().fingerprint())?active:
                    WorldContentStore.activeHistory(connection,current.base);
            return new ReleaseComparison(ancestor,active,incoming);
        });
        approvals(database,draft.active(),incoming.edition());
        return database.transaction(connection->{
            if (!WorldContentStore.activeFingerprint(connection).equals(draft.active().fingerprint())) throw stalePreview();
            comparison=draft;
            return draft.summary();
        });
    }

    /** @param connection current world @param request exact comparison token @return still-current private review
     * @throws SQLException on invalid authorization or unavailable storage */
    private ReleaseComparison currentComparison(Connection connection,Struct request) throws SQLException {
        if (comparison==null || !comparison.matches(request,WorldContentStore.activeFingerprint(connection)))
            throw new IllegalArgumentException("Vergleich fehlt oder die aktuelle Weltfassung wurde geändert.");
        return comparison;
    }

    /** @param database current world @param request exact selected deletion offers
     * @return a fresh ordinary release preview, or refusal leaving the requested choices available
     * @throws IOException on incompatible package bytes @throws SQLException on unavailable storage */
    private Struct compareApply(Database database,Struct request) throws IOException,SQLException {
        var draft=database.transaction(connection->currentComparison(connection,request));
        var removals=new LinkedHashSet<UUID>();
        for (var entry:org.jadv.protocol.extension.Wizard.rows(request,"removals")) {
            if (!removals.add(UUID.fromString(text(entry,"id"))))
                throw new IllegalArgumentException("Entfernen nur einmal pro Definition bestätigen.");
        }
        WorldReleases.Preview proposal;
        try {
            proposal=database.transaction(connection->draft.apply(connection,removals));
        } catch (IllegalArgumentException blocked) {
            return data("mode","error","comparison",draft.key(),"message",bounded(blocked.getMessage(),2_048));
        } catch (SQLException blocked) {
            if (!WorldContentStore.INVALID.equals(blocked.getSQLState())) throw blocked;
            return data("mode","error","comparison",draft.key(),"message",bounded(blocked.getMessage(),2_048));
        }
        approvals(database,draft.active(),proposal.candidate().edition());
        checked=checked(draft.active(),proposal,draft.active().fingerprint(),false);
        return database.transaction(connection->{
            if (!WorldContentStore.activeFingerprint(connection).equals(draft.active().fingerprint())) throw stalePreview();
            comparison=null;
            return previewPage(checked,0);
        });
    }

    /**
     * @param request transfer request with exact active base fingerprint
     * @return identifier and limits for an empty transfer
     */
    private Struct begin(Struct request) {
        clear();
        upload = new Upload(fingerprint(request),UUID.randomUUID().toString());
        return data("mode","upload","transfer",upload.key,"offset",0,"limit",UPLOAD_LIMIT,
                "partLimit",PART_LIMIT);
    }

    /**
     * @param request one ordered UTF-8 part with an exact cumulative byte offset
     * @return next expected offset
     */
    private Struct part(Struct request) {
        var current = requireUpload(request);
        var text = text(request,"part");
        int length = text.getBytes(StandardCharsets.UTF_8).length;
        if (index(request,"offset")!=current.bytes || length==0 || length>PART_LIMIT
                || length>UPLOAD_LIMIT-current.bytes)
            throw new IllegalArgumentException("Ungültiger Block oder Größenlimit für das Weltpaket überschritten.");
        current.payload.append(text);
        current.bytes += length;
        return data("mode","upload","transfer",current.key,"offset",current.bytes);
    }

    /**
     * @param database authoritative account world
     * @param request finalise the transfer identified by its token
     * @return first page of the checked change list
     * @throws IOException on invalid package or missing media approval
     * @throws SQLException on stale or unreadable storage
     */
    private Struct preview(Database database, Struct request) throws IOException, SQLException {
        var current = requireUpload(request);
        upload = null;
        var fights=request.getFieldsMap().get("fights");
        if (fights!=null && !fights.hasBoolValue())
            throw new IllegalArgumentException("Ungültige Auswahl für die Kampfprüfung.");
        var candidate = read(current.payload.toString());
        if (!current.base.equals(candidate.edition().baseFingerprint()))
            throw new IllegalArgumentException("Die Basis im Weltpaket stimmt nicht mit der Übertragung überein.");
        return database.transaction(connection->{
            var active=WorldContentStore.load(connection);
            if (!current.base.equals(active.edition().fingerprint())) throw stalePreview();
            try {
                approvals(database,active.edition(),candidate.edition());
                var proposal=WorldReleases.checkedPreview(connection,active,candidate);
                checked=checked(active.edition(),proposal,current.base,fights!=null && fights.getBoolValue());
                return previewPage(checked,0);
            } catch (IOException invalid) {
                throw new SQLException(invalid.getMessage(),WorldContentStore.INVALID,invalid);
            }
        });
    }

    /**
     * @param database authoritative account world
     * @param request history revision and current base fingerprint
     * @return first page of a new undo proposal
     * @throws IOException if a historical asset requires separate approval before reuse
     * @throws SQLException on invalid history selection
     */
    private Struct rollback(Database database, Struct request) throws IOException, SQLException {
        clear();
        String base = fingerprint(request);
        String revision = text(request,"revision");
        if (!revision.matches("[1-9][0-9]{0,18}"))
            throw new IllegalArgumentException("Ungültige Weltrevision.");
        long number = Long.parseLong(revision);
        return database.transaction(connection->{
            var active=WorldContentStore.load(connection);
            if (!base.equals(active.edition().fingerprint())) throw stalePreview();
            var proposal=WorldReleases.rollback(connection,active,number);
            try {
                approvals(database,active.edition(),proposal.candidate().edition());
                checked=checked(active.edition(),proposal,base,false);
                return previewPage(checked,0);
            } catch (IOException invalid) {
                throw new SQLException(invalid.getMessage(),WorldContentStore.INVALID,invalid);
            }
        });
    }

    /**
     * @param database authoritative account world
     * @param author authenticated wizard
     * @param request exact preview token and base plus confirmation of any proposed removals
     * @return durable release number as decimal text
     * @throws IOException if a newly supplied asset no longer has approval
     * @throws SQLException on stale or unavailable storage
     */
    private Struct confirm(Database database, UUID author, Struct request) throws IOException, SQLException {
        var proposal = currentPreview(database,request);
        if (!proposal.preview.base().equals(fingerprint(request)))
            throw new IllegalArgumentException("Die Vorschau verwendet eine andere Ausgangsfassung.");
        if (proposal.removals>0) {
            var remove = request.getFieldsMap().get("remove");
            if (remove==null || !remove.hasBoolValue() || !remove.getBoolValue())
                throw new IllegalArgumentException("Entfernen separat bestätigen.");
        }
        if (proposal.preview.combatChanged()) {
            var fight=proposal.fights.view();
            if (!"READY".equals(fight.state())) {
                String message="PENDING".equals(fight.state())
                        ? "Die Kampfprüfung läuft. Vorschau erneut abfragen."
                        : "Die Kampfprüfung sperrt diese Freigabe. Bericht ansehen.";
                return data("mode","error","fightState",fight.state(),"message",message);
            }
        }
        var active = database.transaction(WorldContentStore::load).edition();
        if (!proposal.preview.base().equals(active.fingerprint())) throw stalePreview();
        approvals(database,active,proposal.preview.candidate().edition());
        long release = database.transaction(connection -> WorldReleases.confirm(connection,author,proposal.preview));
        clear();
        return data("mode","confirmed","release",Long.toString(release));
    }

    /**
     * Rechecks the operator's independent media record for newly supplied bytes. Previously
     * approved bytes of the exact active asset may be reused at the same path.
     * @param database authoritative account world and server-local configuration
     * @param active approved active package
     * @param candidate checked proposed package
     * @throws IOException on missing approval for a newly supplied asset
     */
    private static void approvals(Database database, ContentPackage.Edition active, ContentPackage.Edition candidate)
            throws IOException {
        var old = new HashMap<String,String>();
        for (var entry : active.media()) old.put(entry.path(),entry.sha256());
        var changed = candidate.media().stream()
                .filter(media -> !media.sha256().equals(old.get(media.path()))).toList();
        if (changed.isEmpty()) return;
        var approved = WorldContentImport.approvals(database.getSettings().getValues().get("JADV_WORLD_MEDIA_APPROVALS"));
        for (var item : changed) {
            if (!ContentPackage.mediaApproved(candidate.world(),item.path(),item.sha256(),approved))
                throw new IOException("Medienfreigabe fehlt: " + item.path());
        }
    }

    /**
     * @param active the edition that was active when the preview was computed
     * @param proposal independently checked candidate
     * @param expected base the author selected
     * @param forceFights whether a report was requested even when combat is unchanged
     * @return private preview identity and ordered changed rows
     */
    private static Checked checked(ContentPackage.Edition active, WorldReleases.Preview proposal, String expected,
                                   boolean forceFights) throws IOException {
        if (!expected.equals(proposal.base()) || !expected.equals(active.fingerprint()))
            throw stalePreview();
        var before = definitions(active);
        var after = definitions(proposal.candidate().edition());
        int removals = 0;
        boolean huntChanges = false;
        var rows = new ArrayList<Struct>();
        for (var group : proposal.plan().groups()) {
            for (var id : group.definitions().stream().sorted().toList()) {
                var old = before.get(id);
                var revised = after.get(id);
                if (old==null && revised==null) continue;
                if (revised==null) removals++;
                var kind=(revised!=null?revised:old).kind();
                huntChanges|=switch (kind) {
                    case BALANCING, ITEMS, LEVELS, NPCS, LOOT_TABLES -> true;
                    default -> false;
                };
                rows.add(data("id",id.toString(),"point",group.point().name(),
                        "path",revised!=null?revised.path():old.path(),
                        "change",old==null?"NEW":revised==null?"REMOVE":"CHANGE"));
            }
        }
        List<Struct> yields=List.of();
        if (huntChanges) {
            var candidate=AuthoredStartup.load(proposal.candidate());
            yields=candidate.loot().huntingYields(candidate.huntingLevels());
        }
        var oldProject=WorldProject.fromDefinitions(active.definitions());
        var newProject=WorldProject.fromDefinitions(proposal.candidate().edition().definitions());
        var oldGraph=ContentGraph.check(oldProject);
        var newGraph=ContentGraph.check(newProject);
        var dependencies=new ArrayList<Struct>();
        for (var group:proposal.plan().groups()) for (var id:group.definitions().stream().sorted().toList()) {
            var definition=after.get(id);
            if (definition==null) definition=before.get(id);
            if (definition==null) continue;
            var links=after.containsKey(id)?WorldReleases.dependencies(newProject,newGraph,oldProject,id):
                    WorldReleases.dependencies(oldProject,oldGraph,oldProject,id);
            for (var link:links) dependencies.add(data("id",id.toString(),"path",definition.path(),
                    "dependency",link.id().toString(),"dependencyPath",link.path(),"pending",link.pending()));
        }
        return new Checked(UUID.randomUUID().toString(),proposal,List.copyOf(rows),removals,yields,List.copyOf(dependencies),
                ReleaseFightCheck.start(proposal,forceFights));
    }

    /**
     * @param edition selected world package
     * @return definitions by stable identity
     */
    private static Map<UUID,Definition> definitions(ContentPackage.Edition edition) {
        var definitions = new HashMap<UUID,Definition>();
        for (var item : edition.definitions()) definitions.put(item.id(),item);
        return definitions;
    }

    /**
     * @param preview checked proposal of the current visit
     * @param start zero-based change offset
     * @return private page with exact confirmation metadata
     */
    private static Struct previewPage(Checked preview, int start) {
        int end = pageEnd(start,preview.rows.size());
        var fight=preview.fights.view();
        return data("mode","preview","preview",preview.key,"base",preview.preview.base(),
                "fingerprint",preview.preview.candidate().edition().fingerprint(),
                "total",preview.rows.size(),"removals",preview.removals,"yieldTotal",preview.yields.size(),
                "itemTotal",preview.preview.itemImpact().size(),"dependencyTotal",preview.dependencies.size(),"fightState",fight.state(),
                "fightTotal",fight.rows().size(),"fightMessage",bounded(fight.message(),2_048),
                "rows",preview.rows.subList(start,end),"next",next(end,preview.rows.size()));
    }

    /** @param preview checked proposal from the owning visit @param start direct dependency offset
     * @return bounded checked relationships affecting this release */
    private static Struct previewDependencies(Checked preview,int start) {
        int end=pageEnd(start,preview.dependencies);
        return data("mode","preview-dependencies","preview",preview.key,"base",preview.preview.base(),
                "rows",preview.dependencies.subList(start,end),"next",next(end,preview.dependencies.size()));
    }

    /** @param preview live bound proposal @param start zero-based row offset
     * @return bounded preview rows of the two published respawn rates */
    private static Struct previewYields(Checked preview,int start) {
        int end=pageEnd(start,preview.yields.size());
        return data("mode","preview-yields","rows",preview.yields.subList(start,end),
                "next",next(end,preview.yields.size()));
    }

    /** @param preview currently authorized checked proposal @param start zero-based row offset
     * @return bounded anonymous durable stock and factor reference rows */
    private static Struct previewItems(Checked preview,int start) {
        var impact=preview.preview.itemImpact();
        int end=pageEnd(start,impact.size());
        return data("mode","preview-items","rows",impact.subList(start,end),"next",next(end,impact.size()));
    }

    /** @param database authoritative account world @param request exact preview token and page offset
     * @return bounded fight rows and the current state of the preview's background report
     * @throws SQLException when the active world cannot be read */
    private Struct previewFights(Database database,Struct request) throws SQLException {
        var preview=currentPreview(database,request);
        var result=preview.fights.view();
        int start=index(request,"offset");
        int total=result.rows().size();
        if (start<0 || start>total) throw new IllegalArgumentException("Ungültiger Seitenanfang.");
        int end=start+Math.min(FIGHT_PAGE_SIZE,total-start);
        return data("mode","preview-fights","preview",preview.key,"base",preview.preview.base(),
                "fightState",result.state(),"fightTotal",total,"fightMessage",bounded(result.message(),2_048),
                "rows",result.rows().subList(start,end),"next",next(end,total));
    }

    /** @param database authoritative account world @param request the visit's private preview token
     * @return the preview only while its exact selected base remains active
     * @throws SQLException when authoritative storage is unavailable */
    private Checked currentPreview(Database database,Struct request) throws SQLException {
        var preview=requirePreview(request);
        if (!preview.preview.base().equals(database.transaction(WorldContentStore::activeFingerprint)))
            throw stalePreview();
        return preview;
    }

    /** @return refusal to reuse a preview once another world edition has become active */
    private static IllegalArgumentException stalePreview() {
        return new IllegalArgumentException("Die Ausgangsfassung ist veraltet. Vorschau erneut anfordern.");
    }

    /**
     * @param database current world database
     * @param start zero-based status row offset
     * @return page of durable status and activation or failure reasons
     * @throws SQLException on unavailable storage
     */
    private static Struct status(Database database, int start) throws SQLException {
        return database.transaction(connection -> {
            var active = WorldContentStore.load(connection).edition();
            long revision = active.definitions().stream()
                    .filter(definition -> definition.kind()==WorldProject.Kind.WORLD).findFirst().orElseThrow().revision();
            var states = WorldReleases.status(connection);
            int end = pageEnd(start,states.size());
            var rows = states.subList(start,end).stream().map(state -> data(
                    "release",Long.toString(state.release()),"group",state.group(),"status",bounded(state.status(),32),
                    "point",bounded(state.point(),32),"reason",bounded(state.reason(),512),
                    "fingerprint",bounded(state.fingerprint(),64),"effectiveRevision",
                    state.effectiveRevision()==null?"":Long.toString(state.effectiveRevision()))).toList();
            return data("mode","status","base",active.fingerprint(),"revision",Long.toString(revision),
                    "total",states.size(),"rows",rows,"next",next(end,states.size()));
        });
    }

    /** @param database account world @param request head and status group selector
     * @return a bounded definition or dependency page @throws SQLException on unavailable archive */
    private static Struct statusDefinitions(Database database,Struct request) throws SQLException {
        String base=fingerprint(request);
        String selected=text(request,"release");
        if (!selected.matches("0|[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Ungültige Weltrevision.");
        long release=Long.parseLong(selected);
        int group=index(request,"group"),start=index(request,"offset");
        return database.transaction(connection->{
            var active=WorldContentStore.load(connection);
            if (!base.equals(active.edition().fingerprint())) throw stalePreview();
            var definitions=WorldReleases.statusDefinitions(connection,active,release,group);
            if (request.containsFields("definition")) {
                UUID id=UUID.fromString(text(request,"definition"));
                var definition=definitions.stream().filter(row->row.id().equals(id)).findFirst()
                        .orElseThrow(()->new IllegalArgumentException("Definition fehlt in dieser Freigabegruppe."));
                var dependencies=definition.dependencies().stream().map(WorldReleaseChannel::dependency).toList();
                int end=pageEnd(start,dependencies);
                return data("mode","status-definitions","base",base,"release",selected,"group",group,"definition",id.toString(),
                        "total",dependencies.size(),"rows",dependencies.subList(start,end),"next",next(end,dependencies.size()));
            }
            var rows=definitions.stream().map(row->data("id",row.id().toString(),"path",row.path(),"status",row.status(),
                    "point",row.point(),"reason",bounded(row.reason(),512),"removed",row.removed(),
                    "dependencyTotal",row.dependencies().size(),
                    "dependencies",row.dependencies().stream().limit(16).map(WorldReleaseChannel::dependency).toList())).toList();
            int end=pageEnd(start,rows);
            return data("mode","status-definitions","base",base,"release",selected,"group",group,"total",rows.size(),
                    "rows",rows.subList(start,end),"next",next(end,rows.size()));
        });
    }

    /** @param row direct typed reference @return public authoring dependency within the private wizard view */
    private static Struct dependency(WorldReleases.Dependency row) {
        return data("id",row.id().toString(),"path",row.path(),"pending",row.pending());
    }

    /** @param start requested row offset @param rows full private result @return safe exclusive page end */
    public static int pageEnd(int start,List<Struct> rows) {
        int limit=pageEnd(start,rows.size());
        int bytes=0;
        int end=start;
        for (;end<limit;end++) {
            bytes+=rows.get(end).getSerializedSize()+12;
            if (bytes>Wire.LIMIT/2) break;
        }
        if (start<limit && end==start) throw new IllegalArgumentException("Eine Vorschauzeile ist zu groß.");
        return end;
    }

    /**
     * @param start requested row offset
     * @param size current result size
     * @return exclusive end of the bounded page
     */
    private static int pageEnd(int start, int size) {
        if (start<0 || start>size) throw new IllegalArgumentException("Ungültiger Seitenanfang.");
        return start+Math.min(PAGE_SIZE,size-start);
    }

    /**
     * @param end end of current page
     * @param size total rows
     * @return decimal continuation offset or an empty string after the last page
     */
    public static String next(int end, int size) {
        return end<size?Integer.toString(end):"";
    }

    /**
     * @param request data carrying the current transfer token
     * @return unfinished transfer for this visit
     */
    private Upload requireUpload(Struct request) {
        if (upload==null || !upload.key.equals(text(request,"transfer")))
            throw new IllegalArgumentException("Übertragung fehlt oder ist veraltet.");
        return upload;
    }

    /**
     * @param request data echoing the current private preview token
     * @return checked proposal for this visit
     */
    private Checked requirePreview(Struct request) {
        if (checked==null || !checked.key.equals(text(request,"preview")))
            throw new IllegalArgumentException("Vorschau fehlt oder ist veraltet.");
        return checked;
    }

    /**
     * @param request data selecting the base fingerprint
     * @return exact fingerprint supplied by the author
     */
    private static String fingerprint(Struct request) {
        String base = text(request,"base");
        if (!FINGERPRINT.matcher(base).matches()) throw new IllegalArgumentException("Ungültige Ausgangsfassung.");
        return base;
    }

    /**
     * Decodes the bounded data-only inventory. Files are verified in memory.
     * @param payload JSON object mapping package-relative names to Base64 contents
     * @return verified files and immutable edition
     * @throws IOException on malformed data or inconsistent files
     */
    private static ContentPackage.Snapshot read(String payload) throws IOException {
        var files = new HashMap<String,byte[]>();
        try (var parser = JSON.createParser(payload)) {
            if (parser.nextToken()!=JsonToken.START_OBJECT) throw new IOException("JSON-Objekt erwartet.");
            while (parser.nextToken()==JsonToken.FIELD_NAME) {
                String name = parser.currentName();
                if (files.size()>=FILE_LIMIT || parser.nextToken()!=JsonToken.VALUE_STRING)
                    throw new IOException("Ungültiger Paketdateieintrag.");
                files.put(name,Base64.getDecoder().decode(parser.getText()));
            }
            if (parser.currentToken()!=JsonToken.END_OBJECT || parser.nextToken()!=null)
                throw new IOException("Ungültiges Paketdateiverzeichnis.");
        } catch (IOException | IllegalArgumentException failure) {
            throw new IOException("Weltpaket ist kein eindeutiges Verzeichnis aus Base64-Dateien.");
        }
        return ContentPackage.restore(files);
    }

    /**
     * @param message diagnostic text
     * @param limit maximum Unicode code points in a diagnostic
     * @return a bounded message without splitting a Unicode code point
     */
    public static String bounded(String message, int limit) {
        String value = Objects.toString(message,"");
        return value.codePointCount(0,value.length())<=limit?value
                :value.substring(0,value.offsetByCodePoints(0,limit))+"…";
    }

    /** Discards all session-local authoring data and stops any outstanding fight report. */
    public void close() {
        clear();
    }

    /** Discards all session-local authoring data. */
    private void clear() {
        upload = null;
        download=null;
        comparison=null;
        if (checked!=null) checked.fights.close();
        checked = null;
    }

    /** @param path original archive path @param bytes exact immutable content @param sha256 verified bytes checksum */
    private record ExportFile(String path,byte[] bytes,String sha256) {}

    /** @param key private export selector @param base originally active fingerprint @param revision archived active revision
     * @param files exact archive ordered by file path */
    private record Download(String key,String base,long revision,List<ExportFile> files) {}

    /** One ordered transfer tied to the author's selected base. */
    private static final class Upload {
        /** Base fingerprint supplied at transfer start. */
        final String base;
        /** Token of this one transfer. */
        final String key;
        /** Raw JSON supplied in individually authorised parts. */
        final StringBuilder payload = new StringBuilder();
        /** Number of UTF-8 bytes accepted. */
        int bytes;

        /**
         * @param base exact base fingerprint
         * @param key transfer token
         */
        Upload(String base, String key) {
            this.base = base;
            this.key = key;
        }
    }

    /**
     * @param key single-use preview token
     * @param preview checked proposal
     * @param rows ordered preview changes
     * @param removals number of definitions whose removal requires separate confirmation
     * @param yields immediate hunting yield rows
     * @param dependencies checked direct references in the preview
     * @param fights bounded report job for this preview only
     */
    private record Checked(String key,WorldReleases.Preview preview,List<Struct> rows,int removals,List<Struct> yields,
                           List<Struct> dependencies,ReleaseFightCheck fights) {}
}
