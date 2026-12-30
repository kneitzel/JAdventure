package de.jadventure.client;

import com.google.protobuf.Struct;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.RunExchange;
import de.jadventure.facade.game.client.protocol.RunExchange.Command;
import de.jadventure.facade.game.client.protocol.SocialWire;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Exercise capped private-run placement, exact group booking and fenced recovery on two real account nodes.
 * The test database, registrations and certificate material are exclusive to the disposable test cluster.
 */
public final class ClusterRunProbe {
    /** Temporary test registration secret. */
    private static final String PASSWORD = "Separate-P271-test-login";
    /** Offline authored map shared by the independent runs in this probe. */
    private static final String MAP = "bank-trial";

    /** Executable fixture only. */
    private ClusterRunProbe() { }

    /**
     * Use the normal account command throughout, retaining only an instance ID between the two phases.
     * @param args named phase and configured west/east loopback account ports
     * @throws Exception if a connection, store or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int west = Integer.parseInt(args[1]);
        int east = Integer.parseInt(args[2]);
        switch (args[0]) {
            case "first" -> first(west, east, Path.of(args[3]));
            case "resume" -> resume(west);
            case "isolation" -> isolateStarts(west, east, Long.parseLong(args[3]), Path.of(args[4]));
            default -> throw new IllegalArgumentException("Unknown private run fixture phase");
        }
    }

    /**
     * Send two concurrent group requests, observe one assignment and reserve the original seats only once.
     * @param west public source account listener
     * @param east destination account listener with higher capacity
     * @param checkout checkout with the ordinary cluster assignment command
     * @throws Exception if an account, node or database operation fails
     */
    private static void first(int west, int east, Path checkout) throws Exception {
        try (var leader = AccountLink.personal(west); var mate = AccountLink.personal(west);
             var held = AccountLink.personal(west); var outsider = AccountLink.personal(west);
             var database = database()) {
            login(leader, "leader271", true);
            login(mate, "mate271", true);
            login(held, "held271", true);
            login(outsider, "outsider271", true);
            invite(leader, mate, "mate271");
            invite(leader, held, "held271");
            var go = new CountDownLatch(1);
            var sawPending = new AtomicBoolean();
            try (var threads = Executors.newFixedThreadPool(2)) {
                var left = threads.submit(() -> {
                    go.await();
                    return route(leader, UUID.randomUUID(), sawPending);
                });
                var right = threads.submit(() -> {
                    go.await();
                    return route(mate, UUID.randomUUID(), sawPending);
                });
                go.countDown();
                var first = left.get(14, TimeUnit.SECONDS);
                var second = right.get(14, TimeUnit.SECONDS);
                require(first.getArea().equals(second.getArea()) && first.getArea().startsWith("instance:")
                        && first.getTargetNode().equals("east") && second.getTargetNode().equals("east"),
                        "one compatible activation on the destination with greater available capacity");
                require(sawPending.get(), "unready assignment did not release its source visit");
                requireCount(database, "SELECT COUNT(*) FROM jadv_snapshots WHERE address LIKE 'run-slot/%'", 1);
                requireCount(database, "SELECT COUNT(*) FROM jadv_snapshots WHERE address LIKE 'run-hold/%' "
                        + "AND jsonb_array_length(CAST(document AS JSONB)->'seats') = 3 "
                        + "AND (SELECT COUNT(*) FROM jsonb_object_keys(CAST(document AS JSONB)->'used')) = 2", 1);
                require(command(outsider, Command.ENTER, first.getArea(), UUID.randomUUID()).getMessage().equals("RUN_UNAVAILABLE"),
                        "an unbound character cannot select the original group's instance by ID");
                try (var admitted = AccountLink.personal(east); var admittedMate = AccountLink.personal(east);
                     var stranger = AccountLink.personal(east)) {
                    login(admitted, "leader271", false);
                    login(admittedMate, "mate271", false);
                    select(stranger, "outsider271", false);
                    require(!stranger.request(Account.newBuilder().setOperation("enter")).getMessage().equals("ENTERED"),
                            "an outside character is not admitted on the assigned node");
                    var state = expect(command(admitted, Command.STATUS, "", null), "RUN_STATUS").getPlay().getRun();
                    require(state.getArea().equals(first.getArea()) && state.getOccupied() == 2, "exact run contains two confirmed occupants");
                    confirmStage(admitted);
                    awaitExpiry(database);
                    requireCount(database, "SELECT COUNT(*) FROM jadv_snapshots WHERE address LIKE 'run-hold/%' "
                            + "AND CAST(CAST(document AS JSONB)->>'until' AS timestamptz) <= clock_timestamp() "
                            + "AND jsonb_array_length(CAST(document AS JSONB)->'seats') = 3 "
                            + "AND (SELECT COUNT(*) FROM jsonb_object_keys(CAST(document AS JSONB)->'used')) = 2", 1);
                    long revision = reassign(database, first.getArea(), "east", checkout);
                    awaitAssignment(database, first.getArea(), "east", revision);
                    assertFenced(admitted);
                    try (var sameNode = AccountLink.personal(east)) {
                        login(sameNode, "leader271", false);
                        var reopened = expect(command(sameNode, Command.STATUS, "", null), "RUN_STATUS").getPlay().getRun();
                        require(reopened.getArea().equals(first.getArea()) && reopened.getStagesList().contains("warden-cleared"),
                                "the replacement visit on the same node reloads the original saved stage");
                        require(reopened.getDoorsList().stream().anyMatch(door -> door.getGate().equals("trial-gate") && door.getOpen()),
                                "the new authority restores the original door state");
                        terminate(database, first.getArea());
                        assertFenced(sameNode);
                    }
                    outsider.request(Account.newBuilder().setOperation("frame"));
                    Files.writeString(Path.of("private-area"), first.getArea());
                }
            }
        }
        System.out.println("CLUSTER_RUN_P271_BOOKING_OK shared-placement single-hold used=2 expired=1 fenced-process");
    }

