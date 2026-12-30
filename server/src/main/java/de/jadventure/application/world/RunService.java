package de.jadventure.application.world;

import de.jadventure.application.world.PlayerVisits.TravelPath;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.GameObject.Status;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.application.cluster.ClusterRuns;
import de.jadventure.business.world.dungeon.InstanceRun;
import de.jadventure.business.world.dungeon.InstanceRun.Attempt;
import de.jadventure.business.world.dungeon.InstanceRun.Binding;
import de.jadventure.business.world.dungeon.RunBook;
import de.jadventure.business.world.dungeon.RunDefinition;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.business.world.travel.TravelJournal.Journey;
import de.jadventure.business.world.travel.TravelJournal.Order;
import de.jadventure.business.world.travel.TravelJournal.Receipt;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Manage private run binding, admission, stage state and durable termination.
 *
 * <p>Enter with a current source visit and a stable order ID. An eligible return can resume the same private run, while
 * a new run obtains its own area identity. The original receipt supports recovery of completed entry and return
 * operations.</p>
 *
 * <p>End a run by confirming its durable terminal marker. {@link ObjectManagement} owns the directory fence and the
 * lifecycle observed by references to the original load. {@link RunLedger} stages progression that is confirmed with
 * victory booking.</p>
 */
@Singleton
public final class RunService {
    /** Same active session recovery window as the local account transport. */
    private static final Duration HOLD = Duration.ofSeconds(30);
    /** Refresh a connected place with this much of the durable lease remaining. */
    private static final Duration RENEW = Duration.ofSeconds(10);
    /** Shared area and player lifecycle authority. */
    private final PlayerVisits visits;
    /** Newly allocated private areas and their initialized residents. */
    private final WorldMaps worlds;
    /** Source effects and exact visit replacement. */
    private final CombatService combat;
    /** Standard versioned world, private index and player snapshots. */
    private final Persistence persistence;
    /** Reuses the original public travel journal and ambiguous-commit path. */
    private final TravelService travel;
    /** Resolves the latest durable player basis before consuming a key. */
    private final PossessionService possessions;

    /**
     * Connect private runs to the same authorities as public travel and possession.
     * @param visits membership authority
     * @param worlds runtime area management
     * @param combat effective combat state and pending effects
     * @param persistence checked snapshot store
     * @param travel original transfer journal and recovery path
     * @param possessions authoritative inventory basis
     */
    public RunService(PlayerVisits visits, WorldMaps worlds, CombatService combat, Persistence persistence,
                      TravelService travel, PossessionService possessions) {
        this.visits = visits;
        this.worlds = worlds;
        this.combat = combat;
        this.persistence = persistence;
        this.travel = travel;
        this.possessions = possessions;
    }

    /**
     * Enter the character's existing run first, otherwise use their current group or create a solo run.
     * @param source exact authorized visit outside the private map
     * @param map authored bare private map key
     * @param orderId stable request identity
     * @param step current simulation time
     * @param now authoritative wall time
     * @param groups detached current connected group membership
     * @return original or newly confirmed private entry and current visit
     * @throws IOException if a load or commit fails
     * @throws IllegalStateException if source authority is stale
     * @throws IllegalArgumentException if the route, eligibility or capacity is no longer available
     */
    public Result enter(Visit source, String map, UUID orderId, long step, Instant now, Map<String, String> groups) throws IOException {
        if (!map.matches("[a-z0-9][a-z0-9_-]{0,62}")) {
            throw denied();
        }
        synchronized (source) {
            var location = visits.requireCurrent(source);
            var journal = travel.journal(source.playerId());
            var replay = journal.receipt(orderId);
            if (replay.isPresent()) {
                return replay(source, replay.orElseThrow(), Journey.PRIVATE_ENTRY, map);
            }
            var definition = definition("map:" + map);
            if (!location.areaId().equals(definition.source()) || !location.cell().equals(definition.entrance())) {
                throw denied();
            }
            String group = groups.get(source.playerId());
            var current = select(persistence.runBook(), definition, source.playerId(), group, now);
            Instance provisional = current.isEmpty() ? worlds.createInstance(definition.mapId()) : null;
            var run = current.orElseGet(() -> new InstanceRun(provisional.instanceId(), definition.mapId(),
                    Optional.ofNullable(group).map(UUID::fromString), now.plusSeconds(definition.limits().lifetime()), definition.limits()));
            var order = new Order(orderId, definition.source(), map, Journey.PRIVATE_ENTRY);
            Visit arrival = null;
            try {
                var path = new TravelPath(definition.entrance(), run.area(), definition.entry(), null, false, true);
                arrival = visits.transfer(source, path, combat, step, now, groups, (player, target, area) -> {
                    synchronized (persistence) {
                        var book = persistence.runBook();
                        var latest = select(book, definition, source.playerId(), group, now);
                        if (provisional == null && (latest.isEmpty() || !latest.orElseThrow().area().equals(run.area()))
                                || provisional != null && latest.isPresent()) {
                            throw denied();
                        }
                        InstanceRun chosen = latest.orElse(run);
                        RunLedger.validate(definition, area);
                        requirePlace(chosen, source.playerId(), now);
                        var returnTo = visits.requireCurrent(source);
                        var next = book.update(chosen.enter(new Binding(source.playerId(), returnTo, now, now.plus(HOLD))));
                        var receipt = new Receipt(order, target, now);
                        return provisional == null ? travel.book(player, source.playerId(), journal, receipt, next)
                                : travel.book(player, source.playerId(), journal, receipt, next, provisional);
                    }
                });
                if (arrival == null) {
                    throw denied();
                }
                return new Result(arrival, Optional.of(new Receipt(order, arrival.location(), now)));
            } finally {
                if (provisional != null && arrival == null) {
                    worlds.withdrawPrivateLoad(provisional);
                }
            }
        }
    }

