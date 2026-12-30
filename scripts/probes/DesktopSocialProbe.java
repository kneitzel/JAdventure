package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.scene.Node;
import de.jadventure.client.DesktopSocialState.Channel;
import java.io.IOException;
import java.time.Duration;
import java.util.function.BooleanSupplier;

import static de.jadventure.client.SocialPathProbe.enter;
import static de.jadventure.client.SocialPathProbe.op;
import static de.jadventure.client.SocialPathProbe.require;

/**
 * Check social commands through the desktop worker and ordinary account route.
 *
 * <p>Create separate desktop visits, submit drafts and actions through the social
 * state, and use the package's restart phase to check what the account can
 * recover. The desktop's live projection and an original confirmed action are
 * observed separately.</p>
 */
final class DesktopSocialProbe {
    /** Static packaged check. */
    private DesktopSocialProbe() { }

    /**
     * Exercise two isolated desktop profiles or verify persisted mute state after a process restart.
     * @param args loopback port and optional restart mode
     * @throws Exception if a connection, command or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        if (args.length > 1) {
            restart(port);
        } else {
            connected(port);
        }
    }

    /**
     * Confirm invitations, authorized delivery and state withdrawal through the exact desktop controller.
     * @param port isolated test server
     * @throws Exception if a connection or assertion fails
     */
    private static void connected(int port) throws Exception {
        try (var robin = AccountLink.personal(port); var mira = AccountLink.personal(port)) {
            enter(robin, "Robin", true);
            String resumeTicket = enter(mira, "Mira", true);
            var first = desktop(robin);
            var second = desktop(mira);
            try {
                var left = first.social();
                var right = second.social();
                await("two personal and social grants", () -> first.confirmed() != null && second.confirmed() != null
                        && left.snapshot().authorized() && right.snapshot().authorized(), first, second);

                left.invite("Mira");
                await("private invitation", () -> !right.snapshot().offers().isEmpty(), first, second);
                var invitation = right.snapshot().offers().getFirst();
                require(invitation.sender().equals("Robin") && left.snapshot().offers().isEmpty(),
                        "the exact invitation is only shown at its recipient");
                right.decline(invitation.id());
                await("confirmed decline", () -> right.snapshot().offers().isEmpty()
                        && right.snapshot().groupNotice().equals("GROUP_DECLINED"), first, second);
                left.invite("Mira");
                await("second private invitation", () -> !right.snapshot().offers().isEmpty(), first, second);
                invitation = right.snapshot().offers().getFirst();
                right.accept(invitation.id());
                await("confirmed membership", () -> left.snapshot().members().size() == 2
                        && right.snapshot().members().size() == 2 && right.snapshot().offers().isEmpty(), first, second);

                chat(first, second);

                right.leave();
                await("group dissolved after exit", () -> left.snapshot().members().isEmpty()
                        && right.snapshot().members().isEmpty(), first, second);
                send(left, Channel.GROUP, "", "Rejected after leaving group");
                await("explicit rejection", () -> left.snapshot().chatNotice().equals("SOCIAL_DENIED"), first, second);
                require(left.snapshot().draft().equals("Rejected after leaving group")
                        && !received(left, Channel.GROUP, "Rejected after leaving group"),
                        "a rejected send retains its draft without a fictitious message");

                left.invite("Mira");
                await("server refuses an ignored inviter", () -> left.snapshot().groupNotice().equals("SOCIAL_DENIED"),
                        first, second);
                require(right.snapshot().offers().isEmpty(), "ignore prevents delivery of a new invitation");
                right.invite("Robin");
                await("replacement invitation", () -> !left.snapshot().offers().isEmpty(), first, second);
                var withdrawn = left.snapshot().offers().getFirst().id();
                require(!withdrawn.equals(invitation.id()), "a new offer has a different identity");
                long visit = mira.visit();
                long release = mira.release();
                right.draft("Unsent draft from the old visit");
                second.stopPolling();
                await("desktop returns account link", second::canReturnLink, first, second);
                require(mira.request(op("leave")).getMessage().equals("LEFT"), "explicit departure");
                await("invitation withdrawn by visit exit", () -> left.snapshot().offers().isEmpty(), first);
                left.accept(withdrawn);
                require(left.snapshot().groupNotice().equals("OFFER_UNAVAILABLE") && !left.snapshot().pending(),
                        "the old row cannot enqueue any request");
                require(mira.request(op("enter")).getMessage().equals("ENTERED") && mira.visit() != visit,
                        "the same character now has a different visit");
                try {
                    mira.requestEnvelope(op("leave"), visit, release);
                    throw new AssertionError("an old desktop command reached the new visit");
                } catch (IOException expected) {
                    require(mira.visit() != visit && mira.release() > 0, "the newer visit keeps its grant");
                }
                var reentered = desktop(mira);
                try {
                    await("re-entered social view", () -> reentered.social().snapshot().authorized(), reentered, first);
                    var state = reentered.social().snapshot();
                    require(state.messages().isEmpty() && state.draft().isEmpty() && state.offers().isEmpty(),
                            "new visit has no previous conversation, draft or invitation");
                    require(state.ignored().contains("robin") && !left.snapshot().messages().isEmpty(),
                            "the ignore persists and the other visit retains its own conversation");
                    resume(port, mira, resumeTicket, reentered, first);
                } finally {
                    reentered.close();
                }
            } finally {
                first.close();
                second.close();
            }
        }
        System.out.println("DESKTOP_SOCIAL_P239_OK offers=exact chat=scoped draft=retained visit=reset");
    }

