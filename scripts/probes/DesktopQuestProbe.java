package de.jadventure.client;

import com.jme3.asset.DesktopAssetManager;
import com.jme3.asset.plugins.ClasspathLocator;
import com.jme3.material.plugins.J3MLoader;
import com.jme3.scene.Node;
import de.jadventure.client.CameraRig.Viewport;
import de.jadventure.client.DesktopLayout.Box;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.QuestDecision;
import de.jadventure.facade.game.client.protocol.QuestExchange.Choice;
import de.jadventure.facade.game.client.protocol.QuestExchange.Command;
import de.jadventure.facade.game.client.protocol.QuestLine;
import de.jadventure.facade.game.client.protocol.ViewWire;
import de.jadventure.facade.game.client.protocol.VisibleActor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static de.jadventure.client.QuestAccountProbe.command;
import static de.jadventure.client.QuestAccountProbe.enter;
import static de.jadventure.client.QuestAccountProbe.quest;
import static de.jadventure.client.QuestAccountProbe.require;

/**
 * Exercise two desktop quest views through confirmed dialogue, journal and receipt paths.
 *
 * <p>Use recorded proposals and exact quest runs to check authorization under a changed
 * release. Compare the independent account views and retrieve the original result
 * after reconnecting. Geometry checks run without opening native windows.</p>
 */
final class DesktopQuestProbe {
    /** Name of the shared contact both figures can reach. */
    private static final String KEEPER = "Trail Keeper";

    /** Static packaged check. */
    private DesktopQuestProbe() { }

    /**
     * Run the live or post-restart scenario against the packaged server.
     * @param args isolated port, original receipt path and probe mode
     * @throws Exception if a connection, action or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path receipt = Path.of(args[1]);
        try (var west = AccountLink.personal(port); var east = AccountLink.personal(port)) {
            boolean fresh = !"restart".equals(args[2]);
            enter(west, "west60", "West Scout", fresh);
            enter(east, "east60", "East Scout", fresh);
            if (fresh) {
                connected(port, west, east, receipt);
            } else {
                recovered(west, east, QuestDecision.parseFrom(Files.readAllBytes(receipt)));
            }
        }
    }

    /**
     * Accept, explore and finish distinct assignments in the same live zone.
     * @param port isolated test server
     * @param west first character's exact link
     * @param east second character's exact link
     * @param receipt persistence proof for the restarted process
     * @throws Exception if an assertion or normal account operation fails
     */
    private static void connected(int port, AccountLink west, AccountLink east, Path receipt) throws Exception {
        arm(west);
        arm(east);
        arrive(east, 3, 1);
        try (var left = desktop(west); var right = desktop(east)) {
            await("both private journals", () -> left.quest().authorized() && right.quest().authorized(), left, right);
            long firstSpeaker = actor(left, KEEPER).getReference();
            long secondSpeaker = actor(right, KEEPER).getReference();
            require(firstSpeaker != secondSpeaker, "speaker references differ between the two profiles");
            String mud = accept(left, "mud-watch", right).getRun();
            require(right.quest().journal().isEmpty(), "other journal stays empty after the first acceptance");
            String reed = accept(right, "reed-watch", left).getRun();
            await("the confirmed assignments are in their owners' journals",
                    () -> line(left, mud).getRun().equals(mud) && line(right, reed).getRun().equals(reed), left, right);
            left.view().quest().pin(mud, true);
            right.view().quest().pin(reed, true);
            await("distinct confirmed guides", () -> pinned(left, mud) && pinned(right, reed), left, right);
            var known = left.quest().guides().getFirst();
            var coarse = right.quest().guides().getFirst();
            require(known.hasExploredCell() && known.getExploredCell() == ViewWire.pair(1, 2),
                    "west receives its remembered exact cell");
            require(!coarse.hasExploredCell() && coarse.getDirection() == 9,
                    "east receives a coarse hint behind the wall");
            require(left.guideCount() == 1 && right.guideCount() == 0,
                    "only the exact personal guide produces geometry");
            require(left.quest().suppliers().equals(java.util.Set.of(actor(left, "Mud Wisp").getReference()))
                    && right.quest().suppliers().equals(java.util.Set.of(actor(right, "Reed Wisp").getReference())),
                    "each observer only receives their needed supplier reference");
            require(left.ringCount() == 1 && right.ringCount() == 1,
                    "each world renderer marks only its one authorized supplier");

            left.view().quest().pin(mud, false);
            await("unpin clears only the west guide", () -> !line(left, mud).getPinned() && left.quest().guides().isEmpty(),
                    left, right);
            require(left.guideCount() == 0 && pinned(right, reed) && left.ringCount() == 1,
                    "unpin preserves the open objective and the other profile's guide");

            var obsolete = staleOffer(right, left);
            right.view().stopPolling();
            await("return of east account link", right.view()::canReturnLink, left, right);
            require(quest(east, command(Command.CONFIRM).setOfferId(obsolete).setOrder(UUID.randomUUID().toString()))
                    .getMessage().equals("QUEST_UNAVAILABLE"), "server refuses the old contact action");
            require(east.request(op("leave")).getMessage().equals("LEFT"), "normal exit returns to roster");
            require(east.request(op("logout")).getMessage().equals("SIGNED_OUT"), "normal login ends");
            try (var replacement = AccountLink.personal(port)) {
                enter(replacement, "east60", "East Scout", false);
                arrive(replacement, 3, 1);
                finishTrips(left, replacement, mud, reed, receipt);
            }
        }
        System.out.println("DESKTOP_QUEST_P244_OK owners=2 guide=exact,coarse rings=withdrawn stale=denied");
    }

