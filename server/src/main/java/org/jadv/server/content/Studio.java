package org.jadv.server.content;

import com.google.protobuf.Struct;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.jadv.server.content.model.Catalog;

import static org.jadv.protocol.extension.Wizard.*;

/** One privileged editor session. Only approved data contracts may reach the draft. */
@lombok.RequiredArgsConstructor
public final class Studio {
    /** Server-deployed behaviour contract. */
    static final String SMITH=Village.SMITH;
    /** Domain kinds without executable content. */
    static final List<String> KINDS=List.of("ITEM","NPC","PROPERTY","EFFECT","BEHAVIOUR","RELATION");
    /** @param id stable identifier
     * @param kind domain
     * @param base inherited template
     * @param field property name
     * @param operation INHERIT, SET or DISABLE
     * @param type declared scalar
     * @param value lexical value
     * @param implementation server-approved behaviour
     * @param parameter legacy range or checked scalar overrides
     * @param reference optional version-local dependency */
    public record Entry(String id,String kind,String base,String field,String operation,String type,String value,
                 String implementation,String parameter,String reference) {
        /** Reject invalid fields before storing a draft. */
        public Entry {
            if (!id.matches("[a-z][a-z0-9_]{0,47}") || !KINDS.contains(kind)) throw new IllegalArgumentException("Kennung oder Art");
            if (!field.matches("[a-z][a-z0-9_.]{0,63}") || value.length()>256
                    || !List.of("SET","INHERIT","DISABLE").contains(operation)) throw new IllegalArgumentException(id+".field");
            if (!implementation.isEmpty()) {
                if (!List.of("NPC","BEHAVIOUR").contains(kind)) throw new IllegalArgumentException(id+".implementation");
                Village.assignment(id,implementation,parameter);
            } else if (!parameter.isEmpty()) throw new IllegalArgumentException(id+".parameter");
            try {
                var declared=Catalog.Type.valueOf(type);
                if (operation.equals("SET")) new Catalog.Value(declared,value);
            } catch (IllegalArgumentException ex) { throw new IllegalArgumentException(id+".value"); }
        }
    }

    /** Maximum personal undo steps in one privileged draft. */
    private static final int HISTORY_LIMIT = 16;

    /** Previously validated content at this draft's current base revision.
     * @param entries checked set of definitions
     * @param rules connected scenario configuration
     */
    private record Draft(Map<String,Entry> entries, Scenarios rules) {}

    /** Validated states preceding the current draft. */
    private final ArrayDeque<Draft> undo = new ArrayDeque<>();
    /** Validated states that can be reapplied before the next change. */
    private final ArrayDeque<Draft> redo = new ArrayDeque<>();
    /** Whether the draft differs from the last loaded or activated snapshot. */
    private Draft baseline = new Draft(Map.of(), new Scenarios(Scenarios.DEFAULTS));

    /** Connected scenario retained across successful edits. */
    Scenarios rules=new Scenarios(Scenarios.DEFAULTS);

    /** @return connected scenario retained across successful edits */
    public Scenarios rules() { return rules; }
    /** Personal sandbox. */
    @lombok.Getter
    private final Sandbox sandbox=new Sandbox();
    /** Active author. */
    @lombok.Getter
    private final UUID owner;
    /** Base package revision. */
    int version;

    /** @return base package revision */
    public int version() { return version; }
    /** Isolated mutable working set. */
    Map<String,Entry> entries=new TreeMap<>();

    /** @return isolated mutable working set */
    public Map<String,Entry> entries() { return entries; }

    /** @param entry member of proposed release
     * @param all proposed package
     * @return effective value and origin */
    static String resolve(Entry entry,Map<String,Entry> all) {
        var seen=new java.util.HashSet<String>();
        var next=entry;
        String answer="";
        while (true) {
            if (!seen.add(next.id)) throw new IllegalArgumentException(next.id+".base · Zyklus");
            if (answer.isEmpty() && !next.operation.equals("INHERIT"))
                answer=next.id+" · "+(next.operation.equals("DISABLE")?"deaktiviert":next.field+" = "+next.value);
            if (next.base.isEmpty()) break;
            var base=all.get(next.base);
            if (base==null || !base.kind.equals(next.kind) || !base.field.equals(next.field) || !base.type.equals(next.type))
                throw new IllegalArgumentException(next.id+".base");
            next=base;
        }
        if (answer.isEmpty()) throw new IllegalArgumentException(entry.id+".base · Vorgabe fehlt");
        return answer;
    }