    /**
     * Reserve a placement and, once ready, hand off this exact member to the booked private instance.
     * @param source original authenticated public visit
     * @param map authored bare map key
     * @param orderId stable entry order retained for retry
     * @param step current simulation time
     * @param groups current authoritative social roster
     * @return chosen pending or confirmed route for the account connection
     * @throws IOException if saved location, run or booking cannot be checked
     */
    public Handoff enterCluster(Visit source, String map, UUID orderId, long step, Map<String, String> groups) throws IOException {
        if (!map.matches("[a-z0-9][a-z0-9_-]{0,62}")) {
            throw denied();
        }
        return visits.duringVisit(source, (player, area, point) -> {
            var definition = definition("map:" + map);
            if (!point.areaId().equals(definition.source()) || !point.cell().equals(definition.entrance())) {
                throw denied();
            }
            var cluster = persistence.cluster().orElseThrow();
            var authority = cluster.privateRuns();
            Instant now = cluster.now();
            var journal = travel.journal(source.playerId());
            if (journal.receipt(orderId).isPresent()) {
                throw denied();
            }
            String owner = source.playerId();
            String group = groups.get(owner);
            var book = persistence.runBook();
            var preferred = select(book, definition, owner, group, now);
            var fresh = preferred.isEmpty() ? Optional.of(stageClusterRun(definition, group, now))
                    : Optional.<ClusterRuns.NewRun>empty();
            var roster = new HashSet<String>();
            roster.add(owner);
            if (group != null) {
                groups.forEach((character, membership) -> {
                    if (group.equals(membership)) {
                        roster.add(character);
                    }
                });
            }
            var placement = authority.reserve(new ClusterRuns.Proposal(definition.mapId(), group == null ? owner : group,
                    owner, roster, point, preferred.map(InstanceRun::area), fresh));
            if (!placement.ready()) {
                return new Handoff(orderId, placement.area(), placement.node(), false);
            }
            combat.beforeTravel(source, step, now, groups);
            visits.settleTravelSource(source, area, combat, now);
            if (!visits.requireCurrent(source).equals(point) || !player.combatVitals().alive()
                    || !area.isCellOpen(point.cell(), owner) || visits.tradeHold(source, now) != null) {
                throw denied();
            }
            var current = persistence.runBook();
            var chosen = current.run(placement.area()).orElseThrow(RunService::denied);
            String destinationMap = definition.mapId().replace(':', '/');
            de.jadventure.business.world.area.Map destination = persistence.load(destinationMap);
            var arrival = new PlayerLocation(placement.area(),
                    destination.entry(definition.entry()).orElseThrow(RunService::denied));
            requirePlace(chosen, owner, now);
            var bound = chosen.enter(new Binding(owner, point, now, now.plus(HOLD)));
            var receipt = new Receipt(new Order(orderId, point.areaId(), map, Journey.PRIVATE_ENTRY), arrival, now);
            player.publishOwnership(persistence.committedPlayer(player).ownership());
            var staged = persistence.locationBooking(player, arrival, List.of(journal.append(receipt), current.update(bound)));
            try {
                authority.enter(placement, orderId, owner, point, staged.snapshots());
            } catch (IOException uncertainty) {
                recoverClusterWrite(source, area, receipt, uncertainty);
            }
            player.publishOwnership(staged.ownership());
            visits.releaseClusterSource(source, area, combat);
            return new Handoff(orderId, placement.area(), placement.node(), true);
        });
    }

    /**
     * Create ordinary map and run attributes for the possible new placement without publishing a runtime load.
     * @param definition current authored private run
     * @param group current stable group, absent for a solo run
     * @param now PostgreSQL time
     * @return proposed normal snapshots
     * @throws IOException if the instance or its registered definitions cannot be initialized
     */
    private ClusterRuns.NewRun stageClusterRun(RunDefinition definition, String group, Instant now) throws IOException {
        var instance = worlds.stageInstance(definition.mapId());
        RunLedger.validate(definition, instance);
        var run = new InstanceRun(instance.instanceId(), definition.mapId(), Optional.ofNullable(group).map(UUID::fromString),
                now.plusSeconds(definition.limits().lifetime()), definition.limits());
        return new ClusterRuns.NewRun(run.area(), persistence.snapshot(instance), run);
    }

    /**
     * Return a bound character across cluster areas while keeping the original public entrance and receipt.
     * @param source exact private visit, including a visit whose run has expired
     * @param orderId stable return order
     * @param step current simulation time
     * @param groups current group membership used by due effects
     * @return original destination node and completed departure
     * @throws IOException if the source or public return cannot be confirmed
     */
    public Handoff leaveCluster(Visit source, UUID orderId, long step, Map<String, String> groups) throws IOException {
        return visits.duringDeparture(source, (player, area, point) -> {
            var cluster = persistence.cluster().orElseThrow();
            Instant now = cluster.now();
            if (area.status() == Status.VALIDATED) {
                combat.beforeTravel(source, step, now, groups);
                visits.settleTravelSource(source, area, combat, now);
            }
            var book = persistence.runBook();
            var run = book.run(point.areaId()).orElseThrow(RunService::denied);
            var binding = member(run, source.playerId());
            var journal = travel.journal(source.playerId());
            if (journal.receipt(orderId).isPresent()) {
                throw denied();
            }
            var next = release(run, binding, now, true);
            var order = new Order(orderId, point.areaId(), "return", Journey.PRIVATE_RETURN);
            var receipt = new Receipt(order, binding.returnTo(), now);
            player.publishOwnership(persistence.committedPlayer(player).ownership());
            var history = journal.append(receipt);
            var staged = persistence.locationBooking(player, binding.returnTo(), next == run
                    ? List.of(history) : List.of(history, book.update(next)));
            String destination;
            try {
                destination = commitEndings(ending(run, next), () -> cluster.privateRuns()
                        .leave(source.playerId(), point, binding.returnTo(), staged.snapshots()));
            } catch (IOException uncertainty) {
                recoverClusterWrite(source, area, receipt, uncertainty);
                destination = cluster.assignment(binding.returnTo().areaId()).orElseThrow(RunService::denied).node();
            }
            player.publishOwnership(staged.ownership());
            visits.releaseClusterSource(source, area, combat);
            return new Handoff(orderId, binding.returnTo().areaId(), destination, true);
        });
    }