    /**
     * Resume a disconnected desktop visit without carrying over its private conversation.
     * @param port isolated test server
     * @param link connection about to be interrupted
     * @param ticket server-issued resume ticket
     * @param departing old desktop view
     * @param other unaffected desktop view
     * @throws Exception if a connection or assertion fails
     */
    private static void resume(int port, AccountLink link, String ticket, AccountDesktopView departing,
                               AccountDesktopView other) throws Exception {
        var old = departing.social();
        send(old, Channel.LOCAL, "", "Before interruption");
        await("a confirmed line before disconnect", () -> received(old, Channel.LOCAL, "Before interruption"), departing, other);
        old.draft("Unsent before disconnect");
        long visit = link.visit();
        link.close();
        departing.update(System.nanoTime());
        require(departing.failed() && old.snapshot().messages().isEmpty() && old.snapshot().draft().isEmpty(),
                "loss of connection withdraws the conversation and draft");

        try (var connection = AccountLink.personal(port)) {
            long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
            String outcome;
            do {
                outcome = connection.request(op("resume").setToken(ticket)).getMessage();
                if ("RESUME_UNAVAILABLE".equals(outcome)) {
                    Thread.sleep(25);
                }
            } while ("RESUME_UNAVAILABLE".equals(outcome) && System.nanoTime() < deadline);
            require("RESUMED".equals(outcome) && connection.visit() != visit, "resume admits a new transport visit");
            var resumed = desktop(connection);
            try {
                await("resumed social grant", () -> resumed.social().snapshot().authorized(), resumed, other);
                require(resumed.social().snapshot().messages().isEmpty() && resumed.social().snapshot().draft().isEmpty(),
                        "the resumed desktop does not load the old conversation");
            } finally {
                resumed.close();
            }
        }
    }

