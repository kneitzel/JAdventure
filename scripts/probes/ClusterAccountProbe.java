package de.jadventure.client;

import de.jadventure.application.world.CombatService;
import de.jadventure.application.world.ObjectManagement;
import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.PlayerVisits;
import de.jadventure.application.world.TradeService;
import de.jadventure.application.world.TravelService;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Instance;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.trade.Market;
import de.jadventure.business.world.trade.TradeReceipt;
import de.jadventure.business.world.trade.Wallet;
import de.jadventure.business.world.travel.ClusterJourney;
import de.jadventure.business.world.travel.TravelJournal;
import de.jadventure.data.world.DatabaseProfile;
import de.jadventure.data.world.JdbcAttributeStore;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.UUID;

/**
 * Verify that accounts and durable actions keep their authority through shared SQL handoffs.
 *
 * <p>Use the cluster validation script to start isolated nodes and select the probe phase.
 * The checks compare source and destination visits, transaction results and authority
 * at the original admission boundary. Handoff and recovery observations come from
 * actual account connections.</p>
 */
final class ClusterAccountProbe {
    /** Temporary password used only for newly created fixture accounts. */
    private static final String PASSWORD = "Local-fixture-P251";
    /** Evidence created only inside the wrapper's disposable working directory. */
    private static final Path RECORD = Path.of("order-and-owner");

    /** Run only the command-line cluster fixture entry point. */
    private ClusterAccountProbe() { }

