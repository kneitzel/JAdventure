package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.scene.Node;
import com.jme3.scene.Spatial;
import de.jadventure.client.view.FigureModel;
import de.jadventure.client.view.PersonalViewScene;
import de.jadventure.client.view.PersonalViewState;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static de.jadventure.client.CombatAccountProbe.expect;
import static de.jadventure.client.CombatAccountProbe.op;
import static de.jadventure.client.CombatAccountProbe.require;

/**
 * Verify that confirmed dragon phases agree across distinct personal grants.
 *
 * <p>Admit two observers at different times through the package. Check that a late
 * observer can reconstruct the shared phase and that the timeline persists across
 * a visual detail change. Confirm the transition into the encounter separately
 * from the harmless ambient cycle.</p>
 */
final class DesktopPhaseProbe {
    /** Disposable local fixture password. */
    private static final String PASSWORD = "Local-exercise-P233-phases";
    /** Peaceful motion displayed by the registered dragon behavior. */
    private static final Set<String> AMBIENT = Set.of("PATROL", "FLYING", "LANDING", "FIRE");
    /** Bound per observation condition on the running local server. */
    private static final Duration WAIT = Duration.ofSeconds(5);
    /** Seconds represented by one confirmed area step on the game contract. */
    private static final double STEP_SECONDS = .05;

    /** Static packaged check. */
    private DesktopPhaseProbe() { }

