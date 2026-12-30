package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.ValidationResult;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.combat.NpcDefense;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.data.world.JsonAttributeStore;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.AttributeObject;
import de.jadventure.model.world.GeneratedAttributeRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.reflect.AccessFlag;
import java.math.BigInteger;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Check compatibility of generated snapshots against independent legacy fixtures.
 *
 * <p>Compare both the concrete types and their declared attribute keys. Exercise stored values, fresh transient state
 * and the validation barrier that prevents an invalid candidate from entering the live directory.</p>
 */
class AttributeContractTest {
    /** Isolated definitions for each restored candidate. */
    @TempDir
    Path directory;

    /**
     * Ensure the compiled hierarchy, registry and independent fixture inventory agree.
     * @throws IOException if a local class file or fixture is unreadable
     * @throws URISyntaxException if the test class path cannot be resolved
     */
    @Test
    @Tag("JADV-247")
    void coversEveryConcreteTypeAndDeclaredKey() throws IOException, URISyntaxException {
        var classes = compiledObjects();
        var expected = new HashMap<String, Set<String>>();
        for (Fixture fixture : snapshots()) {
            var name = fixture.snapshot().require("class", String.class);
            expected.computeIfAbsent(name, ignored -> new HashSet<>()).addAll(fixture.snapshot().values().keySet());
        }
        assertEquals(classes, expected.keySet());
        var registered = GeneratedAttributeRegistry.INSTANCE.bindings().stream()
                .map(binding -> binding.type().getName()).collect(Collectors.toSet());
        assertEquals(classes, registered);
        for (var binding : GeneratedAttributeRegistry.INSTANCE.bindings()) {
            var observed = new HashSet<>(expected.get(binding.type().getName()));
            observed.remove("class");
            var declared = new HashSet<>(binding.keys());
            if (!observed.contains("stackSize") && binding.type() != GameObject.class) {
                declared.remove("stackSize");
            }
            assertEquals(declared, observed, binding.type().getName());
        }
    }

    /**
     * Restore and write the original snapshot through the production registry.
     * @param fixture independent expected snapshot and its external definitions
     * @throws IOException if a fixture cannot be provisioned
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("snapshots")
    @Tag("JADV-247")
    void retainsLegacyAttributeValues(Fixture fixture) throws IOException {
        var store = new JsonAttributeStore(directory);
        for (var reference : fixture.references().values().entrySet()) {
            store.save(reference.getKey(), (AttributeMap) reference.getValue());
        }
        var actual = new Persistence(store).restoreDetached(fixture.snapshot(), AttributeObject.class);
        var written = directory.resolve("round-trip.json");
        JsonAttributeStore.writeAttributes(written, actual.attributes());
        assertEquals(fixture.snapshot(), JsonAttributeStore.readAttributes(written), fixture.toString());
    }

    /** Exercise both directions from independent state and check the deliberately transient contact counter. */
    @Test
    @Tag("JADV-247")
    void preservesDefenseAndStartsWithFreshContactState() {
        var defense = new NpcDefense(7, 8, 9, 10, 0, "", 11);
        var persistence = new Persistence(new JsonAttributeStore(directory));
        var stored = defense.attributes();
        assertEquals(BigInteger.valueOf(7),
                stored.require("passive", BigInteger.class));
        assertEquals(stored, persistence.copy(defense).attributes());

        var placement = new NpcPlacement("guard", new Cell(1, 1), "npc:guard");
        var npc = Npc.atPlacement(new NpcTemplate("guard", "Guard", 25), placement);
        npc.confirmMotion(new Cell(1, 2), Npc.Motion.PATROL, 2);
        assertTrue(npc.contactVersion() > 0);
        assertFalse(npc.attributes().values().containsKey("contactVersion"));
        assertEquals(0, persistence.copy(npc).contactVersion());
    }

    /** A candidate with a domain problem never becomes visible through the object directory. */
    @Test
    @Tag("JADV-248")
    void refusesToPublishAnInvalidCandidate() {
        var objects = new ObjectManagement(new Persistence(new JsonAttributeStore(directory)));
        var player = new Player("Blocked", new Inventory(List.of())) {
            /**
             * Model a complete candidate whose restored state fails a related domain rule.
             * @param problems destination for validation diagnostics
             */
            @Override
            protected void collectProblems(List<ValidationResult.Problem> problems) {
                problems.add(new ValidationResult.Problem("fixture", "inventory", "Rejected fixture state"));
            }
        };
        var error = assertThrows(IllegalArgumentException.class, () -> objects.manage(player));
        assertTrue(error.getMessage().contains("Rejected fixture state"));
        assertEquals(GameObject.Status.INVALID, player.status());
        assertEquals("inventory", player.validate().problems().getFirst().path());
        assertTrue(objects.active("player:blocked", Player.class).isEmpty());
    }

    /**
     * Enumerate concrete game object subclasses through the compiled class graph.
     * @return concrete binary class names plus the persisted inventory record
     * @throws IOException if a class file cannot be read
     * @throws URISyntaxException if the test class path cannot be resolved
     */
    private static Set<String> compiledObjects() throws IOException, URISyntaxException {
        var output = Path.of(GameObject.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var classes = new HashMap<String, ClassModel>();
        try (var files = Files.walk(output)) {
            for (var file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                var model = ClassFile.of().parse(file);
                classes.put(model.thisClass().asInternalName(), model);
            }
        }
        String base = GameObject.class.getName().replace('.', '/');
        var result = new HashSet<>(Set.of(Inventory.class.getName()));
        for (var type : classes.values()) {
            if (type.flags().has(AccessFlag.ABSTRACT)) {
                continue;
            }
            for (var current = type; current != null;
                 current = current.superclass().map(parent -> classes.get(parent.asInternalName())).orElse(null)) {
                if (current.thisClass().asInternalName().equals(base)) {
                    result.add(type.thisClass().asInternalName().replace('/', '.'));
                    break;
                }
            }
        }
        return result;
    }

    /**
     * Read synthetic fixture snapshots from the compatibility corpus.
     * @return per-type snapshots and any referenced definitions
     * @throws IOException if the corpus cannot be loaded
     * @throws URISyntaxException if its path cannot be resolved
     */
    private static List<Fixture> snapshots() throws IOException, URISyntaxException {
        var path = Path.of(AttributeContractTest.class.getResource("/persistence/legacy-snapshots.json").toURI());
        return JsonAttributeStore.readAttributes(path).requireList("cases", AttributeMap.class).stream()
                .map(entry -> new Fixture(entry.require("snapshot", AttributeMap.class),
                        entry.require("references", AttributeMap.class))).toList();
    }

    /**
     * An independent snapshot and the definition addresses it needs.
     * @param snapshot expected saved form
     * @param references map of store addresses to definitions
     */
    private record Fixture(AttributeMap snapshot, AttributeMap references) {
        /** {@inheritDoc} */
        @Override
        public String toString() {
            return snapshot.require("class", String.class) + "/" + snapshot.values().getOrDefault("name", "embedded");
        }
    }
}
