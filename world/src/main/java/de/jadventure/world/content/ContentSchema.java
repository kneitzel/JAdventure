package de.jadventure.world.content;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NumericNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Validates the JSON Schema subset used by the bundled world project format. */
public final class ContentSchema {
    /** Bundled authoring schema, also the source of field annotations used at runtime. */
    private static final JsonNode SCHEMA = load();
    /** Compiled formats keyed only by pattern literals in the bundled schema. */
    private static final Map<String,Pattern> FORMATS=new ConcurrentHashMap<>();
    /** Property names that can be printed without quoting in field diagnostics. */
    private static final Pattern SIMPLE_PROPERTY=Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");

    /** Utility class. */
    private ContentSchema() {}

    /**
     * @param field field path relative to the document, empty for the root
     * @param message reason the value failed validation
     */
    record Problem(String field, String message) {}

    /** Receives a present value and an applicable schema, including its field annotations. */
    @FunctionalInterface
    public interface FieldVisitor {
        /**
         * @param field field path relative to the document
         * @param value value supplied by the author
         * @param schema applicable schema node
         */
        void accept(String field, JsonNode value, JsonNode schema);
    }

    /** Receives the exact JSON pointer and schema of an authored or declared field. */
    @FunctionalInterface
    public interface LocatedVisitor {
        /** @param field diagnostic location @param pointer JSON pointer @param value present value, or null
         * @param schema applicable constraints @param required whether the enclosing object requires this field
         * @param key whether the schema describes the property name itself */
        void accept(String field, String pointer, JsonNode value, JsonNode schema, boolean required, boolean key);
    }

    /** @param kind definition kind @param data local fields @param visitor present and declared fields */
    public static void locate(String kind, ObjectNode data, LocatedVisitor visitor) {
        new Walk(problem -> {}, visitor).apply("", "", data, definition(kind), false);
    }

    /** @param parent parent JSON pointer @param name property or array index @return escaped child pointer */
    public static String pointer(String parent, String name) {
        return parent + "/" + name.replace("~", "~0").replace("/", "~1");
    }

    /** @param rule property schema @return constraints including the directly referenced schema */
    public static JsonNode expanded(JsonNode rule) {
        if (!(rule instanceof ObjectNode object)) return rule;
        var ref=object.path("$ref");
        var result=ref.isTextual() ? ((ObjectNode) expanded(reference(ref.textValue()))).deepCopy()
                : JsonNodeFactory.instance.objectNode();
        return result.setAll(object.deepCopy());
    }

    /** @param ref local schema reference @return its target */
    private static JsonNode reference(String ref) {
        var target = ref.startsWith("#/") ? SCHEMA.at(ref.substring(1)) : null;
        if (target == null || target.isMissingNode()) throw new IllegalStateException("Unbekannter Schemaverweis: " + ref);
        return target;
    }

    /**
     * Check the present document and report missing or invalid fields.
     * @param kind exact definition kind from the directory, or World
     * @param data parsed document
     * @param diagnostics destination for problems
     */
    static void validate(String kind, ObjectNode data, Consumer<Problem> diagnostics) {
        new Walk(diagnostics, null).apply("", "", data, definition(kind), false);
    }

    /**
     * Check supplied fields without requiring a full definition envelope.
     * @param kind exact definition kind
     * @param data patch fields
     * @param diagnostics destination for problems
     */
    static void validateFields(String kind, ObjectNode data, Consumer<Problem> diagnostics) {
        ObjectNode schema = (ObjectNode) definition(kind).deepCopy();
        schema.remove("required");
        new Walk(diagnostics, null).apply("", "", data, schema, false);
    }

    /**
     * Visit present values and their schemas. An invalid value may leave a union branch indeterminate.
     * @param kind exact definition kind from the directory, or World
     * @param data parsed document
     * @param visitor callback for applied schemas
     */
    public static void visit(String kind, ObjectNode data, FieldVisitor visitor) {
        locate(kind, data, (field, pointer, value, schema, required, key) -> {
            var type=schema.path("type");
            if (value != null && (!type.isTextual() || matches(value,type.textValue()))) visitor.accept(field, value, schema);
        });
    }

    /**
     * @param kind schema definition name
     * @return schema for the selected document kind
     * @throws IllegalArgumentException if the format does not define the kind
     */
    private static JsonNode definition(String kind) {
        var schema = SCHEMA.path("$defs").get(kind);
        if (schema == null) throw new IllegalArgumentException("Unbekannte Definitionsart: " + kind);
        return schema;
    }

    /**
     * @return trusted schema tree from the world module
     * @throws IllegalStateException if the bundled resource is unavailable or unreadable
     */
    private static JsonNode load() {
        try (var source = ContentSchema.class.getResourceAsStream("/content/world-project.schema.json")) {
            if (source == null) throw new IllegalStateException("Fehlendes Schema für Weltprojekte");
            return new ObjectMapper().readTree(source);
        } catch (IOException e) {
            throw new IllegalStateException("Weltprojektschema nicht lesbar", e);
        }
    }

