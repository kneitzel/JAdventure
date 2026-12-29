package org.jadv.server.content.model;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jadv.protocol.message.Game;

/** Validated, immutable server definitions. All references are local to one edition. */
public final class Catalog {
    /** Storage types. */
    @lombok.RequiredArgsConstructor
    public enum Type {
        /** Text. */
        STRING(String.class,text->text),
        /** Whole number. */
        INTEGER(Long.class,Long::valueOf),
        /** Floating point number. */
        FLOAT(Double.class,Double::valueOf),
        /** Truth value. */
        BOOLEAN(Boolean.class,Boolean::valueOf);

        /** Exact scalar type used by game logic. */
        final Class<?> scalar;
        /** Parses a validated canonical literal. */
        final java.util.function.Function<String,Object> decode;
    }
    /** Allowed destinations of properties. */
    public enum Kind {
        /** Player character. */
        HERO,
        /** Non-player character. */
        NPC,
        /** Item. */
        ITEM,
        /** Ancestry. */
        RACE,
        /** Terrain definition. */
        TERRAIN,
        /** Individual map cell. */
        CELL,
        /** Level definition. */
        LEVEL,
        /** Loaded level. */
        INSTANCE,
        /** Player group. */
        PARTY,
        /** Faction. */
        FACTION,
        /** Entire game world. */
        WORLD
    }
    /** Trusted server callers. */
    public enum Writer {
        /** Game logic. */
        GAME,
        /** Privileged editor. */
        WIZARD
    }
    /** Additional audience constraint after checking element visibility. */
    enum Audience {
        /** Internal state. */
        SERVER,
        /** Wizard view. */
        MAGIER,
        /** Owning player. */
        OWNER,
        /** Party members. */
        GROUP,
        /** All eligible viewers. */
        PUBLIC
    }
    /** Policy for individual changes. */
    enum Lifetime {
        /** Durable property. */
        PERMANENT,
        /** Current login. */
        SESSION,
        /** Current world instance. */
        INSTANCE
    }

    /**
     * Lossless typed scalar including signed 64-bit integers.
     * @param type storage discriminator
     * @param text lexical form
     */
    public record Value(Type type, String text) {
        /** Validate before publishing. */
        public Value {
            Objects.requireNonNull(text);
            switch (type) {
                case INTEGER -> text = Long.toString(Long.parseLong(text));
                case FLOAT -> {
                    double number = Double.parseDouble(text);
                    if (!Double.isFinite(number)) throw new IllegalArgumentException("Nicht endlich");
                    text = Double.toString(number);
                }
                case BOOLEAN -> {
                    if (!text.equals("true") && !text.equals("false")) throw new IllegalArgumentException("Wahrheitswert");
                }
                case STRING -> { }
            }
        }

        /** @param other compatible bound
         * @return comparison without integer rounding */
        int compare(Value other) {
            if (other.type != type) throw new IllegalArgumentException("Falscher Grenztyp");
            return switch (type) {
                case INTEGER -> Long.compare(Long.parseLong(text), Long.parseLong(other.text));
                case FLOAT -> Double.compare(Double.parseDouble(text), Double.parseDouble(other.text));
                default -> throw new IllegalArgumentException("Kein Zahlenbereich");
            };
        }
    }

    /** Display metadata independent of identity.
     * @param label visible title
     * @param description optional explanation
     * @param order sort priority */
    record Label(String label, String description, int order) {
        /** Supply optional defaults. */
        Label {
            if (label.isBlank()) throw new IllegalArgumentException("Leere Bezeichnung");
            description = Objects.requireNonNullElse(description, "");
        }
    }

    /** Property contract. The default fixes the type.
     * @param name mutable presentation in a later edition
     * @param unit optional unit
     * @param fallback initial value
     * @param min optional inclusive lower bound
     * @param max optional inclusive upper bound
     * @param kinds permitted elements
     * @param writers allowed mutations
     * @param lifetime determines whether overrides survive restart
     * @param audience disclosure policy */
    public record Property(Label name, String unit, Value fallback, Value min, Value max, Set<Kind> kinds,
                    Set<Writer> writers, Lifetime lifetime, Audience audience) {
        /** Default to private, read-only, persistent properties. */
        public Property {
            Objects.requireNonNull(name);
            unit = Objects.requireNonNullElse(unit, "");
            kinds = Set.copyOf(kinds);
            writers = writers == null ? Set.of() : Set.copyOf(writers);
            lifetime = Objects.requireNonNullElse(lifetime, Lifetime.PERMANENT);
            audience = Objects.requireNonNullElse(audience, Audience.SERVER);
            if (kinds.isEmpty()) throw new IllegalArgumentException("Keine Ziele");
            check(fallback, fallback.type, min, max);
        }

        /** @param value candidate
         * @param type required type
         * @param min optional lower bound
         * @param max optional upper bound */
        private static void check(Value value, Type type, Value min, Value max) {
            if (value.type != type || min != null && value.compare(min) < 0 || max != null && value.compare(max) > 0)
                throw new IllegalArgumentException("Typ oder Wertebereich");
        }
    }

