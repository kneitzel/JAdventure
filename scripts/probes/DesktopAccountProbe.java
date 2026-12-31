package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.scene.Node;
import de.jadventure.client.view.FigureModel;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import java.net.ServerSocket;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * Exercise the desktop account worker and personal scene against a packaged server.
 *
 * <p>The headless probe pumps the desktop state through connection and visit admission.
 * It waits for released observations and compares the actual scene and account
 * properties exposed by the UI model. Native window rendering is checked separately.</p>
 */
final class DesktopAccountProbe {
    /** Disposable login unique to the P233 account server. */
    private static final String LOGIN = "desktop33";
    /** Synthetic disposable credential used only in the probe. */
    private static final String PASSWORD = "Exercise-only-P233";

    /** Prevent instantiation. */
    private DesktopAccountProbe() { }

    /**
     * Run the native desktop's model and account code against a real isolated account WebSocket.
     * @param args isolated server port
     * @throws Exception if an exchange or verification fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        try (var first = new DesktopAccount(port); var replacement = new DesktopAccount(port)) {
            first.connect("bad address");
            require(first.port() == port && first.notice().equals("BAD_ADDRESS"), "invalid input preserves selected server");
            int closedPort;
            try (var config = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
                closedPort = config.getLocalPort();
            }
            first.connect("127.0.0.1:" + closedPort);
            await(first, "UNAVAILABLE");
            require(first.port() == port, "failed negotiation preserves selected server");
            first.signIn(LOGIN, PASSWORD, true);
            await(first, "REGISTERED");
            first.signIn(LOGIN, "Wrong-Password-P233", false);
            await(first, "LOGIN_REJECTED");
            require(first.port() == port && first.page() == DesktopAccount.Page.SIGN_IN, "login failure keeps endpoint");
            first.signIn(LOGIN, PASSWORD, false);
            await(first, "SIGNED_IN");
            require(first.roster().getRacesList().stream().anyMatch(race -> "orc".equals(race.getId())
                    && race.getFormsList().contains("female")), "published race and body catalogue");
            first.create("Urka Scout", "orc", "bad-body");
            await(first, "CHARACTER_REJECTED");
            first.create("Urka Scout", "orc", "female");
            await(first, "CHARACTER_CREATED");
            var hero = first.roster().getHeroes(0);
            require("female".equals(hero.getForm()), "server persists selected body form");
            first.select(hero.getId());
            await(first, "CHARACTER_SELECTED");
            first.enter();
            await(first, "ENTERED");
            require(first.page() == DesktopAccount.Page.WORLD, "authorized native entry");
            require(first.profile().hero().equals(UUID.fromString(hero.getId())), "layout keys exact server character");
            long oldVisit = first.worldLink().visit();
            replacement.signIn(LOGIN, PASSWORD, false);
            await(replacement, "TAKEOVER_OFFER");
            require(replacement.page() == DesktopAccount.Page.TAKEOVER && replacement.login().equals(LOGIN)
                    && replacement.worldLink().visit() == 0, "concrete offer has not yet been consumed");
            first.worldLink().request(Account.newBuilder().setOperation("frame"));
            replacement.take();
            await(replacement, "TAKEN_OVER");
            require(replacement.page() == DesktopAccount.Page.WORLD && replacement.worldLink().visit() != oldVisit,
                    "exact offered lease has a new visit");
            oldVisit = replacement.worldLink().visit();
            replacement.worldLink().close();
            replacement.leaveWorld(true, System.nanoTime());
            require(replacement.page() == DesktopAccount.Page.RESUME && replacement.recoverySeconds() > 0,
                    "loss starts the original recovery countdown");
            await(replacement, "RESUMED");
            require(replacement.page() == DesktopAccount.Page.WORLD && replacement.worldLink().visit() != oldVisit
                    && replacement.profile().hero().equals(UUID.fromString(hero.getId())), "resumption preserves owned character");
            scene(replacement);
            replacement.leaveWorld(false, System.nanoTime());
            await(replacement, "LEFT");
            require(replacement.page() == DesktopAccount.Page.ROSTER, "return to authorized roster");
            String updated = "Replacement-only-P261";
            replacement.startPasswordChange();
            require(replacement.voluntaryPassword(), "owner can voluntarily change the password");
            replacement.password(PASSWORD, updated);
            await(replacement, "PASSWORD_CHANGED");
            replacement.signOut();
            await(replacement, "SIGNED_OUT");
            replacement.signIn(LOGIN, PASSWORD, false);
            await(replacement, "LOGIN_REJECTED");
            replacement.signIn(LOGIN, updated, false);
            await(replacement, "SIGNED_IN");
            replacement.select(hero.getId());
            await(replacement, "CHARACTER_SELECTED");
            replacement.enter();
            await(replacement, "ENTERED");
            replacement.worldLink().close();
            replacement.leaveWorld(true, System.nanoTime());
            replacement.update();
            replacement.reset();
            require(replacement.page() == DesktopAccount.Page.SIGN_IN && !replacement.busy()
                    && replacement.port() == port, "cancelled negotiation frees sign-in on the same endpoint");
        }
        deadlineAfterReady(port);
        responseDeadline(port, true);
        responseDeadline(port, false);
        System.out.println("DESKTOP_ACCOUNT_P233_OK");
        System.out.println("DESKTOP_RECOVERY_P261_OK automatic=true cancel=sign-in ready-deadline=original reply-deadline=worker");
    }

    /**
     * Advance the test clock exactly as the network worker finishes READY.
     * A separate real link proves the expired attempt left the single-use token unredeemed.
     * @param port fresh account route on the packaged server
     * @throws Exception if either connection or deadline evidence fails
     */
    private static void deadlineAfterReady(int port) throws Exception {
        var renderTime = new AtomicLong(100);
        var readyReached = new AtomicBoolean();
        long deadline = renderTime.get() + TimeUnit.SECONDS.toNanos(30);
        try (var desktop = new DesktopAccount(port, () -> {
            if (Thread.currentThread().getName().equals("desktop-account")) {
                readyReached.set(true);
                return deadline;
            }
            return renderTime.get();
        }); var verifier = new AccountLink(port)) {
            prepareVisit(desktop, "ready261", "Ready Scout");
            var ownedLink = desktop.worldLink();
            String original = ownedLink.request(Account.newBuilder().setOperation("roster")).getToken();
            require(!original.isEmpty(), "admitted owner has a short-lived reconnect credential");
            ownedLink.close();
            desktop.leaveWorld(true, renderTime.get());
            long waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
            while (!"RESUME_RETRY".equals(desktop.notice()) && System.nanoTime() < waitUntil) {
                desktop.update();
                Thread.sleep(10);
            }
            require(readyReached.get() && "RESUME_RETRY".equals(desktop.notice()), "fresh READY is reached at exact expiry");
            renderTime.set(deadline);
            desktop.update();
            require(desktop.page() == DesktopAccount.Page.SIGN_IN && desktop.notice().equals("RESUME_EXPIRED"),
                    "original expiry is terminal and frees the same server sign-in");
            String status;
            do {
                status = verifier.request(Account.newBuilder().setOperation("resume").setToken(original)).getMessage();
                if (!status.equals("RESUMED")) {
                    Thread.sleep(10);
                }
            } while (status.equals("RESUME_UNAVAILABLE") && System.nanoTime() < waitUntil);
            require(status.equals("RESUMED"), "late READY never sent the token and the verifier could redeem it");
        }
    }

