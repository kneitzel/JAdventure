package de.jadventure.application.world;

import de.jadventure.application.cluster.ClusterAccess.Assignment;
import de.jadventure.business.world.GameObject;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.application.world.PlayerVisits.TravelArrival;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Transition;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.business.world.quest.VisitorCondition;
import de.jadventure.business.world.trade.Wallet;
import de.jadventure.business.world.travel.ClusterJourney;
import de.jadventure.business.world.travel.Passage;
import de.jadventure.business.world.travel.TravelJournal;
import de.jadventure.business.world.travel.TravelJournal.Order;
import de.jadventure.business.world.travel.TravelJournal.PassageBooking;
import de.jadventure.business.world.travel.TravelJournal.Receipt;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Confirm travel from an exact active visit through authored public exits.
 *
 * <p>Use a stable order ID to submit a journey. The service checks that the current player can use the exit, preserves
 * the original result on retry and coordinates departure and arrival with the active visit registry. Cluster departures
 * also persist an exact cross-node journey so the assigned destination can admit the confirmed arrival.</p>
 *
 * <p>{@link RunService} owns private entry and return. {@link PlayerVisits} owns the admission and release of the
 * original and arriving visits.</p>
 */
@Singleton
public final class TravelService {
    /** Maximum interval between a checked route preview and a new booking. */
    private static final Duration QUOTE_LIFE = Duration.ofSeconds(30);
    /** Current membership and movement authority. */
    private final PlayerVisits visits;
    /** Source effects and arrival grace. */
    private final CombatService combat;
    /** Versioned atomic player and journey snapshots. */
    private final Persistence persistence;
    /** Unconfirmed local departure drafts, one per owner and bound to an exact visit. */
    private final Map<String, QuotedPassage> quotes = new ConcurrentHashMap<>();

    /**
     * List bounded named exits from the exact confirmed departure cell.
     * @param visit current authorized figure
     * @return public routes whose approach is complete, before any fare or eligibility decision
     * @throws IOException if the current visit cannot be resolved
     */
    public List<Exit> exits(Visit visit) throws IOException {
        return visits.duringVisit(visit, (player, area, point) -> {
            if (!player.combatVitals().alive() || combat.inCombat(visit)) {
                return List.of();
            }
            return area.map().transitions().values().stream().filter(exit -> exit.source().equals(point.cell()))
                    .sorted(java.util.Comparator.comparing(Transition::name)).limit(32)
                    .map(exit -> new Exit(point.areaId().value() + "/" + exit.name(), exit.destination().value(), exit.entry())).toList();
        });
    }

    /**
     * Public route positioned at the already confirmed current cell.
     * @param route authoritative departure identity given to preview
     * @param destination public destination area name
     * @param entry configured destination entrance name
     */
    public record Exit(String route, String destination, String entry) { }

    /**
     * Reuse existing world, combat and storage authorities.
     * @param visits authoritative visits
     * @param combat authoritative logical combat clock
     * @param persistence world snapshot service
     */
    public TravelService(PlayerVisits visits, CombatService combat, Persistence persistence) {
        this.visits = visits;
        this.combat = combat;
        this.persistence = persistence;
    }

