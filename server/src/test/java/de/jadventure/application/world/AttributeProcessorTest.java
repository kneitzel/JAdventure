package de.jadventure.application.world;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import javax.tools.ToolProvider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compile isolated source fixtures with the production attribute processor.
 *
 * <p>Verify that generated code directly invokes the selected constructor and approved default and setter paths. A
 * missing field classification is rejected at compile time.</p>
 */
class AttributeProcessorTest {
    /** Temporary compilation output. */
    @TempDir
    Path directory;

    /**
     * Exercise both a generated Lombok constructor and a typed runtime default and setter.
     * @throws IOException if a temporary source cannot be written
     * @throws InterruptedException if the fixture JVM is interrupted
     */
    @Test
    @Tag("JADV-247")
    void compilesDirectConstructorDefaultAndSetterCalls() throws IOException, InterruptedException {
        var result = compile("""
                package fixture;

                import de.jadventure.model.world.*;
                import de.jadventure.persistence.*;
                import java.util.Map;
                import java.util.LinkedHashMap;
                import java.util.UUID;
                import java.util.function.Supplier;

                public final class Fixture implements AttributeObject {
                    @StoredAttribute("name") private final String name;
                    @StoredAttribute("rank") @RestoreDefault(value = "7", omit = true) private int rank;
                    @RuntimeOnly private final UUID runtimeId;

                    @RestoreConstructor
                    Fixture(String name, @RestoreDefaultProvider(RuntimeId.class) UUID runtimeId) {
                        this.name = java.util.Objects.requireNonNull(name);
                        this.runtimeId = runtimeId;
                    }

                    String name() { return name; }
                    int rank() { return rank; }

                    @RestoreSetter("rank")
                    void rank(int value) { rank = value; }

                    @Override public AttributeMap attributes() {
                        var values = new LinkedHashMap<String, Object>();
                        FixtureAttributeCodec.write(this, values);
                        return AttributeMap.of(getClass(), values);
                    }

                    static final class RuntimeId implements Supplier<UUID> {
                        @Override public UUID get() { return UUID.randomUUID(); }
                    }

                    @lombok.RequiredArgsConstructor
                    @RestoreConstructor(value = {String.class}, keys = {"label"})
                    public static final class Required implements AttributeObject {
                        @StoredAttribute("label") private final String label;
                        String label() { return label; }

                        @Override public AttributeMap attributes() {
                            var values = new LinkedHashMap<String, Object>();
                            Fixture_RequiredAttributeCodec.write(this, values);
                            return AttributeMap.of(getClass(), values);
                        }
                    }

                    public static abstract class AbstractPotion extends de.jadventure.business.world.GameObject {
                        @StoredAttribute("shared") private final String shared;
                        @RuntimeOnly private int reads;

                        AbstractPotion(String shared) {
                            super("Potion");
                            this.shared = shared;
                        }

                        String shared() {
                            reads++;
                            return shared;
                        }

                        int reads() { return reads; }
                    }

                    public static class GeneratedParent extends AbstractPotion {
                        @RestoreConstructor GeneratedParent(String shared) { super(shared); }
                    }

                    public static final class GeneratedPotion extends GeneratedParent {
                        @StoredAttribute("effect") private final String effect;

                        @RestoreConstructor GeneratedPotion(String shared, String effect) {
                            super(shared);
                            this.effect = effect;
                        }

                        String effect() { return effect; }
                    }

                    static Attributes input(Map<String, Object> values) {
                        return new Attributes(new AttributeMap(values), new Attributes.Resolver() {
                            @Override public <T extends AttributeObject> T restore(AttributeMap map, Class<T> type) {
                                throw new UnsupportedOperationException();
                            }
                        });
                    }

                    public static void main(String[] args) throws java.io.IOException {
                        var registry = FixtureRegistry.INSTANCE;
                        var binding = registry.require(Fixture.class.getName(), Fixture.class);
                        var first = (Fixture) binding.restore().apply(input(Map.of("name", "First", "rank", 13)));
                        var second = (Fixture) binding.restore().apply(input(Map.of("name", "Second")));
                        if (first.rank != 13 || second.rank != 7 || first.runtimeId.equals(second.runtimeId)
                                || second.attributes().values().containsKey("rank")
                                || first.attributes().values().containsKey("runtimeId")) {
                            throw new AssertionError("Wrong setter, default or transient identity");
                        }
                        var invalid = new LinkedHashMap<String, Object>();
                        invalid.put("name", "Invalid");
                        invalid.put("rank", null);
                        try {
                            binding.restore().apply(input(invalid));
                            throw new AssertionError("An explicit null must not use a missing-value default");
                        } catch (IllegalArgumentException expected) {
                        }
                        var required = registry.require(Required.class.getName(), Required.class);
                        if (!((Required) required.restore().apply(input(Map.of("label", "Lombok")))).label.equals("Lombok")) {
                            throw new AssertionError("Required-args constructor was not called");
                        }
                        var savedTypes = GeneratedAttributeRegistry.INSTANCE.with(
                                registry.bindings().toArray(AttributeRegistry.Binding<?>[]::new));
                        var work = java.nio.file.Path.of(args[0]);
                        var store = new de.jadventure.data.world.JsonAttributeStore(work);
                        var persistence = new de.jadventure.application.world.Persistence(store, savedTypes);
                        var original = new GeneratedPotion("spice", "healing");
                        var inventory = new de.jadventure.business.world.player.Inventory(java.util.List.of(original));
                        var player = new de.jadventure.business.world.player.Player("Fixture", inventory);
                        persistence.save(player);
                        if (original.reads() != 1) {
                            throw new AssertionError("A generated abstract ancestor wrote its field more than once");
                        }
                        de.jadventure.business.world.player.Player restored = persistence.load("player/fixture");
                        var potion = (GeneratedPotion) restored.inventory().elements().getFirst();
                        if (!potion.shared().equals("spice") || !potion.effect().equals("healing")) {
                            throw new AssertionError("Extended registry lost the generated nested or inherited writer");
                        }
                    }
                }
                """);
        assertTrue(result.success(), result.diagnostics());
        var executable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var output = directory.resolve("fixture.log");
        var process = new ProcessBuilder(executable, "-cp", directory + java.io.File.pathSeparator
                + System.getProperty("java.class.path"), "fixture.Fixture", directory.toString())
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(15, TimeUnit.SECONDS), "fixture JVM did not exit");
            assertEquals(0, process.exitValue(), Files.readString(output));
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    /**
     * Refuse a new instance field with no decision about its persistence.
     * @throws IOException if a temporary source cannot be written
     */
    @Test
    @Tag("JADV-247")
    void rejectsUnclassifiedStateAtCompileTime() throws IOException {
        var result = compile("""
                package fixture;

                import de.jadventure.model.world.AttributeMap;
                import de.jadventure.model.world.AttributeObject;
                import de.jadventure.persistence.RestoreConstructor;

                public final class Fixture implements AttributeObject {
                    private final int forgot = 11;

                    @RestoreConstructor Fixture() {}

                    @Override public AttributeMap attributes() { return null; }
                }
                """);
        assertFalse(result.success());
        assertTrue(result.diagnostics().contains("Classify each instance field"), result.diagnostics());
    }