    /**
     * Prove the exact durable handoff after an uncertain store acknowledgment, otherwise revoke local authority.
     * @param source original visit
     * @param area original area load
     * @param receipt expected stable travel result
     * @param failure initial store failure
     * @throws IOException if no matching durable confirmation can be obtained
     */
    private void recoverClusterWrite(Visit source, Area area, Receipt receipt, IOException failure) throws IOException {
        Optional<Receipt> saved;
        try {
            saved = travel.journal(source.playerId()).receipt(receipt.order().id());
        } catch (IOException unreadable) {
            failure.addSuppressed(unreadable);
            visits.releaseClusterSource(source, area, combat);
            throw new TravelService.UncertainCommit(failure);
        }
        if (saved.isEmpty()) {
            throw failure;
        }
        if (saved.filter(receipt::equals).isEmpty()) {
            visits.releaseClusterSource(source, area, combat);
            throw new TravelService.UncertainCommit(failure);
        }
    }

    /**
     * Account routing result for one exact authorized cluster entry or return order.
     * @param order original client order
     * @param area assigned destination
     * @param node stable node on which the client can join
     * @param departed whether the original visit has been durably withdrawn
     */
    public record Handoff(UUID order, AreaId area, String node, boolean departed) { }

    /**
     * Return a bound character to its own last confirmed entrance.
     * @param source exact admitted visit
     * @param orderId original or requested return UUID
     * @param step current simulation time
     * @param now authoritative wall clock
     * @param groups detached current group membership for due effects
     * @return original or newly confirmed private return and current visit
     * @throws IOException if the saved binding or transaction cannot be read or committed
     */
    public Result leave(Visit source, UUID orderId, long step, Instant now, Map<String, String> groups) throws IOException {
        synchronized (source) {
            var location = visits.requireCurrent(source);
            var journal = travel.journal(source.playerId());
            var replay = journal.receipt(orderId);
            if (replay.isPresent()) {
                return replay(source, replay.orElseThrow(), Journey.PRIVATE_RETURN, "return");
            }
            var run = persistence.runBook().run(location.areaId()).orElseThrow(RunService::denied);
            Binding binding = member(run, source.playerId());
            var order = new Order(orderId, run.area(), "return", Journey.PRIVATE_RETURN);
            var target = binding.returnTo();
            var path = new TravelPath(null, target.areaId(), null, target.cell(), true, true);
            Visit arrival = visits.transfer(source, path, combat, step, now, groups, (player, candidate, area) -> {
                synchronized (persistence) {
                    var book = persistence.runBook();
                    var latest = book.run(run.area()).orElseThrow(RunService::denied);
                    var departing = member(latest, source.playerId());
                    if (!departing.returnTo().equals(target)) {
                        throw denied();
                    }
                    var next = release(latest, departing, now, true);
                    var receipt = new Receipt(order, candidate, now);
                    return next == latest ? travel.book(player, source.playerId(), journal, receipt)
                            : commitEndings(ending(latest, next),
                                    () -> travel.book(player, source.playerId(), journal, receipt, book.update(next)));
                }
            });
            if (arrival == null) {
                throw denied();
            }
            return new Result(arrival, Optional.of(new Receipt(order, arrival.location(), now)));
        }
    }

    /**
     * Check the durable private deadline for an exact currently admitted visit.
     * @param visit current world authority
     * @param now authoritative wall time
     * @return whether the run no longer authorizes this visit
     * @throws IOException if the run directory cannot be read
     * @throws IllegalStateException if the visit is no longer active
     */
    public boolean isExpired(Visit visit, Instant now) throws IOException {
        var area = visits.requireCurrent(visit).areaId();
        return area.zoneMapId().isEmpty()
                && persistence.runBook().run(area).filter(run -> !run.openAt(now)).isPresent();
    }

    /**
     * Enforce exclusive run deadlines before accepting more game input for this admission.
     * @param visit current world authority
     * @param step current simulation time
     * @param now authoritative wall clock
     * @param groups detached group membership
     * @return authorized return result if the run has expired
     * @throws IOException if the old binding or the return cannot be confirmed
     */
    public Optional<Result> expired(Visit visit, long step, Instant now, Map<String, String> groups) throws IOException {
        return isExpired(visit, now) ? Optional.of(leave(visit, UUID.randomUUID(), step, now, groups)) : Optional.empty();
    }

    /**
     * Determine whether a disconnected character should enter through the saved public entrance instead.
     * @param player restored authenticated player
     * @param now PostgreSQL time
     * @return checked public entrance if the saved private run ended
     * @throws IOException if the saved binding cannot be read
     */
    public Optional<PlayerLocation> clusterRecovery(Player player, Instant now) throws IOException {
        var saved = player.location().filter(location -> location.areaId().zoneMapId().isEmpty());
        if (saved.isEmpty()) {
            return Optional.empty();
        }
        String owner = "player:" + player.name().toLowerCase(java.util.Locale.ROOT);
        return persistence.runBook().run(saved.orElseThrow().areaId()).filter(run -> !run.openAt(now))
                .map(run -> member(run, owner).returnTo());
    }