    /**
     * @param name JSON property name
     * @param parent accumulating field path
     * @return readable field path, retaining punctuation in unusual property names
     */
    private static String property(String name, String parent) {
        if (!SIMPLE_PROPERTY.matcher(name).matches()) return parent + "[" + TextNode.valueOf(name) + "]";
        return parent.isEmpty() ? name : parent + "." + name;
    }

    /**
     * @param value present JSON value
     * @param type schema type keyword
     * @return whether the JSON value has the requested type
     */
    private static boolean matches(JsonNode value, String type) {
        return switch (type) {
            case "object" -> value.isObject();
            case "array" -> value.isArray();
            case "string" -> value.isTextual();
            case "integer" -> value instanceof NumericNode number && !number.isNaN() && value.canConvertToExactIntegral();
            case "number" -> value instanceof NumericNode number && !number.isNaN();
            case "boolean" -> value.isBoolean();
            case "null" -> value.isNull();
            default -> throw new IllegalStateException("Unbekannter Schematyp: " + type);
        };
    }

    /**
     * @param value supplied value
     * @param expected schema literal
     * @return equality, comparing numeric literals by value
     */
    private static boolean same(JsonNode value, JsonNode expected) {
        if (value instanceof NumericNode number && !number.isNaN() && expected.isNumber())
            return value.decimalValue().compareTo(expected.decimalValue()) == 0;
        return value.equals(expected);
    }

    /**
     * @param diagnostics collects validation problems
     * @param visitor receives present values and applied schemas, or null for validation only
     */
    private record Walk(Consumer<Problem> diagnostics, LocatedVisitor visitor) {
        /**
         * @param field present value's path
         * @param value present value
         * @param schema applicable schema
         * @param pointer exact authored path @param required containing object requires this field
         */
        private void apply(String field, String pointer, JsonNode value, JsonNode schema, boolean required) {
            if (value == null) {
                if (visitor != null) visitor.accept(field, pointer, null, schema, required, false);
                return;
            }
            if (schema.isBoolean()) {
                if (!schema.booleanValue()) report(field, "Feld ist hier nicht zulässig");
                return;
            }

            if (visitor != null) visitor.accept(field, pointer, value, schema, required, false);
            var type = schema.path("type");
            if (type.isTextual() && !matches(value, type.textValue())) {
                report(field, "Erwarteter Typ: " + type);
                return;
            }

            var ref = schema.path("$ref");
            if (ref.isTextual()) apply(field, pointer, value, reference(ref.textValue()), required);
            union(field, pointer, value, schema.path("oneOf"), true, required);
            union(field, pointer, value, schema.path("anyOf"), false, required);
            var forbidden = schema.get("not");
            if (forbidden != null && problems(field, value, forbidden).isEmpty())
                report(field, "Wert ist hier nicht zulässig");

            var requiredValue = schema.get("const");
            if (requiredValue != null && !same(value, requiredValue)) report(field, "Erwarteter Wert: " + requiredValue);
            var allowed = schema.path("enum");
            if (allowed.isArray() && allowed.valueStream().noneMatch(entry -> same(value, entry)))
                report(field, "Zulässige Werte: " + allowed);

            if (value.isObject()) object(field, pointer, value, schema);
            if (value.isArray()) array(field, pointer, value, schema);
            if (value.isTextual()) string(field, value.textValue(), schema);
            if (value instanceof NumericNode number && !number.isNaN()) number(field, number.decimalValue(), schema);
        }

        /**
         * Report the best matching branch's fields when possible, or the shared fields on a tie.
         * @param field location of the union
         * @param value value under test
         * @param branches competing schemas
         * @param exclusive true when exactly one branch must match
         * @param pointer exact authored path @param required containing object requires the field
         */
        private void union(String field, String pointer, JsonNode value, JsonNode branches, boolean exclusive, boolean required) {
            if (!branches.isArray()) return;
            var matching = new ArrayList<JsonNode>();
            List<Problem> best = List.of();
            int fewest = Integer.MAX_VALUE;
            boolean rightType = false;
            for (var branch : branches) {
                var problems = problems(field, value, branch);
                if (problems.isEmpty()) {
                    matching.add(branch);
                    continue;
                }
                boolean typeFits = typeFits(value, branch);
                if (rightType && !typeFits) continue;
                if (typeFits != rightType || problems.size() < fewest) {
                    rightType = typeFits;
                    fewest = problems.size();
                    best = problems;
                } else if (problems.size() == fewest) {
                    best = best.stream().filter(problems::contains).toList();
                }
            }
            if (matching.isEmpty()) {
                if (best.isEmpty()) report(field, "Wert entspricht keiner zulässigen Form");
                else best.forEach(diagnostics);
            } else if (exclusive && matching.size() != 1) {
                report(field, "Wert entspricht mehreren Formen und ist nicht eindeutig");
            } else if (visitor != null) {
                for (var branch : matching) apply(field, pointer, value, branch, required);
            }
        }

