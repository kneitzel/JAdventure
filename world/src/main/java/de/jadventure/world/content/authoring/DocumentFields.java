package de.jadventure.world.content.authoring;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.jadventure.world.content.ContentGraph;
import de.jadventure.world.content.ContentSchema;
import de.jadventure.world.content.WorldProject;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static de.jadventure.world.content.WorldProject.Definition;
import static de.jadventure.world.content.WorldProject.Kind;

/** Shared schema addresses for the structured view and source-only reference rewrites. */
final class DocumentFields {
    /** Envelope keys that are invalid in the typed payload of a feature. */
    private static final Set<String> OVERLAY_METADATA=Set.of("/$schema","/format","/id","/revision","/extends","/features","/lists");

    /** @param field diagnostic label @param pointer actual source location @param target resolved reference
     * @param literal authored reference spelling @param key reference occurs in an object key */
    record Link(String field,String pointer,WorldProject.Reference target,String literal,boolean key) {}

    /** @param name diagnostic path @param schema applicable constraints @param required declared requirement */
    private record Description(String name,JsonNode schema,boolean required) {}

    /** Utility class. */
    private DocumentFields() {}

    /** @param source examined document @param effective inherited values and origins, if available
     * @return schema-informed fields, including absent declared and present dynamic properties */
    static List<WorldDocuments.Field> fields(Definition source,ContentGraph.Effective effective) {
        var authored=source.data();
        var values=effective==null ? WorldProject.JSON.createObjectNode() : effective.values();
        var features=source.kind()==Kind.FEATURES;
        var descriptions=new LinkedHashMap<String,Description>();
        locate(source,(field,pointer,value,schema,required,key)->{
            if (!key) describe(descriptions,field,pointer,schema,required);
        });
        if (features) {
            var derived=WorldProject.JSON.createObjectNode();
            derived.set("values",values);
            var kind=overlayKind(authored);
            if (kind!=null) ContentSchema.locate(kind.getDirectory(),values,(field,pointer,value,schema,required,key)->{
                if (!key && !OVERLAY_METADATA.contains(pointer))
                    describe(descriptions,label("values",field),"/values"+pointer,schema,false);
            });
            values=derived;
        } else ContentSchema.locate(source.kind().getDirectory(),values,(field,pointer,value,schema,required,key)->{
            if (!key) describe(descriptions,field,pointer,schema,required);
        });

        var resolved=values;
        return descriptions.entrySet().stream().map(entry->{
            var pointer=entry.getKey();
            var own=authored.at(pointer);
            var value=resolved.at(pointer);
            var description=entry.getValue();
            String origin=effective==null ? null : origin(pointer,effective.origins(),features);
            if (!own.isMissingNode() && value.isMissingNode()) {
                value=own;
                origin=source.path();
            }
            return new WorldDocuments.Field(pointer,description.name(),own.isMissingNode()?null:own,
                    value.isMissingNode()?null:value,origin,description.schema(),description.required(),
                    description.schema().path("x-jadv-localized").asBoolean());
        }).toList();
    }

    /** @param descriptions accumulated fields @param field diagnostic label @param pointer exact address
     * @param schema constraints from a visit @param required whether the containing object requires the property */
    private static void describe(Map<String,Description> descriptions,String field,String pointer,JsonNode schema,
                                 boolean required) {
        if (pointer.isEmpty() || pointer.equals("/id") || pointer.equals("/revision") || pointer.equals("/format")
                || !schema.isObject()) return;
        var shape=(ObjectNode)ContentSchema.expanded(schema);
        var previous=descriptions.get(pointer);
        if (previous!=null) {
            var combined=(ObjectNode)previous.schema().deepCopy();
            combined.setAll(shape);
            shape=combined;
            required|=previous.required();
        }
        descriptions.put(pointer,new Description(field,shape,required));
    }

    /** @param pointer editor field path @param origins resolved graph provenance @param features feature payload flag
     * @return exact field or containing list provenance */
    private static String origin(String pointer,Map<String,String> origins,boolean features) {
        var address=JsonPointer.compile(pointer);
        if (features) {
            if (!"values".equals(address.getMatchingProperty())) return null;
            address=address.tail();
        }
        while (!address.matches()) {
            var names=new ArrayList<String>();
            for (var entry=address;!entry.matches();entry=entry.tail()) names.add(entry.getMatchingProperty());
            var origin=origins.get(String.join(".",names));
            if (origin!=null) return origin;
            address=address.head();
        }
        return null;
    }

    /** @param source definition containing physically authored references @param project current path bindings
     * @return exact successfully resolved reference fields */
    static List<Link> links(Definition source,WorldProject project) {
        var links=new LinkedHashMap<String,Link>();
        locate(source,(field,pointer,value,schema,required,key)->{
            var directory=schema.path("x-jadv-reference").textValue();
            if (directory==null || value==null || !value.isTextual()) return;
            for (Kind kind:Kind.values()) {
                if (!kind.getDirectory().equals(directory)) continue;
                try {
                    var target=project.resolve(kind,value.textValue());
                    links.putIfAbsent(pointer+"\n"+key,new Link(field,pointer,target,value.textValue(),key));
                } catch (IllegalArgumentException unresolved) {
                    // The shared content graph reports invalid or missing links.
                }
                break;
            }
        });
        return List.copyOf(links.values());
    }