    /**
     * Book an offline private return under the current public area's authority before admitting a visit.
     * @param player restored authenticated player with its original saved private position
     * @param destination confirmed public entrance chosen from the stored binding
     * @throws IOException if the booking or current area cannot be confirmed
     */
    public void recoverCluster(Player player, PlayerLocation destination) throws IOException {
        var authority = persistence.cluster().orElseThrow();
        Instant now = authority.now();
        var source = player.location().orElseThrow(RunService::denied);
        String owner = "player:" + player.name().toLowerCase(java.util.Locale.ROOT);
        var book = persistence.runBook();
        var finished = book.run(source.areaId()).filter(run -> !run.openAt(now)).orElseThrow(RunService::denied);
        var order = new Order(UUID.randomUUID(), source.areaId(), "return", Journey.PRIVATE_RETURN);
        var receipt = new Receipt(order, destination, now);
        var journal = travel.journal(owner).append(receipt);
        var ended = finished.end(now);
        var attributes = persistence.locationBooking(player, destination, ended == finished
                ? List.of(journal) : List.of(journal, book.update(ended)));
        authority.privateRuns().recover(owner, source, destination, attributes.snapshots());
        player.publishOwnership(attributes.ownership());
        player.recordLocation(destination);
    }

    /**
     * Rehydrate the exact original run after an ordinary unload or recover to the saved public entrance.
     * @param player restored authenticated player with a saved location
     * @param now authoritative wall time
     * @return restored visit when this is a known private location, otherwise empty
     * @throws IOException if the binding or a corresponding snapshot cannot be read
     */
    public Optional<Visit> restore(Player player, Instant now) throws IOException {
        var position = player.location();
        if (position.isEmpty() || position.orElseThrow().areaId().zoneMapId().isPresent()) {
            return Optional.empty();
        }
        var location = position.orElseThrow();
        String owner = "player:" + player.name().toLowerCase(java.util.Locale.ROOT);
        Binding binding;
        Binding renewed = null;
        boolean restore;
        synchronized (persistence) {
            var book = persistence.runBook();
            var found = book.run(location.areaId());
            if (found.isEmpty()) {
                return Optional.empty();
            }
            var run = found.orElseThrow();
            binding = member(run, owner);
            restore = run.openAt(now) && countOthers(run, owner, now) < run.capacity();
            if (restore) {
                renewed = new Binding(owner, binding.returnTo(), now, now.plus(HOLD));
                persistence.commitPrivate(book.update(run.enter(renewed)), null, null);
            } else if (!run.openAt(now) && run.endedAt().isEmpty()) {
                commitRunUpdate(book, run, run.end(now));
            }
        }
        if (restore) {
            try {
                return Optional.of(visits.restoreTransferArrival(player));
            } catch (IllegalArgumentException blocked) {
                releaseFailedRestore(location.areaId(), renewed, now);
            } catch (IOException unavailable) {
                try {
                    releaseFailedRestore(location.areaId(), renewed, now);
                } catch (IOException | RuntimeException cleanup) {
                    unavailable.addSuppressed(cleanup);
                }
                throw unavailable;
            }
        }
        player.recordLocation(binding.returnTo());
        return Optional.of(visits.restoreTransferArrival(player));
    }

    /**
     * Release only the reservation staged for a failed private restoration before admitting the public fallback.
     * @param area exact attempted private instance
     * @param reservation exact staged seat with its own deadline
     * @param now authoritative release time
     * @throws IOException if the released seat cannot be committed
     */
    private void releaseFailedRestore(AreaId area, Binding reservation, Instant now) throws IOException {
        synchronized (persistence) {
            var book = persistence.runBook();
            var run = book.run(area).orElseThrow(RunService::denied);
            String owner = reservation.character();
            if (reservation.equals(run.bindings().get(owner)) && !visits.occupiedPlaces(area).contains(owner)) {
                var next = release(run, reservation, now, true);
                if (next != run) {
                    commitRunUpdate(book, run, next);
                }
            }
        }
    }

    /**
     * Recognize a previously restored public entrance after returning from a closed run on login.
     * @param player restored authenticated player
     * @param area saved public area
     * @return whether the latest private entry provides that exact public return authority
     * @throws IOException if the original travel or binding cannot be restored
     */
    public boolean ownsReturn(Player player, AreaId area) throws IOException {
        String owner = "player:" + player.name().toLowerCase(java.util.Locale.ROOT);
        var latest = travel.journal(owner).latest().filter(receipt -> receipt.order().journey() == Journey.PRIVATE_ENTRY);
        if (latest.isEmpty()) {
            return false;
        }
        return persistence.runBook().run(latest.orElseThrow().arrival().areaId()).map(run -> run.bindings().get(owner))
                .filter(binding -> binding.returnTo().areaId().equals(area)).isPresent();
    }

    /**
     * Refresh the durable lease of a connected seat without writing every world frame.
     * @param visit authenticated private visit
     * @param now authoritative wall time
     * @throws IOException if a due durable lease cannot be renewed
     */
    public void renew(Visit visit, Instant now) throws IOException {
        if (visit.location().areaId().zoneMapId().isPresent()) {
            return;
        }
        visits.duringDeparture(visit, (player, area, position) -> {
            synchronized (persistence) {
                if (area.status() != Status.VALIDATED) {
                    return null;
                }
                var book = persistence.runBook();
                var run = book.run(position.areaId()).filter(candidate -> candidate.openAt(now));
                var binding = run.map(candidate -> candidate.bindings().get(visit.playerId()));
                if (binding.isPresent() && !now.plus(RENEW).isBefore(binding.orElseThrow().heldUntil())) {
                    var current = binding.orElseThrow();
                    var next = run.orElseThrow().enter(new Binding(visit.playerId(), current.returnTo(), current.arrival(), now.plus(HOLD)));
                    persistence.commitPrivate(book.update(next), null, null);
                }
            }
            return null;
        });
    }

