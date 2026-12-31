package de.jadventure.client;

import de.jadventure.client.view.PersonalViewState;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.AccountWire;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.InventoryResult;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.Transport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

/**
 * Verify the visit-bound personal projection through the packaged account endpoint.
 *
 * <p>Use separate account visits to compare visible state, released piece references
 * and confirmed interactions. The restart path reopens the authenticated view
 * instead of reading or replaying raw store data.</p>
 */
final class PersonalAccountProbe {
    /** Synthetic disposable credential used only in the isolated P232 store. */
    private static final String PASSWORD = "Exercise-only-P232";

    /** Prevent instantiation. */
    private PersonalAccountProbe() { }

    /**
     * Probe the actual account endpoint through the packaged desktop connection and reducer.
     * @param args isolated local account port, probe directory, and optional restart mode
     * @throws Exception if a connection, negotiation or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path work = Path.of(args[1]);
        if (args.length == 3 && "restart".equals(args[2])) {
            restart(port, work);
            return;
        }
        var full = AccountWire.personalGreeting(false);
        require(!AccountLink.compatible(full, AccountWire.greeting(false)), "aware client rejects narrow ready");
        var incomplete = full.toBuilder().setSupportedFeatures(full.getSupportedFeatures() & ~32).build();
        try {
            new AccountLink(port, incomplete).close();
            throw new AssertionError("Server admitted a partial personal view negotiation");
        } catch (IOException expected) {
            // Incompatible peers cannot proceed to an account operation.
        }
        try (var west = AccountLink.personal(port); var east = AccountLink.personal(port);
             var guest = AccountLink.personal(port)) {
            require("ACCOUNT_REQUIRED".equals(guest.request(operation("frame")).getMessage()), "no guest projection");
            String westHero = admit(west, "west32", "Scout West");
            String eastHero = admit(east, "east32", "Scout East");
            var eastInitial = frame(east, 0);
            var westInitial = frame(west, 0);
            require(westInitial.getVisit() != eastInitial.getVisit(), "account visits are independently scoped");
            var westScene = westInitial.getResponse().getPlay();
            var eastScene = eastInitial.getResponse().getPlay();
            require(westScene.hasTerrain() && eastScene.hasTerrain(), "aware profiles receive scoped terrain");
            require(westScene.getActorsList().stream().anyMatch(a -> a.getName().equals("Scout East"))
                    && eastScene.getActorsList().stream().anyMatch(a -> a.getName().equals("Scout West")), "public actor labels");
            String bytes = new String(westInitial.toByteArray(), StandardCharsets.UTF_8);
            require(!bytes.contains(westHero) && !bytes.contains(eastHero) && !bytes.contains("hero-"),
                    "private account persistence addresses never appear in the frame");

            var reducer = new PersonalViewState();
            reducer.enter(west.visit(), west.release());
            require(reducer.apply(westInitial) == PersonalViewState.Outcome.APPLIED, "apply baseline");
            require(reducer.apply(eastInitial) == PersonalViewState.Outcome.IGNORED, "ignore another live scope");
            long foreign = eastScene.getActors(0).getReference();
            var denied = west.request(operation("play").setPlay(Play.newBuilder()
                    .setAction("approach").setItem(Long.toString(foreign))));
            require("UNAVAILABLE".equals(denied.getMessage()), "other observer's reference cannot authorize approach");

            String distant = westScene.getItemsList().stream().filter(item -> item.getX() == 3.5 && item.getY() == 2.5)
                    .findFirst().orElseThrow().getId();
            String rejectedOrder = UUID.randomUUID().toString();
            var rejected = west.request(pickup(distant, rejectedOrder)).getPlay().getReceipt();
            require("OUT_OF_REACH".equals(rejected.getMessage()) && rejected.getItem().isEmpty(),
                    "a visible but unreachable piece has no durable ID in a rejected response");
            var rejectedLookup = west.request(operation("frame").setPlay(Play.newBuilder().setReceiptQuery(rejectedOrder)));
            require(rejectedLookup.getPlay().getReceipt().equals(rejected), "rejected receipt query also has no floor UUID");
            String shield = westScene.getItemsList().stream().filter(item -> item.getX() == 2.5 && item.getY() == 1.5)
                    .findFirst().orElseThrow().getId();
            require(shield.startsWith("view-"), "floor identity is an observation handle");
            String order = UUID.randomUUID().toString();
            var pickup = west.request(pickup(shield, order)).getPlay().getReceipt();
            require("APPLIED".equals(pickup.getMessage()) && !pickup.getItem().isEmpty(),
                    "released handle books ordinary durable pickup");
            Files.writeString(work.resolve("pickup-handle"), shield);
            Files.write(work.resolve("pickup-result"), pickup.toByteArray());
            var newerEast = frame(east, eastScene.getSequence()).getResponse().getPlay();
            require(newerEast.getInventoryCount() == 0 && !new String(newerEast.toByteArray(), StandardCharsets.UTF_8)
                    .contains(pickup.getItem()), "other connection cannot see private item identity");
            var lost = frame(west, westScene.getSequence()).getResponse().getPlay();
            require(lost.getBase() == westScene.getSequence(), "server writes a real delta");
            var gap = frame(west, lost.getSequence());
            require(reducer.apply(gap) == PersonalViewState.Outcome.REBUILD && reducer.scene().isEmpty(),
                    "a dropped wire reply clears active terrain and targets");
            var recover = west.requestEnvelope(reducer.frameRequest(23).getRequest().toBuilder());
            require(recover.getResponse().getPlay().getBase() == 0
                    && reducer.apply(recover) == PersonalViewState.Outcome.APPLIED, "actual account rebuild");
            require(recover.getResponse().getPlay().getInventoryList().equals(java.util.List.of(pickup.getItem())),
                    "owner keeps confirmed private inventory after rebuild");
            require(reducer.scene().orElseThrow().items().values().stream()
                    .noneMatch(item -> item.getX() == 2.5 && item.getY() == 1.5), "picked shield is absent after rebuild");
            require(west.request(pickup(shield, order)).getPlay().getReceipt().equals(pickup),
                    "exact retry resolves the recorded order before the vanished live ground handle");
            expect(west, pickup(distant, order), "ORDER_MISMATCH");
            var gameplayError = west.requestEnvelope(operation("play").setPlay(Play.newBuilder().setAction("invalid")));
            require(reducer.apply(gameplayError) == PersonalViewState.Outcome.IGNORED
                    && reducer.scene().isPresent(), "a play error leaves the existing grant alone");
            var rejectedFrame = frame(west, -1);
            require("error".equals(rejectedFrame.getResponse().getOperation())
                    && reducer.applyFrameReply(rejectedFrame) == PersonalViewState.Outcome.REBUILD
                    && reducer.scene().isEmpty(), "a real error reply to a frame withdraws the grant");
            var repair = west.requestEnvelope(reducer.frameRequest(24).getRequest().toBuilder());
            require(reducer.applyFrameReply(repair) == PersonalViewState.Outcome.APPLIED
                    && repair.getResponse().getPlay().getBase() == 0, "frame error recovers a filtered baseline");

            var historical = west.request(operation("frame").setPlay(Play.newBuilder().setReceiptQuery(order)));
            require(historical.getPlay().getReceipt().equals(pickup), "receipt remains unchanged and independent of scene");

            var near = walk(west, 2.5, 2.5);
            require(reducer.applyFrameReply(near) == PersonalViewState.Outcome.APPLIED, "confirmed move near second shield");
            var secondHandle = reducer.scene().orElseThrow().items().values().stream()
                    .filter(item -> item.getX() == 3.5 && item.getY() == 2.5).findFirst().orElseThrow().getId();
            var second = west.request(pickup(secondHandle, UUID.randomUUID().toString())).getPlay().getReceipt();
            require("APPLIED".equals(second.getMessage()) && !pickup.getItem().equals(second.getItem()),
                    "second shield has a different identity");
            equip(west, pickup.getItem());
            var firstEquipped = frame(west, near.getResponse().getPlay().getSequence());
            require(reducer.applyFrameReply(firstEquipped) == PersonalViewState.Outcome.APPLIED,
                    "first equipment delta applies");
            require(equipped(reducer).equals(pickup.getItem()), "first shield owner slot");
            equip(west, second.getItem());
            var secondEquipped = frame(west, firstEquipped.getResponse().getPlay().getSequence());
            require(reducer.applyFrameReply(secondEquipped) == PersonalViewState.Outcome.APPLIED
                    && equipped(reducer).equals(second.getItem()), "same-kind equipment swap replaces owner slot UUID");
            require(reducer.scene().orElseThrow().carried().equals(java.util.List.of(pickup.getItem())),
                    "same-kind swap also replaces the private inventory");
            require(frame(east, 0).getResponse().getPlay().getActorsList().stream()
                    .filter(actor -> "Scout West".equals(actor.getName()))
                    .anyMatch(actor -> actor.getEquipmentList().contains("SHIELD") && actor.getSlotsCount() == 0),
                    "other observer gets visible equipment without private slot identity");

            expect(west, operation("leave"), "LEFT");
            require("VISIT_REQUIRED".equals(west.request(operation("frame")).getMessage()), "departed visit has no grant");
            expect(west, operation("enter"), "ENTERED");
            reducer.enter(west.visit(), west.release());
            require(reducer.apply(recover) == PersonalViewState.Outcome.IGNORED, "past wire visit cannot resurrect a frame");
            var prior = frame(west, 0);
            require(reducer.apply(prior) == PersonalViewState.Outcome.APPLIED, "new visit obtains a filtered baseline");
            try (var replacement = AccountLink.personal(port)) {
                var offer = expect(replacement, operation("login").setLogin("west32").setPassword(PASSWORD),
                        "TAKEOVER_OFFER");
                expect(replacement, operation("take").setReplacement(offer.getReplacement()), "TAKEN_OVER");
                try {
                    frame(west, 0);
                    throw new AssertionError("Replaced socket received another personal frame");
                } catch (IOException expected) {
                    // The stale connection is fenced even though the domain admission survived the takeover.
                }
                reducer.enter(replacement.visit(), replacement.release());
                require(reducer.apply(prior) == PersonalViewState.Outcome.IGNORED, "old view release stays revoked");
                require(reducer.apply(frame(replacement, 0)) == PersonalViewState.Outcome.APPLIED,
                        "replacement receives its own baseline over the new wire scope");
                long oldTarget = prior.getResponse().getPlay().getActorsList().stream()
                        .filter(actor -> actor.getName().equals("Scout East")).findFirst().orElseThrow().getReference();
                expect(replacement, operation("play").setPlay(Play.newBuilder().setAction("approach")
                        .setItem(Long.toString(oldTarget))), "UNAVAILABLE");
                expect(replacement, operation("leave"), "LEFT");
            }
            expect(east, operation("leave"), "LEFT");
        }
        System.out.println("PERSONAL_ACCOUNT_OK feature=paired downgrade=rejected private=2 resync=wire");
    }

    /**
     * Verify the exact private pickup binding survives a new server and account visit.
     * @param port restarted server's local port
     * @param work isolated probe directory
     * @throws Exception if a connection, stored fixture or assertion fails
     */
    private static void restart(int port, Path work) throws Exception {
        var expected = InventoryResult.parseFrom(Files.readAllBytes(work.resolve("pickup-result")));
        String handle = Files.readString(work.resolve("pickup-handle"));
        try (var link = AccountLink.personal(port)) {
            var signed = expect(link, operation("login").setLogin("west32").setPassword(PASSWORD), "SIGNED_IN");
            expect(link, operation("select").setRoster(Roster.newBuilder().setSelected(signed.getRoster().getHeroes(0).getId())),
                    "CHARACTER_SELECTED");
            expect(link, operation("enter"), "ENTERED");
            require(link.request(pickup(handle, expected.getRequest())).getPlay().getReceipt().equals(expected),
                    "same exact pickup before any live view is issued after restart");
            expect(link, pickup("view-" + UUID.randomUUID(), expected.getRequest()), "ORDER_MISMATCH");
            expect(link, operation("leave"), "LEFT");
        }
        System.out.println("PERSONAL_REPLAY_RESTART_OK exact=1 foreign=denied");
    }