    /** Reusable values independent of the inheritance chain.
     * @param values explicit assignments */
    record Pack(Map<String,Value> values) {
        /** Freeze input. */
        Pack { values = Map.copyOf(values); }
    }

    /** Definition of an element.
     * @param kind domain
     * @param parent optional base
     * @param packs mixins with no conflicting assignments
     * @param values local assignments */
    public record Template(Kind kind, String parent, Set<String> packs, Map<String,Value> values) {
        /** Freeze references. */
        public Template {
            Objects.requireNonNull(kind);
            packs = packs == null ? Set.of() : Set.copyOf(packs);
            values = Map.copyOf(values);
        }
    }

    /** Authoring input separate from the property table.
     * @param groups namespace.group metadata
     * @param packs named bundles
     * @param templates named templates */
    public record Content(Map<String,Label> groups, Map<String,Pack> packs, Map<String,Template> templates) {
        /** Snapshot input. */
        public Content {
            groups = Map.copyOf(groups);
            packs = Map.copyOf(packs);
            templates = Map.copyOf(templates);
        }
    }

    /** Sparse per-instance state. Omission restores inheritance.
     * @param values explicit overrides
     * @param disabled suppressed keys */
    public record Patch(Map<String,Value> values, Set<String> disabled) {
        /** Shared empty state. */
        public static final Patch EMPTY = new Patch(Map.of(), Set.of());
        /** Reject ambiguous state. */
        public Patch {
            values = Map.copyOf(values);
            disabled = Set.copyOf(disabled);
            if (!java.util.Collections.disjoint(values.keySet(), disabled))
                throw new IllegalArgumentException("Doppelter Zustand");
        }
    }

    /**
     * Stable property reference for internal game logic, checked against each bound edition.
     * @param <T> exact Java scalar
     * @param name registered name including namespace and group
     * @param scalar required Java representation
     */
    public record PropertyKey<T>(String name,Class<T> scalar) {
        /**
         * Matches a bound domain type without numeric coercion.
         * @param type bound storage discriminator
         * @throws IllegalArgumentException on a type mismatch
         */
        private void check(Type type) {
            if (scalar!=type.scalar) throw new IllegalArgumentException("Falscher Eigenschaftstyp");
        }
    }

    /**
     * Reads through the same trusted server path as a name-based condition.
     * @param <T> exact Java scalar
     * @param id template
     * @param patch verified instance state
     * @param key registered property and expected type
     * @return effective value or null if suppressed
     * @throws IllegalArgumentException on unknown, inapplicable or mismatched properties
     */
    public <T> T read(String id,Patch patch,PropertyKey<T> key) {
        key.check(contract(id,key.name).fallback.type);
        var value=read(id,patch,key.name);
        if (value==null) return null;
        return key.scalar.cast(value.type.decode.apply(value.text));
    }

    /**
     * Validates even a reset or suppression against the bound property before delegating authorization.
     * @param <T> exact Java scalar
     * @param id template
     * @param current previous state
     * @param actor trusted caller
     * @param key registered property
     * @param value requested value or null for reset or suppression
     * @param disable suppress inheritance
     * @return validated independent state
     * @throws IllegalArgumentException on unknown property, wrong type, denied write or invalid value
     */
    <T> Patch change(String id,Patch current,Writer actor,PropertyKey<T> key,T value,boolean disable) {
        var type=contract(id,key.name).fallback.type;
        key.check(type);
        return change(id,current,actor,key.name,value==null?null:new Value(type,key.scalar.cast(value).toString()),disable);
    }

    /** Bound definition graph. */
    @lombok.Getter
    private final Content content;
    /** Stable key to contract. */
    @lombok.Getter
    private final Map<String,Property> properties;
    /** Computed once during validation. */
    private final Map<String,Map<String,Value>> resolved = new HashMap<>();
    /** Inheritance length including the template itself. */
    private final Map<String,Integer> heights=new HashMap<>();

    /** @param content graph to validate
     * @param properties contracts keyed by namespace.group.property */
    public Catalog(Content content, Map<String,Property> properties) {
        this.content = content;
        this.properties = Map.copyOf(properties);
        content.groups.keySet().forEach(id -> identifier(id, 2));
        content.packs.keySet().forEach(id -> identifier(id, 1));
        properties.keySet().forEach(key -> {
            identifier(key, 3);
            required(content.groups, key.substring(0, key.lastIndexOf('.')));
        });
        content.packs.values().forEach(pack -> pack.values.forEach((key, value) -> validate(key, value)));
        for (String id : content.templates.keySet()) {
            identifier(id, 1);
            resolve(id, new HashSet<>());
        }
    }