    /**
     * Retain durable end markers for expired or empty runs even when no character is connected.
     * @param now authoritative wall clock
     * @throws IOException if the current index cannot be read or updated
     */
    public void expireDue(Instant now) throws IOException {
        if (persistence.cluster().isPresent()) {
            expireClusterRuns();
            return;
        }
        RunBook current;
        synchronized (persistence) {
            var book = persistence.runBook();
            for (var pending : worlds.directory().pendingEndings()) {
                worlds.directory().resolveEnding(pending,
                        book.run(pending).filter(run -> run.endedAt().isPresent()).isPresent());
            }
            current = book.expire(now);
            if (current != book) {
                var newlyEnded = current.runs().stream().filter(run -> run.endedAt().isPresent())
                        .map(InstanceRun::area).filter(id -> book.run(id).orElseThrow().endedAt().isEmpty()).toList();
                commitEndings(newlyEnded, () -> {
                    persistence.commitPrivate(current, null, null);
                    return null;
                });
            }
        }
        for (var instance : worlds.directory().activeInstances()) {
            var id = new AreaId("instance:" + instance.instanceId());
            if (current.run(id).filter(run -> run.endedAt().isPresent()).isPresent()) {
                unloadEnded(instance, id);
            } else if (current.run(id).flatMap(InstanceRun::attempt).flatMap(Attempt::encounter).isPresent()) {
                maintainEncounter(instance, id, now);
            }
        }
    }

    /**
     * Advance each loaded instance under its own current scope and isolate failures of an old assignment.
     * @throws IOException if a confirmed local deadline fails to commit
     */
    private void expireClusterRuns() throws IOException {
        var cluster = persistence.cluster().orElseThrow();
        var directory = worlds.directory();
        Instant time = cluster.now();
        IOException failed = null;
        for (var instance : directory.activeInstances()) {
            var id = new AreaId("instance:" + instance.instanceId());
            try {
                var status = cluster.controlStatus(Optional.of(id));
                if (!status.ready()) {
                    var assignment = cluster.assignment(id);
                    if (assignment.filter(value -> !value.node().equals(status.node())).isPresent()
                            && visits.occupiedPlaces(id).isEmpty()) {
                        directory.unloadInstance(instance);
                    }
                    continue;
                }
                boolean ended = persistence.duringArea(id, () -> {
                    synchronized (persistence) {
                        var book = persistence.runBook();
                        var found = book.run(id);
                        if (found.isEmpty()) {
                            return false;
                        }
                        var run = found.orElseThrow();
                        if (directory.pendingEndings().contains(id)) {
                            directory.resolveEnding(id, run.endedAt().isPresent());
                        }
                        if (run.openAt(time)) {
                            return false;
                        }
                        if (run.endedAt().isEmpty()) {
                            commitRunUpdate(book, run, run.end(time));
                        }
                        return true;
                    }
                });
                if (ended) {
                    unloadEnded(instance, id);
                } else {
                    persistence.duringArea(id, () -> {
                        maintainEncounter(instance, id, time);
                        return null;
                    });
                }
            } catch (IOException unavailable) {
                if (failed == null) {
                    failed = unavailable;
                } else {
                    failed.addSuppressed(unavailable);
                }
            }
        }
        if (failed != null) {
            throw failed;
        }
    }

    /**
     * Service persistent encounter deadlines even after the last eligible visitor leaves the area.
     * @param instance exact loaded area still owned by this process
     * @param id matching private instance identity
     * @param now authoritative wall clock for the active persistence profile
     * @throws IOException if a confirmed deadline or reset cannot be applied
     */
    private void maintainEncounter(Instance instance, AreaId id, Instant now) throws IOException {
        synchronized (instance) {
            synchronized (persistence) {
                var book = persistence.runBook();
                var run = book.run(id).filter(value -> value.openAt(now)).orElse(null);
                var attempt = run == null ? null : run.attempt().filter(value -> value.encounter().isPresent()).orElse(null);
                if (attempt == null) {
                    return;
                }
                var boss = instance.npcs().stream().filter(npc -> npc.npcId().equals(attempt.boss()) && npc.health() > 0).findFirst();
                if (boss.isEmpty()) {
                    return;
                }
                var rule = definition(run.mapId()).boss().orElseThrow(RunService::denied);
                var retired = BossEncounters.advance(persistence, visits, instance, book, run, rule, boss.orElseThrow(), now,
                        null, visit -> combat.encounterRecoveryCells(visit, instance, null));
                combat.discardEncounterTargets(instance, retired);
            }
        }
    }

    /**
     * Withdraw the exact terminal load once no visit still needs it for a controlled return.
     * @param instance original managed instance
     * @param id matching saved address
     */
    private void unloadEnded(Instance instance, AreaId id) {
        synchronized (instance) {
            instance.beginDeletion();
            instance.confirmDeletion();
            if (visits.occupiedPlaces(id).isEmpty()) {
                worlds.directory().unloadInstance(instance);
            }
        }
    }

    /**
     * Publish a run update while coordinating the lifecycle of the loaded instance.
     * @param book previous run directory
     * @param before previous run state
     * @param next candidate run state
     * @throws IOException if the update cannot be confirmed
     */
    private void commitRunUpdate(RunBook book, InstanceRun before, InstanceRun next) throws IOException {
        commitEndings(ending(before, next), () -> {
            persistence.commitPrivate(book.update(next), null, null);
            return null;
        });
    }

    /**
     * Determine whether a transaction confirms a new terminal state.
     * @param before previous durable run
     * @param next candidate durable run
     * @return the exact area identity when this update ends it
     */
    private static List<AreaId> ending(InstanceRun before, InstanceRun next) {
        return before.endedAt().isEmpty() && next.endedAt().isPresent() ? List.of(next.area()) : List.of();
    }