    /**
     * Let the network worker observe a real correlated reply without advancing the render loop.
     * A timely reply is still accepted after a stalled renderer. An exact-cutoff reply is already late.
     * @param port fresh account route on the packaged server
     * @param timely whether the test clock should put the reply one nanosecond before the deadline
     * @throws Exception if the exchange or confirmation outcome fails
     */
    private static void responseDeadline(int port, boolean timely) throws Exception {
        var renderTime = new AtomicLong(100);
        long deadline = renderTime.get() + TimeUnit.SECONDS.toNanos(30);
        var workerTimeReads = new AtomicInteger();
        var responseMatched = new CountDownLatch(1);
        try (var desktop = new DesktopAccount(port, () -> {
            if (Thread.currentThread().getName().equals("desktop-account") && workerTimeReads.incrementAndGet() == 2) {
                responseMatched.countDown();
                return timely ? deadline - 1 : deadline;
            }
            return renderTime.get();
        })) {
            String hero = prepareVisit(desktop, timely ? "early261" : "late261", timely ? "Early Scout" : "Late Scout");
            long previous = desktop.worldLink().visit();
            desktop.worldLink().close();
            desktop.leaveWorld(true, renderTime.get());
            Thread.sleep(150);
            desktop.update();
            require(responseMatched.await(6, TimeUnit.SECONDS), "worker matched a real resume reply during the paused renderer");
            renderTime.set(deadline + 1);
            await(desktop, timely ? "RESUMED" : "RESUME_EXPIRED");
            if (timely) {
                require(desktop.worldLink().visit() != previous && desktop.profile().hero().toString().equals(hero),
                        "late render update retained the timely rotated visit and the original figure");
                var authorized = desktop.worldLink().request(Account.newBuilder().setOperation("frame"));
                require(authorized.getMessage().equals("VIEW_PUSH_ACTIVE"), "the timely restored link remains usable");
            } else {
                require(desktop.page() == DesktopAccount.Page.SIGN_IN && desktop.worldLink() == null,
                        "a reply at the exact original deadline leaves a usable sign-in and no admitted link");
            }
        }
    }

