package de.jadventure.persistence.processor;

import de.jadventure.persistence.Derived;
import de.jadventure.persistence.FromAttribute;
import de.jadventure.persistence.ManualAttributes;
import de.jadventure.persistence.RestoreConstructor;
import de.jadventure.persistence.RestoreDefault;
import de.jadventure.persistence.RestoreDefaultProvider;
import de.jadventure.persistence.RestoreSetter;
import de.jadventure.persistence.RuntimeOnly;
import de.jadventure.persistence.StoredAttribute;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedOptions;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.MirroredTypeException;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;

/**
 * Validate snapshot declarations and generate typed restore functions at build time.
 *
 * <p>The processor discovers source classes and records implementing the server's
 * attribute-object contract, including nested types. Every instance field
 * belongs to one snapshot category. Keys must be unique through the hierarchy
 * and may not use the reserved class key. Generated companions use the declared
 * constructor, applicable defaults and approved setters through normal Java calls.
 * In the production server build, the initial round containing the root game
 * object supplies the registry's set of types. Tests can pass the
 * {@code jadventure.attributeRegistry} option to choose a different generated
 * registry and exercise a smaller compilation. Runtime snapshot resolution and
 * validation use the generated registry. The processor is a build dependency.</p>
 *
 * @see de.jadventure.persistence.StoredAttribute
 * @see de.jadventure.persistence.RestoreConstructor
 */
@SupportedAnnotationTypes("*")
@SupportedOptions("jadventure.attributeRegistry")
public final class AttributeProcessor extends AbstractProcessor {
    /** Server package containing the generic attribute contract. */
    private static final String WORLD = "de.jadventure.model.world.";
    /** Base type of gameplay objects. */
    private static final String GAME_OBJECT = "de.jadventure.business.world.GameObject";
    /** Name of the generated production registry. */
    private static final String REGISTRY = WORLD + "GeneratedAttributeRegistry";
    /** The production roots are processed in the first round only. */
    private boolean processed;