        /**
         * @param value value under test
         * @param schema candidate schema
         * @return whether the branch can describe this kind of JSON value
         */
        private boolean typeFits(JsonNode value, JsonNode schema) {
            var type = schema.path("type");
            if (type.isTextual() && !matches(value, type.textValue())) return false;
            var ref = schema.path("$ref");
            return !ref.isTextual() || typeFits(value, reference(ref.textValue()));
        }

        /**
         * @param field path of the candidate value
         * @param value value under test
         * @param schema candidate schema
         * @return problems found without visiting a speculative branch
         */
        private List<Problem> problems(String field, JsonNode value, JsonNode schema) {
            var problems = new ArrayList<Problem>();
            new Walk(problems::add, null).apply(field, "", value, schema, false);
            return problems;
        }

        /**
         * @param field object path @param pointer exact authored path
         * @param value object fields
         * @param schema object constraints
         */
        private void object(String field, String pointer, JsonNode value, JsonNode schema) {
            size(field, value.size(), schema, "minProperties", "maxProperties");
            for (var name : schema.path("required")) {
                if (!value.has(name.textValue())) report(property(name.textValue(), field), "Pflichtfeld fehlt");
            }
            var properties = schema.path("properties");
            var additional = schema.get("additionalProperties");
            var propertyNames = schema.get("propertyNames");
            for (var entry : value.properties()) {
                var path = property(entry.getKey(), field);
                String address=pointer(pointer, entry.getKey());
                if (propertyNames != null) {
                    LocatedVisitor keys=visitor==null?null:(f,p,v,s,r,key)->visitor.accept(f,p,v,s,r,true);
                    new Walk(diagnostics, keys).apply(path,address,TextNode.valueOf(entry.getKey()),propertyNames,false);
                }
                var rule = properties.get(entry.getKey());
                if (rule == null) rule = additional;
                if (rule != null) apply(path,address,entry.getValue(),rule,required(schema,entry.getKey()));
            }
            if (visitor != null) for (var entry : properties.properties()) {
                if (!value.has(entry.getKey())) apply(property(entry.getKey(), field), pointer(pointer, entry.getKey()),
                        null, entry.getValue(), required(schema, entry.getKey()));
            }
        }

        /** @param schema containing object @param name field name @return whether specified as required */
        private static boolean required(JsonNode schema, String name) {
            return schema.path("required").valueStream().anyMatch(entry -> name.equals(entry.textValue()));
        }

        /**
         * @param field array path @param pointer exact authored path
         * @param value array elements
         * @param schema array constraints
         */
        private void array(String field, String pointer, JsonNode value, JsonNode schema) {
            size(field, value.size(), schema, "minItems", "maxItems");
            var items = schema.get("items");
            if (items == null) return;
            for (int i = 0; i < value.size(); i++) apply(field + "[" + i + "]", pointer(pointer, Integer.toString(i)), value.get(i), items, false);
        }

        /**
         * @param field string path
         * @param value decoded JSON string
         * @param schema string constraints
         */
        private void string(String field, String value, JsonNode schema) {
            size(field, value.codePointCount(0, value.length()), schema, "minLength", "maxLength");
            var pattern = schema.path("pattern");
            if (pattern.isTextual() && !FORMATS.computeIfAbsent(pattern.textValue(),Pattern::compile).matcher(value).find())
                report(field, "Wert entspricht nicht dem Format " + pattern.textValue());
        }

        /**
         * @param field location of the sized value
         * @param size number of properties, elements or code points
         * @param schema schema holding the bounds
         * @param lower minimum size keyword
         * @param upper maximum size keyword
         */
        private void size(String field, int size, JsonNode schema, String lower, String upper) {
            var min = schema.get(lower);
            var max = schema.get(upper);
            if (min != null && size < min.intValue()) report(field, "Mindestens " + min + " erforderlich");
            if (max != null && size > max.intValue()) report(field, "Höchstens " + max + " zulässig");
        }

        /**
         * @param field number path
         * @param value exact number
         * @param schema numeric constraints
         */
        private void number(String field, BigDecimal value, JsonNode schema) {
            var min = schema.get("minimum");
            var max = schema.get("maximum");
            if (min != null && value.compareTo(min.decimalValue()) < 0) report(field, "Kleinster Wert: " + min);
            if (max != null && value.compareTo(max.decimalValue()) > 0) report(field, "Größter Wert: " + max);
            var above = schema.get("exclusiveMinimum");
            var below = schema.get("exclusiveMaximum");
            if (above != null && value.compareTo(above.decimalValue()) <= 0) report(field, "Wert muss größer sein als " + above);
            if (below != null && value.compareTo(below.decimalValue()) >= 0) report(field, "Wert muss kleiner sein als " + below);
        }

        /**
         * @param field problem location
         * @param message validation diagnostic
         */
        private void report(String field, String message) {
            diagnostics.accept(new Problem(field, message));
        }
    }
}