    /** @param candidate complete proposal */
    public static void validate(Map<String,Entry> candidate) {
        if (candidate.size()>100) throw new IllegalArgumentException("Kataloggröße");
        for (var entry:candidate.values()) {
            resolve(entry,candidate);
            if (!entry.reference.isEmpty() && !candidate.containsKey(entry.reference))
                throw new IllegalArgumentException(entry.id+".reference");
        }
        Village.workshop(candidate);
    }

    /** Replace a validated draft and retain the prior one for undo.
     * @param definitions validated definitions
     * @param scenario checked scenario
     */
    public void change(Map<String,Entry> definitions, Scenarios scenario) {
        if (entries.equals(definitions) && rules.equals(scenario)) return;
        remember(undo);
        redo.clear();
        entries = new TreeMap<>(definitions);
        rules = scenario;
    }

    /** Reset local history at an acknowledged server revision.
     * @param active loaded or activated release
     */
    public void load(Sandbox.Bundle active) {
        entries = new TreeMap<>(active.definitions());
        rules = active.scenario();
        version = active.revision();
        baseline = new Draft(Map.copyOf(entries), rules);
        undo.clear();
        redo.clear();
        sandbox.clear();
    }

    /** Record the current draft in an independent bounded history.
     * @param history history receiving the current state
     */
    private void remember(ArrayDeque<Draft> history) {
        if (history.size() == HISTORY_LIMIT) history.removeFirst();
        history.addLast(new Draft(Map.copyOf(entries), rules));
    }

    /** Switch between already validated drafts without modifying any release.
     * @param forward whether to redo an undone edit
     */
    private void history(boolean forward) {
        var source = forward ? redo : undo;
        if (source.isEmpty()) throw new IllegalArgumentException("Kein weiterer Entwurfsschritt");
        remember(forward ? undo : redo);
        var selected = source.removeLast();
        entries = new TreeMap<>(selected.entries);
        rules = selected.rules;
    }

    /** @param request authorized operation
     * @return isolated editor projection */
    public Struct respond(Struct request) {
        String mode=text(request,"mode");
        if (List.of("export","compare","adopt","preview").contains(mode)) return sandbox.respond(this,request);
        sandbox.clear();
        try {
            if (mode.equals("rules")) {
                var candidate=Scenarios.parse(request);
                candidate.farm(version+1);
                change(entries, candidate);
            } else if (mode.equals("put")) {
                var e=new Entry(text(request,"id"),text(request,"kind"),text(request,"base"),text(request,"field"),
                        text(request,"operation"),text(request,"type"),text(request,"value"),text(request,"implementation"),
                        text(request,"parameter"),text(request,"reference"));
                var proposal=new TreeMap<>(entries);
                proposal.put(e.id,e);
                new Sandbox.Bundle(Sandbox.SOURCE,version,proposal,rules);
                change(proposal, rules);
            } else if (mode.equals("undo") || mode.equals("redo")) {
                history(mode.equals("redo"));
            } else if (!mode.equals("read")) throw new IllegalArgumentException("Vorgang");
            return view("Entwurf geprüft");
        } catch (IllegalArgumentException e) { return view("Fehler · "+e.getMessage()); }
    }

    /** @param message validation feedback
     * @return current editor labels and usage */
    public Struct view(String message) {
        var rows=new ArrayList<Struct>();
        for (var e:entries.values()) {
            var uses=entries.values().stream().filter(other->other.base.equals(e.id)||other.reference.equals(e.id))
                    .map(Entry::id).sorted().toList();
            rows.add(data("id",e.id,"label",e.kind+" · "+e.id+" · "+resolve(e,entries)+" · "+Village.describe(e,entries)+" · Verwendungen "+uses,
                    "kind",e.kind,"base",e.base,"field",e.field,"operation",e.operation,"type",e.type,"value",e.value,
                    "implementation",e.implementation,"parameter",e.parameter,"reference",e.reference));
        }
        return data("message",message+" · Basis "+version,
                "base",version,"dirty",!baseline.entries.equals(entries) || !baseline.rules.equals(rules),
                "undo",!undo.isEmpty(),"redo",!redo.isEmpty(),"entries",rows,"contracts",Village.descriptions(),
                "rules",new TreeMap<>(rules.values()).entrySet().stream().map(e->data("id",e.getKey(),"value",e.getValue())).toList());
    }
}
