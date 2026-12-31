package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.TerrainDelta;
import jdk.jfr.consumer.RecordingFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Exercise personal account requests and report the resulting local recording.
 *
 * <p>Run with the package's loopback port to generate observations, movements and
 * rejoins. Run the separate report command with an existing recording to
 * summarize the collected requests. The two commands separate generated activity
 * from measurement output.</p>
 */
final class PersonalViewLoadProbe {
    /** Disposable credential confined to the generated benchmark accounts. */
    private static final String PASSWORD = "Exercise-only-P252";
    /** North row of the full scout route next to the chunk boundary. */
    private static final int SCOUT_ROW = 31;
    /** First column on the scout route. */
    private static final int START = 4;
    /** Last column on the scout route. */
    private static final int FINISH = 187;

    /** Prevent instantiation. */
    private PersonalViewLoadProbe() { }

    /**
     * Exercise both packaged clients or summarize the resulting recording.
     * @param args either the server port or the local recording path after its shutdown
     * @throws Exception if a connection, recording or assertion fails
     */
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Expected run PORT or report RECORDING");
        }
        switch (args[0]) {
            case "run" -> run(Integer.parseInt(args[1]));
            case "report" -> report(Path.of(args[1]));
            default -> throw new IllegalArgumentException("Expected run or report");
        }
    }

    /**
     * Walk fixed routes over the real wall clock, with a second active profile during every scout segment.
     * @param port local disposable account server port
     * @throws Exception if a confirmed path or either authorized visit fails
     */
    private static void run(int port) throws Exception {
        try (var scout = AccountLink.personal(port); var observer = AccountLink.personal(port);
             var executor = Executors.newSingleThreadExecutor()) {
            String scoutId = admit(scout, "p252-scout", "Trail Scout");
            String observerId = admit(observer, "p252-observer", "Trail Observer");
            require(!scoutId.equals(observerId), "Separate synthetic character identities");
            Files.write(Path.of("profile-ids"), List.of("scout=" + scoutId, "observer=" + observerId));
            require(scout.visit() != observer.visit(), "Independent visit authorities");
            require(arrived(frame(scout), START, SCOUT_ROW) && arrived(frame(observer), START, SCOUT_ROW),
                    "Both profiles know the original route from their first authorized frames");

            var samples = new ArrayList<Long>();
            move(observer, START, SCOUT_ROW + 2, samples);
            samples.clear();
            var observerReady = new CountDownLatch(1);
            var scoutDone = new AtomicBoolean(false);
            var observed = executor.submit(() -> observe(observer, observerReady, scoutDone));
            int[] returns = {48, 96, 144};
            int position = START;
            int checkpoints = 0;
            int rejoins = 0;
            long started = System.nanoTime();
            try {
                require(observerReady.await(10, TimeUnit.SECONDS), "Observer began its independent walk");
                for (int end : returns) {
                    checkpoints += explore(scout, position, end, samples);
                    rejoin(scout, end);
                    rejoins++;
                    position = end;
                }
                checkpoints += explore(scout, position, FINISH, samples);
            } finally {
                scoutDone.set(true);
            }
            var observation = observed.get(10, TimeUnit.SECONDS);
            require(observation.completedWalks() >= 4, "Observer moved during the shared exploration load");
            expect(scout, command("leave"), "LEFT");
            expect(observer, command("leave"), "LEFT");
            System.out.printf(Locale.ROOT, "P252_ROUTE steps=%d checkpoints=%d rejoins=%d observer_walks=%d wall_seconds=%.3f%n",
                    FINISH - START, checkpoints, rejoins, observation.completedWalks(),
                    (System.nanoTime() - started) / 1_000_000_000.0);
            summarize("P252_SCOUT_FRAME", samples);
            summarize("P252_OBSERVER_FRAME", observation.replies());
            summarize("P252_OBSERVER_FRAME_GAP", observation.gaps());
        }
    }

    /**
     * Traverse one segment through known-ground movement intents small enough for personal sight.
     * @param link each request is authorized by the scout's current account visit
     * @param start initial confirmed column
     * @param end final confirmed column
     * @param samples frame round-trip durations in nanoseconds
     * @return number of confirmed checkpoints
     * @throws Exception if a checkpoint fails
     */
    private static int explore(AccountLink link, int start, int end, List<Long> samples) throws Exception {
        int checkpoints = 0;
        for (int confirmed = start; confirmed < end; ) {
            confirmed = Math.min(confirmed + 12, end);
            move(link, confirmed, SCOUT_ROW, samples);
            checkpoints++;
        }
        return checkpoints;
    }

    /**
     * Confirm a new visit at the location of the old one after an ordinary account leave.
     * @param link the same authenticated profile
     * @param x previously confirmed column
     * @throws Exception if leave, re-entry or the restored position fails
     */
    private static void rejoin(AccountLink link, int x) throws Exception {
        long previousVisit = link.visit();
        long previousRelease = link.release();
        expect(link, command("leave"), "LEFT");
        require(link.visit() == 0 && link.release() == 0, "Leaving withdraws the previous authority");
        expect(link, command("enter"), "ENTERED");
        require(link.visit() > 0 && link.release() > 0 && link.visit() != previousVisit && link.release() != previousRelease,
                "Rejoining receives a fresh visit and release");
        require(arrived(frame(link), x, SCOUT_ROW), "Rejoined at the original confirmed position");
    }

    /**
     * Alternate short, confirmed observer movements while the scout advances under the same server scheduler.
     * @param link independent observer connection
     * @param ready released once the first observer command is accepted
     * @param done stops the load after the scout has finished
     * @return measured successful replies, gaps and observer walks
     * @throws Exception if the observer stops receiving or moving
     */
    private static Observation observe(AccountLink link, CountDownLatch ready, AtomicBoolean done) throws Exception {
        var replies = new ArrayList<Long>();
        var gaps = new ArrayList<Long>();
        int target = START + 2;
        int completed = 0;
        long lastReply = System.nanoTime();
        long started = lastReply;
        requestMove(link, target, SCOUT_ROW + 2);
        ready.countDown();
        while (!done.get()) {
            long sent = System.nanoTime();
            var terrain = frame(link);
            long received = System.nanoTime();
            replies.add(received - sent);
            gaps.add(received - lastReply);
            lastReply = received;
            if (arrived(terrain, target, SCOUT_ROW + 2)) {
                completed++;
                target = target == START ? START + 2 : START;
                requestMove(link, target, SCOUT_ROW + 2);
                started = System.nanoTime();
            }
            require(received - started < Duration.ofSeconds(8).toNanos(), "Observer reached its ordered destination");
            Thread.sleep(100);
        }
        return new Observation(replies, gaps, completed);
    }

    /**
     * Confirm a walking checkpoint and gather real round trips while the world clock advances.
     * @param link active profile
     * @param x target column
     * @param y target row
     * @param samples intervals of received frame responses
     * @throws Exception if the ordinary path is rejected or cannot finish
     */
    private static void move(AccountLink link, int x, int y, List<Long> samples) throws Exception {
        requestMove(link, x, y);
        var deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        while (System.nanoTime() < deadline) {
            long sent = System.nanoTime();
            var terrain = frame(link);
            samples.add(System.nanoTime() - sent);
            if (arrived(terrain, x, y)) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Expected confirmed movement to " + x + "," + y);
    }

    /**
     * Ask the ordinary account endpoint for a running route.
     * @param link active profile
     * @param x target column
     * @param y target row
     * @throws Exception if movement is not accepted
     */
    private static void requestMove(AccountLink link, int x, int y) throws Exception {
        expect(link, command("play").setPlay(Play.newBuilder().setAction("move")
                .setX(x + .5).setY(y + .5).setGait("RUN")), "ACCEPTED");
    }

    /**
     * Check the confirmed eye position against the center of the requested cell.
     * @param terrain solicited personal view
     * @param x expected column
     * @param y expected row
     * @return whether the requested location was confirmed
     */
    private static boolean arrived(TerrainDelta terrain, int x, int y) {
        return terrain.getEyeX() == x + .5 && terrain.getEyeY() == y + .5;
    }

    /**
     * Obtain a normal solicited full frame with matching visit authority.
     * @param link active profile
     * @return confirmed scoped terrain
     * @throws Exception if the authorized frame is missing or fails
     */
    private static TerrainDelta frame(AccountLink link) throws Exception {
        long expectedVisit = link.visit();
        long expectedRelease = link.release();
        require(expectedVisit > 0 && expectedRelease > 0, "The request already owns a visit and release");
        var reply = link.requestEnvelope(command("frame").setPlay(Play.newBuilder().setBase(0)));
        require(reply.getVisit() == expectedVisit && reply.getRelease() == expectedRelease
                && reply.getResponse().getPlay().hasTerrain(), "The frame belongs to the authority that requested it");
        return reply.getResponse().getPlay().getTerrain();
    }

    /**
     * Create, choose and enter a separate character with the ordinary account protocol.
     * @param link negotiated connection
     * @param login disposable account name
     * @param name disposable display label
     * @return the canonical player address used by the private snapshot store
     * @throws Exception if admission is not confirmed
     */
    private static String admit(AccountLink link, String login, String name) throws Exception {
        expect(link, command("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
        expect(link, command("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
        var created = expect(link, command("create").setRoster(Roster.newBuilder().setName(name)
                .setRace("human")), "CHARACTER_CREATED");
        var id = created.getRoster().getHeroes(0).getId();
        expect(link, command("select").setRoster(Roster.newBuilder().setSelected(id)), "CHARACTER_SELECTED");
        expect(link, command("enter"), "ENTERED");
        return "player:hero-" + id;
    }

    /**
     * Read exact write durations and reference-set cardinalities recorded by the server.
     * @param recording generated JVM Flight Recorder file kept in the temporary world
     * @throws IOException if the recording cannot be read
     */
    private static void report(Path recording) throws IOException {
        var writes = new ArrayList<Long>();
        int reviewedFrames = 0;
        int activePeak = 0;
        int memoryPeak = 0;
        int reservedMin = Integer.MAX_VALUE;
        int reservedMax = 0;
        try (var events = new RecordingFile(recording)) {
            while (events.hasMoreEvents()) {
                var event = events.readEvent();
                switch (event.getEventType().getName()) {
                    case "de.jadventure.ExplorationWrite" -> writes.add(event.getDuration().toNanos());
                    case "de.jadventure.PersonalViewSizes" -> {
                        int reserved = event.getInt("reservedActorReferences");
                        reservedMin = Math.min(reservedMin, reserved);
                        reservedMax = Math.max(reservedMax, reserved);
                        activePeak = Math.max(activePeak, event.getInt("activeActorReferences"));
                        memoryPeak = Math.max(memoryPeak, event.getInt("exploredCells"));
                        reviewedFrames++;
                    }
                    default -> { }
                }
            }
        }
        require(reviewedFrames > 0 && !writes.isEmpty() && activePeak > 0 && memoryPeak > 0, "Server recorded both event types");
        summarize("P252_EXPLORATION_SAVE", writes);
        System.out.printf(Locale.ROOT, "P252_REFERENCES frames=%d active_peak=%d reserved_min=%d reserved_max=%d explored_cells_peak=%d%n",
                reviewedFrames, activePeak, reservedMin, reservedMax, memoryPeak);
    }

    /**
     * Print percentile and maximum durations without creating a performance policy threshold.
     * @param label metric name
     * @param samples measured nanosecond intervals
     */
    private static void summarize(String label, List<Long> samples) {
        require(!samples.isEmpty(), "Expected recorded samples for " + label);
        var sorted = samples.stream().sorted().toList();
        System.out.printf(Locale.ROOT, "%s count=%d p50_ms=%.3f p95_ms=%.3f max_ms=%.3f%n", label, sorted.size(),
                sorted.get((int) Math.ceil(sorted.size() * .50) - 1) / 1_000_000.0,
                sorted.get((int) Math.ceil(sorted.size() * .95) - 1) / 1_000_000.0,
                sorted.getLast() / 1_000_000.0);
    }

    /**
     * Start a generated account command.
     * @param operation generated discriminator
     * @return request builder
     */
    private static Account.Builder command(String operation) {
        return Account.newBuilder().setOperation(operation);
    }

    /**
     * Require an exact reply without printing the submitted command or its private values.
     * @param link owning connection
     * @param request authorized operation
     * @param status expected message
     * @return matched response
     * @throws Exception if the result is different or the connection fails
     */
    private static Account expect(AccountLink link, Account.Builder request, String status) throws Exception {
        var response = link.request(request);
        require(status.equals(response.getMessage()), request.getOperation() + " returned " + response.getMessage());
        return response;
    }

    /**
     * Fail on a broken probe invariant.
     * @param condition invariant to verify
     * @param description diagnosis without private data
     */
    private static void require(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }

    /**
     * Independent observer progress.
     * @param replies solicited frame round trips in nanoseconds
     * @param gaps time between confirmed observer responses in nanoseconds
     * @param completedWalks number of confirmed movements
     */
    private record Observation(List<Long> replies, List<Long> gaps, int completedWalks) { }
}