    /**
     * Preview an authored single-server route with its exact candidate arrival and price.
     * @param source active authorized traveler
     * @param order exact original route and order planned for confirmation
     * @param now authoritative decision time
     * @param groups current confirmed memberships
     * @return the private fare, departure, arrival and exclusive confirmation deadline
     * @throws IOException if a required world or personal snapshot cannot be read
     * @throws IllegalArgumentException if the route, funds, access or candidate arrival is unavailable
     */
    public Preview preview(Visit source, Order order, Instant now, Map<String, String> groups) throws IOException {
        synchronized (source) {
            if (persistence.cluster().isPresent() || journal(source.playerId()).receipt(order.id()).isPresent()) {
                throw new IllegalArgumentException("TRAVEL_UNAVAILABLE");
            }
            var origin = visits.duringVisit(source, (player, area, point) -> {
                var exit = area.map().transitions().get(order.transition());
                if (!point.areaId().equals(order.source()) || exit == null || !exit.source().equals(point.cell())
                        || exit.destination().equals(point.areaId())
                        || !area.isCellOpen(point.cell(), source.playerId()) || !combat.trainingAvailable(source)) {
                    throw new IllegalArgumentException("TRAVEL_UNAVAILABLE");
                }
                var terms = exit.passage().orElseThrow(() -> new IllegalArgumentException("TRAVEL_UNAVAILABLE"));
                return new Departure(point, exit, access(source, terms, now, groups));
            });
            var arrival = visits.previewTravelArrival(source, origin.exit())
                    .orElseThrow(() -> new IllegalArgumentException("TRAVEL_UNAVAILABLE"));
            var passage = new PassageBooking(source.token(), origin.location(), arrival.entry(), arrival.alternative(),
                    origin.exit().passage().orElseThrow().price());
            var preview = new Preview(UUID.randomUUID(), order, passage, arrival.location(), now.plus(QUOTE_LIFE));
            quotes.values().removeIf(issued -> !now.isBefore(issued.preview().until()));
            quotes.put(source.playerId(), new QuotedPassage(source, source.movementVersion(), origin, arrival, preview));
            return preview;
        }
    }

    /**
     * Confirm a new public journey or replay its original receipt without changing the present visit.
     * @param source current authenticated authority, either before or after the original journey
     * @param order exact original or new player order
     * @param step current server simulation step
     * @param now wall time of this decision
     * @return current or replacement visit and the original receipt if the order committed
     * @throws IOException if a required snapshot or destination cannot be loaded or committed
     * @throws IllegalStateException if the visit is stale or combat history is not available at this step
     * @throws IllegalArgumentException if this order UUID already names a different request
     */
    public Result submit(Visit source, Order order, long step, Instant now) throws IOException {
        return submit(source, order, step, now, Map.of());
    }

    /**
     * Confirm a journey using a detached view of current group membership for any due source effects.
     * @param source current authenticated authority
     * @param order exact original or new player order
     * @param step current server simulation step
     * @param now wall time of this decision
     * @param groups confirmed membership by canonical character address
     * @return current or replacement visit and its durable receipt if any
     * @throws IOException if a required snapshot or destination cannot be loaded or committed
     * @throws IllegalStateException if the visit is stale or the combat step cannot be reached
     * @throws IllegalArgumentException if the order ID refers to a different journey
     */
    public Result submit(Visit source, Order order, long step, Instant now, Map<String, String> groups) throws IOException {
        return submit(source, order, null, step, now, groups);
    }

    /**
     * Confirm a public route with the exact displayed preview when required by its terms.
     * @param source currently authorized visit
     * @param order exact original or new player order
     * @param previewId exact server preview identity, absent for ordinary free travel
     * @param step current server simulation step
     * @param now authoritative decision time
     * @param groups confirmed membership by character address
     * @return original receipt or result of the confirmed local travel
     * @throws IOException if a store decision or original result is unreadable
     * @throws IllegalArgumentException if the route terms or original order cannot be confirmed
     */
    public Result submit(Visit source, Order order, UUID previewId, long step, Instant now, Map<String, String> groups) throws IOException {
        var membership = Map.copyOf(groups);
        synchronized (source) {
            visits.requireCurrent(source);
            TravelJournal journal = journal(source.playerId());
            var previous = journal.receipt(order.id());
            if (previous.isPresent()) {
                var receipt = previous.orElseThrow();
                if (!receipt.order().equals(order)) {
                    throw new IllegalArgumentException("TRAVEL_ORDER_CONFLICT");
                }
                visits.requireCurrent(source);
                return new Result(source, previous);
            }
            if (!visits.requireCurrent(source).areaId().equals(order.source())) {
                return new Result(source, Optional.empty());
            }
            var exit = visits.map(source).transitions().get(order.transition());
            if (exit == null) {
                return new Result(source, Optional.empty());
            }
            if (exit.passage().isPresent()) {
                return submitPassage(source, order, previewId, exit, journal, step, now, membership);
            }
            if (previewId != null) {
                throw new IllegalArgumentException("TRAVEL_QUOTE_REQUIRED");
            }
            Visit arrival = visits.travel(source, exit, combat, step, now, membership, (player, location, area) ->
                    book(player, source.playerId(), journal, new Receipt(order, location, now)));
            return arrival == null ? new Result(source, Optional.empty())
                    : new Result(arrival, Optional.of(new Receipt(order, arrival.location(), now)));
        }
    }