    /**
     * Run a stage of the private local PostgreSQL acceptance probe.
     * @param args named stage and its independently allocated loopback ports
     * @throws Exception if a connection, booking or assertion fails
     */
    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "depart" -> {
                int west = Integer.parseInt(args[1]);
                int east = Integer.parseInt(args[2]);
                verifyAccountRevocation(west, east);
                depart(west, east);
            }
            case "depart-booking" -> depart(Integer.parseInt(args[1]), Integer.parseInt(args[2]));
            case "arrive" -> arrive(Integer.parseInt(args[1]), false);
            case "restore" -> arrive(Integer.parseInt(args[1]), true);
            case "fence" -> fence();
            case "refund" -> refund();
            case "lost-session" -> lostSession();
            default -> throw new IllegalArgumentException("Unknown cluster probe stage");
        }
    }

    /**
     * Prepare one actual paid cross-node journey while independently exercising the destination listener.
     * @param west first node port
     * @param east second node port
     * @throws Exception if a local account request or the original booking cannot complete
     */
    private static void depart(int west, int east) throws Exception {
        try (var source = AccountLink.personal(west); var independent = AccountLink.personal(east);
             var operator = open()) {
            String id = account(source, "traveler", "River Traveler", true);
            account(independent, "independent", "Independent", true);
            var baseline = expect(independent, op("frame"), "").getPlay();
            require(baseline.hasTerrain(), "the independently assigned public area accepts regular play");
            expect(independent, op("play").setPlay(Play.newBuilder().setAction("move").setX(2.5).setY(1.5)), "ACCEPTED");
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            boolean occupied = false;
            while (!occupied && System.nanoTime() < deadline) {
                Thread.sleep(25);
                occupied = expect(independent, op("frame"), "").getPlay().getActorsList().stream()
                        .anyMatch(actor -> actor.getName().equals("Independent") && actor.getX() == 2.5 && actor.getY() == 1.5);
            }
            require(occupied, "the independent player really occupies the nominal arrival before booking");
            // Controlled initial funds for this synthetic participant, before their paid action.
            new Persistence(operator).save(new Wallet("hero-" + id, 5));
            String order = UUID.randomUUID().toString();
            String route = "zone:west-bank/bridge";
            expect(source, request("travel", order, route), "TRAVEL_QUOTE_REQUIRED");
            var quote = expect(source, request("travel-preview", order, route), "TRAVEL_QUOTED").getPlay();
            require(quote.getNotice().equals("1"), "the player sees an explicit one-unit price");
            var result = expect(source, request("travel", order, route), "TRAVEL_PENDING").getPlay();
            require(result.getActionId().equals(order) && result.getNotice().equals("zone:east-bank") && source.visit() == 0,
                    "confirmed departure removed source controls and retained the original order");
            var repeat = expect(source, request("travel-receipt", order, ""), "TRAVEL_PENDING").getPlay();
            require(repeat.equals(result), "repeat exposes the exact pending order");
            expect(independent, request("travel-receipt", order, ""), "RECEIPT_UNAVAILABLE");
            expect(independent, op("frame"), "");
            expect(independent, op("logout"), "SIGNED_OUT");
            Files.write(RECORD, List.of(order, id));
        }
    }

    /**
     * Check remote revocation of an attached personal view and its exact live visit.
     * @param west loopback port of the source node
     * @param east loopback port of the destination node
     * @throws Exception if a request fails or waiting for the revoked view is interrupted
     */
    private static void verifyAccountRevocation(int west, int east) throws Exception {
        try (var source = AccountLink.personal(west); var target = AccountLink.personal(east);
             var observer = AccountLink.personal(east)) {
            String login = "revocation";
            expect(source, op("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
            expect(source, op("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
            var hero = expect(source, op("create").setRoster(Roster.newBuilder().setName("Revocation").setRace("human")),
                    "CHARACTER_CREATED").getRoster().getHeroes(0);
            expect(source, op("delete-preview").setRoster(Roster.newBuilder().setSelected(hero.getId())),
                    "DELETION_CLUSTER_UNAVAILABLE");
            expect(target, op("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
            expect(target, op("select").setRoster(Roster.newBuilder().setSelected(hero.getId())), "CHARACTER_SELECTED");
            expect(target, op("enter"), "ENTERED");
            expect(target, op("frame"), "");
            account(observer, "revocation-observer", "Audit Observer", true);
            require(sees(observer, "Revocation"), "the old personal visit is active on the remote node");
            expect(target, op("play").setPlay(Play.newBuilder().setAction("move").setX(4.5).setY(1.5)), "ACCEPTED");
            expect(source, op("change").setPassword(PASSWORD).setReplacement("New-fixture-P251-password"), "PASSWORD_CHANGED");
            expect(source, op("roster"), "ROSTER");
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while ((target.available() || sees(observer, "Revocation")) && System.nanoTime() < deadline) {
                Thread.sleep(25);
            }
            require(!target.available() && target.visit() == 0 && !sees(observer, "Revocation"),
                    "remote revocation removes the wire and world visit without another command from the old player");
            expect(source, op("logout"), "SIGNED_OUT");
            expect(observer, op("logout"), "SIGNED_OUT");
            System.out.println("CLUSTER_AUTH_P251_OK remote-old-session-fenced active-visit-removed");
        }
    }

    /**
     * Read one full personal frame through the ordinary generated protocol.
     * @param observer independently authorized observing visit
     * @param actor expected visible actor name
     * @return true when a currently visible actor has the supplied name
     * @throws Exception if the account request or fixture observation fails
     */
    private static boolean sees(AccountLink observer, String actor) throws Exception {
        return expect(observer, op("frame"), "").getPlay().getActorsList().stream()
                .anyMatch(value -> value.getName().equals(actor));
    }

    /**
     * Check the same paid journey after the source disappeared and after restoring a fresh database.
     * @param east destination port
     * @param restored whether this is the separate restored database
     * @throws Exception if the original receipt, arrival or wallet could not be confirmed
     */
    private static void arrive(int east, boolean restored) throws Exception {
        try (var target = AccountLink.personal(east); var occupant = AccountLink.personal(east); var operator = open()) {
            account(occupant, "independent", "Independent", false);
            var live = expect(occupant, op("frame"), "").getPlay();
            require(live.getActorsList().stream().anyMatch(actor -> actor.getName().equals("Independent")
                    && actor.getX() == 2.5 && actor.getY() == 1.5), "the nominal cell stays occupied during arrival");
            var record = Files.readAllLines(RECORD);
            account(target, "traveler", "River Traveler", false);
            var seen = expect(target, op("frame"), "").getPlay();
            var own = seen.getActorsList().stream().filter(actor -> actor.getName().equals("River Traveler")).findFirst().orElseThrow();
            require(own.getX() != 2.5 || own.getY() != 1.5, "an occupied nominal cell recovers to a different checked cell");
            var original = expect(target, request("travel-receipt", record.getFirst(), ""), "TRAVEL_CONFIRMED").getPlay();
            require(original.equals(expect(target, request("travel-receipt", record.getFirst(), ""), "TRAVEL_CONFIRMED").getPlay())
                            && original.getX() + .5 == own.getX() && original.getY() + .5 == own.getY(),
                    "the same original order confirms the actual recovered position across reads and reconnects");
            ClusterJourney journey = new Persistence(operator).load("cluster-journey/" + record.getFirst());
            require(journey.arrival().cell().x() == 2 && journey.arrival().cell().y() == 1
                            && journey.settledAt().orElseThrow().cell().x() == original.getX()
                            && journey.settledAt().orElseThrow().cell().y() == original.getY(),
                    "the original nominal reservation and actual terminal cell both survive");
            Wallet wallet = new Persistence(operator).load("wallet/hero-" + record.get(1));
            require(wallet.balance() == 4, "one debit across source interruption and original retry");

            expect(target, op("logout"), "SIGNED_OUT");
            expect(occupant, op("logout"), "SIGNED_OUT");
            System.out.println(restored ? "CLUSTER_RESTORE_P251_OK" : "CLUSTER_TRAVEL_P251_OK one-debit owned-receipt occupied-arrival");
        }
    }

    /**
     * Exercise write fencing across competing SQL sessions and original market reconciliation.
     * @throws Exception if a coordinate or checked booking fails
     */
    private static void fence() throws Exception {
        try (var operator = open(); var before = open(); var after = open()) {
            var seed = new Persistence(operator);
            var initial = new WorldMaps(new ObjectManagement(seed)).createInstance("map:west-bank");
            seed.save(initial);
            var area = new AreaId("instance:" + initial.instanceId());
            var wallet = new Wallet("buyer", 5);
            seed.save(wallet);
            ItemTemplate template = seed.load("item/practice-shield");
            var stock = new ItemPiece(template);
            seed.save(new Market("shared-stock", area, "merchant", List.of(new Market.Rate("item:practice-shield", 2, -1)),
                    List.of(stock)));
            operator.assignClusterArea(area, "market-one", 0);
            before.acquireCluster("market-one");
            after.acquireCluster("market-two");
            var left = before.cluster().orElseThrow();
            var right = after.cluster().orElseThrow();
            left.activate(List.of(area), () -> {
                var pending = right.assignment(area).orElseThrow();
                require(pending.activation().isPresent() && !pending.ready(),
                        "a startup reservation excludes other writers without opening travel");
                return null;
            });
            require(right.assignment(area).orElseThrow().ready(), "readiness follows successful initialization");
            try {
                right.activate(List.of(area), () -> null);
                throw new AssertionError("a second writer acquired the same instance");
            } catch (IOException expected) {
                require(expected.getMessage().contains("already active"), "duplicate writer is rejected before use");
            }

            UUID order = UUID.randomUUID();
            var quote = buy(left, before, area, stock.pieceId(), order);
            long previous = left.assignment(area).orElseThrow().revision();
            try {
                left.during(area, () -> {
                    operator.assignClusterArea(area, "market-two", previous);
                    var staged = new Persistence(before);
                    Instance old = staged.load(area.value().replace(':', '/'));
                    old.setGateOpen("checkpoint", true);
                    staged.save(old);
                    return null;
                });
                throw new AssertionError("late old-activation write reached the database");
            } catch (IOException expected) {
                require(expected.getMessage().contains("fenced"), "the original SQL commit checks the exact activation epoch");
            }

            right.activate(List.of(area), () -> null);
            right.during(area, () -> {
                var store = new Persistence(after);
                Instance saved = store.load(area.value().replace(':', '/'));
                require(!saved.isGateOpen("checkpoint"), "new owner restored the committed pre-revocation value");
                var objects = new ObjectManagement(store);
                var visits = new PlayerVisits(objects, new WorldMaps(objects));
                Player buyer = store.load("player/buyer");
                var restored = visits.restore(buyer);
                var trades = new TradeService(visits, new CombatService(visits), store);
                var outcome = trades.confirm(restored, quote, order, Instant.now());
                require(outcome.order().equals(order) && outcome.statement().balance() == 3,
                        "the new owner receives the original merchant result on exact retry");
                Market market = store.load("market/shared-stock");
                require(market.stock().isEmpty() && buyer.ownership().possessions().carried().getFirst().pieceId().equals(stock.pieceId()),
                        "exactly one original item and one original debit survive reassignment");
                return null;
            });
            System.out.println("CLUSTER_MARKET_P251_OK one-item one-debit stale-write-rejected");
        }
    }

    /**
     * Prove an expired unresolved paid order refunds exactly one original charge on its source.
     * @throws Exception if the booked source cannot confirm the original restored wallet
     */
    private static void refund() throws Exception {
        try (var node = open()) {
            var source = new AreaId("zone:west-bank");
            node.acquireCluster("west");
            var authority = node.cluster().orElseThrow();
            authority.activate(List.of(source), () -> null);
            authority.during(source, () -> {
                var store = new Persistence(node);
                var objects = new ObjectManagement(store);
                var visits = new PlayerVisits(objects, new WorldMaps(objects));
                var travel = new TravelService(visits, new CombatService(visits), store);
                var player = new Player("Refund", new Inventory(List.of()));
                var visit = visits.enter(player, source, "start");
                store.save(player);
                store.save(new Wallet("refund", 5));
                var order = new TravelJournal.Order(UUID.randomUUID(), source, "bridge");
                var departure = travel.departCluster(visit, order, 0, Instant.EPOCH, java.util.Map.of());
                require(Duration.between(departure.departedAt(), authority.now()).abs().compareTo(Duration.ofSeconds(3)) < 0,
                        "the shared database clock wins over a severely skewed source wall clock");
                Wallet afterPayment = store.load("wallet/refund");
                require(afterPayment.balance() == 4, "one debit before the original destination timeout");
                while (authority.now().isBefore(departure.recoverAt())) {
                    try {
                        Thread.sleep(250);
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrupted before the real settlement deadline", stopped);
                    }
                }
                var occupant = new Player("Occupied", new Inventory(List.of()));
                var present = visits.enter(occupant, source, "start");
                require(present.location().equals(departure.source()), "the original source cell is already occupied");
                Player saved = store.load("player/refund");
                var returned = travel.finishCluster(saved, departure);
                require(!returned.location().equals(departure.source()) && returned.location().areaId().equals(source),
                        "the same source receives a checked nearby return when the original cell is occupied");
                Wallet confirmed = store.load("wallet/refund");
                var original = travel.clusterReceipt("refund", order.id()).orElseThrow();
                require(confirmed.balance() == 5 && original.state() == ClusterJourney.State.REFUNDED
                                && travel.pendingCluster(saved).isEmpty() && original.source().equals(departure.source())
                                && original.settledAt().orElseThrow().equals(returned.location()),
                        "the settled order refunds only once and can no longer be replayed as pending");
                return null;
            });
            System.out.println("CLUSTER_REFUND_P251_OK shared-clock real-deadline original-order one-compensation");
        }
    }

    /**
     * Break the source's physical shared-lock session during startup, while an independent zone remains active.
     * @throws Exception if the fixture cannot read its cluster state or checkpoints
     */
    private static void lostSession() throws Exception {
        try (var old = open(); var next = open(); var operator = open()) {
            var source = new AreaId("zone:west-bank");
            var before = runtimeSessions();
            old.acquireCluster("west");
            var owned = runtimeSessions();
            owned.removeAll(before);
            require(owned.size() == 1, "identify the exact fresh advisory-lock owner");
            try {
                old.cluster().orElseThrow().activate(List.of(source), () -> {
                    terminate(owned.iterator().next());
                    return null;
                });
                throw new AssertionError("an activation without its original session published readiness");
            } catch (IOException expected) {
                require(!operator.clusterAssignment(source).orElseThrow().ready(),
                        "the original activation cannot publish ACTIVE after session loss");
            }
            long revision = operator.clusterAssignment(source).orElseThrow().revision();
            operator.assignClusterArea(source, "west", revision);
            next.acquireCluster("west");
            next.cluster().orElseThrow().activate(List.of(source), () -> null);
            require(operator.clusterAssignment(source).orElseThrow().ready(),
                    "a new activation publishes only after acquiring its own shared session");
            System.out.println("CLUSTER_SESSION_P251_OK old-session-fenced replacement-active");
        }
    }

    /**
     * Read this fixture database's advisory lock owners.
     * @return process IDs that hold the fixture's advisory lock
     * @throws Exception if the fixture database connection or query fails
     */
    private static Set<Integer> runtimeSessions() throws Exception {
        try (var connection = fixtureConnection(); var query = connection.createStatement();
             var rows = query.executeQuery("SELECT pid FROM pg_locks WHERE locktype='advisory' AND classid=1245791318 AND objid=2 AND granted")) {
            var sessions = new HashSet<Integer>();
            while (rows.next()) {
                sessions.add(rows.getInt(1));
            }
            return sessions;
        }
    }

    /**
     * Terminate only the identified synthetic fixture session.
     * @param session process ID of the fixture session being tested
     * @throws IOException if the fixture session cannot be terminated
     */
    private static void terminate(int session) throws IOException {
        try (var connection = fixtureConnection(); var query = connection.prepareStatement("SELECT pg_terminate_backend(?)")) {
            query.setInt(1, session);
            try (var result = query.executeQuery()) {
                require(result.next() && result.getBoolean(1), "terminate the original runtime session");
            }
        } catch (Exception failure) {
            throw new IOException("Could not terminate the identified fixture session", failure);
        }
    }

    /**
     * Connect using the synthetic credentials the private wrapper supplies to all stages.
     * @return connection to the disposable fixture database
     * @throws Exception if the fixture credentials cannot be read or the connection fails
     */
    private static java.sql.Connection fixtureConnection() throws Exception {
        return DriverManager.getConnection("jdbc:postgresql://" + System.getenv("JADV_DB_LOCATION"),
                System.getenv("JADV_DB_USER"), Files.readString(Path.of(System.getenv("JADV_DB_PASSWORD_FILE"))).strip());
    }

    /**
     * Confirm one real original TradeService checkout after acquiring its exact private area.
     * @param authority active cluster authority for the private area
     * @param database shared fixture database
     * @param area exact area address fenced for this operation
     * @param piece exact piece identifier released for the operation
     * @param order exact retry identifier for this operation
     * @return preview identifier for the confirmed checkout
     * @throws IOException if storage or the area owner cannot confirm the checkout
     */
    private static UUID buy(de.jadventure.application.cluster.ClusterAccess authority, JdbcAttributeStore database,
                            AreaId area, UUID piece, UUID order) throws IOException {
        return authority.during(area, () -> {
            var persistence = new Persistence(database);
            var objects = new ObjectManagement(persistence);
            var visits = new PlayerVisits(objects, new WorldMaps(objects));
            var player = new Player("Buyer", new Inventory(List.of()));
            var buyer = visits.enter(player, area, "start");
            persistence.save(player);
            var trades = new TradeService(visits, new CombatService(visits), persistence);
            var merchant = visits.currentArea(buyer).npcs().stream()
                    .filter(npc -> npc.placement().orElseThrow().id().equals("merchant")).findFirst().orElseThrow().npcId();
            var preview = trades.preview(buyer, "market/shared-stock", merchant,
                    List.of(new TradeService.Selection(TradeReceipt.Direction.BUY, piece)), Instant.now());
            trades.confirm(buyer, preview.id(), order, Instant.now());
            return preview.id();
        });
    }

    /**
     * Open the disposable PostgreSQL profile selected by the enclosing probe.
     * @return JDBC store for the disposable PostgreSQL fixture
     * @throws IOException if opening or validating the disposable profile fails
     */
    static JdbcAttributeStore open() throws IOException {
        return JdbcAttributeStore.open(new DatabaseProfile(DatabaseProfile.Engine.POSTGRESQL,
                System.getenv("JADV_DB_LOCATION"), System.getenv("JADV_DB_USER"),
                Path.of(System.getenv("JADV_DB_PASSWORD_FILE")), true));
    }

    /**
     * Establish the normal selected account figure and enter through the account endpoint.
     * @param link account connection for the acting character
     * @param login synthetic account login
     * @param name synthetic character name
     * @param create whether to create the account and its first character
     * @return selected character's exact ID
     * @throws Exception if the account request or fixture observation fails
     */
    static String account(AccountLink link, String login, String name, boolean create) throws Exception {
        if (create) {
            expect(link, op("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
        }
        var state = expect(link, op("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
        if (create) {
            state = expect(link, op("create").setRoster(Roster.newBuilder().setName(name).setRace("human")), "CHARACTER_CREATED");
        }
        String id = state.getRoster().getHeroes(0).getId();
        expect(link, op("select").setRoster(Roster.newBuilder().setSelected(id)), "CHARACTER_SELECTED");
        expect(link, op("enter"), "ENTERED");
        return id;
    }

    /**
     * Construct a generated travel command carrying exactly the typed account fields.
     * @param action generated play action name
     * @param order exact retry identifier for this operation
     * @param route authored route or empty for a receipt lookup
     * @return generated account command with the travel or receipt action
     */
    private static Account.Builder request(String action, String order, String route) {
        return op("play").setPlay(Play.newBuilder().setAction(action).setActionId(order).setItem(route));
    }

    /**
     * Match one actual account outcome.
     * @param link account connection for the acting character
     * @param request generated request fields to send
     * @param expected expected status from the package
     * @return matched account reply
     * @throws Exception if the account request or fixture observation fails
     */
    static Account expect(AccountLink link, Account.Builder request, String expected) throws Exception {
        var reply = link.request(request);
        require(expected.equals(reply.getMessage()), "expected " + expected + ", got " + reply.getMessage());
        return reply;
    }

    /**
     * Build the original account operation.
     * @param operation generated account operation name
     * @return account builder with its operation set
     */
    static Account.Builder op(String operation) {
        return Account.newBuilder().setOperation(operation);
    }

    /**
     * Report a specific fixture failure without displaying any private session tokens.
     * @param passed whether the fixture produced its expected result
     * @param label safe detail for a failed assertion
     */
    private static void require(boolean passed, String label) {
        if (!passed) {
            throw new AssertionError(label);
        }
    }
}
