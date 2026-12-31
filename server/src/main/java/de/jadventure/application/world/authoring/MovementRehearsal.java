package de.jadventure.application.world.authoring;

import de.jadventure.application.world.ObjectManagement;
import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.PlayerVisits;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Map;
import de.jadventure.business.world.area.Map.Cell;
import de.jadventure.business.world.area.Zone;
import de.jadventure.business.world.player.CharacterNames;
import de.jadventure.business.world.player.GridMovement.Gait;
import de.jadventure.business.world.player.Inventory;
import de.jadventure.business.world.player.Player;
import de.jadventure.facade.game.client.protocol.Play;

import java.io.IOException;
import java.io.PrintStream;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Replay built-in author movement scenarios with ordinary V2 admission and path handling.
 *
 * <p>Every invocation starts at the named entry of a synthetic map, with a new in-memory
 * store, a fixed time origin and an explicit random seed. The scripted inputs use the
 * generated movement payload. Only the local authoring command supplies tick times and
 * gate state changes. The resulting trace reports the cells confirmed by {@link PlayerVisits}.</p>
 */
final class MovementRehearsal {
    /** Named entrance used by both isolated practice maps. */
    private static final String ENTRY = "start";
    /** Gate ID shared by the two original layouts. */
    private static final String GATE = "practice-gate";
    /** Columns of the practice layouts. */
    private static final int WIDTH = 4;

    /** The command creates a new rehearsal for each run. */
    private MovementRehearsal() {
    }

    /**
     * List the available rehearsals or play one with a selected character and seed.
     * @param args command arguments including the movement discriminator
     * @param output trace receiver
     * @throws IOException if a fresh rehearsal world cannot be stored or entered
     * @throws IllegalArgumentException if selection, character or seed is invalid
     */
    static void run(String[] args, PrintStream output) throws IOException {
        if (args.length == 1) {
            output.println("detour        Walk around a closed gate, run one step, then stop.");
            output.println("closing-gate  Close a gate in front of a runner, then submit a new walk.");
            return;
        }
        if (args.length != 4 || !CharacterNames.valid(args[2])) {
            throw new IllegalArgumentException("Expected movement CASE CHARACTER SEED with a valid character name");
        }
        long seed = Long.parseLong(args[3]);
        switch (args[1]) {
            case "detour" -> detour(start(args[1], args[2], seed, 3, 1, output));
            case "closing-gate" -> closingGate(start(args[1], args[2], seed, 1, 0, output));
            default -> throw new IllegalArgumentException("Unknown movement scenario " + args[1]);
        }
    }

    /**
     * Build the chosen map with a fresh admitted practice player.
     * @param scenario stable built-in case key
     * @param character selected local practice character
     * @param seed chosen deterministic identity seed
     * @param height number of map rows
     * @param row row containing the start and gate
     * @param output trace receiver
     * @return the independent rehearsal session
     * @throws IOException if the test map cannot be admitted
     */
    private static Session start(String scenario, String character, long seed, int height, int row, PrintStream output)
            throws IOException {
        var random = new Random(seed);
        String key = "movement-" + scenario;
        var map = new Map(key, WIDTH, height, new Cell(0, row), java.util.Map.of(GATE, new Cell(2, row)));
        var definition = new WorldDefinition(new WorldAddress(map.id()), identity(random),
                "Original V2 movement rehearsal", "MIT", List.of(), map.attributes());
        var catalog = new WorldCatalog(identity(random), List.of(definition), List.of());
        var objects = new ObjectManagement(new Persistence(catalog.newIsolatedStore()));
        var maps = new WorldMaps(objects, () -> identity(random));
        var visits = new PlayerVisits(objects, maps);
        var zone = maps.openZone(map.id());
        var visit = visits.enter(new Player(character, new Inventory(List.of())), new AreaId("zone:" + key), ENTRY);
        Cell entry = visit.location().cell();
        output.printf(Locale.ROOT, "Scenario %s character=%s entry=%s at %d,%d seed=%d%n",
                scenario, character, ENTRY, entry.x(), entry.y(), seed);
        return new Session(visits, visit, zone, output);
    }

    /**
     * Return a stable identity from the chosen rehearsal seed.
     * @param random rehearsal-owned generator
     * @return reproducible UUID for this position in the sequence
     */
    private static UUID identity(Random random) {
        return new UUID(random.nextLong(), random.nextLong());
    }

    /**
     * Route around an authored obstacle and stop after a confirmed running step.
     * @param session fresh practice session with the gate closed
     */
    private static void detour(Session session) {
        session.move(0, 2, 1, Gait.WALK);
        session.move(0, 3, 1, Gait.WALK);
        for (long time = 500; time <= 2_500; time += 500) {
            session.tick(time);
        }
        session.move(2_500, 0, 0, Gait.RUN);
        session.tick(2_750);
        session.stop(2_750);
        session.tick(3_250);
    }

    /**
     * Interrupt a route at a gate and require a new order after it reopens.
     * @param session fresh practice session on the one-row map
     */
    private static void closingGate(Session session) {
        session.gate(0, true);
        session.move(0, 3, 0, Gait.RUN);
        session.tick(250);
        session.gate(250, false);
        session.tick(500);
        session.gate(500, true);
        session.tick(750);
        session.move(750, 3, 0, Gait.WALK);
        session.tick(1_250);
        session.tick(1_750);
    }

    /**
     * Drive one authoritative visit with the fixed time of each scripted input.
     * @param visits ordinary admission and movement service
     * @param visit isolated practice attachment
     * @param zone independent gate state
     * @param output confirmed trace receiver
     */
    private record Session(PlayerVisits visits, PlayerVisits.Visit visit, Zone zone, PrintStream output) {
        /**
         * Submit a generated move to the ordinary grid service.
         * @param time milliseconds since the start of this rehearsal
         * @param x target column
         * @param y target row
         * @param gait requested movement mode
         */
        private void move(long time, int x, int y, Gait gait) {
            var input = Play.newBuilder().setAction("move").setX(x + .5).setY(y + .5).setGait(gait.name()).build();
            var target = new Cell((int) input.getX(), (int) input.getY());
            var result = visits.requestMove(visit, target, Gait.valueOf(input.getGait()), TimeUnit.MILLISECONDS.toNanos(time));
            output.printf(Locale.ROOT, "%04d %s %d,%d %s %s%n",
                    time, input.getAction(), target.x(), target.y(), input.getGait(), result);
        }

        /**
         * Record the position the movement service actually confirms at this scripted tick.
         * @param time milliseconds since the start of this rehearsal
         */
        private void tick(long time) {
            var cell = visits.advance(visit, TimeUnit.MILLISECONDS.toNanos(time)).cell();
            output.printf(Locale.ROOT, "%04d confirmed %d,%d%n", time, cell.x(), cell.y());
        }

        /**
         * Change the gate in the isolated copy before the next authored step.
         * @param time milliseconds since the start of this rehearsal
         * @param open desired passability
         */
        private void gate(long time, boolean open) {
            zone.setGateOpen(GATE, open);
            output.printf(Locale.ROOT, "%04d gate %s%n", time, open ? "open" : "closed");
        }

        /**
         * Stop the active route at the most recently confirmed position.
         * @param time milliseconds since the start of this rehearsal
         */
        private void stop(long time) {
            visits.stop(visit);
            output.printf(Locale.ROOT, "%04d stop requested%n", time);
        }
    }
}