    /**
     * Revalidate a live draft and atomically book exactly its selected arrival and debit.
     * @param source active traveler
     * @param order exact previously previewed route
     * @param previewId exact server identity from the displayed route preview
     * @param exit current authored transition
     * @param journal already authorized original travel history
     * @param step current combat step
     * @param now authoritative decision time
     * @param groups current confirmed membership snapshot
     * @return original visit on failed arrival or replacement visit with its exact original result
     * @throws IOException if a required snapshot or booking cannot be read or committed
     * @throws IllegalArgumentException if the route, quote, combat, funds or access changed
     */
    private Result submitPassage(Visit source, Order order, UUID previewId, Transition exit, TravelJournal journal, long step,
                                 Instant now, Map<String, String> groups) throws IOException {
        var quote = quotes.get(source.playerId());
        if (quote == null || quote.visit() != source || !quote.preview().order().equals(order) || !quote.preview().id().equals(previewId)
                || !now.isBefore(quote.preview().until()) || source.movementVersion() != quote.movement()
                || !exit.equals(quote.departure().exit())) {
            throw new IllegalArgumentException("TRAVEL_QUOTE_REQUIRED");
        }
        var passage = quote.preview().passage();
        var next = new Receipt(order, quote.preview().arrival(), now, Optional.of(passage));
        Visit arrival;
        try {
            arrival = visits.travel(source, exit, quote.arrival(), combat, step, now, groups, (player, location, destination) -> {
                if (source.movementVersion() != quote.movement() || !visits.requireCurrent(source).equals(passage.departure())
                        || !combat.trainingAvailable(source) || !location.equals(next.arrival())) {
                    throw new IllegalArgumentException("TRAVEL_UNAVAILABLE");
                }
                var access = access(source, exit.passage().orElseThrow(), now, groups);
                if (!quote.departure().access().matches(access)) {
                    throw new IllegalArgumentException("TRAVEL_QUOTE_REQUIRED");
                }
                if (passage.fare() == 0) {
                    return book(player, source.playerId(), journal, next);
                }
                var paid = access.wallet().withBalance(access.wallet().balance() - passage.fare());
                return book(player, source.playerId(), journal, next, paid);
            });
        } catch (IllegalArgumentException | UncertainCommit rejected) {
            quotes.remove(source.playerId(), quote);
            throw rejected;
        }
        quotes.remove(source.playerId(), quote);
        if (arrival == null) {
            return new Result(source, Optional.empty());
        }
        return new Result(arrival, Optional.of(next));
    }

    /**
     * Resolve the same personal access facts and wallet for a preview and its confirmation.
     * @param source exact traveler of the local route
     * @param passage immutable current route terms
     * @param now authoritative time for the barter reservation
     * @param groups confirmed membership available to this decision
     * @return exact private inputs accepted by the route
     * @throws IOException if saved standing or currency cannot be read
     * @throws IllegalArgumentException if access or the required fare is unavailable
     */
    private PassageAccess access(Visit source, Passage passage, Instant now, Map<String, String> groups) throws IOException {
        String group = passage.groupRequired() ? groups.get(source.playerId()) : null;
        if ((passage.groupRequired() && group == null) || visits.tradeHold(source, now) != null) {
            throw new IllegalArgumentException("TRAVEL_ACCESS_REQUIRED");
        }
        VisitorCondition.Facts facts = null;
        if (passage.condition().isPresent()) {
            var condition = passage.condition().orElseThrow();
            facts = persistence.questBook(source.playerId()).facts(condition.faction());
            if (condition.evaluate(facts) != VisitorCondition.Outcome.PASSED) {
                throw new IllegalArgumentException("TRAVEL_ACCESS_REQUIRED");
            }
        }
        var balance = wallet(source.playerId().substring("player:".length()));
        if (balance.balance() < passage.price()) {
            throw new IllegalArgumentException("TRAVEL_FUNDS_REQUIRED");
        }
        return new PassageAccess(group, facts, balance);
    }

