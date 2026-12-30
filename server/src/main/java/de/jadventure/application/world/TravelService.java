package de.jadventure.application.world;

import de.jadventure.application.cluster.ClusterAccess.Assignment;
import de.jadventure.business.world.GameObject;
import de.jadventure.application.world.PlayerVisits.Visit;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map.Transition;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.player.PlayerLocation;
import de.jadventure.business.world.trade.Wallet;
import de.jadventure.business.world.travel.ClusterJourney;
import de.jadventure.business.world.travel.TravelJournal;
import de.jadventure.business.world.travel.TravelJournal.Order;
import de.jadventure.business.world.travel.TravelJournal.Receipt;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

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
    /** Current membership and movement authority. */
    private final PlayerVisits visits;
    /** Source effects and arrival grace. */
    private final CombatService combat;
    /** Versioned atomic player and journey snapshots. */
    private final Persistence persistence;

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
            Visit arrival = visits.travel(source, exit, combat, step, now, membership, (player, location, area) ->
                    book(player, source.playerId(), journal, new Receipt(order, location, now)));
            return arrival == null ? new Result(source, Optional.empty())
                    : new Result(arrival, Optional.of(new Receipt(order, arrival.location(), now)));
        }
    }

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
            if (exit == null) {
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