    /**
     * Prove isolation between two assigned starts, then keep expiring runs after an unrelated scope is reassigned.
     * @param west public source account listener
     * @param east destination account listener
     * @param destinationPid Java process created by the disposable fixture
     * @param checkout checkout with the ordinary cluster assignment command
     * @throws Exception if a fixture start or expiry fails
     */
    private static void isolateStarts(int west, int east, long destinationPid, Path checkout) throws Exception {
        try (var broken = AccountLink.personal(west); var valid = AccountLink.personal(west);
             var later = AccountLink.personal(west); var readyVisit = AccountLink.personal(east);
             var laterVisit = AccountLink.personal(east); var database = database()) {
            login(broken, "broken271", true);
            login(valid, "valid271", true);
            login(later, "later271", true);
            UUID validOrder = UUID.randomUUID();
            String brokenArea;
            String validArea;
            signal(destinationPid, "STOP");
            try {
                brokenArea = expect(command(broken, Command.ENTER, MAP, UUID.randomUUID()), "RUN_STARTING")
                        .getPlay().getRun().getArea();
                validArea = expect(command(valid, Command.ENTER, MAP, validOrder), "RUN_STARTING")
                        .getPlay().getRun().getArea();
                require(!brokenArea.equals(validArea), "two independent starts have been reserved before either loads");
                try (var statement = database.prepareStatement("""
                        UPDATE jadv_snapshots SET document = CAST(
                            jsonb_set(CAST(document AS JSONB), '{map}', to_jsonb(CAST(? AS text))) AS text)
                        WHERE address = ?
                        """)) {
                    statement.setString(1, "map:unavailable-fixture-only");
                    statement.setString(2, brokenArea.replace(':', '/'));
                    require(statement.executeUpdate() == 1, "isolated saved map reference is unreadable for exactly one start");
                }
            } finally {
                signal(destinationPid, "CONT");
            }
            require(route(valid, validOrder, new AtomicBoolean()).getArea().equals(validArea),
                    "the second original assigned start warms despite the earlier failed load");
            requireCount(database, "SELECT COUNT(*) FROM jadv_snapshots WHERE address = 'assignment/"
                    + brokenArea.replace(':', '-') + "' AND CAST(document AS JSONB)->>'ready' = 'true'", 0);
            login(readyVisit, "valid271", false);
            var active = expect(command(readyVisit, Command.STATUS, "", null), "RUN_STATUS").getPlay().getRun();
            require(active.getArea().equals(validArea), "the independent ready start actually admitted its character");
            reassign(database, validArea, "west", checkout);
            assertFenced(readyVisit);
            String laterArea = route(later, UUID.randomUUID(), new AtomicBoolean()).getArea();
            login(laterVisit, "later271", false);
            require(expect(command(laterVisit, Command.STATUS, "", null), "RUN_STATUS").getPlay().getRun().getArea().equals(laterArea),
                    "another independent run starts while the earlier load has an obsolete local assignment");
            expect(laterVisit.request(Account.newBuilder().setOperation("logout")), "SIGNED_OUT");
            awaitTerminal(database, laterArea);
        }
        System.out.println("CLUSTER_RUN_P271_ISOLATION_OK failed-start-isolated stale-scope-skipped terminal-state");
    }

