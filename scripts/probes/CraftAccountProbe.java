package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CraftExchange;
import de.jadventure.facade.game.client.protocol.CraftExchange.Operation;
import de.jadventure.facade.game.client.protocol.CraftExchange.Action;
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
 * the same account endpoint and compares it with the original operation.
 * The optional series scenario also checks typed reservation coordinates,
 * shared stock, and the independent payment of each serial unit.</p>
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
        String mode = args[1];
        try (var client = new AccountLink(port)) {
            enter(client, mode.endsWith("first"));
            switch (mode) {
                case "first" -> forge(client);
                case "restart" -> restore(client);
                case "series-first" -> gatherAndForgeSeries(client);
                case "series-restart" -> restoreSeries(client);
                case "equipment-first" -> equipment(client);
                case "equipment-restart" -> restoreEquipment(client);
                default -> throw new IllegalArgumentException("Unknown workshop probe mode");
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
     * Gather the last available unit and pay two separate forge units with their original serial coordinates.
     * @param client authorized visitor at the disposable working contact
     * @throws Exception if a response differs from the checked operation
     */
    private static void gatherAndForgeSeries(AccountLink client) throws Exception {
        String tool = pickup(client, .5, 1.5);
        pickup(client, 1.5, 1.5);
        pickup(client, 1.5, .5);
        var site = work(client, command(Operation.SITE).setRecipe("erzader"), "");
        require(site.hasSourceRemaining() && site.getSourceRemaining() == 1
                && site.getMaterialTemplate().equals("item:roheisen"), "last shared source unit and actual yield");
        String gather = UUID.randomUUID().toString();
        var request = command(Operation.BEGIN).setRecipe("erzader").setAction(Action.GATHER)
                .setRecipeVersion(site.getRecipeVersion()).setInventoryRevision(inventory(client)).setOrder(gather).setTool(tool);
        await(work(client, request, ""));
        var gathered = work(client, command(Operation.FINISH).setOrder(gather), "");
        require(gathered.hasSourceRemaining() && gathered.getSourceRemaining() == 0 && gathered.getRemainingUses() == 11,
                "source, wear and yield are confirmed together");
        require(work(client, request, "").equals(gathered), "repeated gather start returns the original payment");
        require(ore(client) == 6, "a source award adds one to the existing five-unit compatible stack");

        var recipe = work(client, command(Operation.LEARN).setRecipe(RECIPE), "");
        String series = UUID.randomUUID().toString();
        String first = UUID.randomUUID().toString();
        var prepare = serial(Operation.BEGIN, series, 1, first).setRecipe(RECIPE).setRecipeVersion(recipe.getRecipeVersion())
                .setTool(tool).setInventoryRevision(inventory(client));
        var pending = work(client, prepare, "");
        require(pending.getSeries().equals(series) && pending.getSeriesUnit() == 1, "first unit confirmed separately");
        work(client, command(Operation.FINISH).setOrder(first), "WORK_SERIES_CHANGED");
        work(client, serial(Operation.CANCEL, series, 2, first), "WORK_SERIES_CHANGED");
        await(pending);
        var paidA = work(client, serial(Operation.FINISH, series, 1, first), "");

        String second = UUID.randomUUID().toString();
        var next = serial(Operation.BEGIN, series, 2, second).setRecipe(RECIPE).setRecipeVersion(recipe.getRecipeVersion())
                .setTool(tool).setInventoryRevision(inventory(client));
        pending = work(client, next, "");
        require(work(client, command(Operation.RECEIPT).setOrder(first), "").equals(paidA),
                "readback of an old unit preserves the ongoing next work");
        await(pending);
        var paidB = work(client, serial(Operation.FINISH, series, 2, second), "");
        require(paidB.getSeriesUnit() == 2 && !paidA.getResults(0).equals(paidB.getResults(0))
                && paidB.getRemainingUses() == 9 && ore(client) == 0, "paid units consume three new ore each and have exact wear");
        Files.write(Path.of("gathering-receipt"), gathered.toByteArray());
        Files.write(Path.of("series-receipt"), paidB.toByteArray());
        reply(client, op("logout"), "SIGNED_OUT");
        System.out.println("CRAFT_SERIES_P267_OK shared-source=0 paid-serial-units=2 stale-binding=denied");
    }

    /**
     * Recover both original payments and the authoritative shared stock after server restart.
     * @param client newly admitted original participant
     * @throws Exception if state or receipts cannot be recovered exactly
     */
    private static void restoreSeries(AccountLink client) throws Exception {
        for (String file : new String[]{"gathering-receipt", "series-receipt"}) {
            var original = CraftExchange.parseFrom(Files.readAllBytes(Path.of(file)));
            require(work(client, command(Operation.RECEIPT).setOrder(original.getOrder()), "").equals(original),
                    "original outcome after restart: " + file);
        }
        var state = work(client, command(Operation.STATUS), "");
        require(state.getCompletedUnits() == 2 && state.getSeriesCount() == 2 && state.getExperienceOrThrow("schmieden") == 2
                && state.getExperienceOrThrow("bergbau") == 1, "confirmed serial and profession totals survive restart");
        require(work(client, command(Operation.SITE).setRecipe("erzader"), "").getSourceRemaining() == 0,
                "shared source remains exhausted after restart");
        System.out.println("CRAFT_SERIES_RESTART_P267_OK original-receipts=2 confirmed-experience retained-stock=0");
    }

    /**
     * Confirm a produced sword and successive gemstone choices through the ordinary account endpoint.
     * @param client authorized workshop visitor with the disposable authored inventory
     * @throws Exception if a private comparison, exact reservation or payment does not match
     */
    private static void equipment(AccountLink client) throws Exception {
        String tool = pickup(client, .5, 1.5);
        pickup(client, 1.5, 1.5);
        pickup(client, 1.5, .5);
        String garnet = pickup(client, 2.5, 1.5);
        String quartz = pickup(client, 1.5, 2.5);
        var recipe = work(client, command(Operation.LEARN).setRecipe(RECIPE), "");
        var forge = terms(client, Action.FORGE, tool, recipe).setOperation(Operation.BEGIN);
        await(work(client, forge, ""));
        var produced = work(client, command(Operation.FINISH).setOrder(forge.getOrder()), "");
        String sword = produced.getResults(0);
        var rating = work(client, command(Operation.COMPARE).setPiece(sword), "");
        require(rating.getAllocatedPointsOrThrow("PRIMARY").equals("26.8") && rating.getBaseBudget().equals("40")
                && rating.getDormantCount() == 1 && rating.getUsableLevel() == 4, "native effect has an independent wear restriction");
        var first = terms(client, Action.SOCKET, tool, recipe).setPiece(sword).setStone(garnet);
        work(client, first.setOperation(Operation.BEGIN), "WORK_PREVIEW_REQUIRED");
        var preview = work(client, first.setOperation(Operation.UPGRADE_PREVIEW), "");
        require(preview.getStone().equals(garnet) && preview.getSocketBudget().equals("8") && preview.getDormantCount() == 2,
                "exact first stone, structural budget and distinct dormant effects");
        await(work(client, first.setOperation(Operation.BEGIN).setUpgradePreview(preview.getUpgradePreview()), ""));
        work(client, command(Operation.FINISH).setOrder(first.getOrder()), "");
        var replacement = terms(client, Action.SOCKET, tool, recipe).setPiece(sword).setStone(quartz);
        work(client, replacement.setOperation(Operation.BEGIN).setUpgradePreview(preview.getUpgradePreview()), "WORK_PREVIEW_REQUIRED");
        preview = work(client, replacement.setOperation(Operation.UPGRADE_PREVIEW).clearUpgradePreview(), "");
        await(work(client, replacement.setOperation(Operation.BEGIN).setUpgradePreview(preview.getUpgradePreview()), ""));
        var original = work(client, command(Operation.FINISH).setOrder(replacement.getOrder()), "");
        require(original.getResults(0).equals(sword) && original.getRemainingUses() == 9,
                "each confirmed workshop unit charges the original tool once");
        require(work(client, command(Operation.COMPARE).setPiece(sword), "").getStone().equals(quartz)
                && work(client, command(Operation.COMPARE).setPiece(garnet), "").getPiece().equals(garnet),
                "previous exact stone went back to inventory and new exact stone is fitted");
        work(client, command(Operation.COMPARE).setPiece(quartz), "WORK_ITEM_UNAVAILABLE");
        Files.write(Path.of("equipment-receipt"), original.toByteArray());
        Files.writeString(Path.of("equipment-stone"), quartz);
        reply(client, op("logout"), "SIGNED_OUT");
        System.out.println("EQUIPMENT_P270_OK fitting=2 renewed-preview=required original-stone=returned dormant=2");
    }

    /**
     * Recover the original receipt and raw allocations with a newly published conversion.
     * @param client newly authorized original owner
     * @throws Exception if the restored original or new conversion differs
     */
    private static void restoreEquipment(AccountLink client) throws Exception {
        var original = CraftExchange.parseFrom(Files.readAllBytes(Path.of("equipment-receipt")));
        require(work(client, command(Operation.RECEIPT).setOrder(original.getOrder()), "").equals(original),
                "original booking survived new profile and process");
        var rating = work(client, command(Operation.COMPARE).setPiece(original.getResults(0)), "");
        require(rating.getStone().equals(Files.readString(Path.of("equipment-stone"))) && rating.getQuality().equals("GREEN")
                && rating.getBaseBudget().equals("40") && rating.getAllocatedPointsOrThrow("PRIMARY").equals("26.8")
                && rating.getPointsOrThrow("PRIMARY").equals("53.6") && rating.getPointsOrThrow("CONSTITUTION").equals("7.56"),
                "offline profile changes factor and interpolated curve only");
        System.out.println("EQUIPMENT_RESTART_P270_OK original-receipt=exact original-points=40 factor=2 curve=7.56");
    }

    /**
     * Prepare an exact independent workshop operation for this server snapshot.
     * @param client currently authorized account connection
     * @param action checked kind of work
     * @param tool exact original carried workshop tool
     * @param recipe confirmed active authored terms
     * @return generated payload with original revisions and item selection.
     * @throws Exception if the current private inventory revision cannot be read
     */
    private static CraftExchange.Builder terms(AccountLink client, Action action, String tool, CraftExchange recipe) throws Exception {
        return command(Operation.BEGIN).setOrder(UUID.randomUUID().toString()).setTool(tool).setAction(action).setRecipe(RECIPE)
                .setRecipeVersion(recipe.getRecipeVersion()).setInventoryRevision(inventory(client));
    }

    /**
     * Bind an ordinary forge command to one exact unit in the two-unit fixture.
     * @param operation kind of workshop operation
     * @param series confirmed series key
     * @param unit exact one-based ordinal
     * @param order unique attempted order
     * @return bound generated request
     */
    private static CraftExchange.Builder serial(Operation operation, String series, int unit, String order) {
        return command(operation).setOrder(order).setSeries(series).setSeriesUnit(unit).setSeriesCount(2);
    }

    /**
     * Read the current visit's confirmed inventory revision.
     * @param client active packaged account link
     * @return exact version for the next prepared work
     * @throws Exception if the inventory frame cannot be obtained
     */
    private static long inventory(AccountLink client) throws Exception {
        return reply(client, op("frame"), "").getPlay().getInventoryRevision();
    }

    /**
     * Count the actual carried units of the workshop fixture's material.
     * @param client active packaged account link
     * @return exact reported units of raw iron
     * @throws Exception if the authoritative inventory cannot be obtained
     */
    private static int ore(AccountLink client) throws Exception {
        return reply(client, op("play").setPlay(Play.newBuilder().setAction("inventory")), "")
                .getPlay().getCarryingState().getPiecesList().stream()
                .filter(piece -> piece.getTemplate().equals("item:roheisen"))
                .mapToInt(piece -> Integer.parseInt(piece.getUnits())).sum();
    }

    /**
     * Wait for the authoritative clock of the actual packaged server.
     * @param work exact original work preparation
     * @throws InterruptedException if waiting is interrupted
     */
    private static void await(CraftExchange work) throws InterruptedException {
        Thread.sleep(Math.max(0, work.getReadyMs() - Instant.now().toEpochMilli()) + 40);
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
