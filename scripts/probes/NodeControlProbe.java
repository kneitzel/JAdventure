package de.jadventure.facade.cluster;

import de.jadventure.client.AccountLink;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.NodeControlReply;
import de.jadventure.facade.game.client.protocol.NodeControlRequest;
import de.jadventure.facade.game.client.protocol.NodeControlReserveRequest;
import de.jadventure.facade.game.client.protocol.NodeControlStatusRequest;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Properties;

/**
 * Check the generated coordination protocol between two real disposable PostgreSQL nodes.
 *
 * <p>The existing P251 account fixture first pays for the actual journey. This probe uses only
 * its original order, reads the expected source and destination scopes, and checks that the
 * acknowledgment and the account admission stay separate after loss of the source database session.</p>
 */
public final class NodeControlProbe {
    /** Explicit private test network. */
    private static final String LOCAL = "127.0.0.1";
    /** Current private wire profile. */
    private static final int VERSION = 1;
    /** Original login secret exclusive to the disposable test account. */
    private static final String FIXTURE_PASSWORD = "Local-control-fixture-P269";

    /** Run only the probe entry point. */
    private NodeControlProbe() { }

    /**
     * Exercise successful, repeated and denied coordination, then terminate the exact source PostgreSQL backend.
     * @param args temporary TLS folder and two account port numbers
     * @throws Exception if a connection, persistence check or assertion fails
     */
    public static void main(String[] args) throws Exception {
        Path directory = Path.of(args[0]);
        int westPort = Integer.parseInt(args[1]);
        int eastPort = Integer.parseInt(args[2]);
        Path westConfig = directory.resolve("west.properties");
        Path eastConfig = directory.resolve("east.properties");
        int westControl = port(westConfig);
        int eastControl = port(eastConfig);
        var west = new NodeControlClient(westConfig);
        var east = new NodeControlClient(eastConfig);
        var stranger = new NodeControlClient(directory.resolve("stranger.properties"));
        var original = Files.readAllLines(Path.of("order-and-owner")).getFirst();
        try (var database = database(); var affected = AccountLink.personal(westPort);
             var independent = AccountLink.personal(eastPort)) {
            enter(affected, "control-west");
            enter(independent, "control-east");
            var source = status(east, westControl, "west", "zone:west-bank");
            var destination = status(west, eastControl, "east", "zone:east-bank");
            require(source.getStatus().getReady() && destination.getStatus().getReady(), "both configured nodes start ready");
            var before = source.getStatus().getAreas(0).getFence();
            var target = destination.getStatus().getAreas(0).getFence();
            require(before.getRevision() > 0 && target.getRevision() > 0
                    && source.getStatus().getActivation().equals(before.getActivation())
                    && destination.getStatus().getActivation().equals(target.getActivation()),
                    "status presents exact stable identities and activation revisions");

            var reservation = NodeControlReserveRequest.newBuilder().setOrder(original)
                    .setSource(before).setDestination(target);
            var baseline = receipts(database);
            require(baseline == 0, "no private acknowledgment exists before admission reservation confirmation");
            try {
                reserve(stranger, eastControl, reservation);
                throw new AssertionError("an unlisted certificate was permitted to reach the private request");
            } catch (IOException denied) {
                require(receipts(database) == baseline, "unlisted certificate did not write an acknowledgment");
            }
            var stale = reservation.clone().setSource(before.toBuilder().setRevision(before.getRevision() + 1));
            require(reserve(west, eastControl, stale).getResult() == NodeControlReply.Result.STALE_ASSIGNMENT
                    && receipts(database) == baseline, "an obsolete request leaves even an unacknowledged journey unchanged");

            var confirmed = reserve(west, eastControl, reservation);
            require(confirmed.getResult() == NodeControlReply.Result.OK && confirmed.hasReservation(), "original authorized place confirms");
            var receipt = confirmed.getReservation();
            require(receipt.getOrder().equals(original) && !receipt.getReceipt().isBlank()
                    && receipt.getDestination().equals(target) && receipt.getX() == 2 && receipt.getY() == 1
                    && receipt.getReservedUntilMs() > 0, "acknowledgment is for the original place, incarnation and deadline");
            require(confirmed.equals(reserve(west, eastControl, reservation))
                    && confirmed.equals(reserve(west, eastControl, reservation)) && receipts(database) == baseline + 1,
                    "two authorized retries retain the original value and the single durable acknowledgment");

            terminateSource(database);
            var stopped = status(east, westControl, "west", "zone:west-bank");
            require(!stopped.getStatus().getReady() && !stopped.getStatus().getAreas(0).getReady()
                    && stopped.getStatus().getAreas(0).getFence().equals(before),
                    "lost database session reports the original source scope as unavailable");
            require(reserve(west, eastControl, reservation).getResult() == NodeControlReply.Result.STALE_ASSIGNMENT
                    && receipts(database) == baseline + 1, "an earlier ready report and still trusted certificate cannot revive source authority");
            require(status(west, eastControl, "east", "zone:east-bank").getStatus().getReady(),
                    "independent node keeps its confirmed assignment");
            require(independent.request(Account.newBuilder().setOperation("frame")).getPlay().hasTerrain(),
                    "independent account visit remains reachable");
            assertFenced(affected);
        }
        System.out.println("NODE_CONTROL_P269_BOOKING_OK valid-peers same-receipt unlisted-denied lost-original-session");
    }

