package de.jadventure.application.world.authoring;

import de.jadventure.application.world.CombatService;
import de.jadventure.application.world.ObjectManagement;
import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.PlayerVisits;
import de.jadventure.application.world.RunService;
import de.jadventure.application.world.TravelService;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.NpcPlacement;
import de.jadventure.business.world.dungeon.InstanceRun;
import de.jadventure.business.world.dungeon.RunBook;
import de.jadventure.business.world.dungeon.RunCatalog;
import de.jadventure.business.world.dungeon.RunDefinition;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.business.world.trade.Market;
import de.jadventure.business.world.travel.TravelJournal;
import de.jadventure.data.world.JsonAttributeStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercise offline world reconciliation, activation and rollback against existing saved positions.
 *
 * <p>Check both public fallback and private run compatibility before switching the active pointer. Selected legacy data
 * and market rules are also checked at their import and publication boundaries.</p>
 */
final class WorldPublicationTest {
    /** Isolated directories for all candidates, snapshots and selected publications. */
    @TempDir
    Path directory;
    /** Checked starter authoring graph with its own original quest and balanced foe. */
    private static final Path WORLD = Path.of("src/test/resources/editor-world");
    /** Existing V2 map used as the public return marker. */
    private static final WorldAddress YARD = new WorldAddress("map:river-yard");

    /**
     * Stop a candidate with an unpriced property before any publication can occur.
     * @throws IOException if the original synthetic world cannot be loaded
     */
    @Test
    @Tag("JADV-237/H")
    void rejectsAnEquipmentProfileWithAnUnpricedProperty() throws IOException {
        var base = WorldFolder.read(WORLD);
        var definitions = new ArrayList<>(base.definitions());
        var attributes = new de.jadventure.model.world.AttributeMap(java.util.Map.of(
                "class", "de.jadventure.business.world.item.EquipmentProfile", "name", "world", "pointsPerLevel", 10,
                "slotFactors", new de.jadventure.model.world.AttributeMap(java.util.Map.of()), "curves", new de.jadventure.model.world.AttributeMap(java.util.Map.of()),
                "factors", new de.jadventure.model.world.AttributeMap(java.util.Map.of(
                        "STRENGTH", 1, "DEXTERITY", 1, "INTELLIGENCE", 1, "CONSTITUTION", 1,
                        "WISDOM", 1, "CHARISMA", 1, "PRIMARY", 1, "SECONDARY", 1))));
        definitions.add(new WorldDefinition(new WorldAddress("equipment-profile:world"), new UUID(0, 76),
                "Original incomplete equipment cost fixture", "MIT", List.of(), attributes));
        var failure = assertThrows(IOException.class, () -> new WorldCatalog(base.identity(), definitions, base.media()));
        assertTrue(failure.getMessage().contains("equipment-profile:world"));
        assertTrue(failure.getMessage().contains("BLOCK"));
        assertTrue(base.definitions().stream().noneMatch(entry -> entry.address().value().equals("equipment-profile:world")));
    }

