package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.scene.Node;
import de.jadventure.client.DesktopCombatState.Kind;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.PendingCombatAction;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.VisibleActor;

import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static de.jadventure.client.CombatAccountProbe.admit;
import static de.jadventure.client.CombatAccountProbe.expect;
import static de.jadventure.client.CombatAccountProbe.op;
import static de.jadventure.client.CombatAccountProbe.require;
import static de.jadventure.client.CombatAccountProbe.state;

/**
 * Exercise two desktop visits against the packaged area's combat clock.
 *
 * <p>Select actors using released observations and watch confirmed timing, gestures,
 * cancellation and outcome events on the desktop models. Separate accounts let
 * the probe check what remains visible to a second observer.</p>
 */
final class DesktopCombatProbe {
    /** Name of the original passive opponent in the temporary world. */
    private static final String OPPONENT = "Training Ogre";
    /** Normal attack used in the desktop flow. */
    private static final String ATTACK = "combat-action:attack";
    /** A reachable cell far enough to withdraw individual identification. */
    private static final int FAR = 17;

    /** Static packaged check. */
    private DesktopCombatProbe() { }

    /**
     * Verify personal sight, confirmed attack and cancellation, and presentation-only gestures.
     * @param args isolated server port
     * @throws Exception if a connection, action or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        try (var source = AccountLink.personal(port); var observer = AccountLink.personal(port)) {
            admit(source, "source62", "Desktop Fighter");
            admit(observer, "observer62", "Desktop Observer");
            var career = source.request(op("play").setPlay(Play.newBuilder().setCareerOrder(CareerOrder.newBuilder()
                    .setOperation(CareerOrder.Operation.CHOOSE).setChoice("warrior")))).getPlay().getCareerState();
            require("WARRIOR".equals(career.getProfession()), "the server confirmed the warrior's kit");
            moveObserver(observer);

            var assets = new DesktopAssetManager(false);
            assets.registerLocator("/", ClasspathLocator.class);
            assets.registerLoader(J3MLoader.class, "j3md");
            var camera = new CameraRig();
            camera.layout(960, 600, new CameraRig.Viewport(0, 0, 960, 600));
            var desktop = new AccountDesktopView(source, new Node("fighter"), assets, camera);
            var other = new AccountDesktopView(observer, new Node("observer"), assets, new CameraRig());
            try {
                await("each account has a confirmed private frame",
                        () -> target(desktop) != null && desktop.combat().getHealthLimit() > 0
                                && other.combat().getHealthLimit() > 0, desktop, other);
                require(target(other) == null && other.confirmed().actors().values().stream()
                                .filter(actor -> actor.getReference() == 0).noneMatch(actor -> actor.hasInspection()
                                        || actor.getBossAttemptActive()),
                        "distant account gets no actionable target details from an outline");

                selectOpponent(desktop);
                long original = desktop.selected().getReference();
                require(desktop.selected().getInspection().getAttackDecision().equals("ACCEPTED")
                                && desktop.selected().getInspection().getAttackRange() == 1
                                && !desktop.selected().getInspection().getAttackProtected(),
                        "the exact recognized opponent has confirmed ordinary melee guidance");
                gesture(desktop);
                String cancelled = cancelBeforeRelease(desktop);
                require(desktop.combat().getPendingActionsList().stream().noneMatch(row -> row.getOrderId().equals(cancelled))
                                && desktop.combatEvents().stream().noneMatch(row -> row.orderId().equals(cancelled)
                                        && (row.kind() == Kind.RELEASE || row.kind() == Kind.HIT)),
                        "confirmed cancellation removes the phase without releasing damage");

                desktop.attack(original, false);
                await("the desktop received a real confirmed hit", () -> desktop.combatEvents().stream()
                        .anyMatch(row -> row.kind() == Kind.HIT && row.amount() > 0), desktop, other);
                var hit = desktop.combatEvents().stream().filter(row -> row.kind() == Kind.HIT).findFirst().orElseThrow();
                require(desktop.combatEvents().stream().anyMatch(row -> row.kind() == Kind.RELEASE
                                && hit.orderId().equals(row.orderId()) && hit.step() == row.step()),
                        "release and effective damage refer to the same server order and step");
                require(other.combatEvents().isEmpty() && other.combat().getPendingActionsCount() == 0
                                && other.combat().getOutcomesCount() == 0, "observer receives none of the fighter's private events");

                // Begin walking, then keep the already issued opponent selected during the confirmed route.
                camera.lookAt(FAR + .5, 1.5);
                var destination = camera.screen(FAR + .5, 1.5, 0);
                desktop.click(destination.x(), destination.y());
                selectOpponent(desktop);
                await("the selected actor's server-confirmed range changes while it remains identified",
                        () -> desktop.selected() != null
                                && "RANGE".equals(desktop.selected().getInspection().getAttackDecision()), desktop, other);
                await("the live view withdraws the same exact selection",
                        () -> desktop.targetWithdrawn() && desktop.selected() == null && target(desktop) == null, desktop, other);
                require(desktop.combat().getPendingActionsCount() == 0, "no pending action survives the cancellation or target withdrawal");
                desktop.attack(original, false);
                long later = desktop.combat().getStep() + 4;
                await("the clock advances after stale desktop input", () -> desktop.combat().getStep() >= later, desktop, other);
                require(desktop.combatEvents().stream().filter(row -> row.kind() == Kind.HIT).count() == 1,
                        "the stale tool action cannot book another hit");

                desktop.stopPolling();
                await("the worker returns the exact connection", desktop::canReturnLink, desktop, other);
                require(desktop.combat().getHealthLimit() == 0 && desktop.combatEvents().isEmpty(),
                        "detaching the visit removes its status and event history");
                require("TARGET".equals(state(source, CombatOrder.Operation.SUBMIT, UUID.randomUUID().toString(), original)
                        .getDecision()), "the server rejects the previously issued but withdrawn target");
                expect(source, op("logout"), "SIGNED_OUT");
            } finally {
                desktop.close();
                other.close();
            }
        }
        System.out.println("DESKTOP_COMBAT_P254_OK profiles=2 hit=confirmed cancel=exact target=withdrawn gesture=local");
    }

    /**
     * Begin a real route so the observer and fighter receive different personal sight.
     * @param link personally admitted observing connection
     * @throws Exception if the route or frame fails
     */
    private static void moveObserver(AccountLink link) throws Exception {
        link.request(op("frame").setPlay(Play.newBuilder().setBase(0)));
        expect(link, op("play").setPlay(Play.newBuilder().setAction("move").setGait("RUN")
                .setX(FAR + .5).setY(2.5)), "ACCEPTED");
        long deadline = System.nanoTime() + Duration.ofSeconds(14).toNanos();
        while (System.nanoTime() < deadline) {
            var frame = link.request(op("frame").setPlay(Play.newBuilder().setBase(0))).getPlay();
            if (frame.getActorsList().stream().anyMatch(actor -> actor.getOwn()
                    && actor.getX() == FAR + .5 && actor.getY() == 2.5)) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Observer did not reach the separate viewing position");
    }

    /**
     * Select the recognized original opponent using the ordinary desktop target cycle.
     * @param desktop active personal view
     */
    private static void selectOpponent(AccountDesktopView desktop) {
        var target = target(desktop);
        require(target != null, "recognized opponent before selection");
        for (int i = 0; i < desktop.confirmed().actors().size(); i++) {
            desktop.cycleTarget();
            if (desktop.selected() != null && desktop.selected().getReference() == target.getReference()) {
                return;
            }
        }
        throw new AssertionError("The exact opponent was not selectable");
    }

    /**
     * Read the currently identified opponent only, never its anonymous appearance.
     * @param desktop current personally admitted view
     * @return exact opponent or null
     */
    private static VisibleActor target(AccountDesktopView desktop) {
        var frame = desktop.confirmed();
        return frame == null ? null : frame.actors().values().stream()
                .filter(actor -> actor.getReference() > 0 && OPPONENT.equals(actor.getName())).findFirst().orElse(null);
    }

    /**
     * Advance visual motion and later genuine server frames without scheduling a game action.
     * @param desktop current fighter visit
     * @throws InterruptedException if waiting is interrupted
     */
    private static void gesture(AccountDesktopView desktop) throws InterruptedException {
        var before = desktop.combat();
        desktop.gesture();
        desktop.animate(.15f);
        desktop.animate(.30f);
        await("a confirmed frame after local gesture and phase playback", () -> desktop.combat().getStep() > before.getStep() + 2,
                desktop);
        var after = desktop.combat();
        require(after.getHealth() == before.getHealth() && after.getAvailable() == before.getAvailable()
                        && after.getOutcomesList().equals(before.getOutcomesList()) && after.getPendingActionsCount() == 0,
                "local animation leaves the confirmed resources and combat journal unchanged");
    }

    /**
     * Cancel the exact server-announced attack during its short wind-up.
     * @param desktop current fighter visit
     * @return ID of the confirmed canceled phase
     * @throws InterruptedException if waiting is interrupted
     */
    private static String cancelBeforeRelease(AccountDesktopView desktop) throws InterruptedException {
        desktop.attack(false);
        await("server announces the active attack before its release",
                () -> desktop.combat().getPendingActionsList().stream().anyMatch(row -> ATTACK.equals(row.getTechnique())), desktop);
        PendingCombatAction pending = desktop.combat().getPendingActionsList().stream()
                .filter(row -> ATTACK.equals(row.getTechnique())).findFirst().orElseThrow();
        desktop.cancelAttack(pending.getOrderId());
        await("exact cancellation appears in the filtered event model", () -> desktop.combatEvents().stream()
                .anyMatch(row -> row.kind() == Kind.CANCEL && pending.getOrderId().equals(row.orderId())), desktop);
        return pending.getOrderId();
    }

    /**
     * Pump the real desktop account workers and their applied projections.
     * @param label named check for failure output
     * @param done confirmed condition
     * @param views active desktop controllers
     * @throws InterruptedException if waiting is interrupted
     */
    private static void await(String label, BooleanSupplier done, AccountDesktopView... views) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        while (!done.getAsBoolean() && System.nanoTime() < end) {
            for (var view : views) {
                view.update(System.nanoTime());
                require(!view.failed(), "lost visit while waiting for " + label);
            }
            Thread.sleep(2);
        }
        require(done.getAsBoolean(), label);
    }
}