    /**
     * Restore the second profile and complete each assignment with attributable combat progress.
     * @param left continuously authorized first desktop
     * @param replacement newly signed-in second account
     * @param mud exact west run
     * @param reed exact east run
     * @param receipt where to save the original completion for the restart comparison
     * @throws Exception if a completion or its projection is incorrect
     */
    private static void finishTrips(Desktop left, AccountLink replacement, String mud, String reed, Path receipt)
            throws Exception {
        try (var renewed = desktop(replacement)) {
            await("persisted east pin", () -> renewed.quest().authorized() && pinned(renewed, reed), left, renewed);
            require(!renewed.quest().engaged() && renewed.quest().offer() == null,
                    "new visit restores the pin without restoring a contact or draft");
            victory(left, "Mud Wisp");
            await("only west has a qualifying victory", () -> line(left, mud).getProgress() == 1, left, renewed);
            require(line(renewed, reed).getProgress() == 0 && left.ringCount() == 0 && renewed.ringCount() == 1,
                    "private credit removes only the first needed ring");
            victory(renewed, "Reed Wisp");
            await("east privately earns its own proof", () -> line(renewed, reed).getProgress() == 1, left, renewed);
            await("both confirmed combat tails expire", () -> readyForContact(left) && readyForContact(renewed), left, renewed);
            var decision = complete(left, mud, renewed);
            var otherDecision = complete(renewed, reed, left);
            require(decision.getExperience() == 40 && decision.getReputationAfter() == 12
                    && otherDecision.getExperience() == 40 && otherDecision.getReputationAfter() == 7,
                    "each original receipt records its own award");
            await("both journals withdraw guides and retain own standing",
                    () -> completed(left, mud, "clay-watch", 12) && completed(renewed, reed, "reed-watch", 7), left, renewed);
            require(left.guideCount() == 0 && renewed.guideCount() == 0
                    && left.ringCount() == 0 && renewed.ringCount() == 0, "ending a task clears its graphical projection");
            Files.write(receipt, decision.toByteArray());
        }
    }

