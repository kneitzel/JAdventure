package org.jadv.server.wizard;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.protobuf.Struct;
import de.jadventure.world.content.WorldProject.Definition;
import de.jadventure.world.content.exchange.ContentMerge;
import de.jadventure.world.content.exchange.ContentPackage;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.server.content.release.WorldReleases;

import static org.jadv.protocol.extension.Wizard.data;
import static org.jadv.protocol.extension.Wizard.index;
import static org.jadv.protocol.extension.Wizard.text;

/** Detached three-way comparison bound to the exact active head of one wizard visit. */
final class ReleaseComparison {
    /** One immutable exported starting point. */
    private final ContentPackage.Snapshot ancestor;
    /** Exact active edition at the start of this comparison. */
    private final ContentPackage.Snapshot active;
    /** Exact checked offline package. */
    private final ContentPackage.Snapshot incoming;
    /** Private request selector for this visit. */
    private final String key=UUID.randomUUID().toString();
    /** Stable conflict order throughout the faceted review. */
    private final List<ContentMerge.Conflict> conflicts;
    /** Portable display locations for all definitions on any branch. */
    private final Map<UUID,String> paths=new LinkedHashMap<>();
    /** Only explicit choices for an actual conflict. */
    private final Map<ContentMerge.Address,ContentMerge.Choice> choices=new LinkedHashMap<>();
    /** Projection using the current choices and retaining the offered removals. */
    private ContentMerge.Plan plan;
    /** Last requested full value, to avoid repeatedly encoding a large array during paging. */
    private Detail detail;

    /** @param id checked ordinal @param side selected value @param present whether the JSON value is present
     * @param bytes exact UTF-8 data, including JSON null when supplied */
    private record Detail(int id,ContentMerge.Choice side,boolean present,byte[] bytes) {}

    /** @param ancestor exported basis @param active checked current head @param incoming verified submitted package */
    public ReleaseComparison(ContentPackage.Snapshot ancestor,ContentPackage.Snapshot active,ContentPackage.Snapshot incoming) {
        this.ancestor=ancestor;
        this.active=active;
        this.incoming=incoming;
        for (var edition:List.of(ancestor.edition(),active.edition(),incoming.edition()))
            for (var definition:edition.definitions()) paths.put(definition.id(),definition.path());
        plan=merge(Set.of());
        conflicts=plan.conflicts();
    }

    /** @return private comparison selector for repairable errors */
    public String key() { return key; }

    /** @return original active edition at the moment this view was checked */
    public ContentPackage.Edition active() { return active.edition(); }

    /** @param request private comparison context @param head fingerprint currently effective
     * @return whether the request still addresses this comparison */
    public boolean matches(Struct request,String head) {
        return key.equals(text(request,"key")) && active.edition().fingerprint().equals(head);
    }

    /** @return bounded comparison summary */
    public Struct summary() {
        return data("mode","compare","key",key,"base",ancestor.edition().fingerprint(),"active",active.edition().fingerprint(),
                "conflictTotal",conflicts.size(),"unresolved",plan.conflicts().size(),"removalTotal",plan.removals().size(),
                "changeTotal",changes().size(),"problemTotal",plan.problems().size());
    }

    /** @param request private comparison section and row offset @return a bounded page of affected authoring data */
    public Struct page(Struct request) {
        String section=text(request,"section");
        int start=index(request,"offset");
        var rows=switch (section) {
            case "conflicts" -> conflictRows();
            case "removals" -> plan.removals().stream().map(row->data("id",row.id().toString(),"path",row.path())).toList();
            case "changes" -> changes();
            case "problems" -> plan.problems().stream().map(message->data("message",WorldReleaseChannel.bounded(message,1_024))).toList();
            default -> throw new IllegalArgumentException("Unbekannter Vergleichsbereich.");
        };
        int end=WorldReleaseChannel.pageEnd(start,rows);
        return data("mode","compare-page","key",key,"active",active.edition().fingerprint(),"section",section,
                "rows",rows.subList(start,end),"next",WorldReleaseChannel.next(end,rows.size()));
    }

    /** @param request one exact conflict selector, chosen branch and raw UTF-8 offset
     * @return bounded bytes of the requested value */
    public Struct value(Struct request) {
        int id=selection(request);
        var side=choice(text(request,"side"));
        if (detail==null || detail.id()!=id || detail.side()!=side) {
            var conflict=conflicts.get(id);
            JsonNode value=switch (side) {
                case BASE -> conflict.base();
                case CURRENT -> conflict.current();
                case INCOMING -> conflict.incoming();
            };
            detail=new Detail(id,side,value!=null,value==null?new byte[0]:value.toString().getBytes(StandardCharsets.UTF_8));
        }
        int start=index(request,"offset");
        var bytes=detail.bytes();
        var part=WorldReleaseChannel.part(bytes,start);
        return data("mode","compare-value","key",key,"id",Integer.toString(id),"side",side.name().toLowerCase(Locale.ROOT),
                "offset",start,"present",detail.present(),"size",bytes.length,"part",part,
                "next",WorldReleaseChannel.next(Math.min(bytes.length,start+WorldReleaseChannel.PART_LIMIT),bytes.length));
    }