    /**
     * Block new gameplay before committing end markers and preserve authority for controlled returns.
     * @param ids runs newly ended by the write
     * @param write durable booking
     * @param <T> booking result type
     * @return confirmed result of the booking
     * @throws IOException if the booking fails or its result remains uncertain
     */
    private <T> T commitEndings(List<AreaId> ids, EndingWrite<T> write) throws IOException {
        if (ids.isEmpty()) {
            return write.commit();
        }
        var directory = worlds.directory();
        ids.forEach(directory::beginEnding);
        try {
            T result = write.commit();
            ids.forEach(id -> directory.resolveEnding(id, true));
            return result;
        } catch (IOException | RuntimeException failure) {
            try {
                var durable = persistence.runBook();
                ids.forEach(id -> directory.resolveEnding(id,
                        durable.run(id).filter(run -> run.endedAt().isPresent()).isPresent()));
            } catch (IOException | RuntimeException unreadable) {
                failure.addSuppressed(unreadable);
            }
            throw failure;
        }
    }

    /**
     * Write the business data associated with an end marker.
     * @param <T> result type of the associated operation
     */
    @FunctionalInterface
    private interface EndingWrite<T> {
        /**
         * Execute the existing durable booking.
         * @return confirmed booking result
         * @throws IOException if the store fails
         */
        T commit() throws IOException;
    }

    /**
     * Release an exact seat when an account explicitly leaves or its resume window ends.
     * @param visit exact current visit being removed
     * @param now authoritative release time
     * @param hold whether the account disconnected and can use its ordinary resume window
     * @throws IOException if the durable seat state cannot be changed
     */
    public void release(Visit visit, Instant now, boolean hold) throws IOException {
        if (visit.location().areaId().zoneMapId().isPresent()) {
            return;
        }
        visits.duringDeparture(visit, (player, area, position) -> {
            synchronized (persistence) {
                var book = persistence.runBook();
                var run = book.run(position.areaId());
                if (run.isPresent()) {
                    var state = run.orElseThrow();
                    var next = release(state, member(state, visit.playerId()), now, !hold);
                    if (next != state) {
                        commitRunUpdate(book, state, next);
                    }
                }
            }
            return null;
        });
    }

    /**
     * Save the visit's final position, confirmed ownership and seat change atomically.
     * @param visit exact departing binding still held by the combat lifecycle
     * @param now current service time for terminal decisions
     * @param disconnectedAt original involuntary disconnect, or null for explicit departure
     * @throws IOException if the departure cannot be committed
     */
    public void saveDeparture(Visit visit, Instant now, Instant disconnectedAt) throws IOException {
        visits.duringDeparture(visit, (player, area, position) -> {
            synchronized (persistence) {
                RunBook update = null;
                List<AreaId> ending = List.of();
                if (position.areaId().zoneMapId().isEmpty()) {
                    var book = persistence.runBook();
                    var existing = book.run(position.areaId());
                    if (existing.isPresent()) {
                        var run = existing.orElseThrow();
                        boolean hold = disconnectedAt != null && now.isBefore(disconnectedAt.plus(HOLD));
                        var next = !run.openAt(now) ? run.end(now) : release(run, member(run, visit.playerId()),
                                hold ? disconnectedAt : now, !hold);
                        if (!next.attributes().equals(run.attributes())) {
                            update = book.update(next);
                            ending = ending(run, next);
                        }
                    }
                }
                RunBook candidate = update;
                commitEndings(ending, () -> {
                    persistence.saveDeparture(player, candidate);
                    return null;
                });
            }
            return null;
        });
    }

    /**
     * Read the current character's own present doorway states and the shared completed stages.
     * @param visit current authorized private visit
     * @param now authoritative decision time
     * @return private run projection
     * @throws IOException if the current index or configuration cannot be read
     */
    public State status(Visit visit, Instant now) throws IOException {
        return visits.duringVisit(visit, (player, area, position) -> {
            var run = active(persistence.runBook(), position.areaId(), visit.playerId(), now);
            var definition = definition(run.mapId());
            var doors = definition.doors().stream().filter(door -> {
                var cell = area.map().gates().get(door.gate());
                return cell != null && distance(position.cell(), cell) <= 1;
            }).map(door -> new Gate(door.gate(), door.personal(), area.isGateOpen(door.gate(), visit.playerId()))).toList();
            var stages = definition.stages().stream().filter(stage -> run.objectives().contains(stage.placement()))
                    .map(RunDefinition.Stage::id).toList();
            return new State(run.area(), run.capacity(), countOthers(run, visit.playerId(), now) + 1, run.lifetime(),
                    run.exitDeadline(), stages, doors, run.attempt().map(Attempt::id));
        });
    }

    /**
     * Open one exact nearby gate and optionally consume one unit of the required carried key.
     * @param visit current authorized private visit
     * @param gate authored gate ID
     * @param now authoritative decision time
     * @return current confirmed personal projection
     * @throws IOException if the instance and any consumed key cannot commit together
     */
    public State openDoor(Visit visit, String gate, Instant now) throws IOException {
        visits.duringVisit(visit, (player, area, position) -> {
            if (!(area instanceof Instance instance)) {
                throw denied();
            }
            synchronized (persistence) {
                var run = active(persistence.runBook(), position.areaId(), visit.playerId(), now);
                var rules = definition(run.mapId());
                RunLedger.validate(rules, area);
                if (run.attempt().flatMap(Attempt::encounter).filter(state -> gate.equals(state.rule().gate())).isPresent()) {
                    throw denied();
                }
                var door = rules.doors().stream().filter(candidate -> candidate.gate().equals(gate)).findFirst()
                        .orElseThrow(RunService::denied);
                if (!player.combatVitals().alive() || distance(position.cell(), area.map().gates().get(gate)) > 1) {
                    throw denied();
                }
                if (area.isGateOpen(gate, visit.playerId())) {
                    return null;
                }
                Persistence.TradePlayer owner = door.key().isEmpty() ? null : doorOwner(player, door);
                var candidate = (Instance) persistence.copyArea(instance);
                candidate.stageDoor(gate, door.personal() ? visit.playerId() : null);
                bookChange(visit, instance, candidate, null, owner, null);
            }
            return null;
        });
        return status(visit, now);
    }

