package org.jadv.client.exploration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jadv.client.render.scene.PersonalScene;
import org.jadv.client.workspace.tools.Tools;
import org.jadv.protocol.codec.Play;
import org.jadv.protocol.map.Patch;
import org.jadv.protocol.message.Actor;
import org.jadv.protocol.message.Frame;
import org.jadv.protocol.message.Game;
import org.jadv.protocol.model.Hero;
import org.jadv.protocol.terrain.Point;

/** Local synthetic releases for the reference scene. The caller selects each instant explicitly. */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class GraphicsReference {
    /** Physical framebuffer target for both comparison profiles. */
    static final int WIDTH = 1920;
    /** Fixed physical framebuffer height. */
    static final int HEIGHT = 1080;
    /** Each section lasts forty seconds on the synthetic timeline. */
    private static final long SECTION_MS = 40_000;
    /** The source world advances one confirmed step every fifty milliseconds. */
    private static final int TICK_MS = 50;
    /** Centre of the original flat, identified test surface. */
    private static final Point ANCHOR = new Point(32,32);
    /** Exact owner of every release, independent of OS user and profile. */
    static final Hero HERO = new Hero(new UUID(0,39), "Referenz", "human");
    /** Deterministic map with no network or private persistence. */
    private static final Patch GRASS = new Patch(0,0,"g".repeat(Patch.SIDE * Patch.SIDE));
    /** Public examples of the two combat loadouts. */
    private static final Set<String> SWORD = Set.of("reference-sword","reference-shield");
    /** Two-handed loadout for the weapon transition. */
    private static final Set<String> GREATSWORD = Set.of("reference-greatsword");
    /** Stable catalog names supplied with the simulated release. */
    private static final Map<String,String> GEAR = Map.of("reference-sword","sword",
            "reference-shield","shield","reference-greatsword","greatsword");
    /** Selected total of one self, a dragon and independent human observations. */
    private final Tier tier;

    /** Number of figures in each supported comparison, including the player and dragon. */
    @lombok.RequiredArgsConstructor
    enum Tier {
        /** One own human, eight other humans and one dragon. */
        TEN(10),
        /** One own human, forty-eight other humans and one dragon. */
        FIFTY(50),
        /** One own human, ninety-eight other humans and one dragon. */
        HUNDRED(100);

        /** Fixed number of individually visible actors in the main case. */
        final int actors;
    }

    /** Independent view fixtures. Only the first is intended for comparison runs. */
    enum Visibility {
        /** All reference actors have ordinary individual observations. */
        INDIVIDUAL,
        /** Move other humans into pairs with nearby projected positions. */
        GROUPED,
        /** Withdraw one identity and replace another with an untargetable outline. */
        CONCEALED
    }

    /** Staged comparison with an explicit section at every allowed timestamp. */
    enum Phase {
        /** Walking and camera movement. */
        MOVEMENT,
        /** Strike, block and an authorised change of weapons. */
        COMBAT,
        /** Flight, harmless fire and landing. */
        FLIGHT
    }

    /** A single reconstructable reference image and its prescribed camera.
     * @param phase current section
     * @param time original requested sample time in milliseconds
     * @param camera reproducible camera centre in world metres
     * @param zoom requested percentage
     * @param play immutable personal projection treated as a confirmed input
     */
    record Snapshot(Phase phase, long time, Point camera, int zoom, Play play) {
        /** Fit a fresh instance of the production camera without player input or side effects.
         * @return configured world camera for this exact release
         */
        CameraRig rig() {
            var rig = new CameraRig();
            rig.layout(WIDTH,HEIGHT,new Tools.Box(0,0,WIDTH,HEIGHT));
            rig.accept(play.frame().actors().getFirst(),play.patch());
            rig.zoom((zoom - 100) / 10.0, WIDTH * .5, HEIGHT * .5);
            var prior = rig.centre();
            rig.pan(camera.x() - prior.x(), camera.y() - prior.y());
            return rig;
        }

        /** Apply one prepared observation and camera through the ordinary scene path.
         * @param scene detached test or reference viewport
         */
        void applyTo(PersonalScene scene) {
            scene.show(WIDTH,HEIGHT,HERO,play,rig(),play.patch(),Map.of());
            scene.update();
        }
    }

    /** Reconstruct any requested sample without sleeping, replaying earlier ticks or inventing later state.
     * @param millis relative sample timestamp within the comparison
     * @param visibility separately selected visibility scenario
     * @return a consistent release and camera for this instant
     * @throws IllegalArgumentException outside the reference timeline
     */
    Snapshot snapshot(long millis, Visibility visibility) {
        if (millis < 0 || millis >= 3 * SECTION_MS) throw new IllegalArgumentException("Invalid reference sample");
        long confirmed = millis / TICK_MS * TICK_MS;
        var phase = Phase.values()[(int) (confirmed / SECTION_MS)];
        long since = confirmed % SECTION_MS;
        var actors = new ArrayList<Actor>();
        actors.add(human(0, phase, since, ANCHOR));
        int peers = tier.actors - 2;
        for (int i = 0; i < peers; i++) {
            var place = place(i, peers, visibility == Visibility.GROUPED);
            if (visibility != Visibility.CONCEALED || i >= 2) {
                actors.add(human(i+1, phase, since, place));
            } else if (i == 1) {
                actors.add(new Actor("Gestalt · Unbekannt",place.x(),place.y(),0,"idle",0,
                        Set.of(),null,0,0,1000));
            }
        }
        actors.add(dragon(phase,since));
        long seq = confirmed / TICK_MS + 1;
        var frame = new Frame(seq, List.copyOf(actors), Map.of(), GEAR, actors.getFirst().equipped(), "walk", "", "");
        var play = new Play(null,frame,seq,0,List.of(),true,true,seq,null,GRASS,
                null,null,null,null,null,List.of());
        double cameraTime = millis / (double) SECTION_MS;
        Point camera = new Point(ANCHOR.x() + StrictMath.sin(cameraTime * StrictMath.PI) * .8,
                ANCHOR.y() + StrictMath.sin(cameraTime * .5 * StrictMath.PI) * .65);
        return new Snapshot(phase, millis, camera, 50, play);
    }

    /** Lay out the individually visible clients in short rows of fixed spacing.
     * @param index zero-based position among the other humans before applying visibility
     * @param peers number of original other humans
     * @param grouped whether to create pairs for the separate grouping inspection
     * @return reproducible ground metres
     */
    private static Point place(int index, int peers, boolean grouped) {
        int count = grouped ? (peers + 1) / 2 : peers;
        int position = grouped ? index / 2 : index;
        int columns = Math.min(15, Math.max(4, (int) Math.ceil(Math.sqrt(count * 2.0))));
        int rows = (count + columns - 1) / columns;
        int row = position / columns;
        int inRow = Math.min(columns, count - row * columns);
        double x = (position % columns - (inRow - 1) * .5) * 1.24 + (grouped ? index % 2 * .18 : 0);
        double y = (row - (rows - 1) * .5) * 2.0;
        // Leave the player's position in its own row between actor columns.
        if (Math.abs(y) < .1 && Math.abs(x) < .75) y += .85;
        return new Point(ANCHOR.x()+x,ANCHOR.y()+y);
    }

    /** Create the same admitted human or observation for the selected confirmed tick.
     * @param index local observer index, zero for self
     * @param phase current reference section
     * @param since elapsed confirmed milliseconds in that section
     * @param base initial position
     * @return scripted animation, equipment and confirmed position
     */
    private static Actor human(int index, Phase phase, long since, Point base) {
        long motion = (since + index * 75L) % 4_000;
        double travel = phase == Phase.MOVEMENT ? Math.min(motion,4_000 - motion) / 5_000.0 : 0;
        String action = switch (phase) {
            case MOVEMENT -> motion < 2_000 ? "walk" : "run";
            case COMBAT -> since % 2_000 < 1_000 ? "attack" : "block";
            case FLIGHT -> "idle";
        };
        Set<String> equipment = phase == Phase.COMBAT && since >= 20_000 ? GREATSWORD : SWORD;
        long key = index == 0 ? 0 : index + 1;
        String name = index == 0 ? HERO.name() : "Referenz " + index;
        return new Actor(name,base.x()+travel,base.y(),motion < 2_000 ? 90 : 270,
                action,(since % 1_000) / 1000.0,equipment,null,key,0);
    }

    /** Create the reference dragon without any live combat or collision decisions.
     * @param phase current reference section
     * @param since elapsed confirmed milliseconds in that section
     * @return observed dragon pose
     */
    private static Actor dragon(Phase phase, long since) {
        long part = since % 12_000;
        String action = phase != Phase.FLIGHT ? "idle" : part < 6_000 ? "fly" : part < 9_000 ? "fire" : part < 9_400 ? "land" : "idle";
        double lift = phase == Phase.FLIGHT ? StrictMath.sin(since / 5_000.0) * 1.4 : 0;
        double elapsed = switch (action) {
            case "fly" -> part / 1000.0;
            case "fire" -> (part - 6_000) / 1000.0;
            case "land" -> (part - 9_000) / 1000.0;
            default -> (since % 2_400) / 1000.0;
        };
        return new Actor(Game.ACCOUNT_DRAGON,ANCHOR.x()+5.25+lift,ANCHOR.y()+3.0,270,
                action,elapsed,Set.of(),null,999,-1);
    }
}