    /**
     * Personal authorization and balance inputs checked twice for this route.
     * @param group confirmed group key when the route requires one
     * @param facts private qualifying faction facts when required
     * @param wallet exact confirmed balance and snapshot version
     */
    private record PassageAccess(String group, VisitorCondition.Facts facts, Wallet wallet) {
        /**
         * Compare restored wallet values and authorization rather than Java object identity.
         * @param other another private set of confirmed passage facts
         * @return whether the quote still has exactly the same preconditions
         */
        boolean matches(PassageAccess other) {
            return java.util.Objects.equals(group, other.group) && java.util.Objects.equals(facts, other.facts)
                    && wallet.version() == other.wallet.version() && wallet.balance() == other.wallet.balance();
        }
    }

    /**
     * Source inputs captured under the traveler's current visit before checking the destination.
     * @param location confirmed original departure
     * @param exit original map transition
     * @param access exact personal access inputs
     */
    private record Departure(PlayerLocation location, Transition exit, PassageAccess access) { }

    /**
     * Exact authority captured for a preview, invalidated on movement or admission replacement.
     * @param visit active visit when previewed
     * @param movement source's original confirmed movement count
     * @param departure original route and source constraints
     * @param arrival selected named arrival and whether it was an alternative
     * @param preview immutable shown fare and expiry
     */
    private record QuotedPassage(Visit visit, long movement, Departure departure, TravelArrival arrival, Preview preview) { }

    /**
     * Private read-only projection of an original travel quote.
     * @param id server-assigned identity of this exact shown price and arrival
     * @param order caller's exact original request
     * @param passage checked original departure and quoted fare
     * @param arrival exact chosen destination cell
     * @param until exclusive expiry of this preview
     */
    public record Preview(UUID id, Order order, PassageBooking passage, PlayerLocation arrival, Instant until) { }

    /** Confirmed cluster travel price in smallest currency units. */
    public static final long CLUSTER_PRICE = 1;

    /**
     * Book one paid departure and create a durable handoff to the current destination assignment.
     * @param source exact source visit
     * @param order original travel request
     * @param step current simulation step
     * @param now authoritative decision time
     * @param groups confirmed membership snapshot
     * @return original or new pending journey, when the request can be booked
     * @throws IOException if a confirmed checkout or existing receipt cannot be read or reconciled
     * @throws IllegalArgumentException if the route is unavailable or the request identity was reused
     */
    public ClusterJourney departCluster(Visit source, Order order, long step, Instant now, Map<String, String> groups)
            throws IOException {
        return visits.duringVisit(source, (player, area, point) -> {
            String playerId = PersistenceId.getId(player);
            String character = playerId.substring("player/".length());
            var journal = journal(playerId);
            var existing = journal.receipt(order.id());
            if (existing.isPresent()) {
                if (!existing.orElseThrow().order().equals(order)) {
                    throw new IllegalArgumentException("TRAVEL_ORDER_CONFLICT");
                }
                return clusterReceipt(character, order.id()).orElseThrow(() -> new IOException("Missing original cluster journey"));
            }
            if (!point.areaId().equals(order.source())) {
                throw new IllegalArgumentException("TRAVEL_UNAVAILABLE");
            }
            Transition exit = area.map().transitions().get(order.transition());
            if (exit == null || exit.passage().isPresent()) {
                throw new IllegalArgumentException("TRAVEL_UNAVAILABLE");
            }
            combat.beforeTravel(source, step, now, groups);
            visits.settleTravelSource(source, area, combat, now);
            point = visits.requireCurrent(source);
            if (!player.combatVitals().alive() || !point.cell().equals(exit.source()) || !area.isCellOpen(point.cell())) {
                throw new IllegalArgumentException("TRAVEL_UNAVAILABLE");
            }
            var cluster = persistence.cluster().orElseThrow();
            var target = cluster.assignment(exit.destination()).filter(Assignment::ready)
                    .orElseThrow(() -> new IllegalArgumentException("CLUSTER_DESTINATION_UNAVAILABLE"));
            var mapId = exit.destination().zoneMapId().orElseThrow(() -> new IllegalArgumentException("TRAVEL_UNAVAILABLE"));
            de.jadventure.business.world.area.Map destination = persistence.load(mapId.replace(':', '/'));
            var cell = destination.entry(exit.entry()).filter(destination.terrain()::isWalkable)
                    .orElseThrow(() -> new IllegalArgumentException("CLUSTER_DESTINATION_UNAVAILABLE"));
            var arrival = new PlayerLocation(exit.destination(), cell);
            if (visits.tradeHold(source, now) != null) {
                throw new IllegalArgumentException("TRAVEL_UNAVAILABLE");
            }
            player.publishOwnership(persistence.committedPlayer(player).ownership());
            Wallet wallet = wallet(character);
            if (wallet.balance() < CLUSTER_PRICE) {
                throw new IllegalArgumentException("TRAVEL_FUNDS_REQUIRED");
            }
            Instant departed = cluster.now();
            var journey = new ClusterJourney(order.id(), character, point, arrival, target.revision(), CLUSTER_PRICE, departed);
            try {
                var ownership = persistence.commitLocation(player, arrival,
                        List.of(journal.append(new Receipt(order, arrival, departed)), wallet.withBalance(wallet.balance() - CLUSTER_PRICE), journey));
                player.publishOwnership(ownership);
            } catch (IOException writeFailure) {
                Optional<ClusterJourney> proved;
                try {
                    proved = clusterReceipt(character, order.id());
                } catch (IOException unavailable) {
                    writeFailure.addSuppressed(unavailable);
                    visits.releaseClusterSource(source, area, combat);
                    throw new UncertainCommit(writeFailure);
                }
                if (proved.isEmpty()) {
                    throw writeFailure;
                }
                if (!proved.orElseThrow().attributes().equals(journey.attributes())) {
                    visits.releaseClusterSource(source, area, combat);
                    throw new UncertainCommit(writeFailure);
                }
                journey = proved.orElseThrow();
            }
            visits.releaseClusterSource(source, area, combat);
            return journey;
        });
    }