    /**
     * Stage ordinary inventory when a configured key must be consumed.
     * @param player live player whose unrelated fields must survive
     * @param door exact checked door rule
     * @return checked owner snapshot or null when the key is retained
     * @throws IOException if the confirmed inventory cannot be read
     */
    private Persistence.TradePlayer doorOwner(Player player, RunDefinition.Door door) throws IOException {
        var saved = possessions.committedPlayer(player);
        var ownership = saved.ownership();
        var carried = ownership.possessions();
        var key = carried.carried().stream().filter(piece -> piece.templateId().equals(door.key())).findFirst()
                .orElseThrow(RunService::denied);
        if (!door.consumes()) {
            return null;
        }
        var without = carried.drop(key.pieceId());
        var next = key.quantity().equals(BigInteger.ONE) ? without
                : without.receive(key.withQuantity(key.pieceId(), key.quantity().subtract(BigInteger.ONE)));
        var changed = new Player.Ownership(Math.incrementExact(ownership.snapshotVersion()), carried.transferred(next.carried()));
        return new Persistence.TradePlayer(player, changed, saved.name());
    }

    /**
     * Start a private boss attempt or reset the exact existing one with an independent replacement exemplar.
     * @param visit exact current bound participant near the authored encounter
     * @param reset original attempt identity for resetting, or empty to start
     * @param now authoritative clock
     * @return confirmed run and current attempt projection
     * @throws IOException if the recorded attempt or restarted boss cannot commit
     */
    public State encounter(Visit visit, Optional<UUID> reset, Instant now) throws IOException {
        visits.duringVisit(visit, (player, area, position) -> {
            if (!(area instanceof Instance instance)) {
                throw denied();
            }
            synchronized (persistence) {
                var book = persistence.runBook();
                var run = active(book, position.areaId(), visit.playerId(), now);
                var definition = definition(run.mapId());
                RunLedger.validate(definition, area);
                var rule = definition.boss().orElseThrow(RunService::denied);
                var placement = area.npcPlacement(rule.placement());
                if (!player.combatVitals().alive() || combat.inCombat(visit) || run.objectives().contains(rule.placement())
                        || distance(position.cell(), placement.position()) > 3) {
                    throw denied();
                }
                Npc boss = area.npcs().stream().filter(npc -> npc.placement().filter(place -> place.id().equals(rule.placement())).isPresent()
                        && npc.health() > 0).findFirst().orElseThrow(RunService::denied);
                if (reset.isEmpty()) {
                    if (rule.encounter().isPresent() && run.attempt().isEmpty()) {
                        throw denied();
                    }
                    if (run.attempt().isEmpty()) {
                        var attempt = new Attempt(UUID.randomUUID(), boss.npcId(), now);
                        persistence.commitPrivate(book.update(run.attempt(Optional.of(attempt))), null, null);
                    }
                } else {
                    var attempt = run.attempt().filter(value -> value.id().equals(reset.orElseThrow()) && value.boss().equals(boss.npcId()))
                            .orElseThrow(RunService::denied);
                    if (attempt.encounter().isPresent()) {
                        combat.discardEncounterTargets(instance, BossEncounters.reset(persistence, visits, instance, book, run, rule, attempt, now));
                        return null;
                    }
                    var candidate = (Instance) persistence.copyArea(instance);
                    NpcTemplate template = persistence.load(placement.templateId().replace(':', '/'));
                    candidate.stageReset(rule.placement(), template);
                    bookChange(visit, instance, candidate, book.update(run.attempt(Optional.empty())), null, rule.placement());
                }
            }
            return null;
        });
        return status(visit, now);
    }

    /**
     * Book an instance change without publishing partially written gate, player or encounter state.
     * @param visit exact current visit used for possible failure fencing
     * @param live actual currently managed private load
     * @param candidate checked detached area mutation
     * @param runs optional index with required attempt change
     * @param owner optional player state with a consumed key
     * @param reset exact authored boss placement changed by this mutation, or null
     * @throws IOException if the operation failed or its original result cannot be established
     */
    private void bookChange(Visit visit, Instance live, Instance candidate, RunBook runs, Persistence.TradePlayer owner, String reset)
            throws IOException {
        try {
            persistence.commitPrivate(runs, candidate, owner);
        } catch (IOException failed) {
            Instance saved;
            try {
                saved = persistence.load(PersistenceId.getId(candidate));
            } catch (IOException | RuntimeException unreadable) {
                worlds.withdrawPrivateLoad(live);
                visits.leave(visit);
                var uncertain = new TravelService.UncertainCommit(failed);
                uncertain.addSuppressed(unreadable);
                throw uncertain;
            }
            if (!persistence.snapshot(saved).equals(persistence.snapshot(candidate))) {
                throw failed;
            }
        }
        live.publishPrivate(candidate, reset);
        if (owner != null) {
            owner.live().publishOwnership(owner.ownership());
        }
    }

    /**
     * Check exact authored visit membership and the durable deadline before resolving any private mutation.
     * @param book snapshot of the private directory
     * @param area current authorized location
     * @param owner canonical caller
     * @param now authoritative time
     * @return authorized active run
     */
    private static InstanceRun active(RunBook book, AreaId area, String owner, Instant now) {
        return boundOpenRun(book, area, owner, now).orElseThrow(RunService::denied);
    }