    /** {@inheritDoc} */
    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    /** {@inheritDoc} */
    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        String registryName = processingEnv.getOptions().getOrDefault("jadventure.attributeRegistry", REGISTRY);
        if (processed || round.processingOver()
                || (registryName.equals(REGISTRY)
                    && round.getRootElements().stream().noneMatch(root -> root.toString().equals(GAME_OBJECT)))) {
            return false;
        }
        processed = true;
        var target = processingEnv.getElementUtils().getTypeElement(WORLD + "AttributeObject");
        if (target == null) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, "The snapshot processor requires AttributeObject");
            return false;
        }
        var attributeObject = target.asType();
        var types = new ArrayList<TypeElement>();
        round.getRootElements().forEach(root -> collect(root, attributeObject, types));
        var contracts = new LinkedHashMap<TypeElement, Contract>();
        types.forEach(type -> contracts.put(type, contract(type)));
        var entries = new ArrayList<String>();
        for (var entry : contracts.entrySet()) {
            var type = entry.getKey();
            var own = entry.getValue();
            var keys = new LinkedHashSet<String>();
            var properties = new LinkedHashMap<String, Property>();
            collectInherited(type, contracts, keys, properties);
            boolean concrete = !type.getModifiers().contains(Modifier.ABSTRACT);
            if (concrete || !own.properties().isEmpty()) {
                generate(type, own, properties, keys, contracts, concrete);
                if (concrete) {
                    entries.add(helperName(type) + ".binding()");
                }
            }
        }
        int separator = registryName.lastIndexOf('.');
        if (separator <= 0 || !SourceVersion.isName(registryName)) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, "Invalid registry class: " + registryName);
            return false;
        }
        String registryType = registryName.substring(separator + 1);
        write(registryName, """
                package %s;

                import de.jadventure.model.world.AttributeRegistry;

                public final class %s {
                    public static final AttributeRegistry INSTANCE = AttributeRegistry.of(
                            %s
                    );

                    private %s() {}
                }
                """.formatted(registryName.substring(0, separator), registryType,
                        String.join(",\n            ", entries), registryType), types.toArray(Element[]::new));
        return false;
    }

    /**
     * Find top-level and nested implementations of the snapshot interface.
     * @param node current source element
     * @param target snapshot interface
     * @param types discovered implementations
     */
    private void collect(Element node, TypeMirror target, List<TypeElement> types) {
        if (!(node instanceof TypeElement type)) {
            return;
        }
        if ((type.getKind() == ElementKind.CLASS || type.getKind() == ElementKind.RECORD)
                && processingEnv.getTypeUtils().isSubtype(type.asType(), target)) {
            types.add(type);
        }
        ElementFilter.typesIn(type.getEnclosedElements()).forEach(child -> collect(child, target, types));
    }

    /**
     * Validate the declarations of a single type.
     * @param type declaring class
     * @return its local attributes and keys
     */
    private Contract contract(TypeElement type) {
        var properties = new LinkedHashMap<String, Property>();
        var keys = new LinkedHashSet<String>();
        var methods = ElementFilter.methodsIn(type.getEnclosedElements());
        for (var field : ElementFilter.fieldsIn(type.getEnclosedElements())) {
            if (field.getModifiers().contains(Modifier.STATIC)) {
                continue;
            }
            var classified = (field.getAnnotation(RuntimeOnly.class) == null ? 0 : 1)
                    + (field.getAnnotation(Derived.class) == null ? 0 : 1)
                    + (field.getAnnotation(ManualAttributes.class) == null ? 0 : 1)
                    + (field.getAnnotation(StoredAttribute.class) == null ? 0 : 1);
            boolean methodBacked = methods.stream().anyMatch(method ->
                    method.getAnnotation(StoredAttribute.class) != null
                            && method.getSimpleName().contentEquals(field.getSimpleName()));
            if (classified + (methodBacked ? 1 : 0) != 1) {
                error(field, "Classify each instance field exactly once using a snapshot annotation");
            }
            addManual(field, keys);
            addProperty(field, field.asType(), properties, keys);
        }
        for (var method : methods) {
            addProperty(method, method.getReturnType(), properties, keys);
        }
        addManual(type, keys);
        return new Contract(properties, keys);
    }

    /**
     * Record keys whose representation is owned by a domain adapter.
     * @param element annotated declaration
     * @param keys keys already declared
     */
    private void addManual(Element element, Set<String> keys) {
        var manual = element.getAnnotation(ManualAttributes.class);
        if (manual != null) {
            for (var key : manual.value()) {
                addKey(element, keys, key);
            }
        }
    }

    /**
     * Register a generated property and its typed accessor.
     * @param element field or accessor
     * @param type attribute value type
     * @param properties local generated properties
     * @param keys keys already declared
     */
    private void addProperty(Element element, TypeMirror type, Map<String, Property> properties, Set<String> keys) {
        var stored = element.getAnnotation(StoredAttribute.class);
        if (stored != null && addKey(element, keys, stored.value())) {
            String accessor = stored.accessor().isEmpty() ? element.getSimpleName().toString() : stored.accessor();
            properties.put(stored.value(), new Property(stored.value(), accessor, type, element));
        }
    }

    /**
     * Reject empty, reserved and duplicate keys.
     * @param element source of the declaration
     * @param keys keys already declared
     * @param key candidate key
     * @return whether the key was accepted
     */
    private boolean addKey(Element element, Set<String> keys, String key) {
        if (key.isBlank() || key.equals("class") || !keys.add(key)) {
            error(element, "Duplicate, empty or reserved snapshot key: " + key);
            return false;
        }
        return true;
    }

    /**
     * Include the parent contract before the fields contributed by this type.
     * @param type class being compiled
     * @param contracts contracts in this compilation
     * @param keys this type's complete key set
     * @param properties this type's visible generated properties
     */
    private void collectInherited(TypeElement type, Map<TypeElement, Contract> contracts, Set<String> keys,
                                  Map<String, Property> properties) {
        var parent = processingEnv.getTypeUtils().asElement(type.getSuperclass());
        if (parent instanceof TypeElement ancestor && contracts.containsKey(ancestor)) {
            collectInherited(ancestor, contracts, keys, properties);
        }
        var own = contracts.get(type);
        own.keys().forEach(key -> addKey(type, keys, key));
        properties.putAll(own.properties());
    }

    /**
     * Name a generated package companion.
     * @param type snapshot type
     * @return qualified companion class name
     */
    private String helperName(TypeElement type) {
        String packageName = processingEnv.getElementUtils().getPackageOf(type).getQualifiedName().toString();
        String binary = processingEnv.getElementUtils().getBinaryName(type).toString();
        return packageName + "." + binary.substring(packageName.length() + 1).replace('$', '_') + "AttributeCodec";
    }

    /**
     * Emit direct calls for this type and register its source contract.
     * @param type snapshot type
     * @param own local contract
     * @param properties generated keys available to this type
     * @param keys complete snapshot keys
     * @param contracts contracts in this compilation
     * @param concrete whether this type has a restoration binding
     */
    private void generate(TypeElement type, Contract own, Map<String, Property> properties, Set<String> keys,
                          Map<TypeElement, Contract> contracts, boolean concrete) {
        String name = helperName(type);
        int separator = name.lastIndexOf('.');
        String helper = name.substring(separator + 1);
        String qualified = type.getQualifiedName().toString();
        var writer = new ArrayList<String>();
        for (var property : own.properties().values()) {
            String variable = "value" + writer.size();
            writer.add("var " + variable + " = object." + property.accessor() + "();");
            String put = "attributes.put(" + literal(property.key()) + ", " + encode(property.type(), variable) + ");";
            var fallback = property.declaration().getAnnotation(RestoreDefault.class);
            if (fallback != null && fallback.omit()) {
                put = "if (!java.util.Objects.equals(" + variable + ", "
                        + constant(property, fallback.value()) + ")) { " + put + " }";
            }
            writer.add(put);
        }
        String writing = writer.isEmpty() ? "" : """

                    public static void write(%s object, java.util.Map<String, Object> attributes) {
                        %s
                    }
                """.formatted(qualified, String.join("\n        ", writer));
        String binding = concrete ? binding(type, own, properties, keys, contracts, helper) : "";
        write(name, """
                package %s;

                import de.jadventure.model.world.AttributeRegistry;
                import de.jadventure.model.world.Attributes;

                public final class %s {
                    private %s() {}
                %s%s}
                """.formatted(name.substring(0, separator), helper, helper, binding, writing), type);
    }

    /**
     * Generate one concrete registry binding with its own and abstract ancestor writers.
     * @param type concrete snapshot type
     * @param own local contract
     * @param properties generated keys available to this type
     * @param keys complete snapshot keys
     * @param contracts contracts in this compilation
     * @param helper generated simple class name
     * @return generated binding and restoration methods
     */
    private String binding(TypeElement type, Contract own, Map<String, Property> properties, Set<String> keys,
                           Map<TypeElement, Contract> contracts, String helper) {
        String qualified = type.getQualifiedName().toString();
        var constructors = ElementFilter.constructorsIn(type.getEnclosedElements()).stream()
                .filter(constructor -> constructor.getAnnotation(RestoreConstructor.class) != null).toList();
        var selected = type.getAnnotation(RestoreConstructor.class);
        String restoration;
        if (constructors.size() == 1 && selected == null) {
            restoration = construction(type, constructors.getFirst(), properties, own);
        } else if (constructors.isEmpty() && selected != null) {
            restoration = generatedConstruction(type, properties, own);
        } else {
            error(type, "Declare one constructor for restoration");
            restoration = "throw new IllegalStateException();";
        }
        String declared = keys.stream().map(AttributeProcessor::literal).collect(Collectors.joining(", "));
        var inherited = new ArrayList<String>();
        for (TypeElement owner = type; contracts.containsKey(owner);
             owner = (TypeElement) processingEnv.getTypeUtils().asElement(owner.getSuperclass())) {
            // A registered concrete ancestor supplies its own writer and any abstract types above it.
            if (!owner.equals(type) && !owner.getModifiers().contains(Modifier.ABSTRACT)) {
                break;
            }
            // GameObject writes its own generated fields before explicit projections.
            if (!owner.getQualifiedName().contentEquals(GAME_OBJECT) && !contracts.get(owner).properties().isEmpty()) {
                inherited.addFirst(helperName(owner) + ".write(object, attributes);");
            }
        }
        String writer = inherited.isEmpty() ? "null"
                : "(object, attributes) -> { " + String.join(" ", inherited) + " }";
        return """

                    public static AttributeRegistry.Binding<%s> binding() {
                        return new AttributeRegistry.Binding<>(%s.class, %s::restore, java.util.Set.of(%s),
                                %s);
                    }

                    private static %s restore(Attributes attributes) {
                        %s
                    }
                """.formatted(qualified, qualified, helper, declared, writer, qualified, restoration);
    }

    /**
     * Build the restoration for an explicitly selected constructor.
     * @param type concrete snapshot class
     * @param constructor selected constructor
     * @param properties fields available by key
     * @param own local contract
     * @return generated statements
     */
    private String construction(TypeElement type, ExecutableElement constructor, Map<String, Property> properties,
                                Contract own) {
        if (constructor.getModifiers().contains(Modifier.PRIVATE)) {
            error(constructor, "The generated companion requires package access to the constructor");
        }
        var arguments = constructor.getParameters();
        boolean contextual = arguments.stream().anyMatch(parameter ->
                parameter.asType().toString().equals(WORLD + "Attributes"));
        var consumed = new LinkedHashSet<String>();
        var readers = new ArrayList<String>();
        for (var parameter : arguments) {
            if (parameter.asType().toString().equals(WORLD + "Attributes")) {
                readers.add("attributes");
                continue;
            }
            var binding = parameter.getAnnotation(FromAttribute.class);
            String key = binding == null ? parameter.getSimpleName().toString() : binding.value();
            readers.add(argument(parameter, parameter.asType(), key, properties, consumed));
        }
        return finish(type, own, properties, consumed, readers,
                contextual, Set.of(constructor.getAnnotation(RestoreConstructor.class).derivedKeys()));
    }

    /**
     * Select a Lombok-generated constructor by its declared signature without relying on processor order.
     * @param type annotated snapshot class
     * @param properties fields available by key
     * @param own local contract
     * @return generated statements
     */
    @SuppressWarnings("unchecked")
    private String generatedConstruction(TypeElement type, Map<String, Property> properties, Contract own) {
        AnnotationMirror selection = type.getAnnotationMirrors().stream()
                .filter(mirror -> mirror.getAnnotationType().toString().equals(RestoreConstructor.class.getName()))
                .findFirst().orElseThrow();
        var signature = (List<? extends AnnotationValue>) processingEnv.getElementUtils()
                .getElementValuesWithDefaults(selection).entrySet().stream()
                .filter(entry -> entry.getKey().getSimpleName().contentEquals("value"))
                .findFirst().orElseThrow().getValue().getValue();
        String[] keys = type.getAnnotation(RestoreConstructor.class).keys();
        if (signature.size() != keys.length) {
            error(type, "Constructor selection needs one key per argument type");
            return "throw new IllegalStateException();";
        }
        var consumed = new LinkedHashSet<String>();
        var readers = new ArrayList<String>();
        for (int i = 0; i < keys.length; i++) {
            var argumentType = (TypeMirror) signature.get(i).getValue();
            readers.add("(" + argumentType + ") " + argument(type, argumentType, keys[i], properties, consumed));
        }
        return finish(type, own, properties, consumed, readers, false,
                Set.of(type.getAnnotation(RestoreConstructor.class).derivedKeys()));
    }

    /**
     * Generate constructor and setter calls, requiring each local property to have a destination.
     * @param type snapshot class
     * @param own local contract
     * @param properties available properties
     * @param consumed keys bound to the constructor
     * @param readers constructor argument expressions
     * @param contextual whether the selected constructor reads manual values through Attributes
     * @param derived inherited keys explicitly supplied by construction invariants
     * @return generated method body
     */
    private String finish(TypeElement type, Contract own, Map<String, Property> properties, Set<String> consumed,
                          List<String> readers, boolean contextual, Set<String> derived) {
        var statements = new ArrayList<String>();
        var setters = new ArrayList<String>();
        int index = 0;
        for (var method : ElementFilter.methodsIn(type.getEnclosedElements())) {
            var setter = method.getAnnotation(RestoreSetter.class);
            if (setter == null) {
                continue;
            }
            if (method.getParameters().size() != 1 || method.getModifiers().contains(Modifier.PRIVATE)
                    || method.getModifiers().contains(Modifier.STATIC) || !properties.containsKey(setter.value())) {
                error(method, "A restore setter needs package access and one argument bound to a stored key");
                continue;
            }
            String local = "value" + index++;
            statements.add("var " + local + " = " + argument(method, method.getParameters().getFirst().asType(),
                    setter.value(), properties, consumed) + ";");
            setters.add("object." + method.getSimpleName() + "(" + local + ");");
        }
        for (String key : derived) {
            if (!properties.containsKey(key) || own.properties().containsKey(key) || consumed.contains(key)) {
                error(type, "Only an unused inherited attribute can be derived: " + key);
            }
        }
        if (!contextual) {
            properties.keySet().stream().filter(key -> !consumed.contains(key) && !derived.contains(key)).forEach(key ->
                    error(type, "Missing restoration destination for " + key));
        }
        statements.add("var object = new " + type.getQualifiedName() + "(" + String.join(", ", readers) + ");");
        statements.addAll(setters);
        statements.add("return object;");
        return String.join("\n        ", statements);
    }

    /**
     * Bind an argument to a declared key or to a runtime default.
     * @param target parameter, method or class declaring the argument
     * @param type Java argument type
     * @param key configured key or argument name
     * @param properties generated properties in the hierarchy
     * @param consumed keys already bound to destinations
     * @return generated reader expression
     */
    private String argument(Element target, TypeMirror type, String key, Map<String, Property> properties,
                            Set<String> consumed) {
        var property = properties.get(key);
        if (property == null) {
            var constant = target.getAnnotation(RestoreDefault.class);
            var provider = target.getAnnotation(RestoreDefaultProvider.class);
            if (constant != null && provider == null) {
                return constant(new Property(key, "", type, target), constant.value());
            }
            if (provider != null && constant == null) {
                return provider(provider);
            }
            error(target, "Unknown stored key or missing default: " + key);
            return "null";
        }
        if (!consumed.add(key)) {
            error(target, "Snapshot key has more than one restoration destination: " + key);
        }
        if (!processingEnv.getTypeUtils().isSameType(property.type(), type)) {
            error(target, "Snapshot key " + key + " has type " + property.type() + ", expected " + type);
        }
        var explicit = target.getAnnotation(RestoreDefault.class);
        var fallback = explicit == null ? property.declaration().getAnnotation(RestoreDefault.class) : explicit;
        var explicitProvider = target.getAnnotation(RestoreDefaultProvider.class);
        var provider = explicitProvider == null
                ? property.declaration().getAnnotation(RestoreDefaultProvider.class) : explicitProvider;
        String name = literal(key);
        String reader = read(property, name);
        if (fallback == null && provider == null) {
            return reader;
        }
        if (fallback != null && provider != null) {
            error(target, "Choose one default for " + key);
        }
        String missing = provider != null ? provider(provider) : constant(property, fallback.value());
        String absent = fallback != null && fallback.acceptNull()
                ? "attributes.map().values().get(" + name + ") == null"
                : "!attributes.map().values().containsKey(" + name + ")";
        return "(" + absent + " ? " + missing + " : " + reader + ")";
    }

    /**
     * Emit a directly typed provider invocation.
     * @param provider provider annotation
     * @return generated invocation
     */
    private static String provider(RestoreDefaultProvider provider) {
        try {
            return "new " + provider.value().getCanonicalName() + "().get()";
        } catch (MirroredTypeException sourceType) {
            return "new " + sourceType.getTypeMirror() + "().get()";
        }
    }

    /**
     * Generate a reader for a supported field type.
     * @param property field contract
     * @param key quoted snapshot key
     * @return generated reader
     */
    private String read(Property property, String key) {
        String type = typeName(property.type());
        return switch (type) {
            case "int" -> "attributes.require(" + key + ", java.math.BigInteger.class).intValueExact()";
            case "long" -> "attributes.require(" + key + ", java.math.BigInteger.class).longValueExact()";
            case "boolean" -> "attributes.require(" + key + ", Boolean.class)";
            case "java.util.UUID" -> property.declaration().getAnnotation(StoredAttribute.class).canonicalUuid()
                    ? "attributes.canonicalUuid(" + key + ")"
                    : convert(property, "attributes.require(" + key + ", String.class)");
            case "java.time.Instant" -> convert(property, "attributes.require(" + key + ", String.class)");
            default -> {
                if (isEnum(property.type())) {
                    yield convert(property, "attributes.require(" + key + ", String.class)");
                }
                var embedded = processingEnv.getElementUtils().getTypeElement(WORLD + "AttributeObject").asType();
                if (property.type().getKind() == TypeKind.DECLARED
                        && processingEnv.getTypeUtils().isSubtype(property.type(), embedded)) {
                    yield "attributes.object(" + key + ", " + type + ".class)";
                }
                if (List.of("java.lang.String", "java.math.BigDecimal", "java.math.BigInteger",
                            WORLD + "AttributeMap").contains(type)) {
                    yield "attributes.require(" + key + ", " + type + ".class)";
                }
                error(property.declaration(), "Declare an explicit attribute adapter for " + type);
                yield "null";
            }
        };
    }

    /**
     * Generate a scalar default while checking primitive literal syntax.
     * @param property field contract
     * @param value encoded constant
     * @return generated default expression
     */
    private String constant(Property property, String value) {
        try {
            return switch (typeName(property.type())) {
                case "int" -> Integer.toString(Integer.parseInt(value));
                case "long" -> Long.parseLong(value) + "L";
                case "boolean" -> {
                    if (!Set.of("true", "false").contains(value)) {
                        throw new IllegalArgumentException(value);
                    }
                    yield value;
                }
                case "java.util.UUID" -> convert(property, literal(java.util.UUID.fromString(value).toString()));
                case "java.time.Instant" -> convert(property, literal(java.time.Instant.parse(value).toString()));
                case "java.math.BigDecimal" -> convert(property, literal(new java.math.BigDecimal(value).toString()));
                case "java.math.BigInteger" -> convert(property, literal(new java.math.BigInteger(value).toString()));
                default -> {
                    if (isEnum(property.type())) {
                        yield typeName(property.type()) + "." + value;
                    }
                    if (!typeName(property.type()).equals("java.lang.String")) {
                        throw new IllegalArgumentException(value);
                    }
                    yield literal(value);
                }
            };
        } catch (IllegalArgumentException | java.time.DateTimeException invalid) {
            error(property.declaration(), "Invalid default for " + property.key() + ": " + value);
            return "null";
        }
    }

    /**
     * Convert the stored string representation of a scalar.
     * @param property field contract
     * @param value generated string expression
     * @return generated conversion
     */
    private String convert(Property property, String value) {
        String type = typeName(property.type());
        return switch (type) {
            case "java.util.UUID" -> type + ".fromString(" + value + ")";
            case "java.time.Instant" -> type + ".parse(" + value + ")";
            case "java.math.BigDecimal", "java.math.BigInteger" -> "new " + type + "(" + value + ")";
            default -> isEnum(property.type()) ? type + ".valueOf(" + value + ")" : value;
        };
    }

    /**
     * Emit a stored representation for a scalar or embedded attribute.
     * @param type declared Java type
     * @param value accessor call
     * @return value to write to the snapshot
     */
    private String encode(TypeMirror type, String value) {
        if (isEnum(type)) {
            return value + ".name()";
        }
        if (Set.of("java.util.UUID", "java.time.Instant").contains(typeName(type))) {
            return value + ".toString()";
        }
        var embedded = processingEnv.getElementUtils().getTypeElement(WORLD + "AttributeObject").asType();
        return type.getKind() == TypeKind.DECLARED && processingEnv.getTypeUtils().isSubtype(type, embedded)
                ? value + ".attributes()" : value;
    }

    /**
     * Get the class name without type-use annotations.
     * @param mirror declared or primitive type
     * @return Java name usable in an expression or a conversion table
     */
    private String typeName(TypeMirror mirror) {
        return processingEnv.getTypeUtils().asElement(mirror) instanceof TypeElement type
                ? type.getQualifiedName().toString() : mirror.getKind().name().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Identify enum types in the compiler model.
     * @param type declared value type
     * @return whether it is an enum
     */
    private boolean isEnum(TypeMirror type) {
        return processingEnv.getTypeUtils().asElement(type) instanceof TypeElement element
                && element.getKind() == ElementKind.ENUM;
    }

    /**
     * Quote a Java string literal from annotation metadata.
     * @param value original text
     * @return quoted and escaped literal
     */
    private static String literal(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\"";
    }

    /**
     * Publish one generated Java source through the compiler.
     * @param name qualified class name
     * @param source Java source
     * @param origins source declarations
     */
    private void write(String name, String source, Element... origins) {
        try (var writer = processingEnv.getFiler().createSourceFile(name, origins).openWriter()) {
            writer.write(source);
        } catch (IOException failure) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, failure.getMessage());
        }
    }

    /**
     * Report a contract error at its source.
     * @param element declaration responsible for the error
     * @param message diagnostic
     */
    private void error(Element element, String message) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
    }

    /**
     * Local declarations for a class.
     * @param properties generated properties by key
     * @param keys every key contributed by this class
     */
    private record Contract(Map<String, Property> properties, Set<String> keys) {}

    /**
     * One generated attribute.
     * @param key stable snapshot key
     * @param accessor property reader on the Java object
     * @param type Java value type
     * @param declaration annotated source declaration
     */
    private record Property(String key, String accessor, TypeMirror type, Element declaration) {}
}
