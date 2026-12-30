package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.CombatState;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;

import java.time.Duration;
import java.util.UUID;

/**
 * Exercise confirmed attack, release and effect handling through authenticated play.
 *
 * <p>Use the packaged fixture to admit the test character and issue ordinary generated
 * combat commands. The probe observes the server's outcome and inventory, including
 * the result of a ranged attack, rather than deriving effects from animation.</p>
 */
final class CombatAccountProbe {
    /** Disposable local fixture credential. */
    private static final String PASSWORD = "Local-exercise-P254";

    /** Static packaged check. */
    private CombatAccountProbe() { }

    /**
     * Run two independent personal sessions against one instrumented map and one narrow session.
     * @param args isolated server port
     * @throws Exception if a connection, authorization, or combat check fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        try (var source = AccountLink.personal(port); var observer = AccountLink.personal(port);
             var narrow = new AccountLink(port)) {
            admit(source, "source54", "Field Fighter");
            admit(observer, "observer54", "Field Observer");
            admit(narrow, "narrow54", "Other Observer");
            var career = source.request(op("play").setPlay(Play.newBuilder().setCareerOrder(CareerOrder.newBuilder()
                    .setOperation(CareerOrder.Operation.CHOOSE).setChoice("warrior"))));
            require(career.getPlay().hasCareerState(), "normally confirmed class: " + career.getMessage());
            var sourceView = source.request(op("frame")).getPlay();
            var observerView = observer.request(op("frame")).getPlay();
            long ref = target(sourceView);
            long foreign = target(observerView);
            require(ref > 0 && foreign > 0 && ref != foreign, "independent opaque references");
            var notAllowed = narrow.request(combat(CombatOrder.Operation.SUBMIT, UUID.randomUUID().toString(), ref));
            require("VIEW_REQUIRED".equals(notAllowed.getMessage()), "narrow session rejects a personal target");
            require("TARGET".equals(state(source, CombatOrder.Operation.SUBMIT, UUID.randomUUID().toString(), foreign)
                    .getDecision()), "foreign reference does not authorize an attack");
            var mixed = combat(CombatOrder.Operation.SUBMIT, UUID.randomUUID().toString(), ref);
            mixed.getPlayBuilder().setAction("travel");
            require("MIXED_COMBAT_ORDER".equals(source.request(mixed).getMessage()), "mixed command is rejected");
            var before = state(source, CombatOrder.Operation.STATUS, "", 0);
            String key = UUID.randomUUID().toString();
            var accepted = state(source, CombatOrder.Operation.SUBMIT, key, ref);
            require("ACCEPTED".equals(accepted.getDecision()) && accepted.hasDueStep(), "authorized attack accepted: "
                    + accepted.getDecision());
            var released = awaitRelease(source, key);
            var outcome = released.getOutcomes(0);
            require(outcome.getOrderId().equals(key) && outcome.getDamage() > 0 && outcome.getWeaponUse()
                    && "SWORD".equals(outcome.getWeapon()) && outcome.getAmmunition() == 0
                    && outcome.getStep() == accepted.getDueStep(), "actual sword strike at its exact scheduled step: " + outcome);
            require(released.getAvailable() == before.getAvailable() - 2, "one release pays the confirmed sword cost");
            var replay = state(source, CombatOrder.Operation.SUBMIT, key, ref);
            require("ACCEPTED".equals(replay.getDecision()) && replay.getDueStep() == accepted.getDueStep()
                    && replay.getOutcomesList().equals(released.getOutcomesList()) && replay.getAvailable() == released.getAvailable(),
                    "exact retry cannot spend or release twice");
            require(!state(observer, CombatOrder.Operation.STATUS, key, 0).hasDueStep()
                    && state(observer, CombatOrder.Operation.STATUS, key, 0).getOutcomesCount() == 0,
                    "observer cannot read the attacker's results");
            require(!narrow.request(op("frame")).getPlay().hasCombatState(), "narrow frame has no personal combat state");
            checkBow(observer);
        }
        System.out.println("COMBAT_ACCOUNT_OK actor=private release=ordered cost=once outcome=effective bow=one-original-arrow");
    }

    /**
     * Confirm a bow and exact starter ammunition over the real generated inventory and combat routes.
     * @param owner controlling account
     * @throws Exception if a connection, possession or combat confirmation fails
     */
    private static void checkBow(AccountLink owner) throws Exception {
        var career = owner.request(op("play").setPlay(Play.newBuilder().setCareerOrder(CareerOrder.newBuilder()
                .setOperation(CareerOrder.Operation.CHOOSE).setChoice("rogue"))));
        require("ROGUE".equals(career.getPlay().getCareerState().getProfession()), "bow class confirmed");
        var inventory = inventory(owner);
        var bow = inventory.getPiecesList().stream().filter(piece -> "TWO_HANDED".equals(piece.getKind())).findFirst().orElseThrow();
        var arrows = inventory.getPiecesList().stream().filter(piece -> "AMMUNITION".equals(piece.getKind())).findFirst().orElseThrow();
        require("40".equals(arrows.getUnits()), "original class ammunition");
        var equip = owner.request(op("play").setPlay(Play.newBuilder().setAction("equip").setItem(bow.getId())
                .setActionId(UUID.randomUUID().toString())));
        require("APPLIED".equals(equip.getPlay().getReceipt().getMessage()), "equip original confirmed bow");
        long reference = target(owner.request(op("frame")).getPlay());
        String key = UUID.randomUUID().toString();
        var accepted = state(owner, CombatOrder.Operation.SUBMIT, key, reference);
        require("ACCEPTED".equals(accepted.getDecision()), "bow order accepted: " + accepted.getDecision());
        var released = awaitRelease(owner, key).getOutcomes(0);
        require("BOW".equals(released.getWeapon()) && released.getDamage() > 0 && released.getAmmunition() == 1
                && released.getStep() == accepted.getDueStep(), "one scheduled arrow: " + released);
        require(inventory(owner).getPiecesList().stream().anyMatch(piece -> piece.getId().equals(arrows.getId())
                && "39".equals(piece.getUnits())), "original stack is smaller by one");
        require(state(owner, CombatOrder.Operation.SUBMIT, key, reference).getOutcomes(0).equals(released), "the bow replay sees the same event");
        require(inventory(owner).getPiecesList().stream().anyMatch(piece -> piece.getId().equals(arrows.getId())
                && "39".equals(piece.getUnits())), "bow replay consumes no second arrow");
    }