    /**
     * Confirm a new exact quest and wait for its original decision.
     * @param owner confirming desktop visit
     * @param key exact authored choice key
     * @param other simultaneously observing desktop visit
     * @return original acceptance decision
     * @throws Exception if the dialogue or booking fails
     */
    private static QuestDecision accept(Desktop owner, String key, Desktop other) throws Exception {
        return choose(owner, Choice.ACCEPT, key, "", other);
    }

    /**
     * Complete a precise run through a confirmed private preview and receipt.
     * @param owner confirming desktop visit
     * @param run owned acknowledged run
     * @param other simultaneously observing desktop visit
     * @return original completion decision
     * @throws Exception if the dialogue or booking fails
     */
    private static QuestDecision complete(Desktop owner, String run, Desktop other) throws Exception {
        return choose(owner, Choice.COMPLETE, "", run, other);
    }

    /**
     * Use the same exact speaker, choice and offer controls as the normal native account view.
     * @param owner confirming desktop visit
     * @param choice desired action
     * @param key authored assignment key when accepting
     * @param run personal run when completing
     * @param other simultaneously observing desktop visit
     * @return original matching decision
     * @throws Exception if the server does not confirm the requested choice
     */
    private static QuestDecision choose(Desktop owner, Choice choice, String key, String run, Desktop other) throws Exception {
        owner.view().talkQuest(actor(owner, KEEPER).getReference());
        await("authorized " + choice + " dialogue", () -> owner.quest().options().stream().anyMatch(row ->
                row.getChoice() == choice && (run.isEmpty() ? row.getQuest().equals(key) : row.getRun().equals(run))), owner, other);
        var option = owner.quest().options().stream().filter(row -> row.getChoice() == choice
                && (run.isEmpty() ? row.getQuest().equals(key) : row.getRun().equals(run))).findFirst().orElseThrow();
        owner.view().quest().preview(option);
        await("explicit " + choice + " preview", () -> owner.quest().offer() != null
                && owner.quest().offer().getOption().equals(option), owner, other);
        String identity = owner.quest().offer().getId();
        owner.view().quest().confirm(identity);
        await("original " + choice + " receipt", () -> owner.quest().decision() != null
                && owner.quest().decision().getOffer().equals(identity), owner, other);
        return owner.quest().decision();
    }

    /**
     * Walk away during an offer, withdrawing the local selection before a stale confirmation.
     * @param owner figure leaving the one-cell contact
     * @param other observing desktop visit
     * @return old preview identity for the server-side negative check
     * @throws Exception if movement or local invalidation fails
     */
    private static String staleOffer(Desktop owner, Desktop other) throws Exception {
        owner.view().talkQuest(actor(owner, KEEPER).getReference());
        await("another authored choice", () -> owner.quest().options().stream()
                .anyMatch(row -> row.getQuest().equals("mud-watch")), owner, other);
        owner.view().quest().preview(owner.quest().options().stream().filter(row -> row.getQuest().equals("mud-watch"))
                .findFirst().orElseThrow());
        await("live draft before movement", () -> owner.quest().offer() != null, owner, other);
        String old = owner.quest().offer().getId();
        var point = owner.camera().screen(3.5, .5, 0);
        owner.view().click(point.x(), point.y());
        await("confirmed move withdraws offer", () -> owner.view().confirmed().terrain().eyeY() == .5
                && owner.quest().offer() == null && !owner.quest().engaged(), owner, other);
        owner.view().quest().confirm(old);
        require(owner.quest().decision() == null || !owner.quest().decision().getOffer().equals(old),
                "local control does not confirm an obsolete offer");
        return old;
    }

    /**
     * Use ordinary desktop world selection and combat to earn an actual qualifying victory.
     * @param owner current desktop visit
     * @param name exact identified synthetic opponent
     */
    private static void victory(Desktop owner, String name) {
        var target = actor(owner, name);
        var point = owner.camera().screen(target.getX(), target.getY(), 0);
        owner.view().click(point.x(), point.y());
        if (owner.view().targetChoices().open()) {
            owner.view().selectTargetChoice(target.getReference());
        }
        require(owner.view().selected() != null && owner.view().selected().getReference() == target.getReference(),
                "the precise personally identified opponent is selected");
        owner.view().attack(false);
    }