    /**
     * Merge independent edits at different keys, reporting an overlapping field without an output world.
     * @throws IOException if a test world cannot be loaded or compared
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/A")
    void reconcilesDisjointEditsAndReportsTheConflictingField() throws IOException {
        var base = WorldFolder.read(WORLD);
        var left = edit(base, "garden/x", 1);
        var right = edit(base, "garden/y", 3);
        var combined = WorldReconciliation.combine(base, left, right);
        assertEquals(new Cell(1, 3), combined.open(YARD).map().gates().get("garden"));
        var conflict = assertThrows(IOException.class, () -> WorldReconciliation.combine(base, left, edit(base, "garden/x", 3)));
        assertTrue(conflict.getMessage().contains("gates.garden.x"));
        assertEquals(new Cell(2, 2), base.open(YARD).map().gates().get("garden"));
    }

    /**
     * Activate, preserve a pending instance and stage through restart, then enforce backup compatibility on rollback.
     * @throws IOException if staging or real snapshot operations fail
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/B")
    void validatesExistingPrivateRunsAndRollbackBeforeSwitchingThePointer() throws IOException {
        Path registry = Files.createDirectory(directory.resolve("registry"));
        Path snapshots = Files.createDirectory(directory.resolve("saves"));
        var original = privateWorld("seal", false);
        var candidate = privateWorld("seal", true);
        var incompatible = privateWorld("different-seal", true);
        Path first = write(original, "first");
        Path second = write(candidate, "second");
        Path broken = write(incompatible, "broken");
        String active = WorldPublication.install(registry, snapshots, first, "none");
        UUID instanceId;
        try (var opened = WorldPublication.open(registry)) {
            var persistence = new Persistence(new JsonAttributeStore(Optional.of(snapshots), Optional.of(opened.definitions())));
            var maps = new WorldMaps(new ObjectManagement(persistence));
            Instance instance = maps.createInstance("map:cellar");
            instanceId = instance.instanceId();
            persistence.save(instance);
            var now = Instant.now();
            var run = new InstanceRun(instanceId, "map:cellar", Optional.empty(), now.plusSeconds(5_000), limits())
                    .enter(new InstanceRun.Binding("player:tester", new PlayerLocation(new AreaId("zone:river-yard"), new Cell(3, 1)),
                            now, now.plusSeconds(1_000))).confirm("guard", Set.of("guard"), now.plusSeconds(1_000));
            persistence.save(new RunBook().update(run));
            assertThrows(IOException.class, () -> WorldPublication.install(registry, snapshots, second, token(active)));
        }
        byte[] retained = Files.readAllBytes(registry.resolve("active.json"));
        var rejected = assertThrows(IOException.class, () -> WorldPublication.install(registry, snapshots, broken, token(active)));
        assertTrue(rejected.getMessage().contains("Missing stable stage seal"));
        assertArrayEquals(retained, Files.readAllBytes(registry.resolve("active.json")));
        String newActive = WorldPublication.install(registry, snapshots, second, token(active));
        assertNotEquals(token(active), token(newActive));
        assertThrows(IOException.class, () -> WorldPublication.install(registry, snapshots, second, token(active)));
        String restored = WorldPublication.rollback(registry, snapshots, release(active), token(newActive));
        assertEquals(release(active), release(restored));
        assertNotEquals(token(active), token(restored));
        newActive = WorldPublication.install(registry, snapshots, second, token(restored));
        try (var opened = WorldPublication.open(registry)) {
            var persistence = new Persistence(new JsonAttributeStore(Optional.of(snapshots), Optional.of(opened.definitions())));
            RunBook book = persistence.load(RunBook.ADDRESS);
            assertEquals(Set.of("guard"), book.run(new AreaId("instance:" + instanceId)).orElseThrow().objectives());
            Instance instance = persistence.load("instance/" + instanceId);
            instance.setGateOpen("annex", true);
            persistence.save(instance);
        }
        byte[] newest = Files.readAllBytes(registry.resolve("active.json"));
        String expected = token(newActive);
        assertTrue(assertThrows(IOException.class, () -> WorldPublication.rollback(registry, snapshots, release(active), expected))
                .getMessage().contains("Cannot restore"));
        assertArrayEquals(newest, Files.readAllBytes(registry.resolve("active.json")));
    }

    /**
     * Apply the live private arrival rules to both the resume position and the later public return.
     * @throws IOException if a real saved case or candidate cannot be staged
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/B")
    void usesEffectiveGatesAndTheRuntimeFallbackForPrivateArrivals() throws IOException {
        var rejected = checkedPrivateReturn("closed", 1, false);
        var failure = assertThrows(IOException.class, () -> WorldPublication.install(rejected.registry(), rejected.snapshots(),
                rejected.candidate(), token(rejected.active())));
        assertTrue(failure.getMessage().contains("No available private return cell in map:lobby"));
        assertEquals(rejected.active(), WorldPublication.status(rejected.registry()));

        var adjacent = checkedPrivateReturn("neighbor", 2, false);
        WorldPublication.install(adjacent.registry(), adjacent.snapshots(), adjacent.candidate(), token(adjacent.active()));
        assertEquals(new Cell(1, 0), restorePrivate(adjacent, adjacent.initialTime().plusSeconds(10)).cell());
        assertEquals(new PlayerLocation(new AreaId("zone:lobby"), new Cell(1, 0)),
                restorePrivate(adjacent, adjacent.initialTime().plusSeconds(700)));

        var open = checkedPrivateReturn("saved-open", 1, true);
        WorldPublication.install(open.registry(), open.snapshots(), open.candidate(), token(open.active()));
        assertEquals(new PlayerLocation(new AreaId("zone:lobby"), new Cell(0, 0)),
                restorePrivate(open, open.initialTime().plusSeconds(700)));
    }

    /**
     * Preserve a public player cell when the zone has never needed a separate snapshot.
     * @throws IOException if a checked world or saved character cannot be prepared
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/B")
    void preservesPublicPositionWithoutAnAreaSnapshot() throws IOException {
        Path registry = Files.createDirectory(directory.resolve("registry"));
        Path snapshots = Files.createDirectory(directory.resolve("saves"));
        var original = WorldFolder.read(WORLD);
        var blocked = edit(original, "garden/x", 1);
        String active = WorldPublication.install(registry, snapshots, WORLD, "none");
        var player = Player.builder().name("Traveler").inventory(new Inventory(List.of()))
                .location(new PlayerLocation(new AreaId("zone:river-yard"), new Cell(1, 2))).build();
        var store = new JsonAttributeStore(snapshots);
        new Persistence(store).save(player);
        assertTrue(store.savedAddresses("zone").isEmpty());
        var rejected = assertThrows(IOException.class,
                () -> WorldPublication.install(registry, snapshots, write(blocked, "blocked"), token(active)));
        assertTrue(rejected.getMessage().contains("Saved character location is blocked in zone:river-yard"));
        assertEquals(active, WorldPublication.status(registry));
    }

    /**
     * Keep an already authorized public-travel fallback available during an unrelated edition change.
     * @throws IOException if the world, original travel evidence or actual arrival cannot be checked
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/B")
    void preservesTheNormalFallbackOfAConfirmedPublicArrival() throws IOException {
        Path registry = Files.createDirectory(directory.resolve("registry"));
        Path snapshots = Files.createDirectory(directory.resolve("saves"));
        var base = returnWorld(2, true);
        Path original = write(base, "original");
        var definitions = new ArrayList<>(base.definitions());
        definitions.add(returnDefinition("map:other", 504, new Map("other", 2, 1, new Cell(0, 0), java.util.Map.of())));
        Path candidate = write(new WorldCatalog(base.identity(), definitions, base.media()), "extra-map");
        String active = WorldPublication.install(registry, snapshots, original, "none");
        var lobby = new AreaId("zone:lobby");
        var location = new PlayerLocation(lobby, new Cell(0, 0));
        var order = new TravelJournal.Order(new UUID(0, 505), new AreaId("zone:other"), "lobby");
        var journal = new TravelJournal("tester").append(new TravelJournal.Receipt(order, location, Instant.now()));
        try (var opened = WorldPublication.open(registry)) {
            var persistence = new Persistence(new JsonAttributeStore(Optional.of(snapshots), Optional.of(opened.definitions())));
            var maps = new WorldMaps(new ObjectManagement(persistence));
            persistence.save(maps.openZone("map:lobby"));
            persistence.save(Player.builder().name("Tester").inventory(new Inventory(List.of())).location(location).build());
            persistence.save(journal);
        }
        WorldPublication.install(registry, snapshots, candidate, token(active));
        try (var opened = WorldPublication.open(registry)) {
            var persistence = new Persistence(new JsonAttributeStore(Optional.of(snapshots), Optional.of(opened.definitions())));
            var objects = new ObjectManagement(persistence);
            var visits = new PlayerVisits(objects, new WorldMaps(objects));
            var travel = new TravelService(visits, new CombatService(visits), persistence);
            Player player = persistence.load("player/tester");
            assertTrue(travel.ownsArrival(player, lobby));
            assertEquals(new PlayerLocation(lobby, new Cell(1, 0)), visits.restoreArrival(player).location());
        }
    }

    /**
     * Activate authored tariffs while retaining the stored stock identities, claims and optimistic version.
     * @throws IOException if a market edition or saved stock cannot be prepared
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/B")
    void combinesAuthoredMarketRulesWithDurableStock() throws IOException {
        Path registry = Files.createDirectory(directory.resolve("registry"));
        Path snapshots = Files.createDirectory(directory.resolve("saves"));
        var base = WorldFolder.read(WORLD);
        var area = new AreaId("zone:river-yard");
        ItemTemplate template = new Persistence(base.newIsolatedStore()).load("item/practice-blade");
        var seed = new ItemPiece(template);
        var standalone = new ItemPiece(template);
        var batch = new ItemPiece(template);
        var sold = new ItemPiece(template);
        var buyback = new Market.Buyback("player:traveler", sold, 3, Instant.now().plusSeconds(120));
        var original = new Market("market-square", area, "keeper", List.of(new Market.Rate(template.id(), 8, 3)), List.of(seed));
        String active = WorldPublication.install(registry, snapshots, write(market(base, original), "first"), "none");
        try (var opened = WorldPublication.open(registry)) {
            var persistence = new Persistence(new JsonAttributeStore(Optional.of(snapshots), Optional.of(opened.definitions())));
            Market firstMarket = persistence.load(original.id());
            assertEquals(seed.pieceId(), firstMarket.stock().getFirst().pieceId());
            assertEquals(8, firstMarket.rates().get(template.id()).buying());
        }

        var store = new JsonAttributeStore(snapshots);
        var saved = new Market("market-square", area, "keeper", List.copyOf(original.rates().values()), List.of(standalone));
        new Persistence(store).save(saved);
        var changed = new Market("market-square", area, "keeper", List.of(new Market.Rate(template.id(), 15, 5)), List.of());
        Path edition = write(market(base, changed), "new-prices");
        var incompatible = new Market("market-square", area, "keeper", List.of(), List.of());
        Path rejected = write(market(base, incompatible), "no-prices");
        assertThrows(IOException.class, () -> WorldPublication.install(registry, snapshots, rejected, token(active)));
        assertEquals(active, WorldPublication.status(registry));
        WorldPublication.install(registry, snapshots, edition, token(active));
        try (var opened = WorldPublication.open(registry)) {
            var selected = new JsonAttributeStore(Optional.of(snapshots), Optional.of(opened.definitions()));
            var persistence = new Persistence(selected);
            Market legacy = persistence.load(original.id());
            assertEquals(15, legacy.rates().get(template.id()).buying());
            assertEquals(standalone.pieceId(), legacy.stock().getFirst().pieceId());
            var confirmed = legacy.next(List.of(batch), List.of(buyback));
            selected.saveAll(java.util.Map.of(confirmed.id(), confirmed.attributes()));
        }
        try (var opened = WorldPublication.open(registry)) {
            var persistence = new Persistence(new JsonAttributeStore(Optional.of(snapshots), Optional.of(opened.definitions())));
            Market activeMarket = persistence.load(original.id());
            assertEquals(15, activeMarket.rates().get(template.id()).buying());
            assertEquals(1, activeMarket.version());
            assertEquals(batch.pieceId(), activeMarket.stock().getFirst().pieceId());
            assertEquals(sold.pieceId(), activeMarket.buybacks().getFirst().piece().pieceId());
            assertEquals(3, activeMarket.buybacks().getFirst().price());
        }
    }

    /**
     * Convert a selected V1 authoring project and reject an unresolved relative reference without producing a package.
     * @throws IOException if the local test fixture cannot be prepared
     */
    @Test
    @Tag("JADV-241")
    @Tag("JADV-241/C")
    void convertsOnlyCompatibleSelectedLegacyData() throws IOException {
        Path source = Path.of("src/test/resources/legacy-world-49");
        var original = LegacyAuthorWorld.convert(source);
        assertEquals(UUID.fromString("00000000-0000-0000-0000-000000000491"), original.identity());
        var map = original.open(new WorldAddress("map:garden")).map();
        assertEquals(new Cell(1, 2), map.entry("arrival").orElseThrow());
        assertEquals(new Cell(2, 2), map.start());
        assertEquals(UUID.fromString("00000000-0000-0000-0000-000000000492"), original.definitions().getFirst().identity());
        Path local = directory.resolve("v1");
        try (var tree = Files.walk(source)) {
            for (Path path : tree.toList()) {
                Path target = local.resolve(source.relativize(path));
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(path, target);
                }
            }
        }
        Path file = local.resolve("Maps/Garden.json");
        byte[] changed = Files.readString(file).replace("terrain:Plain", "terrain:Missing").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(file, changed);
        Path output = directory.resolve("not-published");
        IOException problem = assertThrows(IOException.class, () -> WorldFolderCli.run(
                new String[]{"import-v1", local.toString(), output.toString()}, System.out));
        assertTrue(problem.getMessage().contains("Maps/Garden.json.terrain"));
        assertFalse(Files.exists(output));
        assertArrayEquals(changed, Files.readAllBytes(file));
    }

    /**
     * Apply one isolated checked gate coordinate edit to an existing catalogue.
     * @param base complete base package
     * @param field exact JSON Pointer suffix inside gates
     * @param value new integer coordinate
     * @return independently valid edited world
     * @throws IOException if the file or edited map cannot be checked
     */
    private WorldCatalog edit(WorldCatalog base, String field, int value) throws IOException {
        Path edit = directory.resolve("edit-" + UUID.randomUUID() + ".json");
        Files.writeString(edit, "{\"changes\":[{\"id\":\"map:river-yard\",\"path\":\"/gates/" + field + "\",\"value\":" + value + "}]}");
        var draft = new WorldDraft(base);
        draft.apply(edit);
        return draft.catalog();
    }

    /**
     * Build the same composed world with a selected stage ID and optional new gate.
     * @param stage stable authored stage ID used for this candidate
     * @param annex whether to add a new gate to the candidate geometry
     * @return checked public and private world definitions
     * @throws IOException if the composed world cannot be opened
     */
    private static WorldCatalog privateWorld(String stage, boolean annex) throws IOException {
        var original = WorldFolder.read(WORLD);
        var maps = new ArrayList<>(original.definitions());
        var gates = annex ? java.util.Map.of("door", new Cell(4, 1), "annex", new Cell(5, 1))
                : java.util.Map.of("door", new Cell(4, 1));
        var map = new Map("cellar", 7, 4, new Cell(1, 1), gates, List.of(new NpcPlacement("guard", new Cell(3, 2), "npc:fox")));
        maps.add(new WorldDefinition(new WorldAddress("map:cellar"), new UUID(0, 495), "Original private test", "MIT", List.of(), map.attributes()));
        var run = new RunDefinition("cellar", new AreaId("zone:river-yard"), new Cell(3, 1), "start", limits(),
                List.of(new RunDefinition.Door("door", false, "", false)),
                List.of(new RunDefinition.Stage(stage, "guard", false, "door")));
        var runs = new RunCatalog(List.of(run));
        maps.add(new WorldDefinition(new WorldAddress("run-catalog:world"), new UUID(0, 496), "Original private test", "MIT",
                List.of(), runs.attributes()));
        return new WorldCatalog(original.identity(), maps, original.media());
    }

    /**
     * Persist a private character parked at a closed gate and prepare a changed public return zone.
     * @param name isolated case namespace
     * @param width public zone width, controlling availability of a neighbor
     * @param savedOpen whether the saved public gate has already been opened
     * @return world and exact saved entry ready for normal activation and restart
     * @throws IOException if either exact world or its saved run cannot be created
     */
    private ReturnProbe checkedPrivateReturn(String name, int width, boolean savedOpen) throws IOException {
        Path registry = Files.createDirectory(directory.resolve(name + "-registry"));
        Path snapshots = Files.createDirectory(directory.resolve(name + "-saves"));
        Path initial = write(returnWorld(width, savedOpen), name + "-original");
        Path candidate = write(returnWorld(width, true), name + "-candidate");
        String active = WorldPublication.install(registry, snapshots, initial, "none");
        Instant now = Instant.now();
        var origin = new Cell(0, 0);
        var entrance = new PlayerLocation(new AreaId("zone:lobby"), origin);
        try (var opened = WorldPublication.open(registry)) {
            var persistence = new Persistence(new JsonAttributeStore(Optional.of(snapshots), Optional.of(opened.definitions())));
            var maps = new WorldMaps(new ObjectManagement(persistence));
            if (savedOpen) {
                var zone = maps.openZone("map:lobby");
                zone.setGateOpen("entry", true);
                persistence.save(zone);
            }
            var instance = maps.createInstance("map:cellar");
            var run = new InstanceRun(instance.instanceId(), "map:cellar", Optional.empty(), now.plusSeconds(600), limits())
                    .enter(new InstanceRun.Binding("player:tester", entrance, now, now.plusSeconds(500)));
            persistence.save(instance);
            var book = new RunBook().update(run);
            new JsonAttributeStore(snapshots).saveAll(java.util.Map.of(RunBook.ADDRESS, book.attributes()));
            persistence.save(Player.builder().name("Tester").inventory(new Inventory(List.of()))
                    .location(new PlayerLocation(run.area(), origin)).build());
        }
        return new ReturnProbe(registry, snapshots, candidate, active, now);
    }

    /**
     * Resume through the production private-run admission rather than duplicating its fallback in this test.
     * @param probe exact saved return fixture
     * @param now simulated wall time before or after its run's deadline
     * @return confirmed current location
     * @throws IOException if this regular restore cannot load the selected edition or private bind
     */
    private static PlayerLocation restorePrivate(ReturnProbe probe, Instant now) throws IOException {
        try (var opened = WorldPublication.open(probe.registry())) {
            var persistence = new Persistence(new JsonAttributeStore(Optional.of(probe.snapshots()), Optional.of(opened.definitions())));
            var objects = new ObjectManagement(persistence);
            var maps = new WorldMaps(objects);
            var visits = new PlayerVisits(objects, maps);
            var runs = new RunService(visits, maps, new CombatService(visits), persistence, null, null);
            return runs.restore(persistence.load("player/tester"), now).orElseThrow().location();
        }
    }

    /**
     * Construct a short public corridor and private map with the same stable IDs in every candidate.
     * @param width public corridor width
     * @param gate whether the public entrance cell has a gate
     * @return fully checked candidate catalog
     * @throws IOException if the world cannot be loaded with normal constructors
     */
    private static WorldCatalog returnWorld(int width, boolean gate) throws IOException {
        var origin = new Cell(0, 0);
        var publicGates = gate ? java.util.Map.of("entry", origin) : java.util.Map.<String, Cell>of();
        var lobby = new Map("lobby", width, 1, origin, publicGates);
        var cellar = new Map("cellar", 2, 1, origin, java.util.Map.of("private-entry", origin));
        var run = new RunDefinition("cellar", new AreaId("zone:lobby"), origin, "start", limits(), List.of(), List.of());
        return new WorldCatalog(new UUID(0, 498), List.of(returnDefinition("map:lobby", 499, lobby),
                returnDefinition("map:cellar", 500, cellar),
                returnDefinition("run-catalog:world", 501, new RunCatalog(List.of(run)))), List.of());
    }

    /**
     * Wrap one synthetic return fixture definition with its constant author identity.
     * @param address canonical typed authoring address
     * @param identity last bits of the fixture UUID
     * @param model ordinary snapshot object
     * @return authored definition
     */
    private static WorldDefinition returnDefinition(String address, long identity, GameObject model) {
        return new WorldDefinition(new WorldAddress(address), new UUID(0, identity), "Original return test", "MIT", List.of(), model.attributes());
    }

    /**
     * Exact persisted location, candidate and authority used in a restart case.
     * @param registry existing publication directory
     * @param snapshots existing private saves
     * @param candidate changing edition to inspect
     * @param active original activation result
     * @param initialTime clock when the run was saved
     */
    private record ReturnProbe(Path registry, Path snapshots, Path candidate, String active, Instant initialTime) { }

    /**
     * Add the chosen authored merchant edition to the base world under a stable identity.
     * @param base checked world with an authored merchant placement and item
     * @param market selected initial stock, placement and tariffs
     * @return checked complete candidate
     * @throws IOException if the market rules cannot be restored in the candidate
     */
    private static WorldCatalog market(WorldCatalog base, Market market) throws IOException {
        var definitions = new ArrayList<>(base.definitions());
        definitions.add(new WorldDefinition(new WorldAddress("market:market-square"), new UUID(0, 497),
                "Original market test", "MIT", List.of(), market.attributes()));
        return new WorldCatalog(base.identity(), definitions, base.media());
    }

    /** @return ample limits that keep the test run live throughout all offline checks */
    private static RunDefinition.Limits limits() {
        return new RunDefinition.Limits(2, 7_000, 900, 1_000);
    }

    /**
     * Publish one test candidate outside the source and saved data directories.
     * @param catalog checked composed world
     * @param name isolated output name
     * @return path of the new world folder
     * @throws IOException if the world cannot be published
     */
    private Path write(WorldCatalog catalog, String name) throws IOException {
        Path target = directory.resolve(name);
        WorldFolder.publish(catalog, target, List.of(WORLD.toRealPath()));
        return target;
    }

    /**
     * Read the active selection token from a successful operator response.
     * @param status complete status message
     * @return exact activation token
     */
    private static String token(String status) {
        return status.substring("activation=".length(), status.indexOf(' '));
    }

    /**
     * Read the immutable archived release identity from a successful status.
     * @param status complete status message
     * @return original release identity
     */
    private static UUID release(String status) {
        return UUID.fromString(status.substring(status.indexOf("release=") + "release=".length()));
    }
}