    /**
     * Set up a fresh disposable desktop visit for a recovery deadline test.
     * @param desktop native account flow connected to the isolated package
     * @param login unique disposable account login
     * @param name displayed figure name
     * @return the confirmed private character key
     * @throws Exception if an account operation fails
     */
    private static String prepareVisit(DesktopAccount desktop, String login, String name) throws Exception {
        desktop.signIn(login, PASSWORD, true);
        await(desktop, "REGISTERED");
        desktop.signIn(login, PASSWORD, false);
        await(desktop, "SIGNED_IN");
        desktop.create(name, "human", "female");
        await(desktop, "CHARACTER_CREATED");
        String hero = desktop.roster().getHeroes(0).getId();
        desktop.select(hero);
        await(desktop, "CHARACTER_SELECTED");
        desktop.enter();
        await(desktop, "ENTERED");
        return hero;
    }

    /**
     * Build the packaged renderer and check private equipment plus a display-only attack gesture.
     * @param desktop resumed account workflow
     * @throws Exception if real WebSocket or local geometry fails
     */
    private static void scene(DesktopAccount desktop) throws Exception {
        var link = desktop.worldLink();
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        var view = new AccountDesktopView(link, new Node(), assets, new CameraRig());
        try {
            poll(view, () -> view.confirmed() != null && view.confirmed().items().values().stream()
                    .anyMatch(item -> item.getX() == 2.5 && item.getY() == 1.5));
            var piece = view.confirmed().items().values().stream()
                    .filter(item -> item.getX() == 2.5 && item.getY() == 1.5).findFirst().orElseThrow();
            idle(view);
            var carried = link.request(Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setAction("pickup")
                    .setActionId(UUID.randomUUID().toString()).setItem(piece.getId()))).getPlay().getReceipt().getItem();
            require(!carried.isEmpty(), "confirmed floor-to-private piece transfer");
            poll(view, () -> view.confirmed() != null && view.confirmed().carried().contains(carried));
            view.equip(carried);
            poll(view, () -> own(view) != null && own(view).getEquipmentList().contains("SHIELD"));
            var before = own(view);
            var life = before.getInspection().getLifePercent();
            require(before.getRace().equals("orc") && before.getBody().equals("female")
                    && before.getSlotsList().stream().anyMatch(slot -> slot.getItem().equals(carried)),
                    "renderer receives the exact private slot, body and owner health");
            require(FigureModel.observed(assets, before).getChild("shield") != null, "confirmed model equips shield");
            require(view.confirmed().items().values().stream().noneMatch(item -> item.getId().equals(piece.getId())),
                    "withdrawn floor piece is absent");
            idle(view);
            var baseline = link.request(Account.newBuilder().setOperation("frame").setPlay(Play.newBuilder().setBase(0)));
            view.gesture();
            view.animate(.15f);
            view.update(0);
            idle(view);
            var reply = link.request(Account.newBuilder().setOperation("frame").setPlay(Play.newBuilder().setBase(0)));
            require(reply.getRequest() == baseline.getRequest() + 1, "local gesture submitted no account frame or order");
            require(reply.getMessage().equals("VIEW_PUSH_ACTIVE"), "server confirms the live pushed view route");
            var after = own(view);
            require(after != null && after.getInspection().getLifePercent() == life
                    && after.getCombatLocked() == before.getCombatLocked(), "client gesture left combat presentation unchanged");
        } finally {
            view.close();
        }
    }

    /**
     * Select only the exact authorized owner in the private projection.
     * @param view current desktop scene
     * @return owner or null if not released yet
     */
    private static VisibleActor own(AccountDesktopView view) {
        return view.confirmed() == null ? null : view.confirmed().actors().values().stream()
                .filter(VisibleActor::getOwn).findFirst().orElse(null);
    }

    /**
     * Wait for a precise server response via the native asynchronous completion loop.
     * @param desktop selected account flow
     * @param notice expected safe reply
     * @throws Exception if response is delayed or different
     */
    private static void await(DesktopAccount desktop, String notice) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while ((desktop.busy() || desktop.page() == DesktopAccount.Page.RESUME) && System.nanoTime() < end) {
            desktop.update();
            Thread.sleep(10);
        }
        require(!desktop.busy() && notice.equals(desktop.notice()), "expected " + notice + " got " + desktop.notice());
    }

    /**
     * Drive normal personal-view scheduling until a confirmed condition.
     * @param view existing personal desktop view
     * @param completed expected projected state
     * @throws InterruptedException if probe is interrupted
     */
    private static void poll(AccountDesktopView view, BooleanSupplier completed) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!completed.getAsBoolean() && !view.failed() && System.nanoTime() < end) {
            view.update(System.nanoTime());
            Thread.sleep(12);
        }
        require(completed.getAsBoolean(), "confirmed personal projection did not arrive");
    }

    /**
     * Finish an outstanding poll without advancing its next scheduled deadline.
     * @param view current desktop scene
     * @throws InterruptedException if probe is interrupted
     */
    private static void idle(AccountDesktopView view) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!view.canReturnLink() && System.nanoTime() < end) {
            view.update(0);
            Thread.sleep(12);
        }
        require(view.canReturnLink(), "desktop did not release its previous round trip");
    }

    /**
     * Require a visible outcome unrelated to timing or a diagnostic log.
     * @param condition expected outcome
     * @param message failure description
     */
    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