    /** @param request exact conflict and one known resolution @return refreshed summary */
    public Struct choose(Struct request) {
        var conflict=conflicts.get(selection(request));
        choices.put(address(conflict),choice(text(request,"choice")));
        plan=merge(Set.of());
        return summary();
    }

    /** @param connection approved operation in the wizard visit @param removals explicitly authorized deletion IDs
     * @return ordinary validated release preview
     * @throws SQLException on stale or incompatible content */
    public WorldReleases.Preview apply(Connection connection,Set<UUID> removals) throws SQLException {
        var merged=merge(removals);
        if (!merged.ready()) {
            String cause=merged.problems().isEmpty()?"Der Vergleich enthält noch offene Konflikte.":merged.problems().getFirst();
            throw new IllegalArgumentException(cause);
        }
        return WorldReleases.comparison(connection,ancestor,active,incoming,merged);
    }

    /** @param removals approved deletion offers @return freshly merged definitions */
    private ContentMerge.Plan merge(Set<UUID> removals) {
        return ContentMerge.compare(ancestor.edition(),active.edition(),incoming.edition(),removals,choices);
    }

    /** @param request current comparison packet @return index of a visible conflict */
    private int selection(Struct request) {
        String source=text(request,"id");
        if (!source.matches("0|[1-9][0-9]{0,8}")) throw new IllegalArgumentException("Ungültiger Konflikt.");
        int id=Integer.parseInt(source);
        if (id>=conflicts.size()) throw new IllegalArgumentException("Unbekannter Konflikt.");
        return id;
    }

    /** @param value exact offered side @return its decision value */
    private static ContentMerge.Choice choice(String value) {
        return switch (value) {
            case "base" -> ContentMerge.Choice.BASE;
            case "current" -> ContentMerge.Choice.CURRENT;
            case "incoming" -> ContentMerge.Choice.INCOMING;
            default -> throw new IllegalArgumentException("Unbekannte Konfliktentscheidung.");
        };
    }

    /** @param conflict current candidate divergence @return stable identity paired with its displayed field */
    private static ContentMerge.Address address(ContentMerge.Conflict conflict) {
        return new ContentMerge.Address(conflict.id(),conflict.field());
    }

    /** @return ordered three-value summary of all original conflicts */
    private List<Struct> conflictRows() {
        var rows=new ArrayList<Struct>();
        for (int i=0;i<conflicts.size();i++) {
            var conflict=conflicts.get(i);
            var choice=choices.get(address(conflict));
            var base=conflict.base();
            var current=conflict.current();
            var incoming=conflict.incoming();
            rows.add(data("id",Integer.toString(i),"definition",conflict.id().toString(),
                    "path",paths.getOrDefault(conflict.id(),""),"field",conflict.field(),
                    "choice",choice==null?"":choice.name().toLowerCase(Locale.ROOT),
                    "base",shortValue(base),"current",shortValue(current),"incoming",shortValue(incoming),
                    "basePresent",base!=null,"currentPresent",current!=null,"incomingPresent",incoming!=null));
        }
        return rows;
    }

    /** @param value present JSON or null for absence @return short display, separate from the exact paged value */
    private static String shortValue(JsonNode value) {
        return value==null?"":WorldReleaseChannel.bounded(value.toString(),480);
    }

    /** @return merged additions and modifications, with removal proposals listed separately */
    private List<Struct> changes() {
        var originals=new LinkedHashMap<UUID,Definition>();
        active.edition().definitions().forEach(definition->originals.put(definition.id(),definition));
        return plan.definitions().stream().filter(definition->!same(originals.get(definition.id()),definition))
                .sorted(Comparator.comparing(Definition::path))
                .map(definition->data("id",definition.id().toString(),"path",definition.path(),
                        "change",originals.containsKey(definition.id())?"CHANGE":"NEW")).toList();
    }

    /** @param current active row, if present @param next compared row @return whether editable content agrees */
    private static boolean same(Definition current,Definition next) {
        if (current==null || !next.path().equals(current.path())) return false;
        var before=current.data();
        var after=next.data();
        before.remove("revision");
        after.remove("revision");
        return before.equals(after);
    }
}