    /** @param key stable key
     * @param parts expected number of components */
    private static void identifier(String key, int parts) {
        if (key.length() > 160 || !key.matches("[a-z][a-z0-9_-]*(\\.[a-z][a-z0-9_-]*){" + (parts-1) + "}"))
            throw new IllegalArgumentException("Ungültige Kennung");
    }

    /** @param <T> referenced type
     * @param entries local index
     * @param key reference
     * @return bound entry */
    private static <T> T required(Map<String,T> entries, String key) {
        T entry = entries.get(key);
        if (entry == null) throw new IllegalArgumentException("Unbekannte Referenz " + key);
        return entry;
    }

    /** @param key property
     * @param value assignment */
    private void validate(String key, Value value) {
        Property p = required(properties, key);
        Property.check(value, p.fallback.type, p.min, p.max);
    }

    /** @param id template
     * @param path active ancestors
     * @return validated effective defaults */
    private Map<String,Value> resolve(String id, Set<String> path) {
        if (path.size()+heights.getOrDefault(id,1)>64) throw new IllegalArgumentException("Vererbung zu tief");
        if (resolved.containsKey(id)) return resolved.get(id);
        if (!path.add(id)) throw new IllegalArgumentException("Vererbungszyklus");
        Template template = required(content.templates, id);
        var values = new HashMap<String,Value>();
        if (template.parent != null) values.putAll(resolve(template.parent, path));
        var contributions = new HashMap<String,Value>();
        for (String pack : template.packs) {
            required(content.packs, pack).values.forEach((key, value) -> {
                Value old = contributions.putIfAbsent(key, value);
                if (old != null && !old.equals(value)) throw new IllegalArgumentException("Paketkonflikt " + key);
            });
        }
        values.putAll(contributions);
        values.putAll(template.values);
        values.forEach((key, value) -> {
            contract(id, key);
            validate(key, value);
        });
        path.remove(id);
        heights.put(id,template.parent==null?1:1+heights.get(template.parent));
        resolved.put(id, Map.copyOf(values));
        return resolved.get(id);
    }

    /** @param id template
     * @param key property
     * @return applicable contract */
    private Property contract(String id, String key) {
        var property = required(properties, key);
        if (!property.kinds.contains(required(content.templates, id).kind))
            throw new IllegalArgumentException("Falsche Elementart");
        return property;
    }

    /** @param id template
     * @param patch individual state
     * @param key property
     * @return effective value or null for explicit suppression */
    Value read(String id, Patch patch, String key) {
        Property p = contract(id, key);
        if (patch.disabled.contains(key)) return null;
        return patch.values.getOrDefault(key, resolved.get(id).getOrDefault(key, p.fallback));
    }

    /** @param id template
     * @param patch restored state */
    public void verify(String id, Patch patch) {
        required(content.templates, id);
        patch.disabled.forEach(key -> durable(id, key));
        patch.values.forEach((key, value) -> {
            durable(id, key);
            validate(key, value);
        });
    }

    /** @param id template
     * @param key persisted property */
    private void durable(String id, String key) {
        if (contract(id, key).lifetime != Lifetime.PERMANENT)
            throw new IllegalArgumentException("Flüchtiges Merkmal");
    }

    /** @param id template
     * @param current previous state
     * @param actor trusted caller
     * @param key property
     * @param value replacement or null to reset
     * @param disable suppress inheritance
     * @return new independent state */
    public Patch change(String id, Patch current, Writer actor, String key, Value value, boolean disable) {
        if (!contract(id, key).writers.contains(actor)) throw new IllegalArgumentException("Schreibschutz");
        var values = new HashMap<>(current.values);
        var disabled = new HashSet<>(current.disabled);
        if (value != null) {
            validate(key, value);
            values.put(key, value);
        } else values.remove(key);
        if (disable) disabled.add(key);
        else disabled.remove(key);
        return new Patch(values, disabled);
    }

    /** @return bootstrap data for existing item types */
    public static Catalog seed() {
        var items = new HashMap<String,Template>();
        Game.ACCOUNT_TYPES.forEach((id, type) -> items.put(id, new Template(Kind.ITEM, null, Set.of(),
                Map.of("core.item.name", new Value(Type.STRING, type.name())))));
        var name = new Property(new Label("Name", "", 0), "", new Value(Type.STRING, ""),
                null, null, Set.of(Kind.ITEM), Set.of(Writer.WIZARD), Lifetime.PERMANENT, Audience.PUBLIC);
        return new Catalog(new Content(Map.of("core.item", new Label("Gegenstand", "", 0)), Map.of(), items),
                Map.of("core.item.name", name));
    }
}