    /** @param project current source catalogue @param id queried dependency
     * @return direct authored uses plus files affected transitively */
    static List<WorldDocuments.Use> uses(WorldProject project,UUID id) {
        var incoming=new LinkedHashMap<UUID,List<WorldDocuments.Use>>();
        for (var owner:project.definitions()) for (var link:links(owner,project)) {
            var uses=incoming.computeIfAbsent(link.target().definition().id(),ignored->new ArrayList<>());
            uses.add(new WorldDocuments.Use(owner.id(),owner.path(),link.field(),link.pointer(),true));
        }
        var pending=new ArrayDeque<UUID>();
        var visited=new LinkedHashSet<UUID>();
        var uses=new LinkedHashMap<String,WorldDocuments.Use>();
        pending.add(id);
        visited.add(id);
        while (!pending.isEmpty()) {
            var dependency=pending.removeFirst();
            for (var use:incoming.getOrDefault(dependency,List.of())) {
                if (visited.add(use.owner())) pending.add(use.owner());
                uses.putIfAbsent(use.path()+"\n"+use.pointer(),new WorldDocuments.Use(use.owner(),use.path(),use.field(),
                        use.pointer(),id.equals(dependency)));
            }
        }
        return uses.values().stream().sorted(Comparator.comparing(WorldDocuments.Use::path)
                .thenComparing(WorldDocuments.Use::field)).toList();
    }

    /** @param source definition under inspection @param visitor actual typed source locations */
    private static void locate(Definition source,ContentSchema.LocatedVisitor visitor) {
        var data=source.data();
        var kind=source.kind();
        ContentSchema.locate(kind.getDirectory(),data,visitor);
        if (kind==Kind.FEATURES) {
            kind=overlayKind(data);
            if (kind==null) return;
            if (data.path("values") instanceof ObjectNode overlay) {
                ContentSchema.locate(kind.getDirectory(),overlay,(field,pointer,value,schema,required,key)->
                        {
                            if (!OVERLAY_METADATA.contains(pointer))
                                visitor.accept(label("values",field),"/values"+pointer,value,schema,false,key);
                        });
            }
        }
        var typed=kind;
        data.path("lists").properties().forEach(list->list.getValue().properties().forEach(operation->{
            var patch=WorldProject.JSON.createObjectNode();
            patch.set(list.getKey(),operation.getValue());
            String root=ContentSchema.pointer("",list.getKey());
            String operations=ContentSchema.pointer("/lists"+root,operation.getKey());
            String diagnostic="lists."+list.getKey()+"."+operation.getKey();
            ContentSchema.locate(typed.getDirectory(),patch,(field,pointer,value,schema,required,key)->{
                if (pointer.equals(root) || pointer.startsWith(root+"/"))
                    visitor.accept(label(diagnostic,field),operations+pointer.substring(root.length()),value,schema,false,key);
            });
        }));
    }

    /** @param data feature envelope @return its target schema kind, or null until entered */
    private static Kind overlayKind(ObjectNode data) {
        try { return Kind.byPrefix(data.path("kind").asText()); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    /** @param parent leading diagnostic location @param field nested location @return combined location */
    private static String label(String parent,String field) {
        return field.isEmpty()?parent:parent+"."+field;
    }

    /** @param source mutable authoring data @param link present reference @param reference new reference spelling
     * @return whether the source changed @throws IOException if a rewritten object key would overwrite another entry */
    static boolean rewrite(ObjectNode source,Link link,String reference) throws IOException {
        if (!link.key()) return change(source,link.pointer(),WorldProject.JSON.getNodeFactory().textNode(reference));
        var pointer=JsonPointer.compile(link.pointer());
        if (!(source.at(pointer.head()) instanceof ObjectNode parent) || !parent.has(link.literal())) {
            throw new IOException(link.field()+": Referenzfeld fehlt.");
        }
        if (parent.has(reference)) throw new IOException(link.field()+": Referenzschlüssel bereits vorhanden: "+reference);
        parent.set(reference,parent.remove(link.literal()));
        return true;
    }

    /** @param data mutable source copy @param address valid field pointer @param value replacement, or null to reset
     * @return whether the source changed */
    static boolean change(ObjectNode data,String address,JsonNode value) {
        if (!address.startsWith("/") || address.equals("/")) throw new IllegalArgumentException("Ungültige Feldadresse.");
        var pointer=JsonPointer.compile(address);
        return change(data,pointer,value);
    }

    /** @param container current JSON object or array @param pointer remaining path @param value new value or reset
     * @return whether the source changed */
    private static boolean change(JsonNode container,JsonPointer pointer,JsonNode value) {
        if (container instanceof ObjectNode object) {
            String name=pointer.getMatchingProperty();
            if (pointer.tail().matches()) {
                if (value==null) return object.remove(name)!=null;
                if (value.equals(object.get(name))) return false;
                object.set(name,value.deepCopy());
                return true;
            }
            var child=object.get(name);
            if (child==null && value!=null) child=object.putObject(name);
            if (child==null || !change(child,pointer.tail(),value)) return false;
            if (value==null && child instanceof ObjectNode && child.isEmpty()) object.remove(name);
            return true;
        }
        if (container instanceof ArrayNode array) {
            int index=pointer.getMatchingIndex();
            if (index<0 || index>=array.size()) return false;
            if (!pointer.tail().matches()) return change(array.get(index),pointer.tail(),value);
            if (value==null) { array.remove(index); return true; }
            if (value.equals(array.get(index))) return false;
            array.set(index,value.deepCopy());
            return true;
        }
        return false;
    }
}
