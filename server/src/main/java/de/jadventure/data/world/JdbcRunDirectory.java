package de.jadventure.data.world;

import de.jadventure.application.cluster.ClusterAccess.Assignment;
import de.jadventure.application.cluster.ClusterRuns;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.dungeon.InstanceRun;
import de.jadventure.business.world.dungeon.RunBook;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.model.world.AttributeMap;
import de.jadventure.model.world.AttributeObject;
import de.jadventure.model.world.Attributes;
import de.jadventure.model.world.GeneratedAttributeRegistry;

import java.io.IOException;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Store cluster placement, capacity and admission controls beside the normal run snapshots.
 *
 * <p>Every decision serializes on the existing metadata lock. The node published for a new run
 * must still hold its original runtime session. Initialization claims the exact reserved assignment,
 * warms the normal instance outside the transaction and rechecks the same scope before publication.
 * A group hold is counted once until all remaining seats are consumed or the hold expires.</p>
 */
final class JdbcRunDirectory implements ClusterRuns {
    /** Reserved control root for one authenticated runtime's available capacity. */
    private static final String NODES = "run-node/";
    /** Reserved control root for one initial placement and its readiness window. */
    private static final String SLOTS = "run-slot/";
    /** Reserved control root for one group hold, including consumed places. */
    private static final String HOLDS = "run-hold/";
    /** Maximum time an original placement may first confirm an initialized run. */
    private static final int START_SECONDS = 15;
    /** Independent exclusive horizon for the original reserved entrance places. */
    private static final int HOLD_SECONDS = 30;
    /** Restores the existing RunBook and its embedded runs without loading a live instance. */
    private static final Attributes.Resolver RUN_STATES = new Attributes.Resolver() {
        @Override
        public <T extends AttributeObject> T restore(AttributeMap map, Class<T> type) {
            var binding = GeneratedAttributeRegistry.INSTANCE.require(map.require("class", String.class), type);
            return type.cast(binding.restore().apply(new Attributes(map, this)));
        }
    };
    /** Authority for fixed and dynamic assignments. */
    private final JdbcClusterDirectory directory;
    /** Store for the same PostgreSQL session, metadata lock and ordinary snapshots. */
    private final JdbcAttributeStore database;
    /** Stable local node name shared with the authenticated control listener. */
    private final String node;
    /** This process's exact activation identity. */
    private final UUID process;
    /** Whether this process can warm private runs after its registration commits. */
    private volatile boolean configured;

    /**
     * Attach one adapter to its existing runtime directory.
     * @param directory exact runtime assignment owner
     * @param database existing PostgreSQL store
     * @param node stable local server identity
     * @param process current runtime incarnation
     */
    JdbcRunDirectory(JdbcClusterDirectory directory, JdbcAttributeStore database, String node, UUID process) {
        this.directory = directory;
        this.database = database;
        this.node = node;
        this.process = process;
    }

    /**
     * Protect the placement namespaces from ordinary gameplay writes.
     * @param address staged snapshot address
     * @return whether the root belongs exclusively to this adapter
     */
    static boolean controlRoot(String address) {
        return address.startsWith(NODES) || address.startsWith(SLOTS) || address.startsWith(HOLDS);
    }

    /** {@inheritDoc} */
    @Override
    public void configure(int capacity, int starts, int groups) throws IOException {
        if (capacity < 1 || starts < 1 || starts > capacity || groups < 1 || !directory.controlStatus(Optional.empty()).ready()) {
            throw new IOException("Private runs require ready cluster capacity and positive limits");
        }
        database.writeTransaction(connection -> {
            database.metadata(connection, true);
            var own = JdbcClusterDirectory.SessionStamp.current(connection);
            var prior = database.readClusterValue(connection, NODES + node);
            if (prior.isPresent() && !prior.orElseThrow().require("process", String.class).equals(process.toString())
                    && NodeCapacity.read(prior.orElseThrow()).alive(connection, database)) {
                throw new IOException("Private capacity already belongs to another node process");
            }
            database.writeClusterValue(connection, NODES + node, new AttributeMap(Map.of(
                    "node", node, "process", process.toString(), "capacity", capacity, "starts", starts,
                    "groups", groups, "backendPid", own.pid(), "backendStarted", own.started().toString(), "ready", true)));
            return null;
        });
        configured = true;
    }