    /** Temporarily pause or resume only the fixture's known destination JVM. */
    private static void signal(long pid, String action) throws Exception {
        require(pid > 1, "fixture JVM identity is valid");
        var signal = new ProcessBuilder("kill", "-" + action, Long.toString(pid)).start();
        require(signal.waitFor(5, TimeUnit.SECONDS) && signal.exitValue() == 0, "fixture JVM signal " + action);
    }

    /**
     * Change an exact assignment while the former process is still active.
     * @param database disposable PostgreSQL fixture
     * @param area original area whose current revision must be replaced
     * @param target stable replacement node
     * @param checkout checkout supplying the ordinary operator command
     * @return the previous confirmed revision
     * @throws Exception if the checked operator command cannot complete
     */
    private static long reassign(Connection database, String area, String target, Path checkout) throws Exception {
        try (var statement = database.prepareStatement("""
                SELECT CAST(document AS JSONB)->>'snapshotVersion' FROM jadv_snapshots WHERE address = ?
                """)) {
            statement.setString(1, "assignment/" + area.replace(':', '-'));
            try (var rows = statement.executeQuery()) {
                require(rows.next(), "current assignment has a confirmed revision");
                long prior = rows.getLong(1);
                var operator = new ProcessBuilder(checkout.resolve("scripts/world-database").toString(), "cluster-assign",
                        area, target, Long.toString(prior)).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.INHERIT).start();
                require(operator.waitFor(15, TimeUnit.SECONDS) && operator.exitValue() == 0,
                        "the ordinary operator changed the current original scope");
                return prior;
            }
        }
    }

    /**
     * Wait for a replacement activation before testing that the original visit cannot use it.
     * @param database disposable PostgreSQL fixture
     * @param area exact saved area
     * @param node stable expected destination
     * @param prior previous assignment revision
     * @throws Exception if the replacement cannot be confirmed
     */
    private static void awaitAssignment(Connection database, String area, String node, long prior) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        try (var statement = database.prepareStatement("""
                SELECT CAST(document AS JSONB)->>'node', CAST(document AS JSONB)->>'ready',
                       CAST(document AS JSONB)->>'snapshotVersion' FROM jadv_snapshots WHERE address = ?
                """)) {
            statement.setString(1, "assignment/" + area.replace(':', '-'));
            while (System.nanoTime() < deadline) {
                try (var rows = statement.executeQuery()) {
                    if (rows.next() && rows.getString(1).equals(node) && rows.getBoolean(2) && rows.getLong(3) > prior) {
                        return;
                    }
                }
                Thread.sleep(100);
            }
        }
        throw new AssertionError("the replacement assignment did not report readiness");
    }

    /** Observe the real persisted terminal marker for a separate, still locally assigned run. */
    private static void awaitTerminal(Connection database, String area) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(21).toNanos();
        try (var statement = database.prepareStatement("""
                SELECT COUNT(*) FROM jadv_snapshots, jsonb_array_elements(CAST(document AS JSONB)->'runs') AS run
                WHERE address = 'runbook/world' AND run->>'name' = ? AND run->>'endedAt' IS NOT NULL
                """)) {
            statement.setString(1, area.substring("instance:".length()));
            while (System.nanoTime() < deadline) {
                try (var rows = statement.executeQuery()) {
                    if (rows.next() && rows.getInt(1) == 1) {
                        return;
                    }
                }
                Thread.sleep(100);
            }
        }
        throw new AssertionError("the independent run did not confirm its terminal state after stale reassignment");
    }

    /**
     * Sign into the new owning node and recover the same instance and saved state after fencing.
     * @param west newly assigned local account node
     * @throws Exception if the original instance cannot be restored
     */
    private static void resume(int west) throws Exception {
        String area = Files.readString(Path.of("private-area"));
        try (var database = database(); var player = AccountLink.personal(west)) {
            long until = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (count(database, "SELECT COUNT(*) FROM jadv_snapshots WHERE address = 'assignment/"
                    + area.replace(':', '-') + "' AND CAST(document AS JSONB)->>'node' = 'west' "
                    + "AND CAST(document AS JSONB)->>'ready' = 'true'") == 0 && System.nanoTime() < until) {
                Thread.sleep(100);
            }
            login(player, "leader271", false);
            var run = expect(command(player, Command.STATUS, "", null), "RUN_STATUS").getPlay().getRun();
            require(run.getArea().equals(area), "restored the exact independent instance on the new authority");
            require(run.getStagesList().contains("warden-cleared"), "restored saved stage after losing the original PostgreSQL session");
            require(run.getDoorsList().stream().anyMatch(door -> door.getGate().equals("trial-gate") && door.getOpen()),
                    "restored the stage door from the same instance attributes");
        }
    }

    /**
     * Finish an actual authored milestone through ordinary effective combat and check its shared gate.
     * @param player confirmed participant in the assigned private instance
     * @throws Exception if the same original stage cannot be confirmed
     */
    private static void confirmStage(AccountLink player) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        while (System.nanoTime() < deadline) {
            var state = expect(command(player, Command.STATUS, "", null), "RUN_STATUS").getPlay().getRun();
            if (state.getStagesList().contains("warden-cleared")) {
                require(state.getDoorsList().stream().anyMatch(door -> door.getGate().equals("trial-gate") && door.getOpen()),
                        "actual confirmed stage opened its configured shared gate");
                return;
            }
            var frame = player.request(Account.newBuilder().setOperation("frame").setPlay(Play.newBuilder().setBase(0))).getPlay();
            var target = frame.getActorsList().stream().filter(actor -> actor.getName().equals("Bank Warden"))
                    .filter(actor -> actor.getReference() > 0).findFirst();
            if (target.isPresent()) {
                player.request(Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setCombatOrder(
                        CombatOrder.newBuilder().setOperation(CombatOrder.Operation.SUBMIT).setOrderId(UUID.randomUUID().toString())
                                .setTechnique("combat-action:attack").setTarget(target.orElseThrow().getReference()))));
            }
            Thread.sleep(250);
        }
        throw new AssertionError("confirmed stage deadline exceeded");
    }

    /**
     * Reuse the same account order until it is safe to leave the displayed source visit.
     * @param account authenticated ordinary connection
     * @param order exact original entry request UUID
     * @param sawPending shared observation of the original unready assignment
     * @return owner-only confirmed cluster route
     * @throws Exception if readiness is not obtained in time
     */
    private static RunExchange route(AccountLink account, UUID order, AtomicBoolean sawPending) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        String proposed = null;
        while (System.nanoTime() < deadline) {
            var result = command(account, Command.ENTER, MAP, order);
            if (result.getMessage().equals("RUN_DEPARTED")) {
                require(proposed == null || proposed.equals(result.getPlay().getRun().getArea()), "same pending and confirmed scope");
                return result.getPlay().getRun();
            }
            expect(result, "RUN_STARTING");
            sawPending.set(true);
            if (proposed == null) {
                proposed = result.getPlay().getRun().getArea();
            }
            require(proposed.equals(result.getPlay().getRun().getArea()) && account.visit() != 0,
                    "pending readiness keeps the original visit and choice");
            Thread.sleep(50);
        }
        throw new AssertionError("private run did not become ready");
    }

    /**
     * Submit a generated private-run command using the normal game transport.
     * @param account authenticated account connection
     * @param action typed private run action
     * @param target original authored map or door key
     * @param order original transfer order or null for a view action
     * @return matched account response
     * @throws Exception if communication fails
     */
    private static Account command(AccountLink account, Command action, String target, UUID order) throws Exception {
        var request = RunExchange.newBuilder().setCommand(action).setTarget(target);
        if (order != null) {
            request.setOrder(order.toString());
        }
        return account.request(Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setRun(request)));
    }

    /** Enter the normally selected character on the connected node. */
    private static void login(AccountLink account, String login, boolean create) throws Exception {
        select(account, login, create);
        if (account.visit() == 0) {
            expect(account.request(Account.newBuilder().setOperation("enter")), "ENTERED");
        }
    }

    /** Register or select one original owned character through the account contract. */
    private static void select(AccountLink account, String login, boolean create) throws Exception {
        if (create) {
            expect(account.request(Account.newBuilder().setOperation("register").setLogin(login).setPassword(PASSWORD)), "REGISTERED");
        }
        var signed = account.request(Account.newBuilder().setOperation("login").setLogin(login).setPassword(PASSWORD));
        if (signed.getMessage().equals("TAKEOVER_OFFER")) {
            signed = expect(account.request(Account.newBuilder().setOperation("take").setReplacement(signed.getReplacement())), "TAKEN_OVER");
        } else {
            expect(signed, "SIGNED_IN");
        }
        if (!create && account.visit() != 0) {
            return;
        }
        var roster = create ? expect(account.request(Account.newBuilder().setOperation("create")
                .setRoster(Roster.newBuilder().setName(login).setRace("human"))), "CHARACTER_CREATED").getRoster() : signed.getRoster();
        expect(account.request(Account.newBuilder().setOperation("select")
                .setRoster(Roster.newBuilder().setSelected(roster.getHeroes(0).getId()))), "CHARACTER_SELECTED");
    }

    /** Create an ordinary social offer and accept it from the named owner's active connection. */
    private static void invite(AccountLink leader, AccountLink member, String name) throws Exception {
        social(leader, SocialWire.text(SocialWire.text(Struct.newBuilder(), "action", "invite"), "name", name));
        var offers = social(member, SocialWire.text(Struct.newBuilder(), "action", "read"))
                .getFieldsOrThrow("offers").getListValue().getValuesList();
        require(offers.size() == 1, "normal group invitation exists");
        social(member, SocialWire.text(SocialWire.text(Struct.newBuilder(), "action", "accept"), "offer",
                offers.getFirst().getStructValue().getFieldsOrThrow("id").getStringValue()));
    }

    /** Submit a scoped ordinary group operation and read its owner-only response. */
    private static Struct social(AccountLink account, Struct.Builder request) throws Exception {
        var result = account.request(Account.newBuilder().setOperation(SocialWire.OPERATION).setSpecial(request));
        require(result.hasSpecial(), "received private social state");
        return result.getSpecial();
    }

    /** Open the disposable PostgreSQL fixture without reusing a gameplay connection. */
    private static Connection database() throws Exception {
        var options = new Properties();
        options.setProperty("user", System.getenv("JADV_DB_USER"));
        options.setProperty("password", Files.readString(Path.of(System.getenv("JADV_DB_PASSWORD_FILE"))).strip());
        return DriverManager.getConnection("jdbc:postgresql://" + System.getenv("JADV_DB_LOCATION"), options);
    }

    /** Wait for the actual shared clock to age precisely the original held place. */
    private static void awaitExpiry(Connection database) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(35).toNanos();
        while (System.nanoTime() < deadline) {
            if (count(database, "SELECT COUNT(*) FROM jadv_snapshots WHERE address LIKE 'run-hold/%' "
                    + "AND CAST(CAST(document AS JSONB)->>'until' AS timestamptz) <= clock_timestamp()") == 1) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("group hold did not expire on the PostgreSQL clock");
    }

    /** Interrupt the exact owning backend while leaving both JVMs and their account listeners alive. */
    private static void terminate(Connection database, String area) throws Exception {
        try (var statement = database.prepareStatement("""
                SELECT pg_terminate_backend(CAST(CAST(document AS JSONB)->>'backendPid' AS INTEGER))
                FROM jadv_snapshots WHERE address = ?
                """)) {
            statement.setString(1, "assignment/" + area.replace(':', '-'));
            try (var result = statement.executeQuery()) {
                require(result.next() && result.getBoolean(1), "original instance owner lost its database session");
            }
        }
    }

    /** The old source authority cannot continue opening doors after loss of its JDBC session. */
    private static void assertFenced(AccountLink original) throws Exception {
        try {
            require(!command(original, Command.OPEN_DOOR, "trial-gate", null).getMessage().equals("RUN_STATUS"),
                    "original scope rejects further actions");
        } catch (java.io.IOException withdrawn) {
            require(original.visit() == 0 || !original.available(), "old connection no longer controls a view");
        }
    }

    /** Verify exact committed counts from the fixture's control namespace. */
    private static void requireCount(Connection database, String sql, int expected) throws Exception {
        int actual = count(database, sql);
        require(actual == expected, "expected " + expected + " record(s), saw " + actual);
    }

    /** Read one aggregate from the test database. */
    private static int count(Connection database, String sql) throws Exception {
        try (var statement = database.createStatement(); var rows = statement.executeQuery(sql)) {
            require(rows.next(), "database aggregate has a result");
            return rows.getInt(1);
        }
    }

    /** Match a safe normal account response discriminator. */
    private static Account expect(Account result, String expected) {
        require(result.getMessage().equals(expected), "expected " + expected + ", received " + result.getMessage());
        return result;
    }

    /** Stop a failed fixture with the first observed mismatch. */
    private static void require(boolean valid, String reason) {
        if (!valid) {
            throw new AssertionError(reason);
        }
    }
}