    /**
     * Compile one fixture with production processor order and a separate test registry.
     * @param javaSource isolated Java source
     * @return compiler result and diagnostics
     * @throws IOException if the compiler cannot read its inputs
     */
    private Compilation compile(String javaSource) throws IOException {
        var source = directory.resolve("Fixture.java");
        Files.writeString(source, javaSource);
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new java.io.ByteArrayOutputStream();
        try (var manager = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8);
             var writer = new java.io.OutputStreamWriter(diagnostics, StandardCharsets.UTF_8)) {
            var options = java.util.List.of("-d", directory.toString(), "-classpath",
                    System.getProperty("java.class.path"), "-processor",
                    "lombok.launch.AnnotationProcessorHider$AnnotationProcessor,de.jadventure.persistence.processor.AttributeProcessor",
                    "-Ajadventure.attributeRegistry=fixture.FixtureRegistry");
            var success = compiler.getTask(writer, manager, null, options, null,
                    manager.getJavaFileObjects(source)).call();
            writer.flush();
            return new Compilation(success, diagnostics.toString(StandardCharsets.UTF_8));
        }
    }

    /**
     * Compilation outcome of a test source.
     * @param success whether javac accepted the source
     * @param diagnostics text emitted by javac
     */
    private record Compilation(boolean success, String diagnostics) {}
}