    /**
     * Read the caller's own original cluster disposition by its order.
     * @param character authorized durable character key
     * @param order exact original order
     * @return the owned original transit and latest disposition, if one exists
     * @throws IOException if a present receipt cannot be restored
     */
    public Optional<ClusterJourney> clusterReceipt(String character, UUID order) throws IOException {
        try {
            ClusterJourney receipt = persistence.load("cluster-journey/" + order);
            return receipt.character().equals(character) ? Optional.of(receipt) : Optional.empty();
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
    }

    /**
     * Find the latest cluster departure that still requires arrival or refund.
     * @param player authorized saved character
     * @return one unsettled departure, if present
     * @throws IOException if the current journal or journey cannot be read
     */
    public Optional<ClusterJourney> pendingCluster(Player player) throws IOException {
        String playerId = PersistenceId.getId(player);
        var latest = journal(playerId).latest();
        if (latest.isEmpty()) {
            return Optional.empty();
        }
        return clusterReceipt(playerId.substring("player/".length()), latest.orElseThrow().order().id())
                .filter(receipt -> receipt.state() == ClusterJourney.State.PENDING);
    }

    /**
     * Complete the same committed journey either on the destination or at the original source.
     * @param player authorized saved detached character
     * @param journey uncompleted original order
     * @return exact newly admitted visit
     * @throws IOException if the route or exact wallet booking cannot be confirmed
     */
    public Visit finishCluster(Player player, ClusterJourney journey) throws IOException {
        boolean refund = !persistence.cluster().orElseThrow().now().isBefore(journey.recoverAt());
        PlayerLocation intended = refund ? journey.source() : journey.arrival();
        player.recordLocation(intended);
        Visit visit = visits.restoreTransferArrival(player);
        try {
            var roots = new ArrayList<de.jadventure.business.world.GameObject>();
            roots.add(journey.complete(refund ? ClusterJourney.State.REFUNDED : ClusterJourney.State.ARRIVED, visit.location()));
            if (refund) {
                Wallet wallet = wallet(journey.character());
                roots.add(wallet.withBalance(Math.addExact(wallet.balance(), journey.cost())));
            }
            var ownership = persistence.commitLocation(player, visit.location(), roots);
            player.publishOwnership(ownership);
            return visit;
        } catch (IOException | RuntimeException failure) {
            visits.leave(visit);
            throw failure;
        }
    }

    /** Restore the ordinary shared wallet, with the existing zero starting balance. */
    private Wallet wallet(String character) throws IOException {
        try {
            return persistence.load("wallet/" + character);
        } catch (NoSuchFileException absent) {
            return new Wallet(character, 0);
        }
    }

    /**
     * Commit player and journal together, rereading durable state if acknowledgment fails.
     * @param player currently admitted character
     * @param playerId canonical character snapshot address
     * @param history last confirmed travel journal
     * @param next exact pending decision
     * @param roots additional checked snapshots belonging to a private entry or return
     * @return confirmed player snapshot version to publish
     * @throws IOException if a failed commit is confirmed or its outcome cannot be proved
     */
    Player.Ownership book(Player player, String playerId, TravelJournal history, Receipt next, GameObject... roots)
            throws IOException {
        var before = player.ownership();
        try {
            return persistence.commitTravel(player, next.arrival(), history.append(next), roots);
        } catch (IOException writeFailure) {
            Optional<Receipt> saved;
            Player committed;
            try {
                saved = journal(playerId).receipt(next.order().id());
                if (saved.isPresent()) {
                    committed = persistence.load(PersistenceId.getId(player));
                } else {
                    committed = null;
                }
            } catch (IOException | RuntimeException readFailure) {
                var uncertain = new UncertainCommit(writeFailure);
                uncertain.addSuppressed(readFailure);
                throw uncertain;
            }
            if (committed == null) {
                throw writeFailure;
            }
            var accepted = committed.ownership();
            if (saved.filter(next::equals).isEmpty()
                    || committed.location().filter(next.arrival()::equals).isEmpty()
                    || accepted.snapshotVersion() != before.snapshotVersion() + 1
                    || !player.sameOwnershipBasis(committed)) {
                throw new UncertainCommit(writeFailure);
            }
            return accepted;
        }
    }

    /**
     * Query a historical journey within the exact current owner's authority.
     * @param visit current authorized token
     * @param orderId original request UUID
     * @return stored result, if present
     * @throws IOException if the travel journal cannot be read
     * @throws IllegalStateException if the supplied visit is stale
     */
    public Optional<Receipt> receipt(Visit visit, UUID orderId) throws IOException {
        synchronized (visit) {
            visits.requireCurrent(visit);
            var result = journal(visit.playerId()).receipt(orderId);
            visits.requireCurrent(visit);
            return result;
        }
    }

    /**
     * Check that a saved side-zone location belongs to the newest confirmed journey.
     * @param player restored authenticated player
     * @param area desired public zone
     * @return whether the journal authorizes the location
     * @throws IOException if the journal cannot be read
     */
    public boolean ownsArrival(Player player, AreaId area) throws IOException {
        return journal(PersistenceId.getId(player)).latest().filter(receipt -> receipt.arrival().areaId().equals(area))
                .isPresent();
    }

    /**
     * Confirm the first authorized view following a journey.
     * @param visit current exact arrival token
     * @param step current simulation step
     * @throws IllegalStateException if the token is stale
     */
    public void confirmView(Visit visit, long step) {
        combat.confirmArrivalView(visit, step);
    }

    /**
     * Load the personal travel history, including the empty history used by old players.
     * @param playerId canonical player snapshot address
     * @return stored or empty travel journal
     * @throws IOException if the journal cannot be read
     */
    TravelJournal journal(String playerId) throws IOException {
        String name = playerId.substring("player/".length());
        try {
            return persistence.load("travel/" + name);
        } catch (NoSuchFileException absent) {
            return new TravelJournal(name);
        }
    }

    /** The store could not prove whether the character is still at the source. */
    public static final class UncertainCommit extends IOException {
        /** Serial version for the exception contract. */
        private static final long serialVersionUID = 1L;

        /**
         * Fence the old visit without misreporting a permanent failure.
         * @param writeFailure original failure to acknowledge the atomic write
         */
        UncertainCommit(IOException writeFailure) {
            super("Travel commit could not be reconciled", writeFailure);
        }
    }

    /**
     * Journey outcome and exact visit to use for later requests.
     * @param visit current authoritative token, replaced only on a fresh successful journey
     * @param receipt committed decision, absent on a rejected journey
     */
    public record Result(Visit visit, Optional<Receipt> receipt) {
    }
}