    /**
     * Read the exact receipt in a new server and reject it for a different account.
     * @param west owner admitted after reboot
     * @param east another authenticated character
     * @param original original stored completion receipt
     * @throws Exception if an unexpected result is returned
     */
    private static void recovered(AccountLink west, AccountLink east, QuestDecision original) throws Exception {
        try (var left = desktop(west); var right = desktop(east)) {
            await("reloaded journals", () -> left.quest().authorized() && right.quest().authorized(), left, right);
            left.view().quest().receipt(original.getOrder());
            await("historical desktop receipt", () -> original.equals(left.quest().decision()), left, right);
            right.view().quest().receipt(original.getOrder());
            await("foreign desktop receipt rejected", () -> "QUEST_UNAVAILABLE".equals(right.quest().notice()), left, right);
            require(right.quest().decision() == null, "foreign owner receives no receipt");
        }
        System.out.println("DESKTOP_QUEST_P244_RESTART_OK receipt=original foreign=denied");
    }

    /**
     * Detect confirmed completion and exactly the owner's faction update.
     * @param view current desktop visit
     * @param run completed personal assignment
     * @param faction expected known faction
     * @param amount expected standing
     * @return whether the fresh journal confirms every effect
     */
    private static boolean completed(Desktop view, String run, String faction, int amount) {
        var line = line(view, run);
        return "COMPLETED".equals(line.getPhase()) && !line.getPinned() && view.quest().guides().isEmpty()
                && view.quest().factions().size() == 1
                && view.quest().factions().getFirst().getFaction().equals(faction)
                && view.quest().factions().getFirst().getReputation() == amount;
    }

    /**
     * Check expiry of the current personal combat lock without a diagnostic shortcut.
     * @param view current desktop visit
     * @return whether the actor can open a fresh conversation
     */
    private static boolean readyForContact(Desktop view) {
        return view.view().confirmed().actors().values().stream().anyMatch(actor -> actor.getOwn() && !actor.getCombatLocked());
    }

    /**
     * Look up a confirmed personal run, returning an empty record while it is being refreshed.
     * @param view current desktop visit
     * @param run exact personal assignment identity
     * @return currently released matching quest line
     */
    private static QuestLine line(Desktop view, String run) {
        return view.quest().journal().stream().filter(row -> row.getRun().equals(run)).findFirst().orElse(QuestLine.getDefaultInstance());
    }

    /**
     * Check that the exact owned run and its guide are confirmed together.
     * @param view current desktop visit
     * @param run exact personal assignment
     * @return whether a pinned guide is present
     */
    private static boolean pinned(Desktop view, String run) {
        return line(view, run).getPinned() && view.quest().guides().size() == 1;
    }

    /**
     * Resolve a synthetic NPC from the current real confirmed frame.
     * @param view current desktop visit
     * @param name original fixture name
     * @return exact personally identified actor
     */
    private static VisibleActor actor(Desktop view, String name) {
        return view.view().confirmed().actors().values().stream().filter(actor -> actor.getName().equals(name)
                && actor.getReference() > 0).findFirst().orElseThrow();
    }

    /**
     * Choose the normal warrior starter kit for a one-hit synthetic opponent.
     * @param link current account connection before opening its desktop
     * @throws Exception if the confirmed kit cannot be obtained
     */
    private static void arm(AccountLink link) throws Exception {
        var answer = link.request(op("play").setPlay(Play.newBuilder().setCareerOrder(CareerOrder.newBuilder()
                .setOperation(CareerOrder.Operation.CHOOSE).setChoice("warrior"))));
        require(answer.getPlay().getCareerState().getProfession().equals("WARRIOR"), "expected ordinary warrior kit");
    }

