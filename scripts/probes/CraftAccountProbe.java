package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CraftExchange;
import de.jadventure.facade.game.client.protocol.CraftExchange.Operation;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.Roster;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

/**
 * Verify that a packaged workshop change and its receipt survive a server restart.
 *
 * <p>Prepare the required pieces and perform the ordinary generated craft requests
 * against the initial package. The restart phase reads the saved result through
 * the same account endpoint and compares it with the original operation.</p>
 */
public final class CraftAccountProbe {
    /** Synthetic disposable account credential for this local probe. */
    private static final String PASSWORD = "Workshop-only-P243";
    /** Recipe configured at the probe's public starting station. */
    private static final String RECIPE = "schwertprobe";

    /** Run only the command-line workshop fixture entry point. */
    private CraftAccountProbe() { }

    /**
     * Exercise both the initial process and the process restarted with the same snapshots.
     * @param args loopback port and executable mode
     * @throws Exception if a response differs from the accepted result or the server is unreachable
     */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        boolean fresh = args[1].equals("first");
        try (var client = new AccountLink(port)) {
            enter(client, fresh);
            if (fresh) {
                forge(client);
            } else {
                restore(client);
            }
        }
    }

    /**
     * Confirm a character owner and the current world admission.
     * @param client packaged generated account link
     * @param fresh whether the disposable account needs registration
     * @throws Exception if account or transport checks fail
     */
    private static void enter(AccountLink client, boolean fresh) throws Exception {
        if (fresh) {
            reply(client, op("register").setLogin("smith").setPassword(PASSWORD), "REGISTERED");
        }
        Account roster = reply(client, op("login").setLogin("smith").setPassword(PASSWORD), "SIGNED_IN");
        if (fresh) {
            roster = reply(client, op("create").setRoster(Roster.newBuilder().setName("Smith").setRace("human")),
                    "CHARACTER_CREATED");
        }
        String hero = roster.getRoster().getHeroes(0).getId();
        reply(client, op("select").setRoster(Roster.newBuilder().setSelected(hero)), "CHARACTER_SELECTED");
        reply(client, op("enter"), "ENTERED");
    }

    /**
     * Collect authored test materials, reserve a timed unit and confirm the rated sword.
     * @param client exact authorized workshop visitor
     * @throws Exception if an authorized booking or generated assertion fails
     */
    private static void forge(AccountLink client) throws Exception {
        String tool = pickup(client, .5, 1.5);
        pickup(client, 1.5, 1.5);
        pickup(client, 1.5, .5);
        var terms = work(client, command(Operation.LEARN).setRecipe(RECIPE), "");
        require(terms.getMaterialsOrThrow("item:roheisen") == 3 && terms.getToolTemplate().equals("item:schmiedehammer"),
                "approved private recipe terms");
        long inventory = reply(client, op("frame"), "").getPlay().getInventoryRevision();
        String order = UUID.randomUUID().toString();
        var pending = work(client, command(Operation.BEGIN).setRecipe(RECIPE).setRecipeVersion(terms.getRecipeVersion())
                .setInventoryRevision(inventory).setOrder(order).setTool(tool), "");
        require(pending.getOrder().equals(order) && pending.getReadyMs() > 0, "exact paid unit was prepared");
        work(client, command(Operation.FINISH).setOrder(order), "WORK_TOO_EARLY");
        Thread.sleep(Math.max(0, pending.getReadyMs() - Instant.now().toEpochMilli()) + 40);
        var result = work(client, command(Operation.FINISH).setOrder(order), "");
        String sword = result.getResults(0);
        require(result.getRemainingUses() == 11, "tool wears only at the successful commit");
        var compared = work(client, command(Operation.COMPARE).setPiece(sword), "");
        require(compared.getGlobalLevel() == 4 && compared.getQuality().equals("WHITE")
                && compared.getPointsOrThrow("PRIMARY").equals("26.8"), "private exact original rating");
        Files.writeString(Path.of("workshop-order"), order);
        Files.write(Path.of("workshop-receipt"), result.toByteArray());
        reply(client, op("logout"), "SIGNED_OUT");
        System.out.println("CRAFT_ACCOUNT_P243_OK forge=1 timed=confirmed rating=40");
    }

    /**
     * Check the same sword and original result after the server process restarts.
     * @param client exact newly admitted owner
     * @throws Exception if the restored result differs
     */
    private static void restore(AccountLink client) throws Exception {
        String order = Files.readString(Path.of("workshop-order"));
        var original = CraftExchange.parseFrom(Files.readAllBytes(Path.of("workshop-receipt")));
        require(work(client, command(Operation.RECEIPT).setOrder(order), "").equals(original), "original durable work receipt");
        require(work(client, command(Operation.FINISH).setOrder(order), "").equals(original), "work cannot repeat after restart");
        var status = work(client, command(Operation.STATUS), "");
        require(status.getExperienceOrThrow("schmieden") == 1, "same one learning increment");
        require(work(client, command(Operation.COMPARE).setPiece(original.getResults(0)), "").getUsableLevel() == 4,
                "original rated sword survives");
        System.out.println("CRAFT_ACCOUNT_RESTART_OK receipt=original piece=same");
    }

    /**
     * Pick a synthetic authored piece reached from the probe station.
     * @param client current authorized visitor
     * @param x confirmed ground center
     * @param y confirmed ground center
     * @return booked piece UUID
     * @throws Exception if the pickup cannot be confirmed
     */
    private static String pickup(AccountLink client, double x, double y) throws Exception {
        var seen = reply(client, op("frame"), "").getPlay().getItemsList().stream()
                .filter(item -> item.getX() == x && item.getY() == y).findFirst().orElseThrow();
        var response = reply(client, op("play").setPlay(Play.newBuilder().setAction("pickup")
                .setActionId(UUID.randomUUID().toString()).setItem(seen.getId())), "");
        require(response.getPlay().getReceipt().getMessage().equals("APPLIED"), "fixture material pickup");
        return seen.getId();
    }

    /**
     * Start a typed command for the private workshop exchange.
     * @param operation generated private workshop operation
     * @return craft command builder for the selected operation
     */
    private static CraftExchange.Builder command(Operation operation) {
        return CraftExchange.newBuilder().setOperation(operation);
    }

    /**
     * Perform a confirmed private workshop request.
     * @param client active packaged account link
     * @param request exact command
     * @param expected stable response message
     * @return response payload
     * @throws Exception if application or transport checks fail
     */
    private static CraftExchange work(AccountLink client, CraftExchange.Builder request, String expected) throws Exception {
        return reply(client, op("play").setPlay(Play.newBuilder().setCraft(request)), expected).getPlay().getCraft();
    }

    /**
     * Build the external account operation enclosing a typed command.
     * @param name generated operation name
     * @return account builder with its operation set
     */
    private static Account.Builder op(String name) {
        return Account.newBuilder().setOperation(name);
    }

    /**
     * Match one accepted account operation and status.
     * @param client exact authorized owner connection
     * @param request generated request
     * @param expected expected status
     * @return confirmed response
     * @throws Exception if the wire exchange violates the expected result
     */
    private static Account reply(AccountLink client, Account.Builder request, String expected) throws Exception {
        Account reply = client.request(request);
        require(expected.equals(reply.getMessage()), request.getOperation() + " returned " + reply.getMessage());
        return reply;
    }

    /**
     * Fail the isolated probe on an unexpected observed result.
     * @param passed condition proved by the real package
     * @param description operation that failed
     */
    private static void require(boolean passed, String description) {
        if (!passed) {
            throw new AssertionError(description);
        }
    }
}