    /**
     * Wait for movement on real server turns before using the newly released ground reference.
     * @param link ordered account connection
     * @param x target east coordinate
     * @param y target north coordinate
     * @return matching full frame suitable for the live reducer
     * @throws Exception if the command fails or movement did not arrive
     */
    private static Transport walk(AccountLink link, double x, double y) throws Exception {
        expect(link, operation("play").setPlay(Play.newBuilder().setAction("move").setX(x).setY(y)), "ACCEPTED");
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            var observed = frame(link, 0);
            var terrain = observed.getResponse().getPlay().getTerrain();
            if (terrain.getEyeX() == x && terrain.getEyeY() == y) {
                return observed;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Expected confirmed movement");
    }

    /**
     * Obtain the private slot for the test character.
     * @param client scene consumer
     * @return current confirmed shield UUID
     */
    private static String equipped(PersonalViewState client) {
        return client.scene().orElseThrow().actors().values().stream()
                .filter(actor -> "Scout West".equals(actor.getName())).findFirst().orElseThrow().getSlots(0).getItem();
    }

    /**
     * Equip a confirmed piece through the account connection.
     * @param link owner connection
     * @param item private piece UUID
     * @throws Exception if the equip did not apply
     */
    private static void equip(AccountLink link, String item) throws Exception {
        var result = link.request(operation("play").setPlay(Play.newBuilder().setAction("equip")
                .setActionId(UUID.randomUUID().toString()).setItem(item)));
        require("APPLIED".equals(result.getPlay().getReceipt().getMessage()), "private shield equip");
    }

    /**
     * Build an opaque handle submission.
     * @param handle original opaque ground reference
     * @param order exact command UUID
     * @return generated pickup command
     */
    private static Account.Builder pickup(String handle, String order) {
        return operation("play").setPlay(Play.newBuilder().setAction("pickup").setItem(handle).setActionId(order));
    }

    /**
     * Create and enter one independently owned test character.
     * @param link connection with a compatible greeting
     * @param login synthetic account name
     * @param hero public character name
     * @return private roster key for the leak assertion
     * @throws Exception if a test account command fails
     */
    private static String admit(AccountLink link, String login, String hero) throws Exception {
        expect(link, operation("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
        expect(link, operation("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
        var created = expect(link, operation("create").setRoster(Roster.newBuilder().setName(hero)
                .setRace("human")), "CHARACTER_CREATED");
        String id = created.getRoster().getHeroes(0).getId();
        expect(link, operation("select").setRoster(Roster.newBuilder().setSelected(id)), "CHARACTER_SELECTED");
        expect(link, operation("enter"), "ENTERED");
        return id;
    }

    /**
     * Issue one solicited view request for the link's active visit.
     * @param link authorized connection
     * @param base requested sequence or zero for recovery
     * @return real response envelope
     * @throws Exception if the connection rejects the command
     */
    private static Transport frame(AccountLink link, long base) throws Exception {
        return link.requestEnvelope(operation("frame").setPlay(Play.newBuilder().setBase(base)));
    }

    /**
     * Start a generated account command.
     * @param operation command discriminator
     * @return command builder
     */
    private static Account.Builder operation(String operation) {
        return Account.newBuilder().setOperation(operation);
    }

    /**
     * Execute one command and assert its outcome without printing private fields.
     * @param link current account connection
     * @param command generated command, possibly containing test credentials
     * @param expected known response status
     * @return matched response
     * @throws Exception if command submission or assertion fails
     */
    private static Account expect(AccountLink link, Account.Builder command, String expected) throws Exception {
        var result = link.request(command);
        require(expected.equals(result.getMessage()), command.getOperation() + " returned " + result.getMessage());
        return result;
    }

    /**
     * Fail the standalone check with a scoped diagnosis.
     * @param condition expected property
     * @param diagnosis property under test
     */
    private static void require(boolean condition, String diagnosis) {
        if (!condition) {
            throw new AssertionError(diagnosis);
        }
    }
}
