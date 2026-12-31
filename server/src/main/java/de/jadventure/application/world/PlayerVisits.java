package de.jadventure.application.world;

import de.jadventure.business.world.GameObject;
import de.jadventure.business.world.area.Area;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Map.Transition;
import de.jadventure.business.world.career.Career;
import de.jadventure.business.world.npc.Npc;
import de.jadventure.business.world.npc.NpcTemplate;
import de.jadventure.business.world.combat.CombatVitals;
import de.jadventure.business.world.combat.WeaponPractice;
import de.jadventure.business.world.combat.CombatEffects;
import de.jadventure.business.world.player.GridMovement;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.Possessions;
import de.jadventure.business.world.player.PlayerLocation;
import jakarta.inject.Singleton;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

import java.io.IOException;
import java.util.ArrayList;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Admit players to managed areas and track their exact live visits.
 *
 * <p>Use {@link #enter(Player, AreaId, String)} for a named entry, or {@link #restore(Player)} when the saved cell is
 * the basis for admission. Retain the returned {@link Visit} for later actions. A saved location or an area ID alone
 * does not grant authorization. Reentering or replacing the area load invalidates the old visit even when its address
 * is still open.</p>
 *
 * <h2>Movement and lock order</h2>
 *
 * <p>Admission and movement acquire the area monitor before the visit registry. Route search holds just the area
 * monitor. Movement never loads snapshots. Due steps recheck the exact admission and area,
 * including current terrain and occupancy, before changing the confirmed position.</p>
 *
 * <p>Admission, departure and possession commits coordinate through the prior visit monitor before taking an area
 * monitor. Possession I/O holds no registry or directory monitor.</p>
 */
@Singleton
public final class PlayerVisits {
    /** Resolves areas and invalidates their shared handles on unload. */
    private final ObjectManagement objects;
    /** Opens the shared zone even when it has no saved state. */
    private final WorldMaps worldMaps;
    /** One active visit per player ID, guarded by this service's monitor. */
    private final Map<String, Visit> active = new HashMap<>();
    /** Latest combat resources for characters changed in this process, guarded by the registry monitor. */
    private final Map<String, ConfirmedCombat> confirmedCombat = new HashMap<>();
    /** Active visits indexed per area, in admission order and guarded by this service's monitor. */
    private final Map<AreaId, Map<String, Visit>> byArea = new HashMap<>();

    /** @return startup equipment valuation shared by current combat and author trials */
    de.jadventure.business.world.item.EquipmentProfile equipmentProfile() {
        return objects.equipmentProfile();
    }

    /**
     * Connect admission to the server's shared world services.
     * @param objects area directory
     * @param worldMaps zone loader
     */
    public PlayerVisits(ObjectManagement objects, WorldMaps worldMaps) {
        this.objects = Objects.requireNonNull(objects, "objects");
        this.worldMaps = Objects.requireNonNull(worldMaps, "world maps");
    }

    /**
     * Admit a player at a named entry, replacing any previous visit after validation.
     * @param player player to admit
     * @param areaId selected destination
     * @param entry configured entry name
     * @return new visit for this entry
     * @throws IOException if the destination cannot be opened
     * @throws IllegalArgumentException if the entry is unknown or its cell is blocked, or if the replacement player
     *                                  has a different class or different base attributes from the booked player
     */
    public Visit enter(Player player, AreaId areaId, String entry) throws IOException {
        ManagedObjectReference<Area> reference = open(areaId);
        Area area = reference.reference().orElseThrow(() -> new IOException("Area was unloaded: " + areaId.value()));
        Cell cell = area.map().entry(entry)
                .orElseThrow(() -> new IllegalArgumentException("Unknown entry " + entry + " in " + areaId.value()));
        return admit(player, new PlayerLocation(areaId, cell), area, reference, false, false);
    }

    /**
     * Admit a player at the saved location if its area and cell are still usable.
     * @param player restored player
     * @return new visit at the saved location
     * @throws IOException if the saved area cannot be opened
     * @throws IllegalStateException if the player has no saved location or it changed during restoration
     * @throws IllegalArgumentException if the location is unavailable, or if the restored player has a different
     *                                  class or different base attributes from the booked player
     */
    public Visit restore(Player player) throws IOException {
        return restore(player, false);
    }

    /**
     * Restore a confirmed journey within its saved zone, recovering from a closed or removed arrival cell.
     * @param player restored authenticated player with a confirmed journal
     * @return new exact visit in the saved zone
     * @throws IOException if the destination cannot be loaded
     * @throws IllegalStateException if the saved location is absent or changed
     * @throws IllegalArgumentException if no checked cell is available or the restored player is incompatible
     */
    public Visit restoreArrival(Player player) throws IOException {
        return restore(player, true);
    }

    /**
     * Restore a booked transfer within its authorized area, recovering nearby if needed.
     * @param player restored authenticated player with a confirmed private binding
     * @return exact visit in the already authorized destination, with nearby recovery when needed
     * @throws IOException if the area cannot be opened
     */
    Visit restoreTransferArrival(Player player) throws IOException {
        return restore(player, true, true);
    }

    /**
     * Restore the exact saved position with the selected occupancy rule.
     * @param player restored player
     * @param requireVacancy whether this is an arrival requiring an unoccupied cell
     * @return new exact visit at the checked position
     * @throws IOException if the destination cannot be loaded
     * @throws IllegalStateException if the saved location is absent or changed
     * @throws IllegalArgumentException if the destination is blocked or incompatible
     */
    private Visit restore(Player player, boolean requireVacancy) throws IOException {
        return restore(player, requireVacancy, false);
    }

    /**
     * Restore a destination with explicit occupancy recovery only for private transfers.
     * @param player restored player
     * @param requireVacancy whether this arrival needs a vacant position
     * @param recoverOccupied whether a newly occupied arrival may recover nearby
     * @return new exact admission
     * @throws IOException if the area is not available
     */
    private Visit restore(Player player, boolean requireVacancy, boolean recoverOccupied) throws IOException {
        PlayerLocation saved = player.location().orElseThrow(() -> new IllegalStateException("No saved player location"));
        ManagedObjectReference<Area> reference = open(saved.areaId());
        Area area = reference.reference()
                .orElseThrow(() -> new IOException("Area was unloaded: " + saved.areaId().value()));
        return admit(player, saved, area, reference, true, requireVacancy, recoverOccupied);
    }

    /**
     * End this visit while retaining the last accepted location for later restoration.
     * @param visit visit to end
     * @return whether the registered visit was removed, false while a due projectile booking is pending
     */
    public boolean leave(Visit visit) {
        synchronized (visit) {
            return !visit.ammunitionPending() && remove(visit);
        }
    }

    /**
     * Remove an exact visit from both indexes while holding the registry monitor.
     * @param visit visit to remove
     * @return whether the registered visit was removed
     */
    private synchronized boolean remove(Visit visit) {
        if (!active.remove(visit.playerId(), visit)) {
            return false;
        }
        removeFromArea(visit);
        return true;
    }

    /**
     * Complete a possession operation before the same visit can leave, be replaced or lose its area.
     * @param visit current visit token
     * @param action operation using the live player, their position and area
     * @param <T> result type
     * @return operation result
     * @throws IllegalStateException if the visit is no longer active
     * @throws IOException if the operation cannot complete
     */
    <T> T duringVisit(Visit visit, VisitAction<T> action) throws IOException {
        return duringVisit(visit, action, false);
    }

    /**
     * Preserve the authority to close or save an exact departing visit in an ended area.
     * @param visit current visit token
     * @param action departure operation
     * @param <T> result type
     * @return operation result
     * @throws IOException if the departure cannot complete
     */
    <T> T duringDeparture(Visit visit, VisitAction<T> action) throws IOException {
        return duringVisit(visit, action, true);
    }

    /**
     * Inspect whether an existing visit can start a new gameplay operation.
     * @param visit exact token retained by the caller
     * @return whether its loaded area is still accepting gameplay
     */
    public boolean acceptsGameplay(Visit visit) {
        return visit.reference.reference().filter(area -> !ending(area)).isPresent();
    }

    /**
     * Execute an exact visit operation under its current area monitor.
     * @param visit current visit token
     * @param action operation under the area monitor
     * @param endingAllowed whether this operation is cleanup for an ended area
     * @param <T> result type
     * @return operation result
     * @throws IOException if the operation cannot complete
     */
    private <T> T duringVisit(Visit visit, VisitAction<T> action, boolean endingAllowed) throws IOException {
        synchronized (visit) {
            Area area = areaOf(visit);
            synchronized (area) {
                PlayerLocation location = requireCurrent(visit);
                if (!endingAllowed && ending(area)) {
                    throw new IllegalStateException("Area is ending: " + location.areaId().value());
                }
                if (visit.ammunitionPending()) {
                    throw new IOException("Projectile booking needs verification before the next player write");
                }
                return action.apply(visit.player, area, location);
            }
        }
    }

    /**
     * Read the definition of the exact current load without using a caller-supplied map ID.
     * @param visit current authorized visit
     * @return immutable map definition
     * @throws IllegalStateException if the visit is stale
     */
    public de.jadventure.business.world.area.Map map(Visit visit) {
        return currentArea(visit).map();
    }

    /**
     * Resolve the live area for an authorized view or action.
     * @param visit current authorized token
     * @return exact area of the token
     * @throws IllegalStateException if the visit is stale
     */
    public Area currentArea(Visit visit) {
        Area area = areaOf(visit);
        requireCurrent(visit);
        return area;
    }

    /**
     * Transfer one exact visit, keeping both areas stable through the durable decision.
     * Area locks use the same address order for either travel direction.
     * @param source current exact visit
     * @param exit transition read from the current source
     * @param combat authority settling due effects and removing source-specific participation
     * @param step current authoritative combat step
     * @param now decision wall time
     * @param groups confirmed membership captured before either area lock
     * @param commit atomic store operation
     * @return arrival token, or null when the character or transition cannot travel
     * @throws IOException if the destination loads unsuccessfully or the commit fails
     * @throws IllegalStateException if the source is stale or the simulation cannot reach its confirmed step
     */
    Visit travel(Visit source, Transition exit, CombatService combat, long step, Instant now, Map<String, String> groups,
                 TravelCommit commit)
            throws IOException {
        return transfer(source, new TravelPath(exit.source(), exit.destination(), exit.entry(), null, false, false),
                combat, step, now, groups, commit);
    }

    /**
     * Select a free named arrival in the route's authored priority without moving either visit.
     * @param source current exact traveler
     * @param exit route with an optional checked capacity and ordered alternatives
     * @return the first available named arrival and whether it is an alternative
     * @throws IOException if the destination cannot be opened
     */
    Optional<TravelArrival> previewTravelArrival(Visit source, Transition exit) throws IOException {
        var terms = exit.passage().orElseThrow();
        var handle = open(exit.destination());
        Area destination = handle.reference().orElseThrow(() -> new IOException("Destination unloaded"));
        var entries = new ArrayList<String>();
        entries.add(exit.entry());
        entries.addAll(terms.alternatives());
        synchronized (destination) {
            synchronized (this) {
                requireCurrent(source);
                if (ending(destination) || handle.reference().orElse(null) != destination
                        || destinationFull(exit.destination(), terms.capacity())) {
                    return Optional.empty();
                }
                for (String entry : entries) {
                    var cell = destination.map().entry(entry).orElse(null);
                    if (cell != null && arrivalAvailable(destination, exit.destination(), cell, source.playerId())) {
                        return Optional.of(new TravelArrival(entry, new PlayerLocation(exit.destination(), cell), !entry.equals(exit.entry())));
                    }
                }
                return Optional.empty();
            }
        }
    }

    /**
     * Transfer a character to the exact previously displayed named arrival.
     * @param source exact visit that obtained the quote
     * @param exit original map transition
     * @param arrival checked named arrival and cell from the quote
     * @param combat existing ordered source effect authority
     * @param step current simulation step
     * @param now transaction wall time
     * @param groups current confirmed memberships for prior due effects
     * @param commit authorization and store callback for the paid journey
     * @return new visit or null if that exact arrival is no longer available
     * @throws IOException if a load, combat step or booking fails
     */
    Visit travel(Visit source, Transition exit, TravelArrival arrival, CombatService combat, long step, Instant now,
                 Map<String, String> groups, TravelCommit commit) throws IOException {
        var path = new TravelPath(exit.source(), exit.destination(), arrival.entry(), arrival.location().cell(),
                false, false, exit.passage().orElseThrow().capacity());
        return transfer(source, path, combat, step, now, groups, commit);
    }

    /**
     * Transfer an exact visit through an already authorized public or private path.
     * @param source current authenticated authority
     * @param path checked transfer including the destination reservation
     * @param combat existing ordered source effect authority
     * @param step current server simulation step
     * @param now authoritative decision time
     * @param groups confirmed membership for due source effects
     * @param commit durable callback, run without the visit registry monitor
     * @return the new exact visit, or null if arrival is currently unavailable
     * @throws IOException if a load or durable operation fails
     * @throws IllegalStateException if source authority is stale
     */
    Visit transfer(Visit source, TravelPath path, CombatService combat, long step, Instant now, Map<String, String> groups,
                   TravelCommit commit) throws IOException {
        var handle = open(path.destination());
        Area destination = handle.reference().orElseThrow(() -> new IOException("Destination unloaded"));
        synchronized (source) {
            if (source.ammunitionPending()) {
                throw new IOException("Projectile booking needs verification before travel");
            }
            Area origin = areaOf(source);
            Area first = source.location().areaId().value().compareTo(path.destination().value()) < 0 ? origin : destination;
            Area second = first == origin ? destination : origin;
            synchronized (first) {
                synchronized (second) {
                    return confirmTravel(source, path, origin, destination, handle, combat, step, now, groups, commit);
                }
            }
        }
    }

    /**
     * Settle the very same source effects before booking a departure controlled by another area.
     * @param source current visit already locked by the booking
     * @param area its exact active area
     * @param combat original source effect authority
     * @param now authoritative combat time
     * @throws IOException if the confirmed effect or area's saved state cannot be settled
     */
    void settleTravelSource(Visit source, Area area, CombatService combat, Instant now) throws IOException {
        combat.settleJourneySource(new SimulationArea(source.location().areaId(), area, source.reference, Map.of(), Optional.empty()), now);
    }

    /**
     * Revoke the local visit after a confirmed cluster booking while holding the registry.
     * @param source original visit already locked by the booking
     * @param area its exact loaded area
     * @param combat authority removing source-specific participation
     */
    synchronized void releaseClusterSource(Visit source, Area area, CombatService combat) {
        combat.departForTravel(area, source);
        source.stopMovement();
        remove(source);
    }

    /**
     * Validate, write and publish a journey while source and destination loads cannot change.
     * @param source current exact visit
     * @param path checked private or public transfer
     * @param origin current source area
     * @param destination opened destination
     * @param handle managed destination handle
     * @param combat combat authority
     * @param step current combat step
     * @param now decision wall time
     * @param groups captured membership to use for failable source effects
     * @param commit atomic store operation
     * @return confirmed replacement visit, or null on ineligible approach or blocked arrival
     * @throws IOException if the store fails
     * @throws IllegalStateException if source authority is stale or ordered combat cannot reach the requested step
     */
    private Visit confirmTravel(Visit source, TravelPath path, Area origin, Area destination,
                                ManagedObjectReference<Area> handle, CombatService combat, long step, Instant now,
                                Map<String, String> groups, TravelCommit commit) throws IOException {
        requireCurrent(source);
        if (ending(destination) || (!path.returning() && ending(origin))) {
            return null;
        }
        if (!ending(origin)) {
            combat.beforeTravel(source, step, now, groups);
        }
        settleTravelSource(source, origin, combat, now);
        var start = requireCurrent(source);
        Cell selected = path.entry() == null ? path.cell() : destination.map().entry(path.entry()).orElse(null);
        if ((!path.returning() && (!source.player.combatVitals().alive() || !start.cell().equals(path.source())
                || !origin.isCellOpen(start.cell(), source.playerId()))) || handle.reference().orElse(null) != destination
                || selected == null || path.entry() != null && path.cell() != null && !selected.equals(path.cell())
                || ending(destination) || (!path.returning() && ending(origin))) {
            return null;
        }
        Cell cell;
        synchronized (this) {
            if (destinationFull(path.destination(), path.capacity())) {
                return null;
            }
            boolean available = arrivalAvailable(destination, path.destination(), selected, source.playerId());
            if (!available && !path.recover()) {
                return null;
            }
            cell = available ? selected : arrivalRecoveryCell(destination, new PlayerLocation(path.destination(), selected), null);
        }
        var arrival = new PlayerLocation(path.destination(), cell);
        var visit = new Visit(source.playerId(), source.player, arrival, handle);
        Player.Ownership booked;
        try {
            booked = commit.save(source.player, arrival, destination);
        } catch (TravelService.UncertainCommit uncertain) {
            source.stopMovement();
            remove(source);
            throw uncertain;
        }
        synchronized (this) {
            combat.departForTravel(origin, source);
            source.stopMovement();
            removeFromArea(source);
            source.player.recordLocation(arrival);
            source.player.publishOwnership(booked);
            active.put(source.playerId(), visit);
            byArea.computeIfAbsent(arrival.areaId(), ignored -> new LinkedHashMap<>()).put(source.playerId(), visit);
            combat.markArrival(visit, step);
        }
        return visit;
    }

    /**
     * Verify the shared capacity while the destination and current visit registry are locked.
     * @param destination exact loaded area address
     * @param capacity explicit cap, zero for the ordinary per-cell checks only
     * @return whether the maximum number of concurrent visits is already present
     */
    private boolean destinationFull(AreaId destination, int capacity) {
        var current = byArea.get(destination);
        return capacity > 0 && current != null && current.values().stream().filter(Visit::areaActive).limit(capacity).count() >= capacity;
    }

    /**
     * Apply the same checked cell rules during preview and final placement.
     * @param area exact destination load
     * @param address address of the destination's active visits
     * @param cell requested arrival location
     * @param traveler canonical owner whose permitted gates are used for entry
     * @return whether this cell can receive the player at the current decision point
     */
    private boolean arrivalAvailable(Area area, AreaId address, Cell cell, String traveler) {
        return area.isCellOpen(cell, traveler) && placedNpcCells(area).noneMatch(cell::equals)
                && !occupiedByPlayer(address, cell, null);
    }

    /**
     * Geometric part of an exact public travel quote.
     * @param entry configured named entry finally selected
     * @param location exact zone and cell used by the quote and booking
     * @param alternative whether this is a configured fallback
     */
    record TravelArrival(String entry, PlayerLocation location, boolean alternative) { }

    /**
     * Check whether an area's runtime lifecycle blocks normal game actions.
     * @param area exact current load
     * @return whether the load is ending or ended
     */
    private static boolean ending(Area area) {
        var status = area.status();
        return status == GameObject.Status.DELETION_PENDING || status == GameObject.Status.DELETED;
    }

    /**
     * Internal route that can target a private instance without broadening authored public exits.
     * @param source exact source cell for an entrance, or null for a return
     * @param destination confirmed destination area
     * @param entry configured named arrival, or null when targeting a stored return cell
     * @param cell stored public return cell when no named entry is used
     * @param returning whether the personal return can recover to a checked nearby cell
     * @param recover whether another checked arrival cell in this area may substitute
     * @param capacity explicit cap on destination visits, zero for the usual cell check
     */
    record TravelPath(Cell source, AreaId destination, String entry, Cell cell, boolean returning, boolean recover, int capacity) {
        /**
         * Preserve the standard free or private route's entry limit behavior.
         * @param source required source cell, or null for a return
         * @param destination exact target area
         * @param entry configured entry, if any
         * @param cell explicit cell when entering without a named entry
         * @param returning whether the traveler is returning from a private run
         * @param recover whether an alternate recovery cell is permissible
         */
        TravelPath(Cell source, AreaId destination, String entry, Cell cell, boolean returning, boolean recover) {
            this(source, destination, entry, cell, returning, recover, 0);
        }
    }

    /**
     * Read exact physically occupied places while a prepared area is guarded.
     * @param area current addressed load
     * @return active canonical characters, including the account resume window
     */
    synchronized Set<String> occupiedPlaces(AreaId area) {
        var activeArea = byArea.getOrDefault(area, Map.of());
        return activeArea.values().stream().filter(Visit::areaActive).map(Visit::playerId).collect(Collectors.toSet());
    }

    /**
     * Read the exact current visits on an already observed instance for encounter eligibility.
     * @param address matching area address of the supplied load
     * @param area same live managed instance held by the caller
     * @return current observations whose live handles still refer to that instance
     */
    synchronized List<Visit> encounterVisitors(AreaId address, Area area) {
        return byArea.getOrDefault(address, Map.of()).values().stream()
                .filter(visit -> visit.reference.reference().orElse(null) == area).toList();
    }

    /**
     * Invalidate every visit on an uncertain encounter load without disturbing a replacement instance.
     * @param instance exact local instance whose final durable state is unknown
     */
    void withdrawEncounterLoad(Instance instance) {
        objects.unloadInstance(instance);
    }

    /** Durable callback invoked with both exact loads stable and without the registry monitor. */
    @FunctionalInterface
    interface TravelCommit {
        /**
         * Store an arrival and its matching receipt.
         * @param player authoritative player
         * @param arrival verified destination
         * @param area exact already guarded destination load
         * @return durable player snapshot version and possessions
         * @throws IOException if the commit fails
         */
        Player.Ownership save(Player player, PlayerLocation arrival, Area area) throws IOException;
    }

    /**
     * Keep two exact visit tokens and their shared area stable through a trade decision.
     * @param first first participant
     * @param second second participant
     * @param action atomic trade operation using both players and the area
     * @param <T> result type
     * @return trade operation result
     * @throws IOException on storage failure or while a participant's due projectile booking needs verification
     * @throws IllegalArgumentException if the live visits do not share the same area
     * @throws IllegalStateException if either visit is stale
     */
    <T> T duringPair(Visit first, Visit second, PairAction<T> action) throws IOException {
        int order = first.playerId().compareTo(second.playerId());
        if (order == 0) {
            throw new IllegalArgumentException("Trade needs two distinct characters");
        }
        Visit lower = order < 0 ? first : second;
        Visit upper = lower == first ? second : first;
        synchronized (lower) {
            synchronized (upper) {
                Area area = areaOf(first);
                if (area != areaOf(second)) {
                    throw new IllegalArgumentException("Trade needs one shared live area");
                }
                synchronized (area) {
                    requireCurrent(first);
                    requireCurrent(second);
                    if (ending(area)) {
                        throw new IllegalStateException("Area is ending: " + first.location().areaId().value());
                    }
                    if (first.ammunitionPending() || second.ammunitionPending()) {
                        throw new IOException("Projectile booking needs verification before the next trade");
                    }
                    return action.apply(first.player, second.player, area);
                }
            }
        }
    }

    /**
     * Storage-backed operation holding both visiting players and their area stable.
     * @param <T> result of the operation
     */
    @FunctionalInterface
    interface PairAction<T> {
        /**
         * Run against both already validated characters.
         * @param first first character
         * @param second second character
         * @param area shared area
         * @return booking result
         * @throws IOException on account or world storage failure
         */
        T apply(Player first, Player second, Area area) throws IOException;
    }

    /**
     * Read a live reservation without holding a visit lock or taking an area lock.
     * @param visit exact offering visit
     * @param now authoritative clock
     * @return the active offer, or null when no reservation can apply
     */
    synchronized TradeHold tradeHold(Visit visit, Instant now) {
        TradeHold hold = visit.tradeHold;
        if (hold == null || !now.isBefore(hold.until()) || active.get(visit.playerId()) != visit
                || active.get(hold.peer().playerId()) != hold.peer() || !visit.areaActive()
                || !hold.peer().areaActive() || !visit.player.combatVitals().alive()
                || !hold.peer().player.combatVitals().alive() || visit.reference != hold.peer().reference
                || distance(visit.location().cell(), hold.peer().location().cell()) > 1) {
            return null;
        }
        return hold;
    }

    /**
     * Replace the current offering visit's reservation while its pair is locked.
     * @param visit offering visit
     * @param hold current proposed terms or null when released
     */
    void setTradeHold(Visit visit, TradeHold hold) {
        visit.tradeHold = hold;
    }

    /**
     * Measure cardinal distance between confirmed cells.
     * @param first origin
     * @param second destination
     * @return shared cell edges between them
     */
    private static long distance(Cell first, Cell second) {
        return Math.abs((long) first.x() - second.x()) + Math.abs((long) first.y() - second.y());
    }

    /**
     * One exact runtime reservation; it never enters player attributes.
     * @param swap proposal ID
     * @param peer counterparty token
     * @param items exact reserved piece IDs
     * @param money reserved smallest currency units
     * @param until first instant at which the reservation expires
     */
    record TradeHold(UUID swap, Visit peer, Set<UUID> items, long money, Instant until) { }

    /**
     * Run an in-memory simulation operation against current memberships in one area.
     * The short registry section prevents departure or cross-area re-entry during a combined combat step.
     * The operation may re-enter area and registry methods and must never acquire a visit monitor or perform I/O.
     * @param anchor current token proving access to this load of the area
     * @param action operation over the area and its active visits
     * @param <T> result type
     * @return operation result
     * @throws IllegalStateException if the anchor is no longer active
     */
    <T> T duringCombat(Visit anchor, BiFunction<Area, List<Visit>, T> action) {
        Area area = areaOf(anchor);
        synchronized (area) {
            synchronized (this) {
                requireCurrent(anchor);
                var members = byArea.get(anchor.location().areaId()).values().stream()
                        .filter(visit -> visit.reference == anchor.reference).toList();
                return action.apply(area, members);
            }
        }
    }

    /**
     * Run a new gameplay operation while the current area accepts actions.
     * @param anchor exact visit that requested the operation
     * @param action accepted in-memory combat operation
     * @param <T> result type
     * @return operation result
     */
    <T> T duringGameplayCombat(Visit anchor, BiFunction<Area, List<Visit>, T> action) {
        return duringCombat(anchor, (area, members) -> {
            if (ending(area)) {
                throw new IllegalStateException("Area is ending: " + anchor.location().areaId().value());
            }
            return action.apply(area, members);
        });
    }

    /**
     * Resolve an area's handle and immutable template inputs outside the world and visit registry locks.
     * @param id authoritative area to simulate even without players
     * @return prepared input for exactly this load of the area
     * @throws IOException if the area unloads or a referenced NPC template cannot be resolved
     */
    SimulationArea prepareSimulation(AreaId id) throws IOException {
        ManagedObjectReference<Area> handle = open(id);
        Area area = handle.reference().orElseThrow(() -> new IOException("Area was unloaded: " + id.value()));
        if (ending(area)) {
            throw new IOException("Area is ending: " + id.value());
        }
        return new SimulationArea(id, area, handle, worldMaps.respawnTemplates(area), worldMaps.bossPlacement(area));
    }

    /**
     * Resolve preparation for the exact current load without reopening an unloaded area.
     * @param anchor exact currently admitted visitor
     * @return prepared simulation inputs for that load only
     * @throws IOException if a configured spawn template cannot be loaded
     */
    SimulationArea prepareSimulation(Visit anchor) throws IOException {
        var location = requireCurrent(anchor);
        Area area = areaOf(anchor);
        if (ending(area) && !anchor.ammunitionPending()) {
            throw new IOException("Area is ending: " + location.areaId().value());
        }
        return new SimulationArea(location.areaId(), area, anchor.reference, worldMaps.respawnTemplates(area), worldMaps.bossPlacement(area));
    }

    /**
     * Simulate the prepared live area with or without a player anchor.
     * @param prepared authoritative load and templates resolved outside these locks
     * @param action in-memory step using active members of this exact area
     * @param <T> step result
     * @return computed result
     * @throws IllegalStateException if the prepared area was unloaded
     */
    <T> T duringSimulation(SimulationArea prepared, BiFunction<Area, List<Visit>, T> action) {
        Area area = prepared.area();
        synchronized (area) {
            synchronized (this) {
                if (prepared.handle().reference().orElse(null) != area) {
                    throw new IllegalStateException("Simulation area was unloaded: " + prepared.id().value());
                }
                var members = byArea.getOrDefault(prepared.id(), Map.of()).values().stream()
                        .filter(visit -> visit.reference == prepared.handle()).toList();
                return action.apply(area, members);
            }
        }
    }

    /**
     * Prepared world simulation input bound to one managed handle.
     * @param id typed area address
     * @param area exact resolved area object
     * @param handle handle invalidated when that area unloads
     * @param templates immutable template definitions keyed by placement
     * @param bossPlacement configured boss excluded from ordinary practice
     */
    record SimulationArea(AreaId id, Area area, ManagedObjectReference<Area> handle, Map<String, NpcTemplate> templates,
                          Optional<String> bossPlacement) {
    }

    /**
     * Publish the confirmed resource update while the combat operation holds both monitors.
     * @param visit current actor receiving the confirmed state
     * @param vitals final resources calculated from the shared step
     */
    void publishCombat(Visit visit, CombatVitals vitals) {
        publishCombat(visit, vitals, visit.player().combatEffects());
    }

    /**
     * Publish one authoritative resource and effect deadline snapshot.
     * @param visit current actor during this phase
     * @param vitals final permitted values
     * @param effects remaining authoritative effects
     */
    void publishCombat(Visit visit, CombatVitals vitals, CombatEffects effects) {
        confirmedCombat.put(visit.playerId(), new ConfirmedCombat(vitals, effects, visit.player().weaponPractice()));
        visit.player().publishCombat(vitals, effects);
        if (!vitals.alive()) {
            visit.stopMovement();
        }
    }

    /**
     * Publish effective ordinary weapon practice under the current combat step's monitors.
     * @param visit current authorized actor
     * @param practice confirmed personal ranks and their original training receipts
     */
    void publishWeaponPractice(Visit visit, WeaponPractice practice) {
        final var player = visit.player();
        player.publishWeaponPractice(practice);
        confirmedCombat.put(visit.playerId(), new ConfirmedCombat(player.combatVitals(),
                player.combatEffects(), practice));
    }

    /**
     * Coherent combat snapshot for a replacement admission during this process.
     * @param vitals confirmed health and technique pool
     * @param effects exact persistent timeline captured with those resources
     * @param practice latest confirmed ranks and their original orders
     */
    private record ConfirmedCombat(CombatVitals vitals, CombatEffects effects, WeaponPractice practice) { }

    /**
     * Publish already committed training while its exact visit and area remain locked.
     * @param visit current authorized character
     * @param career durable permanent class and progress
     * @param vitals resources derived from that same profile
     * @param ownership confirmed snapshot version and equipment
     * @throws IllegalStateException if the player no longer has the current visit
     */
    synchronized void publishCareer(Visit visit, Career career, CombatVitals vitals, Player.Ownership ownership) {
        requireCurrent(visit);
        confirmedCombat.put(visit.playerId(), new ConfirmedCombat(vitals, visit.player().combatEffects(), visit.player().weaponPractice()));
        visit.player().publishCareer(career, vitals);
        visit.player().publishOwnership(ownership);
    }

    /**
     * Retire a visit and its old resource cache as one registry decision after an ambiguous class booking.
     * @param visit exact token whose fresh admission must read the durable career and resources
     */
    void withdrawUnconfirmedCareer(Visit visit) {
        synchronized (visit) {
            synchronized (this) {
                if (remove(visit)) {
                    confirmedCombat.remove(visit.playerId());
                }
            }
        }
    }

    /**
     * Move a dead actor to the current map's checked start before publishing its revival.
     * @param visit current dead player
     * @param area original area of the visit, under the combat monitor
     * @return whether the entry was available
     */
    boolean returnToStart(Visit visit, Area area) {
        if (!revivalStartFree(visit, area)) {
            return false;
        }
        var location = new PlayerLocation(visit.location().areaId(), area.map().start());
        CombatVitals full = visit.player().combatVitals().fullForProfile();
        visit.player().recordActivity(location, full, CombatEffects.empty());
        confirmedCombat.put(visit.playerId(), new ConfirmedCombat(full, CombatEffects.empty(), visit.player().weaponPractice()));
        visit.location = location;
        visit.movementVersion++;
        visit.stopMovement();
        return true;
    }

    /**
     * Read whether the map start can receive the dead figure without changing either actor or area.
     * @param visit current exact dead figure
     * @param area original area of the visit, under the combat monitor
     * @return whether the start is walkable and unoccupied
     */
    boolean revivalStartFree(Visit visit, Area area) {
        return revivalCellFree(visit, area, area.map().start());
    }

    /**
     * Check that an exact current dead character may resume at the proposed cell.
     * @param visit defeated character under the area and visit monitors
     * @param area current area and occupancy
     * @param cell cell checked for legal return
     * @return whether the cell permits the revived character
     */
    boolean revivalCellFree(Visit visit, Area area, Cell cell) {
        return area.isCellOpen(cell) && placedNpcCells(area).noneMatch(cell::equals)
                && areaVisits(visit).stream().noneMatch(other -> other != visit && other.location().cell().equals(cell));
    }

    /**
     * Publish partial recovery in place after the combat service consumes the exact authorized recall.
     * @param visit original defeated beneficiary at the validated cell
     */
    void reviveHere(Visit visit) {
        CombatVitals before = visit.player().combatVitals();
        CombatVitals restored = before.withValues(Math.max(1, before.healthLimit() / 4), before.energy());
        visit.stopMovement();
        visit.movementVersion++;
        publishCombat(visit, restored, CombatEffects.empty());
    }

    /**
     * Verify the visit still authorizes a request and return its location.
     * @param visit server-side visit token from the original entry or restoration
     * @return location of the active visit
     * @throws IllegalStateException if the token was replaced, left or belongs to an unloaded area
     */
    public synchronized PlayerLocation requireCurrent(Visit visit) {
        if (active.get(visit.playerId()) == visit && visit.areaActive()) {
            return visit.location();
        }
        remove(visit);
        throw new IllegalStateException("Player visit is no longer active: " + visit.playerId());
    }

    /**
     * Replace the current route from the last confirmed cell.
     * @param visit current server-side visit token
     * @param target requested destination
     * @param gait speed for the new route
     * @param nowNanos current reading of the monotonic server clock, in nanoseconds
     * @return the result of the bounded route search
     * @throws IllegalStateException if the visit is no longer active
     * @throws NullPointerException if the destination or gait is null
     */
    public MoveResult requestMove(Visit visit, Cell target, Gait gait, long nowNanos) {
        return requestMove(visit, target, gait, nowNanos, ignored -> true);
    }

    /**
     * Replace the route while admitting only cells released by this caller's world knowledge.
     * @param visit current visit
     * @param target requested destination
     * @param gait speed for the new route
     * @param nowNanos monotonic server clock
     * @param known policy covering cells a proposed route may search
     * @return result from the server route search
     * @throws IllegalStateException if the visit is no longer active
     */
    MoveResult requestMove(Visit visit, Cell target, Gait gait, long nowNanos, Predicate<Cell> known) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(gait, "gait");
        Area area = areaOf(visit);
        synchronized (area) {
            Cell start;
            Set<Cell> occupied;
            synchronized (this) {
                start = requireCurrent(visit).cell();
                if (ending(area) || visit.ammunitionPending()) {
                    return MoveResult.UNREACHABLE;
                }
                visit.stopMovement();
                if (!visit.player().combatVitals().alive() || visit.player().carryingLoad().stepNanos(gait) == 0) {
                    return MoveResult.UNREACHABLE;
                }
                if (start.equals(target)) {
                    return MoveResult.ACCEPTED;
                }
                occupied = areaVisits(visit).stream()
                        .map(other -> other.location().cell())
                        .collect(Collectors.toCollection(HashSet::new));
            }
            placedNpcCells(area).forEach(occupied::add);
            var search = GridMovement.route(start, target,
                    cell -> known.test(cell) && area.isCellOpen(cell, visit.playerId()) && !occupied.contains(cell));
            synchronized (this) {
                requireCurrent(visit);
                if (ending(area)) {
                    return MoveResult.UNREACHABLE;
                }
                if (search.isEmpty()) {
                    return MoveResult.SEARCH_LIMIT;
                }
                Deque<Cell> route = search.orElseThrow();
                if (route.isEmpty()) {
                    return MoveResult.UNREACHABLE;
                }
                visit.movement = new Movement(route, gait, nowNanos);
                return MoveResult.ACCEPTED;
            }
        }
    }

    /**
     * Cancel the current route and keep the last confirmed cell.
     * @param visit current server-side visit token
     * @throws IllegalStateException if the visit is no longer active
     */
    public void stop(Visit visit) {
        synchronized (areaOf(visit)) {
            requireCurrent(visit);
            visit.stopMovement();
        }
    }

    /**
     * Confirm at most one due step if that cell is still usable, or stop when blocked.
     * @param visit current server-side visit token
     * @param nowNanos reading of the same monotonic clock used to request the route
     * @return the confirmed player location after this call
     * @throws IllegalStateException if the visit is no longer active
     */
    public PlayerLocation advance(Visit visit, long nowNanos) {
        Area area = areaOf(visit);
        synchronized (area) {
            PlayerLocation current = requireCurrent(visit);
            Movement move = visit.movement;
            if (ending(area) || !visit.player().combatVitals().alive() || move == null) {
                return current;
            }
            long interval = visit.player().carryingLoad().stepNanos(move.gait());
            if (interval == 0 || nowNanos - move.lastStepNanos() < interval) {
                return current;
            }
            Cell next = move.route().getFirst();
            boolean open = area.isCellOpen(next, visit.playerId()) && placedNpcCells(area).noneMatch(next::equals);
            synchronized (this) {
                requireCurrent(visit);
                if (ending(area) || !open || areaVisits(visit).stream().anyMatch(other -> other.location().cell().equals(next))) {
                    visit.stopMovement();
                    return current;
                }
                var stride = visit.stride;
                visit.stride = new Stride(move.gait(), stride == null ? nowNanos : stride.started(), nowNanos + interval);
                PlayerLocation location = recordCell(visit, next);
                move.route().removeFirst();
                visit.movement = move.route().isEmpty() ? null : new Movement(move.route(), move.gait(), nowNanos);
                return location;
            }
        }
    }

    /**
     * Publish a confirmed cell and mark actual movement for channel checks.
     * @param visit current token under the area monitor
     * @param cell confirmed cell in the current area
     * @return updated location
     */
    private PlayerLocation recordCell(Visit visit, Cell cell) {
        var location = new PlayerLocation(visit.location().areaId(), cell);
        Cell previous = visit.location().cell();
        if (!previous.equals(cell)) {
            visit.heading = Math.atan2(cell.x() - previous.x(), previous.y() - cell.y());
        }
        visit.player().recordLocation(location);
        visit.location = location;
        visit.movementVersion++;
        return location;
    }

    /**
     * Confirm that an intervention can place an actor on the requested legal open cell.
     * @param visit exact controlling wizard visit
     * @param area current area while held by the operation
     * @param cell selected destination
     * @param ignoreWizard whether this wizard's own cell can remain the destination
     * @return whether the destination is available without displacing an actor
     */
    synchronized boolean wizardCell(Visit visit, Area area, Cell cell, boolean ignoreWizard) {
        requireCurrent(visit);
        return area.isCellOpen(cell, ignoreWizard ? visit.playerId() : null)
                && !occupiedByPlayer(visit.location().areaId(), cell, ignoreWizard ? visit : null)
                && placedNpcCells(area).noneMatch(cell::equals);
    }

    /**
     * Publish the wizard's already booked location and stop the former movement path.
     * @param visit exact current wizard visit
     * @param position confirmed destination within the current area
     * @param ownership original committed equipment and its new snapshot version
     */
    synchronized void publishWizardPosition(Visit visit, Cell position, Player.Ownership ownership) {
        requireCurrent(visit);
        visit.stopMovement();
        visit.player().publishOwnership(ownership);
        recordCell(visit, position);
    }

    /**
     * List active participants in one area at the time of the query.
     * @param areaId selected area
     * @return read-only list of player IDs
     */
    public synchronized List<String> participants(AreaId areaId) {
        removeUnloadedVisits();
        return byArea.getOrDefault(areaId, Map.of()).values().stream()
                .filter(Visit::areaActive)
                .map(Visit::playerId)
                .toList();
    }

    /** Discard unloaded visits while holding the registry monitor. */
    private void removeUnloadedVisits() {
        active.values().stream().filter(visit -> !visit.areaActive()).toList().forEach(this::remove);
    }

    /**
     * Remove a departed or replaced visit from its area index under the registry monitor.
     * @param visit former active visit
     */
    private void removeFromArea(Visit visit) {
        AreaId areaId = visit.location().areaId();
        Map<String, Visit> members = byArea.get(areaId);
        members.remove(visit.playerId(), visit);
        if (members.isEmpty()) {
            byArea.remove(areaId);
        }
    }

    /**
     * Find a visit's area without waiting on the directory or opening storage.
     * @param visit token presented by the caller
     * @return original live area to lock and subsequently validate
     * @throws IllegalStateException if the original area has been unloaded
     */
    private Area areaOf(Visit visit) {
        return visit.reference.reference().orElseThrow(() -> {
            remove(visit);
            return new IllegalStateException("Player visit is no longer active: " + visit.playerId());
        });
    }

    /**
     * Capture the people currently admitted through the same area load as the receiver.
     * @param visit current observing visit
     * @return immutable list of exact visits, including the receiver
     * @throws IllegalStateException if the observing visit is stale
     */
    synchronized List<ObservedPlayer> observing(Visit visit) {
        var location = requireCurrent(visit);
        return byArea.get(location.areaId()).values().stream()
                .filter(member -> member.reference == visit.reference)
                .map(member -> new ObservedPlayer(member, member.player.name(), member.location().cell(),
                        member.player.ownership().possessions(), member.player.career()
                                .map(career -> career.profession().name()).orElse(""), member.player.combatVitals().alive(),
                        member.stride, member.heading))
                .toList();
    }

    /**
     * Private server observation facts captured while the exact members are current.
     * @param visit exact identity for this appearance
     * @param name display label
     * @param cell confirmed position
     * @param possessions confirmed source holdings read under the area monitor
     * @param vocation confirmed permanent class code or empty
     * @param alive whether the confirmed player is alive
     * @param stride last confirmed continuous gait, or null without an active stride
     * @param heading last confirmed movement facing
     */
    record ObservedPlayer(Visit visit, String name, Cell cell, Possessions possessions, String vocation, boolean alive,
                          Stride stride, double heading) { }

    /**
     * Confirmed continuous gait on the monotonic movement clock.
     * @param gait server-confirmed gait
     * @param started first confirmed step in this route, in nanoseconds
     * @param until end of the last confirmed step's movement interval, in nanoseconds
     */
    record Stride(Gait gait, long started, long until) { }

    /**
     * Collect other live visits in the same area while holding the registry monitor.
     * @param visit visitor requesting a move
     * @return snapshot of relevant visit tokens
     */
    private List<Visit> areaVisits(Visit visit) {
        return byArea.getOrDefault(visit.location().areaId(), Map.of()).values().stream()
                .filter(other -> other != visit && other.areaActive() && other.player().combatVitals().alive())
                .toList();
    }

    /**
     * Check confirmed occupancy while the destination area and registry monitors are held.
     * @param area destination area ID
     * @param cell cell candidate
     * @param ignored previous visit of the same player, if any
     * @return whether a different living current player occupies the cell
     */
    private boolean occupiedByPlayer(AreaId area, Cell cell, Visit ignored) {
        return byArea.getOrDefault(area, Map.of()).values().stream().anyMatch(occupant -> occupant != ignored
                && occupant.areaActive() && occupant.player.combatVitals().alive() && occupant.location().cell().equals(cell));
    }

    /**
     * Look up placed NPC cells under the area monitor.
     * @param area live area
     * @return current positions of the placed NPCs
     */
    private static Stream<Cell> placedNpcCells(Area area) {
        return area.npcs().stream().filter(Npc::blocksPlayers)
                .flatMap(npc -> npc.placement().stream())
                .map(Npc.Placement::position);
    }

    /**
     * Open the destination and resolve the handle for the current load of that area.
     * @param areaId canonical area address
     * @return shared handle cleared on unload
     * @throws IOException if there is no such restorable area or its snapshot is invalid
     */
    private ManagedObjectReference<Area> open(AreaId areaId) throws IOException {
        try {
            var zoneMapId = areaId.zoneMapId();
            if (zoneMapId.isPresent()) {
                worldMaps.openZone(zoneMapId.orElseThrow());
            }
            return objects.load(areaId.value(), Area.class).reference().orElseThrow();
        } catch (NoSuchFileException | ClassCastException unavailable) {
            throw new IOException("Area is unavailable: " + areaId.value(), unavailable);
        }
    }

    /**
     * Validate a player cell under the area monitor and publish its membership atomically.
     * @param player admitted player
     * @param location requested destination and position
     * @param area resolved area used for validation
     * @param reference shared handle for this load of the area
     * @param restoring whether to check that the saved position is still current
     * @param requireVacancy whether the position must be free of other players and NPCs
     * @return new, uniquely identified visit token
     * @throws IOException if the area was unloaded before admission
     * @throws IllegalArgumentException if the cell is outside the map, blocked, or the new player has different base attributes
     * @throws IllegalStateException if the player moved during restoration
     */
    private Visit admit(Player player, PlayerLocation location, Area area, ManagedObjectReference<Area> reference,
                        boolean restoring, boolean requireVacancy) throws IOException {
        return admit(player, location, area, reference, restoring, requireVacancy, false);
    }

    /**
     * Validate the exact saved area and move to a checked fallback only where authorized.
     * @param player admitted player
     * @param location requested destination and position
     * @param area resolved area used for validation
     * @param reference shared handle for this load
     * @param restoring whether to check that the saved position is current
     * @param requireVacancy whether the position must be free
     * @param recoverOccupied whether an occupied confirmed arrival can recover nearby
     * @return newly authorized visit
     * @throws IOException if the area unloads before admission
     */
    private Visit admit(Player player, PlayerLocation location, Area area, ManagedObjectReference<Area> reference,
                        boolean restoring, boolean requireVacancy, boolean recoverOccupied) throws IOException {
        Cell cell = location.cell();
        if (!requireVacancy && !area.map().contains(cell)) {
            throw new IllegalArgumentException("Cell outside " + location.areaId().value() + ": " + cell);
        }
        var visit = new Visit(Id.normalize(PersistenceId.getId(player)), player, location, reference);
        for (;;) {
            Visit before;
            synchronized (this) {
                before = active.get(visit.playerId());
            }
            // Never wait on an earlier visit or an area while holding the registry monitor.
            synchronized (before == null ? visit : before) {
                synchronized (area) {
                    if (ending(area)) {
                        throw new IllegalArgumentException("Area is ending: " + location.areaId().value());
                    }
                    if (reference.reference().isEmpty()) {
                        throw new IOException("Area was unloaded: " + location.areaId().value());
                    }
                    boolean originalOpen = area.isCellOpen(cell, visit.playerId());
                    if (!originalOpen && !requireVacancy) {
                        throw new IllegalArgumentException("Cell blocked by terrain or gate in "
                                + location.areaId().value() + ": " + cell);
                    }
                    Player.Ownership previous = before == null ? null : before.player.ownership();
                    boolean compatible = previous == null || previous.snapshotVersion() == 0
                            || player.sameOwnershipBasis(before.player);
                    synchronized (this) {
                        if (before != active.get(visit.playerId())) {
                            continue;
                        }
                        if (before != null && before.ammunitionPending()) {
                            throw new IOException("Projectile booking needs verification before another admission");
                        }
                        if (!compatible) {
                            throw new IllegalArgumentException("Player attributes changed since the active booking: "
                                    + visit.playerId());
                        }
                        if (restoring && player.location().filter(location::equals).isEmpty()) {
                            throw new IllegalStateException("Player location changed during restoration: " + visit.playerId());
                        }
                        if (requireVacancy) {
                            boolean occupied = occupiedByPlayer(location.areaId(), cell, before)
                                    || placedNpcCells(area).anyMatch(cell::equals);
                            if (!originalOpen || recoverOccupied && occupied) {
                                Cell recovery = arrivalRecoveryCell(area, location, before);
                                visit.location = new PlayerLocation(location.areaId(), recovery);
                            } else if (occupied) {
                                throw new IllegalArgumentException("Saved arrival cell occupied: " + location);
                            }
                        }
                        return area.publishWhileValidated(() -> {
                            if (previous != null && previous.snapshotVersion() > player.ownership().snapshotVersion()) {
                                player.publishOwnership(previous);
                            }
                            ConfirmedCombat confirmed = confirmedCombat.get(visit.playerId());
                            if (confirmed == null) {
                                player.recordLocation(visit.location());
                            } else {
                                player.recordActivity(visit.location(), confirmed.vitals(), confirmed.effects());
                                player.publishWeaponPractice(confirmed.practice());
                            }
                            removeUnloadedVisits();
                            Visit former = active.put(visit.playerId(), visit);
                            if (former != null && !former.location().areaId().equals(location.areaId())) {
                                removeFromArea(former);
                            }
                            byArea.computeIfAbsent(location.areaId(), ignored -> new LinkedHashMap<>())
                                    .put(visit.playerId(), visit);
                            return visit;
                        }).orElseThrow(() -> new IllegalArgumentException(
                                "Area is ending: " + location.areaId().value()));
                    }
                }
            }
        }
    }

    /**
     * Find a bounded fallback when a confirmed arrival cell became blocked or was removed.
     * The old receipt stays exact. Only the new visit's cell changes.
     * @param area current definition of the committed public destination
     * @param saved stored location with the original area address
     * @param before prior visit of this player, excluded from occupancy
     * @return checked nearby or authored entry cell in the same zone
     * @throws IllegalArgumentException if every recovery candidate is blocked or occupied
     */
    private Cell arrivalRecoveryCell(Area area, PlayerLocation saved, Visit before) {
        return availableArrival(area, arrivalAlternatives(area, saved.cell()))
                .filter(candidate -> !occupiedByPlayer(saved.areaId(), candidate, before))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("No available arrival cell in " + saved.areaId().value()));
    }

    /**
     * Check the original private-run arrival and its bounded alternatives in a detached restored area.
     * @param area restored zone or instance with its effective gates and NPCs
     * @param original confirmed arrival or return position
     * @param character exact character whose personal gates may open the original cell
     * @return whether the current area has a usable cell before admitting any live player
     */
    public static boolean hasPrivateArrival(Area area, Cell original, String character) {
        synchronized (area) {
            return area.isCellOpen(original, character) && placedNpcCells(area).noneMatch(original::equals)
                    || availableArrival(area, arrivalAlternatives(area, original)).findFirst().isPresent();
        }
    }

    /**
     * List the bounded alternatives in the same order used for runtime arrival recovery.
     * @param area effective destination, including named entries
     * @param cell original saved position
     * @return neighboring cells followed by start and authored entries
     */
    private static Stream<Cell> arrivalAlternatives(Area area, Cell cell) {
        var adjacent = List.of(new Cell(cell.x(), cell.y() - 1), new Cell(cell.x() + 1, cell.y()),
                new Cell(cell.x(), cell.y() + 1), new Cell(cell.x() - 1, cell.y()));
        var entries = area.map().entries().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue);
        return Stream.concat(Stream.concat(adjacent.stream(), Stream.of(area.map().start())), entries);
    }

    /**
     * Apply the terrain, gate and NPC checks common to live recovery and offline return checks.
     * @param area effective restored public zone
     * @param candidates ordered original or fallback locations
     * @return candidates that are open and free of NPCs
     */
    private static Stream<Cell> availableArrival(Area area, Stream<Cell> candidates) {
        var occupied = placedNpcCells(area).collect(Collectors.toSet());
        return candidates.filter(area::isCellOpen).filter(candidate -> !occupied.contains(candidate));
    }

    /**
     * Short server-side possession workflow under one current visit and its area.
     * @param <T> operation result type
     */
    @FunctionalInterface
    interface VisitAction<T> {
        /**
         * Execute against the current admitted player and confirmed position.
         * @param player admitted player
         * @param area current live area
         * @param location confirmed player location
         * @return operation result
         * @throws IOException if the operation cannot complete
         */
        T apply(Player player, Area area, PlayerLocation location) throws IOException;
    }

    /** Outcome of requesting a movement route. */
    public enum MoveResult {
        /** The target is already reached or the route has been planned. */
        ACCEPTED,
        /** The target is blocked or there is no usable route. */
        UNREACHABLE,
        /** The search exhausted its work budget before finding a route. */
        SEARCH_LIMIT
    }

    /**
     * Pending movement owned by a visit and guarded by the area monitor.
     * @param route remaining cells in order, always nonempty while pending
     * @param gait step interval for the route
     * @param lastStepNanos monotonic time of the request or most recent confirmed step
     */
    private record Movement(Deque<Cell> route, Gait gait, long lastStepNanos) {
    }

    /** Server-side token for one successful admission to an area. */
    @Getter
    @Accessors(fluent = true)
    public static final class Visit {
        /** Runtime identity used to bind pending actions and responses to this admission. */
        @Getter(AccessLevel.PACKAGE)
        private final UUID token = UUID.randomUUID();
        /** Canonical address of the admitted player. */
        private final String playerId;
        /** Most recent confirmed location, visible to readers of this token. */
        private volatile PlayerLocation location;
        /** Admitted player whose snapshot receives the confirmed location. */
        @Getter(AccessLevel.PACKAGE)
        private final Player player;
        /** Managed handle for this load of the area. */
        @Getter(AccessLevel.NONE)
        private final ManagedObjectReference<Area> reference;
        /** Direct trade reservation owned by this exact active token. */
        @Getter(AccessLevel.NONE)
        private volatile TradeHold tradeHold;
        /** Exact due projectile booking being verified before another control or player write. */
        @Setter(AccessLevel.PACKAGE)
        private volatile boolean ammunitionPending;
        /** Current runtime route, guarded by the area monitor. */
        @Getter(AccessLevel.NONE)
        private Movement movement;
        /** Last confirmed gait and interval, guarded by the area monitor. */
        @Getter(AccessLevel.NONE)
        private Stride stride;
        /** Facing from the last confirmed movement, guarded by the area monitor. */
        @Getter(AccessLevel.NONE)
        private double heading;
        /** First clock step this admission may join while the account scheduler is catching up. */
        @Getter(AccessLevel.PACKAGE)
        private long firstCombatStep = -1;
        /** Count of confirmed movement steps while this token remains current. */
        @Getter(AccessLevel.PACKAGE)
        private long movementVersion;
        /** Up to one second for the first view confirmation. */
        private static final long VIEW_BUDGET = 20;
        /** Three seconds of NPC grace after the first view or its deadline. */
        private static final long ARRIVAL_REST = 60;
        /** Explicit trip protection on this exact visit, guarded by its area monitor. */
        @Getter(AccessLevel.NONE)
        private long protectedUntil;
        /** Pending first view deadline, zero after it has been confirmed. */
        @Getter(AccessLevel.NONE)
        private long arrivalViewDeadline;

        /** Discard both the pending route and the last confirmed movement animation. */
        private void stopMovement() {
            movement = null;
            stride = null;
        }

        /**
         * Schedule a bounded grace period, including the first-view budget.
         * @param step arrival step
         */
        void grantArrival(long step) {
            arrivalViewDeadline = step + VIEW_BUDGET;
            protectedUntil = arrivalViewDeadline + ARRIVAL_REST;
        }

        /**
         * Confirm the first current view and anchor the remaining grace.
         * @param step current world step
         */
        void confirmArrivalView(long step) {
            if (arrivalViewDeadline > step) {
                protectedUntil = step + ARRIVAL_REST;
            }
            arrivalViewDeadline = 0;
        }

        /** Remove arrival protection when this visit takes part in combat. */
        void breakArrival() {
            protectedUntil = 0;
            arrivalViewDeadline = 0;
        }

        /**
         * Check whether a normal NPC may begin targeting this arrival.
         * @param step current simulation step
         * @return whether the arrival grace still applies
         */
        boolean hasArrivalRest(long step) {
            return step < protectedUntil;
        }


        /**
         * Create a distinct token for the admission.
         * @param playerId canonical player address
         * @param player admitted player
         * @param location accepted location
         * @param reference current area handle
         */
        private Visit(String playerId, Player player, PlayerLocation location, ManagedObjectReference<Area> reference) {
            this.playerId = playerId;
            this.player = player;
            this.location = location;
            this.reference = reference;
        }

        /**
         * Set account simulation admission under this area's registry monitor.
         * @param step current nonnegative world step
         */
        void firstCombatStep(long step) {
            firstCombatStep = Math.max(0, step);
        }

        /**
         * Inspect the load which admitted this visit without reloading the area.
         * @return whether the area remains managed through the original handle
         */
        private boolean areaActive() {
            return reference.reference().isPresent();
        }
    }
}