    /**
     * Read one configured listener port from the synthetic profile.
     * @param config disposable TLS settings
     * @return test socket port
     * @throws IOException if the local settings cannot be read
     */
    private static int port(Path config) throws IOException {
        var settings = new Properties();
        try (var input = Files.newBufferedReader(config)) {
            settings.load(input);
        }
        return Integer.parseInt(settings.getProperty("port"));
    }

    /**
     * Obtain one exact scoped status through mutually authenticated transport.
     * @param client configured private connection owner
     * @param port remote test port
     * @param node expected peer
     * @param area exact requested area
     * @return generated stable peer status
     * @throws IOException if the expected peer cannot be queried
     */
    private static NodeControlReply status(NodeControlClient client, int port, String node, String area) throws IOException {
        var reply = client.request(LOCAL, port, node, NodeControlRequest.newBuilder().setVersion(VERSION)
                .setStatus(NodeControlStatusRequest.newBuilder().setArea(area)).build());
        require(reply.getResult() == NodeControlReply.Result.OK && reply.getStatus().getNode().equals(node)
                && reply.getStatus().getAreasCount() == 1, "private status returns only the selected peer area");
        return reply;
    }

    /**
     * Send the existing paid journey's original coordination request.
     * @param client approved or deliberately unlisted fixture identity
     * @param port selected destination's private port
     * @param request original or deliberately stale reservation request
     * @return authenticated private result
     * @throws IOException if the peer denies the private transport
     */
    private static NodeControlReply reserve(NodeControlClient client, int port, NodeControlReserveRequest.Builder request)
            throws IOException {
        return client.request(LOCAL, port, "east", NodeControlRequest.newBuilder().setVersion(VERSION)
                .setReserve(request).build());
    }

    /**
     * Open the operator-controlled test database using only the ephemeral profile.
     * @return separate JDBC connection outside both runtime locks
     * @throws Exception if the disposable fixture is unavailable
     */
    private static Connection database() throws Exception {
        var options = new Properties();
        options.setProperty("user", System.getenv("JADV_DB_USER"));
        options.setProperty("password", Files.readString(Path.of(System.getenv("JADV_DB_PASSWORD_FILE"))).strip());
        return DriverManager.getConnection("jdbc:postgresql://" + System.getenv("JADV_DB_LOCATION"), options);
    }

    /**
     * Count durable acknowledgments using the temporary database directly.
     * @param database independently opened SQL session
     * @return number of active acknowledgment records
     * @throws Exception if the control roots cannot be read
     */
    private static int receipts(Connection database) throws Exception {
        try (var query = database.prepareStatement(
                "SELECT COUNT(*) FROM jadv_snapshots WHERE address LIKE 'node-reservation/%' AND NOT retired");
             var result = query.executeQuery()) {
            require(result.next(), "count query produced a row");
            return result.getInt(1);
        }
    }

    /**
     * Stop only the exact recorded owner of the source test area.
     * @param database separate operator connection
     * @throws Exception if the original backend cannot be resolved or stopped
     */
    private static void terminateSource(Connection database) throws Exception {
        String sql = """
                SELECT pg_terminate_backend(CAST(CAST(document AS JSONB)->>'backendPid' AS INTEGER))
                FROM jadv_snapshots WHERE address = ? AND NOT retired
                """;
        try (var query = database.prepareStatement(sql)) {
            query.setString(1, "assignment/zone-west-bank");
            try (var result = query.executeQuery()) {
                require(result.next() && result.getBoolean(1), "terminated the original source's PostgreSQL backend");
            }
        }
    }

    /**
     * Admit a disposable character through the ordinary account endpoint.
     * @param client ordinary account connection for one runtime
     * @param login unique disposable character and account name
     * @throws Exception if normal active entry fails
     */
    private static void enter(AccountLink client, String login) throws Exception {
        require(client.request(Account.newBuilder().setOperation("register").setLogin(login).setPassword(FIXTURE_PASSWORD))
                .getMessage().equals("REGISTERED"), "created an isolated account");
        require(client.request(Account.newBuilder().setOperation("login").setLogin(login).setPassword(FIXTURE_PASSWORD))
                .getMessage().equals("SIGNED_IN"), "signed into the configured node");
        var roster = client.request(Account.newBuilder().setOperation("create").setRoster(Roster.newBuilder()
                .setName(login).setRace("human"))).getRoster();
        String id = roster.getHeroes(0).getId();
        require(client.request(Account.newBuilder().setOperation("select").setRoster(Roster.newBuilder().setSelected(id)))
                .getMessage().equals("CHARACTER_SELECTED"), "resolved isolated player");
        require(client.request(Account.newBuilder().setOperation("enter")).getMessage().equals("ENTERED"),
                "entered the original area under the source runtime");
    }

    /**
     * Check the old visit cannot accept movement or retain a personal grant after fencing.
     * @param client original source account connection
     * @throws Exception if the exact withdrawal cannot be observed
     */
    private static void assertFenced(AccountLink client) throws Exception {
        try {
            var changed = client.request(Account.newBuilder().setOperation("play")
                    .setPlay(Play.newBuilder().setAction("move").setX(3.5).setY(1.5)));
            require(!changed.getMessage().equals("ACCEPTED"), "the old area refuses the movement request");
        } catch (IOException withdrawn) {
            require(client.visit() == 0 || !client.available(), "the original view was withdrawn");
        }
    }

    /**
     * Mark an explicit probe assertion without revealing private input material.
     * @param condition expected checked behavior
     * @param diagnostic safe behavioral description
     */
    private static void require(boolean condition, String diagnostic) {
        if (!condition) {
            throw new AssertionError(diagnostic);
        }
    }
}