    /**
     * Find the committed open run which binds this exact admitted character.
     * @param book checked run directory
     * @param area current authorized location
     * @param owner canonical caller
     * @param now authoritative decision time
     * @return matching open run, if present
     */
    static Optional<InstanceRun> boundOpenRun(RunBook book, AreaId area, String owner, Instant now) {
        return book.run(area).filter(run -> run.openAt(now) && run.bindings().containsKey(owner));
    }

    /**
     * Determine direct cardinal range between confirmed cells.
     * @param first confirmed actor position
     * @param second authored nearby position
     * @return direct distance in cells
     */
    private static long distance(de.jadventure.business.world.area.Map.Cell first, de.jadventure.business.world.area.Map.Cell second) {
        return Math.abs((long) first.x() - second.x()) + Math.abs((long) first.y() - second.y());
    }

    /**
     * Reserve only the configured occupied places, ignoring inactive membership reservations.
     * @param run current private load
     * @param owner player whose own place may be reused
     * @param now authoritative time
     * @return number of other occupied or time-bounded reserved seats
     */
    private int countOthers(InstanceRun run, String owner, Instant now) {
        var occupied = new HashSet<>(visits.occupiedPlaces(run.area()));
        run.bindings().values().stream().filter(binding -> now.isBefore(binding.heldUntil()))
                .map(Binding::character).forEach(occupied::add);
        occupied.remove(owner);
        return occupied.size();
    }

    /**
     * Ensure the run remains open, capacity is available and completed/active-boss runs admit no newcomer.
     * @param run exact run during the decision
     * @param owner entering character
     * @param now authoritative time
     * @throws IllegalArgumentException if the run is unavailable
     */
    private void requirePlace(InstanceRun run, String owner, Instant now) {
        if (!run.openAt(now) || countOthers(run, owner, now) >= run.capacity()
                || (!run.acceptsNewParticipants() && !run.bindings().containsKey(owner))) {
            throw denied();
        }
    }

    /**
     * Give an existing individual binding priority over every current group association.
     * @param book exact durable run directory
     * @param definition current authored private map rules
     * @param owner canonical entering character
     * @param group current connected group or null
     * @param now authoritative time
     * @return bound original run or eligible current group run
     */
    private static Optional<InstanceRun> select(RunBook book, RunDefinition definition, String owner, String group, Instant now) {
        var personal = book.binding(definition.mapId(), owner, now);
        return group == null ? personal : personal.or(() -> book.groupRun(definition.mapId(), group, now));
    }

    /**
     * Update exactly one member and start the idle clock when the last seat frees.
     * @param run exact run index record
     * @param member confirmed original binding
     * @param now authoritative decision time
     * @param depart whether the seat is fully released
     * @return staged new run or terminal marker
     */
    private InstanceRun release(InstanceRun run, Binding member, Instant now, boolean depart) {
        if (run.endedAt().isPresent()) {
            return run;
        }
        if (!run.openAt(now)) {
            return run.end(now);
        }
        boolean empty = countOthers(run, member.character(), now) == 0;
        if (empty && run.exitDeadline().isPresent() && depart) {
            return run.end(now);
        }
        Instant held = depart ? now : now.plus(HOLD);
        Instant idle = run.exitDeadline().isPresent() ? held : held.plusSeconds(run.idleSeconds());
        return run.presence(new Binding(member.character(), member.returnTo(), member.arrival(), held),
                empty ? Optional.of(idle) : Optional.empty());
    }

    /**
     * Recognize an unambiguous original order without admitting a second visit.
     * @param current currently authorized owner
     * @param receipt original durable transfer
     * @param intent expected route kind
     * @param target original requested authored key
     * @return original result and unchanged current visit
     */
    private static Result replay(Visit current, Receipt receipt, Journey intent, String target) {
        if (receipt.order().journey() != intent || !receipt.order().transition().equals(target)) {
            throw denied();
        }
        return new Result(current, Optional.of(receipt));
    }

    /**
     * Require a previously confirmed personal binding.
     * @param run exact private state
     * @param owner caller's canonical character ID
     * @return private binding with its authorized entrance return point
     */
    private static Binding member(InstanceRun run, String owner) {
        var binding = run.bindings().get(owner);
        if (binding == null) {
            throw denied();
        }
        return binding;
    }

    /**
     * Resolve the definition of the current single map ID.
     * @param map current authored map address
     * @return validated catalogue record
     * @throws IOException if the catalogue cannot be loaded
     */
    private RunDefinition definition(String map) throws IOException {
        return RunLedger.definition(persistence, map).orElseThrow(RunService::denied);
    }

    /** @return an intentionally uniform private admission or operation refusal */
    private static IllegalArgumentException denied() {
        return new IllegalArgumentException("RUN_UNAVAILABLE");
    }

    /**
     * Current authorized visit and a durably confirmed private transfer if one was requested.
     * @param visit current or replacement exact world authority
     * @param receipt original private transfer result
     */
    public record Result(Visit visit, Optional<Receipt> receipt) { }

    /**
     * A nearby door's current public or owner-specific state.
     * @param gate authored door key
     * @param personal whether the opening belongs to one participant
     * @param open actual state for the caller
     */
    public record Gate(String gate, boolean personal, boolean open) { }

    /**
     * Authorized private run projection.
     * @param area current exact private area address
     * @param capacity original seat limit
     * @param occupied number of occupied or held places
     * @param lifetime absolute run deadline
     * @param exitDeadline exclusive completion window if reached
     * @param stages completed authored milestones
     * @param doors own nearby door states
     * @param attempt exact active boss attempt if started
     */
    public record State(AreaId area, int capacity, int occupied, Instant lifetime, Optional<Instant> exitDeadline,
                        List<String> stages, List<Gate> doors, Optional<UUID> attempt) { }
}
