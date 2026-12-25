package org.jadv.server;

import com.google.protobuf.Struct;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import static org.jadv.protocol.Wizard.*;

/** One privileged editor session. Only approved data contracts may reach the draft. */
@lombok.RequiredArgsConstructor(access=lombok.AccessLevel.PACKAGE)
final class Studio {
    /** Server-deployed behaviour contract. */
    static final String SMITH=Smith.class.getName();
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
     * @param parameter optional range
     * @param reference optional version-local dependency */
    record Entry(String id,String kind,String base,String field,String operation,String type,String value,
                 String implementation,String parameter,String reference) {
        /** Reject invalid fields before storing a draft. */
        Entry {
            if (!id.matches("[a-z][a-z0-9_]{0,47}") || !KINDS.contains(kind)) throw new IllegalArgumentException("Kennung oder Art");
            if (!field.matches("[a-z][a-z0-9_.]{0,63}") || value.length()>256
                    || !List.of("SET","INHERIT","DISABLE").contains(operation)) throw new IllegalArgumentException(id+".field");
            if (!implementation.isEmpty() && (!SMITH.equals(implementation) || !List.of("NPC","BEHAVIOUR").contains(kind)))
                throw new IllegalArgumentException(id+".implementation");
            if (!parameter.isEmpty() && (implementation.isEmpty() || !parameter.matches("[1-9]|10")))
                throw new IllegalArgumentException(id+".range");
            try {
                var declared=Catalog.Type.valueOf(type);
                if (operation.equals("SET")) new Catalog.Value(declared,value);
            } catch (IllegalArgumentException ex) { throw new IllegalArgumentException(id+".value"); }
        }

        /** @return public contract information for the authorized editor */
        String behavior() { return implementation.isEmpty()?"":implementation+" · Reichweite "+(parameter.isEmpty()?"3 (Vorgabe)":parameter); }
    }

    /** Connected scenario retained across successful edits. */
    Scenarios rules=new Scenarios(Scenarios.DEFAULTS);
    /** Personal sandbox. */
    final Sandbox sandbox=new Sandbox();
    /** Active author. */
    final UUID owner;
    /** Base package revision. */
    int version;
    /** Isolated mutable working set. */
    Map<String,Entry> entries=new TreeMap<>();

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
    static void validate(Map<String,Entry> candidate) {
        if (candidate.size()>100) throw new IllegalArgumentException("Kataloggröße");
        for (var entry:candidate.values()) {
            resolve(entry,candidate);
            if (!entry.reference.isEmpty() && !candidate.containsKey(entry.reference))
                throw new IllegalArgumentException(entry.id+".reference");
        }
    }

    /** @param request authorized operation
     * @return isolated editor projection */
    Struct respond(Struct request) {
        String mode=text(request,"mode");
        if (List.of("export","compare","adopt","preview").contains(mode)) return sandbox.respond(this,request);
        sandbox.pending=null;
        try {
            if (mode.equals("rules")) {
                var candidate=Scenarios.parse(request);
                candidate.farm(version+1);
                rules=candidate;
            } else if (mode.equals("put")) {
                var e=new Entry(text(request,"id"),text(request,"kind"),text(request,"base"),text(request,"field"),
                        text(request,"operation"),text(request,"type"),text(request,"value"),text(request,"implementation"),
                        text(request,"parameter"),text(request,"reference"));
                var proposal=new TreeMap<>(entries);
                proposal.put(e.id,e);
                new Sandbox.Bundle(Sandbox.SOURCE,version,proposal,rules);
                entries=proposal;
            } else if (!mode.equals("read")) throw new IllegalArgumentException("Vorgang");
            return view("Entwurf geprüft");
        } catch (IllegalArgumentException e) { return view("Fehler · "+e.getMessage()); }
    }

    /** @param message validation feedback
     * @return current editor labels and usage */
    Struct view(String message) {
        var rows=new ArrayList<Struct>();
        for (var e:entries.values()) {
            var uses=entries.values().stream().filter(other->other.base.equals(e.id)||other.reference.equals(e.id))
                    .map(Entry::id).sorted().toList();
            rows.add(data("id",e.id,"label",e.kind+" · "+e.id+" · "+resolve(e,entries)+" · "+e.behavior()+" · Verwendungen "+uses,
                    "kind",e.kind,"base",e.base,"field",e.field,"operation",e.operation,"type",e.type,"value",e.value,
                    "implementation",e.implementation,"parameter",e.parameter,"reference",e.reference));
        }
        return data("message",message+" · Basis "+version+" · Autor "+owner,"entries",rows,
                "rules",new TreeMap<>(rules.values()).entrySet().stream().map(e->data("id",e.getKey(),"value",e.getValue())).toList());
    }
}