    /**
     * Read the confirmed private inventory through the generated account message.
     * @param owner controlling account
     * @return all exact private items of this character
     * @throws Exception if the connection rejects the command
     */
    private static de.jadventure.facade.game.client.protocol.CarryingState inventory(AccountLink owner) throws Exception {
        return owner.request(op("play").setPlay(Play.newBuilder().setAction("inventory"))).getPlay().getCarryingState();
    }

    /**
     * Read a target that the server authorized in the response for this recipient.
     * @param scene freshly issued personal frame
     * @return the fixture opponent's positive reference
     */
    private static long target(Play scene) {
        return scene.getActorsList().stream().filter(actor -> "Training Ogre".equals(actor.getName()))
                .mapToLong(actor -> actor.getReference()).findFirst().orElseThrow();
    }

    /**
     * Wait for the actual scheduler to release one order via the private status endpoint.
     * @param source controlling connection
     * @param key exact original order identity
     * @return accepted outcome and current confirmed resources
     * @throws Exception if the response does not arrive or the session fails
     */
    private static CombatState awaitRelease(AccountLink source, String key) throws Exception {
        long until = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (System.nanoTime() < until) {
            var state = state(source, CombatOrder.Operation.STATUS, key, 0);
            if (state.getOutcomesCount() > 0) {
                return state;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Server did not release the attack");
    }

    /**
     * Ask for one control decision or status owned by this connection.
     * @param link current account connection
     * @param action typed operation
     * @param key optional order or offer UUID
     * @param target positive observation reference if applicable
     * @return private scoped response
     * @throws Exception if the operation does not return a typed response
     */
    static CombatState state(AccountLink link, CombatOrder.Operation action, String key, long target) throws Exception {
        var response = link.request(combat(action, key, target));
        require(response.getPlay().hasCombatState(), "missing combat result: " + response.getMessage());
        return response.getPlay().getCombatState();
    }

    /**
     * Create the generated command shared with the desktop adapter.
     * @param action typed operation
     * @param key optional exact order UUID
     * @param target recipient-only reference if applicable
     * @return account request builder
     */
    private static Account.Builder combat(CombatOrder.Operation action, String key, long target) {
        var order = CombatOrder.newBuilder().setOperation(action).setOrderId(key);
        if (target > 0) {
            order.setTarget(target).setTechnique("combat-action:attack");
        }
        return op("play").setPlay(Play.newBuilder().setCombatOrder(order));
    }

    /**
     * Create a disposable character through the real account lifecycle.
     * @param link local socket
     * @param login fixture login
     * @param name displayed character name
     * @throws Exception if an account operation fails
     */
    static void admit(AccountLink link, String login, String name) throws Exception {
        expect(link, op("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
        expect(link, op("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
        var created = expect(link, op("create").setRoster(Roster.newBuilder().setName(name).setRace("human")), "CHARACTER_CREATED");
        expect(link, op("select").setRoster(Roster.newBuilder().setSelected(created.getRoster().getHeroes(0).getId())),
                "CHARACTER_SELECTED");
        expect(link, op("enter"), "ENTERED");
    }

    /**
     * Prepare one generated account request.
     * @param operation authorized route name
     * @return request builder
     */
    static Account.Builder op(String operation) {
        return Account.newBuilder().setOperation(operation);
    }

    /**
     * Match one reply to the expected operation status.
     * @param link personally admitted disposable connection
     * @param order generated account request
     * @param status expected status
     * @return confirmed response
     * @throws Exception if the response fails
     */
    static Account expect(AccountLink link, Account.Builder order, String status) throws Exception {
        var result = link.request(order);
        require(status.equals(result.getMessage()), order.getOperation() + " returned " + result.getMessage());
        return result;
    }

    /**
     * Assert an expected result from the isolated server.
     * @param valid expected condition
     * @param message readable assertion
     */
    static void require(boolean valid, String message) {
        if (!valid) {
            throw new AssertionError(message);
        }
    }
}