    /**
     * Exercise both actual accounts and their compiled desktop scenes without opening a native window.
     * @param args isolated server port, fixture directory and mode
     * @throws Exception if a connection, phase or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        try (var first = AccountLink.personal(port); var second = AccountLink.personal(port)) {
            prepare(first, "phaseearly64", "Early Observer");
            prepare(second, "phaselate64", "Later Observer");
            var early = new Observer(first, assets);
            var late = new Observer(second, assets);
            early.enter();
            early.poll();
            early.move(6, 2);
            await("the first observer frees the later entrance", () -> early.at(6, 2), early);
            early.checkAnonymousResident();

            joinDuringLanding(early, late);
            peacefulCycle(early, late);
            changeDetail(late);
            finishEncounter(early, late);
        }
        System.out.println("DESKTOP_PHASES_P233_OK profiles=2 elapsed=shared detail=replaced fire=harmless bite=confirmed sight=withdrawn");
    }

    /**
     * Create and select a fresh character before the staggered admission begins.
     * @param link connection with no active visit
     * @param login disposable account login
     * @param name displayed character name
     * @throws Exception if the ordinary account operation fails
     */
    private static void prepare(AccountLink link, String login, String name) throws Exception {
        expect(link, op("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
        expect(link, op("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
        var roster = expect(link, op("create").setRoster(Roster.newBuilder().setName(name).setRace("human")),
                "CHARACTER_CREATED").getRoster();
        expect(link, op("select").setRoster(Roster.newBuilder().setSelected(roster.getHeroes(0).getId())),
                "CHARACTER_SELECTED");
    }

    /**
     * Enter the second visit during an already observed landing and check a subsequent matched pose.
     * @param early observer already viewing the dragon
     * @param late observer waiting outside the world
     * @throws Exception if neither a common phase nor a matching pose can be observed
     */
    private static void joinDuringLanding(Observer early, Observer late) throws Exception {
        boolean ongoingAdmission = false;
        for (int attempt = 0; attempt < 4; attempt++) {
            long previousAnchor = phaseStart(early.dragon());
            await("the opening of a fresh landing", () -> phase(early.dragon(), "LANDING")
                    && phaseStart(early.dragon()) != previousAnchor && early.dragon().getElapsed() <= .05, early);
            var before = early.dragon();
            await("the current landing advances before the second admission",
                    () -> early.step > phaseStart(before), early);
            if (!samePhase(before, early.dragon())) {
                continue;
            }
            late.enter();
            long until = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < until) {
                late.poll(true);
                var joined = late.dragon();
                if (!samePhase(before, joined)) {
                    break;
                }
                if (joined.getElapsed() > before.getElapsed()) {
                    require(samePosition(before, joined) && before.getHeading() == joined.getHeading(),
                            "later admission matched the already confirmed landing cell and direction");
                    require(before.getReference() > 0 && joined.getReference() > 0
                                    && before.getReference() != joined.getReference(),
                            "the same phase has distinct identifying grants");
                    ongoingAdmission = true;
                    break;
                }
                Thread.sleep(6);
            }
            if (ongoingAdmission) {
                break;
            }
            late.leave();
        }
        require(ongoingAdmission, "the later account entered a phase that the first had already observed");
        await("both renderers have the same confirmed flight sample and pose", () -> {
            var a = early.dragon();
            var b = late.dragon();
            if (!phase(a, "FLYING") || !samePhase(a, b) || !samePosition(a, b) || early.step != late.step) {
                return false;
            }
            var left = early.model(a);
            var right = late.model(b);
            require(a.getHeading() == b.getHeading(), "confirmed flight direction is observer-independent");
            return samePose(left, right) && left.getLocalTranslation().y > .15f;
        }, early, late);
    }

    /**
     * Observe the full peaceful cycle, progression from the flight pose and unchanged private combat state.
     * @param early first safe observer
     * @param late second safe observer
     * @throws Exception if a phase or resource assertion fails
     */
    private static void peacefulCycle(Observer early, Observer late) throws Exception {
        var initialEarly = early.combat;
        var initialLate = late.combat;
        require(initialEarly.getHealthLimit() > 0 && initialLate.getHealthLimit() > 0,
                "both received their expected private combat state");
        var seen = new HashSet<String>();
        var cells = new HashSet<Double>();
        var landingHeights = new HashSet<Float>();
        await("patrol, flight, landing and harmless stationary fire", () -> {
            var actor = early.dragon();
            if (actor == null || !AMBIENT.contains(actor.getAnimation())) {
                return false;
            }
            require(actor.hasAnimationStartStep(), "peaceful motion carries a server start step");
            seen.add(actor.getAnimation());
            cells.add(actor.getY());
            var model = early.model(actor);
            boolean flames = flameVisible(model);
            require(flames == phase(actor, "FIRE"), "only the confirmed harmless gesture draws flames");
            if (phase(actor, "LANDING")) {
                landingHeights.add(model.getLocalTranslation().y);
            }
            if (phase(actor, "FIRE")) {
                require(!hasBiteWarning(actor) && model.getLocalTranslation().y < .15f,
                        "stand fire stays grounded and carries no bite warning");
            }
            return seen.equals(AMBIENT) && cells.size() > 1 && landingHeights.size() > 1;
        }, early, late);
        float low = landingHeights.stream().min(Float::compare).orElseThrow();
        float high = landingHeights.stream().max(Float::compare).orElseThrow();
        require(high - low > .10f, "landing visibly descends toward the ground pose");
        require(sameCombat(initialEarly, early.combat) && sameCombat(initialLate, late.combat),
                "harmless stand fire did not change either observer's health, resources, lock, actions, effects or outcomes");
    }

    /**
     * Watch an actual distance-based grant change during the same confirmed phase.
     * @param observer second admitted viewer kept outside the dragon's threat radius
     * @throws Exception if no matching phase crosses the personal geometry replacement
     */
    private static void changeDetail(Observer observer) throws Exception {
        for (int attempt = 0; attempt < 5; attempt++) {
            var identified = observer.dragon();
            require(identified != null && identified.getReference() > 0, "near tier identifies the dragon");
            observer.choose(identified);
            observer.move(3, 2);
            boolean retained = false;
            long until = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < until) {
                var prior = observer.dragon();
                Spatial oldGeometry = prior == null ? null : observer.root.getChild("actor:" + ViewWire.actorKey(prior));
                observer.poll();
                var current = observer.dragon();
                if (prior != null && prior.getReference() > 0 && current != null && current.getReference() == 0) {
                    require(oldGeometry != null && oldGeometry.getParent() == null && current.getObservation() > 0
                                    && ViewWire.actorKey(prior) != ViewWire.actorKey(current)
                                    && !current.hasInspection() && current.getName().isEmpty()
                                    && observer.selected() == null && observer.root.getChild("selection") == null,
                            "detail change installed the anonymous figure and removed the exact target and old geometry");
                    var newGeometry = observer.model(current);
                    require(((Node) oldGeometry).getChild("dragon-crest") != null
                                    && newGeometry.getChild("dragon-crest") == null,
                            "the anonymous grant draws new geometry with only its released detail");
                    if (samePhase(prior, current) && current.getElapsed() >= prior.getElapsed() && current.getElapsed() > 0) {
                        var confirmed = FigureModel.observed(observer.assets, current);
                        var restarted = FigureModel.observed(observer.assets, current.toBuilder().setElapsed(0).build());
                        require(samePose(newGeometry, confirmed), "replacement renders the new grant's confirmed age");
                        retained |= !samePose(confirmed, restarted);
                    }
                }
                if (observer.at(3, 2)) {
                    break;
                }
                Thread.sleep(6);
            }
            require(observer.at(3, 2), "route reached the lesser detail tier");
            observer.move(5, 2);
            await("return to the identifying observation tier", () -> observer.at(5, 2)
                    && observer.dragon() != null && observer.dragon().getReference() > 0, observer);
            if (retained) {
                return;
            }
        }
        throw new AssertionError("No live geometry replacement retained the active phase and elapsed time");
    }

    /**
     * Confirm a real pursuing bite, then hide its selected target behind the opaque fixture wall.
     * @param safe observer remaining at the safe viewing cell
     * @param approaching observer receiving a real confirmed bite
     * @throws Exception if the fight or sight withdrawal does not reach either packaged scene
     */
    private static void finishEncounter(Observer safe, Observer approaching) throws Exception {
        int health = approaching.combat.getHealth();
        var identified = approaching.dragon();
        approaching.choose(identified);
        approaching.move(13, 2);
        var pursuit = new HashSet<Double>();
        await("confirmed pursuit and a bite visible to both observers", () -> {
            var a = safe.dragon();
            var b = approaching.dragon();
            if (phase(a, "CHASING")) {
                pursuit.add(a.getX());
            }
            return pursuit.stream().anyMatch(x -> x < 16.5) && phase(a, "BITE") && samePhase(a, b) && samePosition(a, b)
                    && approaching.combat.getHealth() < health;
        }, safe, approaching);
        var bite = approaching.selected();
        require(phase(bite, "BITE") && hasBiteWarning(bite) && !flameVisible(approaching.model(bite)),
                "confirmed bite displaces harmless flames and warns only via the current target grant");
        require(!safe.combat.getLocked() && safe.combat.getHealth() == safe.combat.getHealthLimit(),
                "seeing a bite does not engage or harm the other account");

        long oldKey = bite.getReference();
        int escapeColumn = (int) approaching.ownActor().getX();
        approaching.move(escapeColumn, 4);
        await("reach the protected withdrawal row before another bite", () -> approaching.at(escapeColumn, 4), approaching);
        approaching.move(3, 4);
        await("approach the visible side of the withdrawal route", () -> approaching.at(3, 4), approaching);
        approaching.move(1, 4);
        await("go around the opaque wall through released cells", () -> approaching.at(1, 4), approaching);
        approaching.move(1, 1);
        await("opaque wall withdraws the dragon and exact target", () -> approaching.at(1, 1)
                && approaching.dragon() == null, approaching);
        require(approaching.selected() == null && !hasBiteWarning(approaching.selected())
                        && approaching.root.getChild("selection") == null
                        && approaching.root.getChild("actor:" + oldKey) == null,
                "withdrawn pose, warning and selection never remain in the personal scene");
    }

    /**
     * Match one named animation on a currently visible actor.
     * @param actor current actor or null after withdrawal
     * @param expected confirmed animation name
     * @return whether the observed phase matches
     */
    private static boolean phase(VisibleActor actor, String expected) {
        return actor != null && expected.equals(actor.getAnimation());
    }

    /**
     * Read the authoritative start, reserving a separate sentinel for a missing phase.
     * @param actor current dragon or null
     * @return confirmed start or a negative sentinel
     */
    private static long phaseStart(VisibleActor actor) {
        return actor != null && actor.hasAnimationStartStep() ? actor.getAnimationStartStep() : -1;
    }

    /**
     * Compare two grants without equating their private identity keys.
     * @param first earlier or independently observed actor
     * @param second later or independently observed actor
     * @return whether both carry the same named phase and authoritative start
     */
    private static boolean samePhase(VisibleActor first, VisibleActor second) {
        return phaseStart(first) >= 0 && phase(second, first.getAnimation()) && phaseStart(first) == phaseStart(second);
    }

    /**
     * Compare the server-confirmed cell centres of two active observations.
     * @param first actor in one view
     * @param second actor in another view
     * @return whether both grants display the same cell centre
     */
    private static boolean samePosition(VisibleActor first, VisibleActor second) {
        return first.getX() == second.getX() && first.getY() == second.getY();
    }

    /**
     * Compare the actual rendered lift, flap and stride at a matched confirmed age.
     * @param first articulated dragon from one current frame
     * @param second dragon posed from a matching phase sample
     * @return whether the parts are in the same pose within floating-point tolerance
     */
    private static boolean samePose(Node first, Node second) {
        return Math.abs(first.getLocalTranslation().y - second.getLocalTranslation().y) < .00001
                && sameJoint(first, second, "left-wing") && sameJoint(first, second, "left-leg");
    }

    /**
     * Compare one articulated rotation accounting for equivalent quaternion signs.
     * @param first actual scene geometry
     * @param second reference scene geometry
     * @param joint name of the matching joint
     * @return whether the rotation is visually the same
     */
    private static boolean sameJoint(Node first, Node second, String joint) {
        var a = first.getChild(joint).getLocalRotation();
        var b = second.getChild(joint).getLocalRotation();
        return Math.abs(1 - Math.abs(a.dot(b))) < .00001;
    }

    /**
     * Compare the complete private combat payload while allowing the server clock to advance.
     * @param before prior personal read
     * @param after subsequent personal read
     * @return whether all combat data except the step remains unchanged
     */
    private static boolean sameCombat(CombatState before, CombatState after) {
        return after.getStep() > before.getStep() && after.toBuilder().setStep(before.getStep()).build().equals(before);
    }

    /**
     * Inspect actual flame geometry under the rendered dragon's muzzle.
     * @param model articulated dragon for a current grant
     * @return whether its flame mesh would draw
     */
    private static boolean flameVisible(Node model) {
        var flames = model.getChild("fire");
        return flames != null && flames.getLocalCullHint() != Spatial.CullHint.Always;
    }

    /**
     * Query the native target panel's warning rows for the offered actor.
     * @param actor currently selected identified actor or null
     * @return whether the target panel will render the bite warning
     */
    private static boolean hasBiteWarning(VisibleActor actor) {
        return DesktopCombatPresentation.target(actor, actor == null).stream()
                .anyMatch(row -> row.warning() && "Beißt".equals(row.text()));
    }

    /**
     * Poll every supplied session until the described authoritative condition is observed.
     * @param condition readable assertion on timeout
     * @param matches condition over the newest decoded frames
     * @param watchers participating desktop views
     * @throws Exception if a frame fails or the condition does not arrive in time
     */
    private static void await(String condition, BooleanSupplier matches, Observer... watchers) throws Exception {
        long until = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < until) {
            for (var watcher : watchers) {
                watcher.poll();
            }
            if (matches.getAsBoolean()) {
                return;
            }
            Thread.sleep(6);
        }
        throw new AssertionError("Timed out waiting for " + condition);
    }

    /** One real account transport, with the packaged desktop reducer and jMonkeyEngine scene. */
    private static final class Observer {
        /** Ordinary ordered account connection. */
        private final AccountLink account;
        /** Same packaged asset loader for the scene and a standalone reference pose. */
        private final DesktopAssetManager assets;
        /** Drawn models and selection for this viewer only. */
        private final Node root = new Node("phase-view");
        /** Production reducer for this visit's exact generated messages. */
        private final PersonalViewState state = new PersonalViewState();
        /** Production renderer driven by the current confirmed scene. */
        private final PersonalViewScene scene;
        /** Most recent private combat data from this view. */
        private CombatState combat = CombatState.getDefaultInstance();
        /** Confirmed area step of the latest sampled frame. */
        private long step;
        /** Exact personally chosen actor key before the current grant is rechecked. */
        private long chosen;

        /**
         * Prepare an independent render tree before the account is admitted.
         * @param account selected account connection
         * @param assets packaged jMonkeyEngine assets
         */
        Observer(AccountLink account, DesktopAssetManager assets) {
            this.account = account;
            this.assets = assets;
            scene = new PersonalViewScene(root, assets);
        }

        /**
         * Enter through the roster and bind the returned exact personal frame authority.
         * @throws Exception if world admission fails
         */
        void enter() throws Exception {
            expect(account, op("enter"), "ENTERED");
            state.enter(account.visit(), account.release());
        }

        /**
         * Release the visit and withdraw its render tree before a fresh admission attempt.
         * @throws Exception if leaving fails
         */
        void leave() throws Exception {
            expect(account, op("leave"), "LEFT");
            state.withdraw();
            scene.render(state.scene());
        }

        /**
         * Read and render one actual baseline or delta using the packaged reducer's current base.
         * @throws Exception if the server reply cannot be applied to this visit
         */
        void poll() throws Exception {
            poll(false);
        }

        /**
         * Read and render a confirmed frame, forcing an absolute age sample during late admission.
         * @param full whether to request a fresh baseline rather than an ordered delta
         * @throws Exception if the response cannot be applied to this visit
         */
        void poll(boolean full) throws Exception {
            var request = state.frameRequest(1).getRequest().toBuilder();
            if (full) {
                request.getPlayBuilder().setBase(0);
            }
            var envelope = account.requestEnvelope(request);
            require(state.applyFrameReply(envelope) == PersonalViewState.Outcome.APPLIED,
                    "authenticated frame reaches its corresponding desktop scene");
            var frame = envelope.getResponse().getPlay();
            combat = frame.getCombatState();
            step = frame.getTick();
            scene.animate(step * STEP_SECONDS, 0);
            scene.render(state.scene());
            scene.select(selected());
        }

        /**
         * Request an ordinary route to a free fixture cell centre.
         * @param x east cell
         * @param y north cell
         * @throws Exception if the ordinary movement request is rejected
         */
        void move(int x, int y) throws Exception {
            expect(account, op("play").setPlay(Play.newBuilder().setAction("move").setGait("RUN")
                    .setX(x + .5).setY(y + .5)), "ACCEPTED");
        }

        /**
         * Read confirmed occupancy for this observer alone.
         * @param x east cell
         * @param y north cell
         * @return whether the currently confirmed observer occupies that cell
         */
        boolean at(int x, int y) {
            var actor = ownActor();
            return actor.getX() == x + .5 && actor.getY() == y + .5;
        }

        /**
         * Read the exact current character for this observer.
         * @return the confirmed own actor in its authorized scene
         */
        VisibleActor ownActor() {
            return state.scene().orElseThrow().actors().values().stream().filter(VisibleActor::getOwn)
                    .findFirst().orElseThrow();
        }

        /**
         * Find the dragon in the currently authorized appearances.
         * @return identified or anonymous dragon appearance released in the latest scene
         */
        VisibleActor dragon() {
            return state.scene().orElseThrow().actors().values().stream().filter(actor -> "dragon".equals(actor.getAnimal()))
                    .findFirst().orElse(null);
        }

        /** Verify a medium-distance humanoid appearance coexists with the timed dragon in the accepted frame. */
        void checkAnonymousResident() {
            var resident = state.scene().orElseThrow().actors().values().stream()
                    .filter(actor -> actor.getX() == 19.5 && actor.getY() == 2.5).findFirst().orElseThrow();
            require("npc".equals(resident.getForm()) && resident.getReference() == 0
                            && !resident.hasAnimal() && !resident.hasAnimationStartStep() && !resident.hasGesture(),
                    "anonymous humanoid retains its appearance without timed identity details");
        }

        /**
         * Obtain the actual current articulated geometry for an authorized appearance.
         * @param actor visible dragon to find by its exact geometry key
         * @return currently attached dragon model
         */
        Node model(VisibleActor actor) {
            var figure = (Node) root.getChild("actor:" + ViewWire.actorKey(actor));
            require(figure != null, "the current observation has a rendered actor node");
            require(figure.getLocalTranslation().x == actor.getX() && figure.getLocalTranslation().z == -actor.getY(),
                    "actor geometry follows the exact confirmed cell without predicting movement");
            var model = (Node) figure.getChild("dragon");
            require(model != null, "the current dragon observation has articulated geometry");
            return model;
        }

        /**
         * Choose the exact current identifying target through the desktop's grant rules.
         * @param actor currently identified dragon
         */
        void choose(VisibleActor actor) {
            require(DesktopCombatPresentation.identified(actor), "only an identified dragon may be selected");
            chosen = actor.getReference();
            scene.select(selected());
        }

        /**
         * Revalidate the chosen identifying observation against the current scene.
         * @return the selected actor while the current scene authorizes the exact key, or null
         */
        VisibleActor selected() {
            return DesktopTargetChoice.authorized(state.scene().orElse(null), chosen);
        }
    }
}