    /**
     * Withdraw only this process's capacity before stopping its ordinary area assignments.
     * @param connection transaction holding the metadata write lock
     * @throws IOException if the current readiness record cannot be saved
     * @throws SQLException if access to the shared state fails
     */
    void withdraw(Connection connection) throws IOException, SQLException {
        configured = false;
        var prior = database.readClusterValue(connection, NODES + node);
        if (prior.filter(row -> row.require("process", String.class).equals(process.toString())).isPresent()) {
            var fields = new LinkedHashMap<>(prior.orElseThrow().values());
            fields.put("ready", false);
            database.writeClusterValue(connection, NODES + node, new AttributeMap(fields));
        }
    }

    /** {@inheritDoc} */
    @Override
    public Placement reserve(Proposal proposal) throws IOException {
        if (!configured || !proposal.eligible().contains(proposal.owner())) {
            throw unavailable();
        }
        return database.writeTransaction(connection -> {
            database.metadata(connection, true);
            directory.requireSource(connection, proposal.source().areaId());
            JdbcClusterMaintenance.requireBooking(database, connection);
            Instant now = database.decisionTime(connection);
            var book = runs(connection);
            var slots = slots(connection, book, now);
            var holds = holds(connection, now);
            var existing = proposal.preferred().or(() -> slots.stream().filter(slot -> slot.matches(proposal))
                    .map(Slot::area).findFirst());
            var scope = existing.isPresent() ? directory.read(connection, existing.orElseThrow()) : Optional.<Assignment>empty();
            Assignment target = scope.orElse(null);
            if (target == null) {
                var fresh = proposal.fresh().orElseThrow(JdbcRunDirectory::unavailable);
                var choice = choose(connection, slots, holds).orElseThrow(JdbcRunDirectory::unavailable);
                target = new Assignment(fresh.area(), choice.node(), 1, Optional.empty(), false);
                if (directory.read(connection, fresh.area()).isPresent()) {
                    throw unavailable();
                }
                Instant startUntil = now.plusSeconds(START_SECONDS);
                book = book.update(fresh.state().awaitFirstEntry(startUntil));
                database.saveRunSnapshots(connection, Map.of(areaAddress(fresh.area()), fresh.instance(), RunBook.ADDRESS, book.attributes()));
                directory.writeRunAssignment(connection, target, Optional.empty());
                saveSlot(connection, new Slot(fresh.area(), proposal.map(), proposal.cohort(), choice.process(), startUntil, false));
            }
            var chosen = target;
            JdbcClusterTransfer.requireWritable(database, connection, chosen.area());
            var run = book.run(chosen.area()).filter(value -> value.openAt(now)).orElseThrow(JdbcRunDirectory::unavailable);
            if (!run.acceptsNewParticipants() && !run.bindings().containsKey(proposal.owner())) {
                throw unavailable();
            }
            var live = directory.readyAssignment(connection, chosen.area()).isPresent();
            var slot = slots.stream().filter(value -> value.area().equals(chosen.area())).findFirst();
            var capacity = capacity(connection, chosen.node());
            if (capacity.isEmpty() || !capacity.orElseThrow().alive(connection, database) || (!live && slot.filter(value -> value.opened() || now.isBefore(value.startUntil())
                    && value.target().equals(capacity.orElseThrow().process())).isEmpty() && scope.isPresent())) {
                throw unavailable();
            }
            var group = holds.stream().filter(value -> value.area().equals(chosen.area()) && value.cohort().equals(proposal.cohort()))
                    .findFirst();
            Hold hold;
            if (group.isPresent()) {
                hold = group.orElseThrow();
                if (!hold.remaining().contains(proposal.owner())) {
                    throw unavailable();
                }
            } else {
                if (groupsAt(connection, holds, chosen.node()) >= capacity.orElseThrow().groups()) {
                    throw unavailable();
                }
                var seats = reserveSeats(run, proposal, holds, now);
                hold = new Hold(UUID.randomUUID(), run.area(), proposal.cohort(), now.plusSeconds(HOLD_SECONDS), seats, Map.of());
                saveHold(connection, hold);
            }
            return new Placement(chosen.area(), chosen.node(), chosen.revision(), hold.id(), live, hold.until());
        });
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(Initializer warm) throws IOException {
        if (!configured) {
            return;
        }
        var assigned = database.writeTransaction(connection -> {
            Instant now = database.decisionTime(connection);
            return slots(connection, runs(connection), now).stream().sorted(Comparator.comparing(Slot::startUntil)
                    .thenComparing(slot -> slot.area().value())).toList();
        });
        IOException failed = null;
        for (var candidate : assigned) {
            try {
                claimInitialization(candidate.area(), warm);
            } catch (IOException | IllegalArgumentException initialization) {
                if (failed == null) {
                    failed = new IOException("A private run could not be initialized", initialization);
                } else {
                    failed.addSuppressed(initialization);
                }
            }
        }
        if (failed != null) {
            throw failed;
        }
    }

    /**
     * Claim and warm one exact pending assignment independently of the other local starts.
     * @param area original saved instance
     * @param warm standard instance loader
     * @throws IOException if the run or its assignment cannot be initialized
     */
    private void claimInitialization(AreaId area, Initializer warm) throws IOException {
        var beginning = database.writeTransaction(connection -> {
            database.metadata(connection, true);
            var current = directory.read(connection, area);
            if (current.isEmpty()) {
                return Optional.<Assignment>empty();
            }
            var prior = current.orElseThrow();
            var slot = database.readClusterValue(connection, slotAddress(prior.area())).map(Slot::read).orElseThrow();
            if (!configured || !prior.node().equals(node) || prior.ready() || !mayInitialize(connection, slot)
                    || prior.activation().filter(value -> !value.equals(process)).isPresent()) {
                return Optional.<Assignment>empty();
            }
            var assigned = new Assignment(prior.area(), node, prior.revision(), Optional.of(process), false);
            directory.writeRunAssignment(connection, assigned, Optional.of(JdbcClusterDirectory.SessionStamp.current(connection)));
            return Optional.of(assigned);
        });
        if (beginning.isPresent()) {
            finishInitialization(beginning.orElseThrow(), warm);
        }
    }

    /**
     * Finish only the reserved revision whose normal attributes were actually loaded by this process.
     * @param starting original claimed assignment
     * @param warm standard instance loader
     * @throws IOException if the instance or assignment cannot be confirmed
     */
    private void finishInitialization(Assignment starting, Initializer warm) throws IOException {
        warm.warm(starting.area());
        var confirmed = database.writeTransaction(connection -> {
            database.metadata(connection, true);
            var slot = database.readClusterValue(connection, slotAddress(starting.area())).map(Slot::read).orElseThrow();
            if (!configured || directory.read(connection, starting.area()).filter(starting::equals).isEmpty()
                    || !mayInitialize(connection, slot)) {
                return Optional.<Assignment>empty();
            }
            if (!slot.opened()) {
                var book = runs(connection);
                var run = book.run(starting.area()).orElseThrow(JdbcRunDirectory::unavailable);
                Instant holdUntil = holds(connection, database.decisionTime(connection)).stream()
                        .filter(hold -> hold.area().equals(run.area())).map(Hold::until).max(Instant::compareTo)
                        .orElseThrow(JdbcRunDirectory::unavailable);
                var started = book.update(run.awaitFirstEntry(holdUntil));
                database.saveRunSnapshots(connection, Map.of(RunBook.ADDRESS, started.attributes()));
            }
            var ready = new Assignment(starting.area(), node, starting.revision(), starting.activation(), true);
            directory.writeRunAssignment(connection, ready, Optional.of(JdbcClusterDirectory.SessionStamp.current(connection)));
            saveSlot(connection, new Slot(slot.area(), slot.map(), slot.cohort(), process, slot.startUntil(), true));
            return Optional.of(ready);
        });
        confirmed.ifPresent(directory::adoptRun);
    }

    /**
     * Check both the bounded original start and the still-open game run on the database clock.
     * @param connection current metadata transaction
     * @param slot original placement
     * @return whether this process may initialize
     * @throws IOException if the original run cannot be read
     * @throws SQLException if the shared clock cannot be read
     */
    private boolean mayInitialize(Connection connection, Slot slot) throws IOException, SQLException {
        Instant now = database.decisionTime(connection);
        return (slot.opened() || slot.target().equals(process) && now.isBefore(slot.startUntil()))
                && runs(connection).run(slot.area()).filter(run -> run.openAt(now)).isPresent();
    }

    /** {@inheritDoc} */
    @Override
    public void enter(Placement placement, UUID order, String owner, PlayerLocation source,
                      Map<String, AttributeMap> snapshots) throws IOException {
        database.writeTransaction(connection -> {
            database.metadata(connection, true);
            directory.requireSource(connection, source.areaId());
            JdbcClusterMaintenance.requireBooking(database, connection);
            var target = directory.readyAssignment(connection, placement.area()).orElseThrow(JdbcRunDirectory::unavailable);
            var hold = database.readClusterValue(connection, HOLDS + placement.hold()).map(Hold::read)
                    .orElseThrow(JdbcRunDirectory::unavailable);
            Instant now = database.decisionTime(connection);
            if (!placement.ready() || target.revision() != placement.revision() || !target.node().equals(placement.node())
                    || !hold.area().equals(target.area()) || !now.isBefore(hold.until()) || !hold.remaining().contains(owner)) {
                throw unavailable();
            }
            var current = runs(connection).run(target.area()).filter(run -> run.openAt(now)).orElseThrow(JdbcRunDirectory::unavailable);
            if (!current.acceptsNewParticipants() && !current.bindings().containsKey(owner)) {
                throw unavailable();
            }
            if (current.bindings().values().stream().filter(binding -> !binding.character().equals(owner)
                    && now.isBefore(binding.heldUntil())).count() >= current.capacity()) {
                throw unavailable();
            }
            requireHandoff(connection, owner, source, target.area(), snapshots, true);
            database.saveRunSnapshots(connection, snapshots);
            var consumed = new LinkedHashMap<>(hold.used());
            consumed.put(owner, order);
            saveHold(connection, new Hold(hold.id(), hold.area(), hold.cohort(), hold.until(), hold.seats(), consumed));
            return null;
        });
    }

    /** {@inheritDoc} */
    @Override
    public String leave(String owner, PlayerLocation source, PlayerLocation destination,
                        Map<String, AttributeMap> snapshots) throws IOException {
        return database.writeTransaction(connection -> {
            database.metadata(connection, true);
            directory.requireSource(connection, source.areaId());
            var binding = runs(connection).run(source.areaId()).map(run -> run.bindings().get(owner))
                    .orElseThrow(JdbcRunDirectory::unavailable);
            if (!binding.returnTo().equals(destination)) {
                throw unavailable();
            }
            var target = directory.readyAssignment(connection, destination.areaId()).orElseThrow(JdbcRunDirectory::unavailable);
            requireHandoff(connection, owner, source, target.area(), snapshots, false);
            database.saveRunSnapshots(connection, snapshots);
            return target.node();
        });
    }

    /** {@inheritDoc} */
    @Override
    public void recover(String owner, PlayerLocation source, PlayerLocation destination,
                        Map<String, AttributeMap> snapshots) throws IOException {
        database.writeTransaction(connection -> {
            database.metadata(connection, true);
            directory.requireSource(connection, destination.areaId());
            Instant now = database.decisionTime(connection);
            var binding = runs(connection).run(source.areaId()).filter(run -> !run.openAt(now))
                    .map(run -> run.bindings().get(owner)).orElseThrow(JdbcRunDirectory::unavailable);
            if (!binding.returnTo().equals(destination)) {
                throw unavailable();
            }
            requireHandoff(connection, owner, source, destination.areaId(), snapshots, false);
            database.saveRunSnapshots(connection, snapshots);
            return null;
        });
    }

    /**
     * Limit an infrastructure handoff to one character, their exact travel journal and the ordinary run book.
     * @param connection transaction holding existing writer authorization
     * @param owner canonical player ID
     * @param source original area binding
     * @param destination confirmed target area
     * @param snapshots complete staged roots
     * @param requiresRunBook whether a new binding must also commit
     * @throws IOException if the original player or compatible snapshot is missing
     * @throws SQLException if the existing authority cannot be read
     */
    private void requireHandoff(Connection connection, String owner, PlayerLocation source, AreaId destination,
                                Map<String, AttributeMap> snapshots, boolean requiresRunBook) throws IOException, SQLException {
        String player = owner.replace(':', '/');
        String journal = "travel/" + owner.substring("player:".length());
        if (!snapshots.keySet().equals(Set.of(player, journal, RunBook.ADDRESS))
                && (requiresRunBook || !snapshots.keySet().equals(Set.of(player, journal)))) {
            throw unavailable();
        }
        var saved = database.readClusterValue(connection, player).orElseThrow(JdbcRunDirectory::unavailable);
        if (!location(saved).areaId().equals(source.areaId()) || !location(snapshots.get(player)).areaId().equals(destination)) {
            throw unavailable();
        }
    }

    /** @return original saved position from the ordinary player snapshot */
    private static PlayerLocation location(AttributeMap player) {
        return PlayerLocation.read(player.require("location", AttributeMap.class));
    }

    /**
     * Reserve only places actually available under the run's ordinary seat and boss rules.
     * @param run current private run
     * @param proposal detached source authority and original eligible roster
     * @param holds other currently live reservation groups
     * @param now PostgreSQL time
     * @return deterministic eligible roster starting with the requesting character
     */
    private static Set<String> reserveSeats(InstanceRun run, Proposal proposal, List<Hold> holds, Instant now) {
        var occupied = new LinkedHashSet<String>();
        run.bindings().values().stream().filter(binding -> now.isBefore(binding.heldUntil()))
                .map(InstanceRun.Binding::character).forEach(occupied::add);
        holds.stream().filter(hold -> hold.area().equals(run.area())).flatMap(hold -> hold.remaining().stream()).forEach(occupied::add);
        var roster = new ArrayList<String>();
        roster.add(proposal.owner());
        proposal.eligible().stream().filter(owner -> !owner.equals(proposal.owner())).sorted().forEach(roster::add);
        var seats = new LinkedHashSet<String>();
        for (String owner : roster) {
            boolean bound = run.bindings().containsKey(owner);
            boolean originalCohort = run.groupId().isEmpty() ? proposal.cohort().equals(proposal.owner())
                    && owner.equals(proposal.owner()) : run.groupId().equals(proposal.cohort());
            if ((bound || originalCohort && run.acceptsNewParticipants())
                    && (occupied.contains(owner) || occupied.size() < run.capacity())) {
                occupied.add(owner);
                seats.add(owner);
            }
        }
        if (!seats.contains(proposal.owner())) {
            throw unavailable();
        }
        return Set.copyOf(seats);
    }

    /**
     * Select highest available capacity and then stable node name under the same reservation lock.
     * @param connection current metadata transaction
     * @param slots currently open placed runs
     * @param holds groups that still have unconsumed places
     * @return eligible deterministic destination
     * @throws IOException if PostgreSQL capacity or assignments cannot be read
     * @throws SQLException if PostgreSQL backend state cannot be checked
     */
    private Optional<NodeCapacity> choose(Connection connection, List<Slot> slots, List<Hold> holds)
            throws IOException, SQLException {
        var nodes = new ArrayList<Choice>();
        for (var row : database.clusterValues(connection, NODES)) {
            var capacity = NodeCapacity.read(row);
            if (!capacity.alive(connection, database) || groupsAt(connection, holds, capacity.node()) >= capacity.groups()) {
                continue;
            }
            int available = capacity.capacity();
            int pending = 0;
            for (var slot : slots) {
                var assignment = directory.read(connection, slot.area());
                if (assignment.filter(value -> value.node().equals(capacity.node())).isPresent()) {
                    available--;
                    if (!assignment.orElseThrow().ready()) {
                        pending++;
                    }
                }
            }
            if (available > 0 && pending < capacity.starts()) {
                nodes.add(new Choice(capacity, available));
            }
        }
        return nodes.stream().sorted(Comparator.comparingInt(Choice::available).reversed()
                .thenComparing(choice -> choice.capacity().node())).map(Choice::capacity).findFirst();
    }

    /** Count one still-open reservation per group, on its exact currently assigned node. */
    private int groupsAt(Connection connection, List<Hold> holds, String target) throws IOException, SQLException {
        int count = 0;
        for (var hold : holds) {
            if (directory.read(connection, hold.area()).filter(assignment -> assignment.node().equals(target)).isPresent()) {
                count++;
            }
        }
        return count;
    }

    /** Read this stable node's most recently configured session and limits. */
    private Optional<NodeCapacity> capacity(Connection connection, String target) throws IOException, SQLException {
        return database.readClusterValue(connection, NODES + target).map(NodeCapacity::read);
    }

    /**
     * Capture the exact opened placement for a detached private area when one exists.
     * @param database explicitly selected profile
     * @param connection current metadata transaction
     * @param area private area being moved
     * @return saved opened placement, if managed by dynamic placement
     * @throws IOException if a pending start or unused reservation still requires this profile
     * @throws SQLException if placement or reservation state cannot be checked
     */
    static Optional<AttributeMap> transferablePlacement(JdbcAttributeStore database, Connection connection, AreaId area)
            throws IOException, SQLException {
        var placement = database.readClusterValue(connection, slotAddress(area)).map(Slot::read);
        Instant now = database.decisionTime(connection);
        if (placement.filter(slot -> !slot.opened() && now.isBefore(slot.startUntil())).isPresent()
                || heldPlaces(database, connection, now).stream().anyMatch(hold -> hold.area().equals(area))) {
            throw new IOException("Resolve the original private start and group reservations before moving this area");
        }
        return placement.filter(Slot::opened).map(Slot::attributes);
    }

    /**
     * Restore only the detached private placement metadata authorized by the area handoff.
     * @param database exact receiving profile
     * @param connection current metadata transaction
     * @param area original area whose attributes were validated
     * @param placement original opened slot, if this area used dynamic placement
     * @throws IOException if another slot exists or the envelope names another or uninitialized area
     * @throws SQLException if the exact metadata cannot be saved
     */
    static void installTransferredPlacement(JdbcAttributeStore database, Connection connection, AreaId area,
                                            Optional<AttributeMap> placement) throws IOException, SQLException {
        transferablePlacement(database, connection, area);
        String address = slotAddress(area);
        var existing = database.readClusterValue(connection, address);
        if (existing.isPresent() && !existing.equals(placement)) {
            throw new IOException("The destination already has another private placement");
        }
        if (existing.isEmpty() && placement.isPresent()) {
            var original = Slot.read(placement.orElseThrow());
            if (!original.opened() || !original.area().equals(area)) {
                throw new IOException("Area transfer includes an unrelated or uninitialized private placement");
            }
            database.writeClusterValue(connection, address, original.attributes());
        }
    }

    /** Read actual game-run state without recreating domain deadlines in the adapter. */
    private RunBook runs(Connection connection) throws IOException, SQLException {
        return database.readClusterValue(connection, RunBook.ADDRESS).map(map -> RUN_STATES.restore(map, RunBook.class)).orElseGet(RunBook::new);
    }

    /** Read still-current pending slots and opened, unexpired instances. */
    private List<Slot> slots(Connection connection, RunBook book, Instant now) throws IOException, SQLException {
        var transferred = JdbcClusterTransfer.sealedAreas(database, connection);
        return database.clusterValues(connection, SLOTS).stream().map(Slot::read)
                .filter(slot -> !transferred.contains(slot.area()))
                .filter(slot -> slot.opened() || now.isBefore(slot.startUntil()))
                .filter(slot -> book.run(slot.area()).filter(run -> run.openAt(now)).isPresent()).toList();
    }

    /** Read groups with unused places. Older holds retain their consumption audit. */
    private List<Hold> holds(Connection connection, Instant now) throws IOException, SQLException {
        return heldPlaces(database, connection, now);
    }

    /** Read the original unused group seats at the caller's PostgreSQL decision time. */
    private static List<Hold> heldPlaces(JdbcAttributeStore database, Connection connection, Instant now) throws IOException, SQLException {
        return database.clusterValues(connection, HOLDS).stream().map(Hold::read)
                .filter(hold -> now.isBefore(hold.until()) && !hold.remaining().isEmpty()).toList();
    }

    /** Write one exact placement's control metadata. */
    private void saveSlot(Connection connection, Slot slot) throws IOException, SQLException {
        database.writeClusterValue(connection, slotAddress(slot.area()), slot.attributes());
    }

    /** Write a bounded roster and independent consumed-order audit for the exact group reservation. */
    private void saveHold(Connection connection, Hold hold) throws IOException, SQLException {
        database.writeClusterValue(connection, HOLDS + hold.id(), hold.attributes());
    }

    /** @return private slot namespace for the exact instance UUID */
    private static String slotAddress(AreaId area) {
        return SLOTS + area.value().substring("instance:".length());
    }

    /** @return actual instance snapshot address, distinct from its placement */
    private static String areaAddress(AreaId area) {
        return area.value().replace(':', '/');
    }

    /** @return stable safe failure for an unavailable cluster run operation */
    private static IllegalArgumentException unavailable() {
        return new IllegalArgumentException("RUN_UNAVAILABLE");
    }

    /** One authenticated runtime session's independent capacity limits. */
    private record NodeCapacity(String node, UUID process, int capacity, int starts, int groups, boolean ready,
                                JdbcClusterDirectory.SessionStamp session) {
        /** Restore the latest committed ready advertisement. */
        private static NodeCapacity read(AttributeMap map) {
            return new NodeCapacity(map.require("node", String.class), UUID.fromString(map.require("process", String.class)),
                    map.require("capacity", BigInteger.class).intValueExact(), map.require("starts", BigInteger.class).intValueExact(),
                    map.require("groups", BigInteger.class).intValueExact(), map.require("ready", Boolean.class),
                    JdbcClusterDirectory.SessionStamp.read(map).orElseThrow());
        }

        /** Check the original registered JDBC owner. */
        private boolean alive(Connection connection, JdbcAttributeStore database) throws SQLException {
            return ready && session.alive(connection, database);
        }

    }

    /** One deterministic candidate and its available instance count. */
    private record Choice(NodeCapacity capacity, int available) { }

    /** Original target incarnation, absolute start timeout and whether the instance was published before. */
    private record Slot(AreaId area, String map, String cohort, UUID target, Instant startUntil, boolean opened) {
        /** Restore grouping and activation scope without reopening the instance. */
        private static Slot read(AttributeMap map) {
            return new Slot(new AreaId(map.require("area", String.class)), map.require("map", String.class),
                    map.require("cohort", String.class), UUID.fromString(map.require("target", String.class)),
                    Instant.parse(map.require("startUntil", String.class)), map.require("opened", Boolean.class));
        }

        /** @return whether this slot belongs to the original group and authored map */
        private boolean matches(Proposal proposal) {
            return map.equals(proposal.map()) && cohort.equals(proposal.cohort());
        }

        /** @return detached placement attributes */
        private AttributeMap attributes() {
            return new AttributeMap(Map.of("area", area.value(), "map", map, "cohort", cohort,
                    "target", target.toString(), "startUntil", startUntil.toString(), "opened", opened));
        }
    }

    /** Group reservation and exact consumed orders. Unconsumed places expire exclusively at the deadline. */
    private record Hold(UUID id, AreaId area, String cohort, Instant until, Set<String> seats, Map<String, UUID> used) {
        /** Restore the bounded original roster and already consumed orders. */
        private static Hold read(AttributeMap map) {
            var used = new LinkedHashMap<String, UUID>();
            map.require("used", AttributeMap.class).values().forEach((owner, value) -> used.put(owner, UUID.fromString((String) value)));
            return new Hold(UUID.fromString(map.require("id", String.class)), new AreaId(map.require("area", String.class)),
                    map.require("cohort", String.class), Instant.parse(map.require("until", String.class)),
                    Set.copyOf(map.requireList("seats", String.class)), Map.copyOf(used));
        }

        /** @return places which can still be consumed before the exclusive deadline */
        private Set<String> remaining() {
            var remaining = new LinkedHashSet<>(seats);
            remaining.removeAll(used.keySet());
            return Set.copyOf(remaining);
        }

        /** @return original roster, horizon and confirmed orders */
        private AttributeMap attributes() {
            var consumed = new LinkedHashMap<String, Object>();
            used.forEach((owner, order) -> consumed.put(owner, order.toString()));
            return new AttributeMap(Map.of("id", id.toString(), "area", area.value(), "cohort", cohort,
                    "until", until.toString(), "seats", seats.stream().sorted().toList(), "used", new AttributeMap(consumed)));
        }
    }
}