    /**
     * Take the second figure to the free cell beside the keeper before opening its desktop.
     * @param link current account connection
     * @param x fixture column
     * @param y fixture row
     * @throws Exception if the ordinary route does not reach the cell
     */
    private static void arrive(AccountLink link, int x, int y) throws Exception {
        var first = link.request(op("frame").setPlay(Play.newBuilder().setBase(0))).getPlay();
        if (first.getTerrain().getEyeX() == x + .5 && first.getTerrain().getEyeY() == y + .5) {
            return;
        }
        var move = link.request(op("play").setPlay(Play.newBuilder().setAction("move").setGait("RUN").setX(x + .5).setY(y + .5)));
        require("ACCEPTED".equals(move.getMessage()), "authorized route to the keeper: " + move.getMessage());
        long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
        while (System.nanoTime() < deadline) {
            var play = link.request(op("frame").setPlay(Play.newBuilder().setBase(0))).getPlay();
            if (play.getTerrain().getEyeX() == x + .5 && play.getTerrain().getEyeY() == y + .5) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("second figure did not reach the keeper");
    }

    /**
     * Build an offscreen desktop model and render geometry using the normal packaged classes.
     * @param link already confirmed personal account visit
     * @return independent desktop window state and projection
     */
    private static Desktop desktop(AccountLink link) {
        var assets = new DesktopAssetManager(false);
        assets.registerLocator("/", ClasspathLocator.class);
        assets.registerLoader(J3MLoader.class, "j3md");
        var camera = new CameraRig();
        camera.layout(960, 600, new Viewport(0, 0, 960, 600));
        var root = new Node("quest-probe");
        var view = new AccountDesktopView(link, root, assets, camera);
        view.enableQuest();
        return new Desktop(view, camera, root, new PersonalExplorationMap(assets));
    }

    /**
     * Pump all real desktop account owners until a confirmed condition or a time limit.
     * @param description precise observable condition
     * @param condition completion check
     * @param views active desktop controllers
     * @throws InterruptedException if waiting is interrupted
     */
    private static void await(String description, BooleanSupplier condition, Desktop... views) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            for (var window : views) {
                window.view().update(System.nanoTime());
                require(!window.view().failed(), "desktop authority unexpectedly lost while waiting for " + description);
                window.view().animate(.01f);
            }
            Thread.sleep(15);
        }
        require(condition.getAsBoolean(), description);
    }

    /**
     * Start a generated account operation without unrelated fields.
     * @param operation exact account route
     * @return generated request builder
     */
    private static Account.Builder op(String operation) {
        return Account.newBuilder().setOperation(operation);
    }

    /**
     * An independent desktop's live controller, scene and private map.
     * @param view controller using the packaged AccountLink
     * @param camera current projection used by pointer choices
     * @param root root of the actual rendered geometry
     * @param map independent exploration overlay
     */
    private record Desktop(AccountDesktopView view, CameraRig camera, Node root, PersonalExplorationMap map)
            implements AutoCloseable {
        /** {@return current confirmed quest projection} */
        DesktopQuestState.Snapshot quest() {
            return view.quest().snapshot();
        }

        /** {@return number of visible exact waypoint markers in the current personal map} */
        int guideCount() {
            var overlay = map.draw(view.confirmed().terrain(), new Box(0, 0, 420, 160), 600, 5, 1, quest().guides());
            return overlay.getChild("exploration-quests") instanceof Node marks ? marks.getQuantity() : 0;
        }

        /** {@return number of current supplier rings in the real world renderer} */
        int ringCount() {
            return root.getChild("personal-quest-suppliers") instanceof Node markers ? markers.getQuantity() : 0;
        }

        /** {@inheritDoc} */
        @Override
        public void close() {
            view.close();
            map.clear();
        }
    }
}