    /**
     * Observe matched chat replies and deterministic local queue saturation before the worker pumps.
     * @param first Robin's desktop view
     * @param second Mira's desktop view
     * @throws Exception if an expected delivery or decision does not appear
     */
    private static void chat(AccountDesktopView first, AccountDesktopView second) throws Exception {
        var left = first.social();
        var right = second.social();
        send(left, Channel.DIRECT, "Mira", "Exact private note");
        left.draft("Unsent local draft");
        left.send();
        require(left.snapshot().chatNotice().equals("SOCIAL_QUEUE_FULL"), "a full local queue reports rejection");
        require(!received(left, Channel.DIRECT, "Exact private note"), "there is no optimistic output");
        await("matched private message", () -> received(left, Channel.DIRECT, "Exact private note")
                && received(right, Channel.DIRECT, "Exact private note"), first, second);
        require(left.snapshot().draft().equals("Unsent local draft"), "an older send cannot erase a competing draft");
        require(!received(right, Channel.DIRECT, "Unsent local draft"), "the rejected draft was never sent");

        send(left, Channel.LOCAL, "", "Local greeting");
        await("local speech delivered", () -> received(right, Channel.LOCAL, "Local greeting"), first, second);
        require(!received(right, Channel.DIRECT, "Local greeting") && !received(right, Channel.LOCAL, "Exact private note"),
                "local and direct messages remain in their exact channels");
        send(left, Channel.GROUP, "", "Group-only greeting");
        await("group channel delivered", () -> received(right, Channel.GROUP, "Group-only greeting"), first, second);

        right.mute("Robin");
        await("server mute confirmed", () -> right.snapshot().ignored().contains("robin"), first, second);
        send(left, Channel.DIRECT, "Mira", "Suppressed private note");
        await("server accepted private send", () -> received(left, Channel.DIRECT, "Suppressed private note"), first, second);
        send(right, Channel.LOCAL, "", "After suppression");
        await("recipient processed a subsequent send", () -> received(right, Channel.LOCAL, "After suppression"), first, second);
        require(!received(right, Channel.DIRECT, "Suppressed private note"),
                "muted recipient receives nothing despite a matched sender echo");
    }

    /**
     * Verify a persisted ignore preference and empty live social state in a new server process.
     * @param port isolated restarted server
     * @throws Exception if the retained preference is not usable
     */
    private static void restart(int port) throws Exception {
        try (var mira = AccountLink.personal(port)) {
            enter(mira, "Mira", false);
            var view = desktop(mira);
            try {
                var social = view.social();
                await("restarted authorized view", () -> social.snapshot().authorized(), view);
                var snapshot = social.snapshot();
                require(snapshot.ignored().contains("robin") && snapshot.messages().isEmpty()
                        && snapshot.members().isEmpty(), "only the mute persists across a restart");
            } finally {
                view.close();
            }
        }
        System.out.println("DESKTOP_SOCIAL_P239_RESTART_OK mute=persisted chat=empty");
    }

    /**
     * Attach a real desktop account view without creating an SDL window.
     * @param link already confirmed account visit
     * @return render-owner controller with the native social feature enabled
     */
    private static AccountDesktopView desktop(AccountLink link) {
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        var desktop = new AccountDesktopView(link, new Node("social-probe"), assets, new CameraRig());
        desktop.enableSocial();
        return desktop;
    }

    /**
     * Update the composer and invoke the same explicit send command as the native button.
     * @param state current visit's local social controller
     * @param channel selected chat channel
     * @param recipient exact direct addressee, empty for other channels
     * @param body synthetic input
     */
    private static void send(DesktopSocialState state, Channel channel, String recipient, String body) {
        state.channel(channel);
        state.recipient(recipient);
        state.draft(body);
        state.send();
    }

    /**
     * Match a delivered row by both the channel and the exact message.
     * @param state current visit's local social controller
     * @param channel expected server channel
     * @param body exact text expected in that channel
     * @return whether the confirmed log contains that row
     */
    private static boolean received(DesktopSocialState state, Channel channel, String body) {
        return state.snapshot().messages().stream().anyMatch(line -> line.channel() == channel && line.body().equals(body));
    }

    /**
     * Pump the render-owner controllers at regular intervals while their account workers exchange real frames.
     * @param description assertion name
     * @param condition expected state
     * @param views active desktop controllers
     * @throws InterruptedException if the probe is interrupted
     */
    private static void await(String description, BooleanSupplier condition, AccountDesktopView... views)
            throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            for (var view : views) {
                view.update(System.nanoTime());
                require(!view.failed(), "view unexpectedly lost while waiting for " + description);
            }
            Thread.sleep(10);
        }
        require(condition.getAsBoolean(), description);
    }
}
