package de.jadventure.client;

import com.google.protobuf.Struct;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.RunExchange;
import de.jadventure.facade.game.client.protocol.RunExchange.Command;
import de.jadventure.facade.game.client.protocol.SocialWire;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Verify private-instance observations and lifecycle across packaged server restarts.
 *
 * <p>Enter or group through real personal accounts and check what each observer
 * can see. Exercise expiry and re-entry as separate decisions, in addition to
 * checking the original run after restarting the package.</p>
 */
final class PrivateRunProbe {
    /** Disposable local fixture password. */
    private static final String PASSWORD = "Exercise-only-P241";
    /** Exact authored private entrance name used by the probe. */
    private static final String MAP = "trial-map";

    /** Prevent instantiation. */
    private PrivateRunProbe() { }

    /**
     * Exercise one live or restarted packaged server.
     * @param args isolated port, file for the original receipt, and probe mode
     * @throws Exception if a connection, negotiation or assertion fails
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path receipt = Path.of(args[1]);
        try (var first = AccountLink.personal(port); var other = AccountLink.personal(port)) {
            if ("expiry".equals(args[2])) {
                expiry(first, other);
            } else if ("boss".equals(args[2]) || "boss-restart".equals(args[2])) {
                boss(first, receipt, "boss".equals(args[2]));
            } else if ("restart".equals(args[2])) {
                enter(first, "west41", "Runner West", false);
                enter(other, "east41", "Runner East", false);
                var original = RunExchange.parseFrom(Files.readAllBytes(receipt));
                require(original.getArea().equals(run(first, command(Command.STATUS), "RUN_STATUS").getArea()),
                        "restored original private binding with no live group");
                require(!original.getArea().equals(run(other, command(Command.STATUS), "RUN_STATUS").getArea()),
                        "another group still owns a separate run");
                require(original.equals(run(first, command(Command.ENTER).setTarget(MAP).setOrder(original.getOrder()),
                        "RUN_CONFIRMED")), "private entry replay does not transfer again");
                require(run(first, command(Command.STATUS), "RUN_STATUS").getDoorsList().stream().anyMatch(door ->
                        door.getGate().equals("private-gate") && door.getPersonal() && door.getOpen()), "personal gate persisted");
                System.out.println("RUN_ACCOUNT_RESTART_OK");
            } else {
                try (var firstMate = AccountLink.personal(port); var otherMate = AccountLink.personal(port)) {
                    enter(first, "west41", "Runner West", true);
                    enter(firstMate, "mate41", "Runner Mate", true);
                    enter(other, "east41", "Runner East", true);
                    enter(otherMate, "hike41", "Runner Hike", true);
                    group(first, firstMate, "Runner Mate");
                    group(other, otherMate, "Runner Hike");
                    long oldVisit = first.visit();
                    var original = privateEntry(first);
                    require(first.visit() != oldVisit, "private entry replaced exact view authority");
                    require(original.getArea().equals(privateEntry(firstMate).getArea()), "same group uses one run");
                    var second = privateEntry(other);
                    require(second.getArea().equals(privateEntry(otherMate).getArea()), "second group uses another run");
                    require(!second.getArea().equals(original.getArea()), "parallel groups are isolated");
                    require(run(first, command(Command.STATUS), "RUN_STATUS").getOccupied() == 2, "real two-seat capacity");
                    run(first, command(Command.OPEN_DOOR).setTarget("private-gate"), "RUN_STATUS");
                    require(run(other, command(Command.STATUS), "RUN_STATUS").getDoorsList().stream().noneMatch(door -> door.getOpen()),
                            "a private door remains closed for the other run");
                    require(bossMarkers(first) == 0, "an identified but unstarted boss carries no attempt marker");
                    var attempt = run(first, command(Command.START_ATTEMPT), "RUN_STATUS").getAttempt();
                    require(!attempt.isEmpty() && bossMarkers(first) == 1, "the current identified boss carries this attempt's marker");
                    run(other, command(Command.OPEN_DOOR).setTarget("private-gate"), "RUN_STATUS");
                    require(bossMarkers(other) == 0, "the same boss template in the other run carries no foreign marker");
                    require(!attempt.isEmpty() && run(first, command(Command.RESET_ATTEMPT).setTarget(attempt), "RUN_STATUS")
                            .getAttempt().isEmpty(), "start and reset an exact private attempt");
                    require(bossMarkers(first) == 0, "confirmed reset removes the boss marker");
                    Files.write(receipt, original.toByteArray());
                }
                System.out.println("RUN_ACCOUNT_P241_OK");
            }
        }
    }

    /**
     * Confirm a configured local encounter through ordinary play on two packaged sessions.
     * @param link personally admitted observer at the checked private entrance
     * @param receipt file retaining the original attempt across process restart
     * @param starting whether the scope and original attack have yet to be confirmed
     * @throws Exception if a connection, combat release or retained snapshot is invalid
     */
    private static void boss(AccountLink link, Path receipt, boolean starting) throws Exception {
        enter(link, "west70", "Runner Warden", starting);
        if (starting) {
            privateEntry(link);
            var open = run(link, command(Command.OPEN_DOOR).setTarget("private-gate"), "RUN_STATUS");
            require(open.getAttempt().isEmpty() && open.getDoorsList().stream().anyMatch(door -> door.getOpen()),
                    "the gate was open without an attempt before the first hit");
            long target = expect(link, Account.newBuilder().setOperation("frame").setPlay(Play.newBuilder().setBase(0)), "")
                    .getPlay().getActorsList().stream().filter(actor -> actor.getName().equals("Trial Warden"))
                    .mapToLong(actor -> actor.getReference()).filter(reference -> reference > 0).findFirst().orElseThrow();
            var attack = CombatOrder.newBuilder().setOperation(CombatOrder.Operation.SUBMIT).setOrderId(UUID.randomUUID().toString())
                    .setTechnique("combat-action:attack").setTarget(target);
            var accepted = link.request(Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setCombatOrder(attack)));
            require(accepted.getPlay().getCombatState().hasDueStep(), "the ordinary attack reached the current boss");
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(6).toNanos();
        while (System.nanoTime() < deadline) {
            var status = run(link, command(Command.STATUS), "RUN_STATUS");
            var actors = expect(link, Account.newBuilder().setOperation("frame").setPlay(Play.newBuilder().setBase(0)), "")
                    .getPlay().getActorsList();
            long summoned = actors.stream().filter(actor -> actor.getName().equals("Trial Attendant") && actor.getReference() > 0).count();
            if (!status.getAttempt().isEmpty() && summoned == 2) {
                require(status.getDoorsList().stream().anyMatch(door -> door.getGate().equals("private-gate") && !door.getOpen()),
                        "the active attempt closed just its shared gate");
                require(actors.stream().anyMatch(actor -> actor.getName().equals("Trial Warden") && actor.getBossAttemptActive()),
                        "the presented attempt is bound to the exact boss");
                if (starting) {
                    Files.writeString(receipt, status.getAttempt());
                    System.out.println("BOSS_ACCOUNT_P278_STARTED gate=closed parent=confirmed child=confirmed");
                } else {
                    require(status.getAttempt().equals(Files.readString(receipt)), "later login resumes the original attempt");
                    System.out.println("BOSS_ACCOUNT_P278_RESTORED gate=closed attempt=original");
                }
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("the packaged account did not observe both confirmed summons");
    }

    /**
     * Read attempt markers from the ordinary fresh personal actor release.
     * @param link personally admitted observer in a private run
     * @return count of valid visible boss markers
     * @throws IOException if a real account request fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static long bossMarkers(AccountLink link) throws IOException, InterruptedException {
        var actors = expect(link, Account.newBuilder().setOperation("frame").setPlay(Play.newBuilder().setBase(0)), "")
                .getPlay().getActorsList();
        require(actors.stream().anyMatch(actor -> actor.getReference() > 0 && "Trial Warden".equals(actor.getName())),
                "the ordinary frame identified the original fixture boss");
        var marked = actors.stream().filter(actor -> actor.getBossAttemptActive()).toList();
        require(marked.stream().allMatch(actor -> actor.getReference() > 0 && "Trial Warden".equals(actor.getName())),
                "the active marker belongs only to the exact individually identified boss");
        return marked.size();
    }

    /**
     * Prove autonomous return without sending another request from the affected connection.
     * @param first owner of the privately admitted character
     * @param other independent character who can temporarily occupy the public exit
     * @throws Exception if a connection or real-time lifecycle check fails
     */
    private static void expiry(AccountLink first, AccountLink other) throws Exception {
        enter(first, "west41", "Runner West", true);
        privateEntry(first);
        long old = first.visit();
        await(() -> first.visit() > 0 && first.visit() != old && first.view() != null, "autonomous first return");
        require(first.view().getUpdate().getPlay().getRun().getArea().equals("zone:fundwiese"),
                "confirmed autonomous transfer uses the original public area");
        privateEntry(first);
        enter(other, "east41", "Runner East", true);
        long unaffected = other.visit();
        await(() -> first.visit() == 0, "withdraw while the original public entrance is occupied");
        require(first.view() == null && other.visit() == unaffected, "only the ended private authority was withdrawn");
        expect(other, Account.newBuilder().setOperation("frame"), "");
        expect(other, Account.newBuilder().setOperation("logout"), "SIGNED_OUT");
        await(() -> first.visit() > 0 && first.view() != null, "automatic retry after the public entrance frees");
        require(first.view().getUpdate().getPlay().getRun().getArea().equals("zone:fundwiese"),
                "the retry confirms an actual public return");
        expect(first, Account.newBuilder().setOperation("frame"), "");
        System.out.println("RUN_ACCOUNT_EXPIRY_OK autonomous=2 blocked=withdrawn unaffected=live");
    }

    /**
     * Observe only incoming socket events until the client sees the expected authorization.
     * @param condition required transport state
     * @param label named check for failure output
     * @throws InterruptedException if waiting is interrupted
     */
    private static void await(BooleanSupplier condition, String label) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(9).toNanos();
        while (System.nanoTime() < until) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("timed out: " + label);
    }

    /**
     * Establish an ordinary connected group through an explicit invitation and acceptance.
     * @param leader active owner of the offered group
     * @param member second exact character
     * @param name displayed name of the contacted member
     * @throws IOException if a real account exchange fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static void group(AccountLink leader, AccountLink member, String name) throws IOException, InterruptedException {
        social(leader, SocialWire.text(socialType("invite"), "name", name));
        var offers = social(member, socialType("read")).getFieldsOrThrow("offers").getListValue().getValuesList();
        require(offers.size() == 1, "exact private group offer");
        String offer = offers.getFirst().getStructValue().getFieldsOrThrow("id").getStringValue();
        social(member, SocialWire.text(socialType("accept"), "offer", offer));
    }

    /**
     * Build the base of an ordinary group command.
     * @param command exact social intention
     * @return command builder
     */
    private static Struct.Builder socialType(String command) {
        return SocialWire.text(Struct.newBuilder(), "action", command);
    }

    /**
     * Send and match an ordinary authorized group command.
     * @param link active profile
     * @param order generated social intention
     * @return private social projection
     * @throws IOException if a real account exchange fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static Struct social(AccountLink link, Struct.Builder order) throws IOException, InterruptedException {
        var response = link.request(Account.newBuilder().setOperation(SocialWire.OPERATION).setSpecial(order));
        require(response.hasSpecial(), "real social response");
        return response.getSpecial();
    }

    /**
     * Begin a new private transfer using its durable original request identity.
     * @param link current account visit at the authored entrance
     * @return original private entry receipt
     * @throws IOException if a real account request fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static RunExchange privateEntry(AccountLink link) throws IOException, InterruptedException {
        return run(link, command(Command.ENTER).setTarget(MAP).setOrder(UUID.randomUUID().toString()), "RUN_CONFIRMED");
    }

    /**
     * Use the ordinary roster and authentication paths for a selected character.
     * @param link active account link
     * @param login original local account
     * @param name displayed new character name
     * @param create whether this original character has yet to be created
     * @throws IOException if an account request fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static void enter(AccountLink link, String login, String name, boolean create) throws IOException, InterruptedException {
        if (create) {
            expect(link, Account.newBuilder().setOperation("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
        }
        var signedIn = expect(link, Account.newBuilder().setOperation("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
        Roster roster = create ? expect(link, Account.newBuilder().setOperation("create")
                .setRoster(Roster.newBuilder().setName(name).setRace("human")), "CHARACTER_CREATED").getRoster() : signedIn.getRoster();
        expect(link, Account.newBuilder().setOperation("select")
                .setRoster(Roster.newBuilder().setSelected(roster.getHeroes(0).getId())), "CHARACTER_SELECTED");
        expect(link, Account.newBuilder().setOperation("enter"), "ENTERED");
    }

    /**
     * Send one typed private run action through authenticated play.
     * @param link active account visit
     * @param request generated private instance command
     * @param status matched expected result discriminator
     * @return authorized private response
     * @throws IOException if a request fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static RunExchange run(AccountLink link, RunExchange.Builder request, String status)
            throws IOException, InterruptedException {
        return expect(link, Account.newBuilder().setOperation("play").setPlay(Play.newBuilder().setRun(request)), status)
                .getPlay().getRun();
    }

    /**
     * Build only the command discriminator.
     * @param type exact run operation
     * @return generated request builder
     */
    private static RunExchange.Builder command(Command type) {
        return RunExchange.newBuilder().setCommand(type);
    }

    /**
     * Match one account response without exposing private state on failure.
     * @param link active local account connection
     * @param request generated account command
     * @param status expected safe reply message
     * @return matching account reply
     * @throws IOException if the local connection fails
     * @throws InterruptedException if waiting is interrupted
     */
    private static Account expect(AccountLink link, Account.Builder request, String status) throws IOException, InterruptedException {
        var result = link.request(request);
        require(status.equals(result.getMessage()), "expected " + status + ", received " + result.getMessage());
        return result;
    }

    /**
     * Report a reproducible check failure.
     * @param condition exact expected outcome
     * @param description checked behavior
     */
    private static void require(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}
