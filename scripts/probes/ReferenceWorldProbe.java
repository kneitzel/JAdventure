package de.jadventure.client;

import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.CareerOrder;
import de.jadventure.facade.game.client.protocol.CombatOrder;
import de.jadventure.facade.game.client.protocol.CraftExchange;
import de.jadventure.facade.game.client.protocol.LootExchange;
import de.jadventure.facade.game.client.protocol.MarketExchange;
import de.jadventure.facade.game.client.protocol.MarketSelection;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.QuestDecision;
import de.jadventure.facade.game.client.protocol.QuestExchange;
import de.jadventure.facade.game.client.protocol.QuestExchange.Choice;
import de.jadventure.facade.game.client.protocol.Roster;
import de.jadventure.facade.game.client.protocol.VisibleActor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Traverse the packaged reference worlds through independent personal accounts.
 *
 * <p>Exercise the authored routes and confirmed world or quest interactions
 * against the running package. After restart, compare the account-visible
 * decisions with the recorded results from the initial phase.</p>
 */
final class ReferenceWorldProbe {
    /** Disposable credential confined to the isolated local package check. */
    private static final String PASSWORD = "Exercise-only-P245";
    /** Town symbols presented by the ordinary generated scene. */
    private static final String TOWN = "Erlenbrunn";
    /** Original wiesenklinge definition. */
    private static final String RECIPE = "wiesenklinge";
    /** First run's private evidence for the restart. */
    private static final Path RECORD = Path.of("world-receipts");
    /** Original farmer-route completion retained for an owner-only restart read. */
    private static final Path FARMER_RECORD = Path.of("farmer-mill-receipt");
    private static final Path SMITH_RECORD = Path.of("smith-mill-receipt");

    /** Run only the command-line reference world fixture entry point. */
    private ReferenceWorldProbe() { }

    /**
     * Boot or reconnect both characters using only generated account commands.
     * @param args isolated port and first or restart mode
     * @throws Exception if a connection, world operation or assertion fails
     */
    public static void main(String[] args) throws Exception {
        boolean fresh = args[1].equals("first");
        int port = Integer.parseInt(args[0]);
        try (var first = AccountLink.personal(port); var second = AccountLink.personal(port)) {
            enter(first, "west45", "Abendrot", fresh);
            enter(second, "east45", "Morgenwind", fresh);
            if (fresh) {
                exercise(first, second);
            } else {
                restore(first, second);
            }
            expect(first, op("logout"), "SIGNED_OUT");
            expect(second, op("logout"), "SIGNED_OUT");
        }
    }

    /**
     * Complete ordinary authored quests, purchases and craft from a first login on a blank store.
     * @param first owner of the hunt, purchases and completed meadow chain
     * @param second independent observer and traveler
     * @throws Exception if a gameplay operation, account request or evidence write fails
     */
    private static void exercise(AccountLink first, AccountLink second) throws Exception {
        toMeadow(first);
        move(first, 3, 2);
        toMeadow(second);
        require(findActor(first, "Morgenwind").getReference() != findActor(second, "Abendrot").getReference(),
                "two independently authorized visitors in the shared starting meadow");
        QuestDecision dragon = meadow(first);
        System.out.println("REFERENCE_WORLD_MEADOW_OK mills=1 blade=crafted dragon=defeated");
        require(quests(second).getJournalCount() == 0 && loot(second).getEntriesCount() == 0,
                "shared meadow leaves second visitor's quest book and inbox empty");
        var farmerPayout = alternateMill(second);
        Files.write(FARMER_RECORD, farmerPayout.toByteArray());
        require(quest(first, QuestExchange.newBuilder().setCommand(QuestExchange.Command.RECEIPT).setOrder(farmerPayout.getOrder()))
                .getMessage().equals("QUEST_UNAVAILABLE"), "the other route's exact payout and decision are private");

        toTown(first, TOWN, 2);
        move(first, 3, 2);
        toTown(second, TOWN, 2);
        long ownerCook = findActor(first, "Koch am Tor · " + TOWN).getReference();
        require(quest(second, QuestExchange.newBuilder().setCommand(QuestExchange.Command.TALK).setSpeaker(ownerCook))
                .getMessage().equals("QUEST_UNAVAILABLE"), "second visitor cannot use owner's speaker reference");
        var hunt = choice(first, ownerCook, Choice.ACCEPT, "erlenbrunn-hasenohren", "");
        move(first, 5, 3);
        hunt(first, "Feldhase", 5);
        require(loot(second).getEntriesCount() == 0 && quests(second).getJournalList().stream()
                .noneMatch(line -> line.getQuest().equals("erlenbrunn-hasenohren")),
                "the nearby observer receives neither personal hare loot nor a quest entry");
        var claims = loot(first).getEntriesList();
        String ears = claims.stream().filter(entry -> entry.getLabel().equals("Hasenohren")).findFirst().orElseThrow().getId();
        String fur = collect(first, "Hasenfell");
        move(first, 9, 2);
        long cook = findActor(first, "Köchin am Steinofen · " + TOWN).getReference();
        require(talk(first, cook).getOptionsList().isEmpty(), "other cook offers no turn-in before the personal claim");
        require(quest(first, QuestExchange.newBuilder().setCommand(QuestExchange.Command.PREVIEW).setSpeaker(cook)
                .setChoice(Choice.COMPLETE).setRun(hunt.getRun())).getMessage().equals("QUEST_UNAVAILABLE"),
                "confirmed hunt is insufficient until the original personal ears are carried");
        String claimOrder = key();
        require(claim(first, ears, claimOrder).getMessage().equals("APPLIED"), "original ears acquired");
        QuestDecision delivery = choice(first, cook, Choice.COMPLETE, "", hunt.getRun());
        require(delivery.hasMembershipRankAfter() && delivery.getMembershipRankAfter() == 1,
                "the confirmed original delivery grants local membership rank one");
        require(!frame(first).getInventoryList().contains(ears), "quest handoff consumed the original ears exactly once");

        move(first, 11, 2);
        long merchant = findActor(first, "Händler am Platz · " + TOWN).getReference();
        require(market(second, MarketExchange.newBuilder().setCommand(MarketExchange.Command.BROWSE).setMerchant(merchant))
                .getMessage().equals("MARKET_UNAVAILABLE"), "merchant reference is recipient scoped");
        var browse = trade(first, MarketExchange.newBuilder().setCommand(MarketExchange.Command.BROWSE).setMerchant(merchant));
        var shield = browse.getPiecesList().stream().filter(line -> line.getSelection().getDirection() == MarketSelection.Direction.BUY)
                .findFirst().orElseThrow().getSelection().getPiece();
        var sale = cart(first, merchant, MarketSelection.Direction.SELL, fur);
        require(sale.getReceived() == 1 && sale.getBalance() == 1, "the owner sold the claimed pelt for one");
        var purchase = cart(first, merchant, MarketSelection.Direction.BUY, shield);
        require(purchase.getPaid() == 0 && purchase.getBalance() == 1
                && frame(first).getInventoryList().contains(shield), "the member tariff transferred the exact free stock piece");
        require(market(second, MarketExchange.newBuilder().setCommand(MarketExchange.Command.RECEIPT)
                .setOrder(purchase.getOrder())).getMessage().equals("MARKET_UNAVAILABLE"), "original market receipt is private");

        travel(second, "zone:erlenbrunn", "zum-grenzland", 1, 1);
        travel(second, "zone:grenzland", "nach-lehmspeer", 15, 6);
        long otherCook = findActor(second, "Koch am Tor · Lehmspeer").getReference();
        var otherHunt = choice(second, otherCook, Choice.ACCEPT, "lehmspeer-hasenohren", "");
        move(second, 5, 3);
        hunt(second, "Feldhase", 5);
        var otherEars = collect(second, "Hasenohren");
        var otherFur = collect(second, "Hasenfell");
        require(!otherEars.equals(ears) && !otherFur.equals(fur), "starter settlements produce different original owned pieces");
        move(second, 9, 2);
        choice(second, findActor(second, "Köchin am Steinofen · Lehmspeer").getReference(), Choice.COMPLETE, "",
                otherHunt.getRun());
        move(second, 11, 2);
        long otherMerchant = findActor(second, "Händler am Platz · Lehmspeer").getReference();
        var localStock = trade(second, MarketExchange.newBuilder().setCommand(MarketExchange.Command.BROWSE)
                .setMerchant(otherMerchant)).getPiecesList();
        var otherShield = localStock.stream().filter(line -> line.getSelection().getDirection() == MarketSelection.Direction.BUY)
                .findFirst().orElseThrow().getSelection().getPiece();
        cart(second, otherMerchant, MarketSelection.Direction.SELL, otherFur);
        cart(second, otherMerchant, MarketSelection.Direction.BUY, otherShield);
        require(!otherShield.equals(shield) && frame(second).getInventoryList().contains(otherShield)
                && !frame(second).getInventoryList().contains(otherEars), "Lehmspeer keeps independent stock and consumption");
        Files.write(RECORD, Account.newBuilder().setPlay(Play.newBuilder()
                .setQuest(QuestExchange.newBuilder().setDecision(delivery))
                .setMarket(purchase).setReceipt(de.jadventure.facade.game.client.protocol.InventoryResult.newBuilder()
                        .setItem(shield).setAction(dragon.getOrder()).setRequest(claimOrder).addCarried(ears).addCarried(otherShield))).build().toByteArray());
        System.out.println("REFERENCE_WORLD_FIRST_OK areas=4 shared=2 hunt=private delivery=consumed market=confirmed dragon=defeated");
    }

    /**
     * Complete the same independent village assignment through the alternate farmer contact.
     * @param link second independently authorized visitor in the shared meadow
     * @return the private original alternate payout
     * @throws Exception if a private guide, receipt or normal interaction cannot be confirmed
     */
    private static QuestDecision alternateMill(AccountLink link) throws Exception {
        move(link, 3, 2);
        var accepted = choice(link, findActor(link, "Bauer am Weidenzaun").getReference(), Choice.ACCEPT, "muehlenauftrag", "");
        var personal = quests(link).getJournalList().stream().filter(line -> line.getRun().equals(accepted.getRun())).findFirst().orElseThrow();
        require(personal.getLetterPending() && personal.getDelivered() == 0, "the current personal journal distinguishes the letter");
        move(link, 7, 2);
        choice(link, findActor(link, "Schmied am Amboss").getReference(), Choice.DELIVER, "", accepted.getRun());
        move(link, 4, 4);
        hunt(link, "Ratte am Mühlenrad", 5);
        String grain = collect(link, "Kornbeutel der Mühle");
        move(link, 3, 2);
        long farmer = findActor(link, "Bauer am Weidenzaun").getReference();
        var handed = choice(link, farmer, Choice.DELIVER, "", accepted.getRun());
        require(grain.equals(handed.getStagePiece()) && !frame(link).getInventoryList().contains(grain),
                "farmer receives the exact original carried grain");
        var paid = choice(link, farmer, Choice.COMPLETE, "", accepted.getRun());
        require(paid.getExperience() == 25 && paid.getRecipient().equals("npc:wiesenbauer") && talk(link, farmer).getOptionsList().stream()
                .noneMatch(option -> option.getRun().equals(accepted.getRun())), "alternate contact awards the one original village payout");
        System.out.println("REFERENCE_DELIVERY_P279_OK alternate=farmer original-letter=confirmed grain=exact");
        return paid;
    }

    /**
     * Complete the farmer, mill, trainer, workshop and dragon chain using live movement and combat.
     * @param link first character's active personal connection
     * @return original dragon turn-in receipt
     * @throws Exception if a movement, scheduled release or booking fails
     */
    private static QuestDecision meadow(AccountLink link) throws Exception {
        long farmer = findActor(link, "Bauer am Weidenzaun").getReference();
        var mill = choice(link, farmer, Choice.ACCEPT, "muehlenauftrag", "");
        require(!mill.getStagePiece().isEmpty(), "acceptance issues the exact original letter");
        require(talk(link, farmer).getOptionsList().stream().noneMatch(option -> option.getQuest().equals("drachenwacht")),
                "the dragon assignment is gated by mill work and the blade");
        move(link, 7, 2);
        var delivered = choice(link, findActor(link, "Schmied am Amboss").getReference(), Choice.DELIVER, "", mill.getRun());
        require(delivered.getStagePiece().equals(mill.getStagePiece()), "smith records the exact issued letter without paying the final reward");
        move(link, 4, 3);
        findActor(link, "Mühlenwart");
        pickup(link, 4, 3);
        move(link, 4, 4);
        hunt(link, "Ratte am Mühlenrad", 5);
        collect(link, "Kornbeutel der Mühle");
        move(link, 7, 2);
        choice(link, findActor(link, "Schmied am Amboss").getReference(), Choice.DELIVER, "", mill.getRun());
        var paid = choice(link, findActor(link, "Schmied am Amboss").getReference(), Choice.COMPLETE, "", mill.getRun());
        require(paid.getRecipient().equals("npc:wiesenschmied"), "smith is the original selected payout contact");
        Files.write(SMITH_RECORD, paid.toByteArray());
        findActor(link, "Lehrerin der Wiese");
        var career = play(link, Play.newBuilder().setCareerOrder(CareerOrder.newBuilder()
                .setOperation(CareerOrder.Operation.CHOOSE).setChoice("warrior")));
        require(career.getPlay().getCareerState().getProfession().equals("WARRIOR"), "normal trainer entry confirms a profession");
        move(link, 7, 2);
        pickup(link, 7, 1);
        move(link, 7, 1);
        var tool = pickup(link, 8, 1);
        move(link, 7, 2);
        var terms = craft(link, CraftExchange.newBuilder().setOperation(CraftExchange.Operation.LEARN).setRecipe(RECIPE));
        var order = craft(link, CraftExchange.newBuilder().setOperation(CraftExchange.Operation.BEGIN).setRecipe(RECIPE)
                .setRecipeVersion(terms.getRecipeVersion()).setInventoryRevision(frame(link).getInventoryRevision())
                .setTool(tool).setOrder(key()));
        Thread.sleep(Math.max(0, order.getReadyMs() - Instant.now().toEpochMilli()) + 80);
        String blade = craft(link, CraftExchange.newBuilder().setOperation(CraftExchange.Operation.FINISH)
                .setOrder(order.getOrder())).getResults(0);
        require(play(link, Play.newBuilder().setAction("equip").setActionId(key()).setItem(blade))
                .getPlay().getReceipt().getMessage().equals("APPLIED"), "equip the actual crafted blade");
        Files.writeString(Path.of("blade"), blade);
        move(link, 3, 2);
        var dragon = choice(link, findActor(link, "Bauer am Weidenzaun").getReference(), Choice.ACCEPT, "drachenwacht", "");
        move(link, 12, 4);
        hunt(link, "Drache am Birkenhang", 18);
        move(link, 9, 2);
        return choice(link, findActor(link, "Schmied am Amboss").getReference(), Choice.COMPLETE, "", dragon.getRun());
    }

    /**
     * Check both owners and re-read exact committed evidence through a fresh listener.
     * @param first original buyer and hunter
     * @param second independently saved visitor
     * @throws Exception if an original position, receipt or possession is missing
     */
    private static void restore(AccountLink first, AccountLink second) throws Exception {
        var original = Account.parseFrom(Files.readAllBytes(RECORD)).getPlay();
        var farmer = QuestDecision.parseFrom(Files.readAllBytes(FARMER_RECORD));
        var smith = QuestDecision.parseFrom(Files.readAllBytes(SMITH_RECORD));
        require(quest(first, QuestExchange.newBuilder().setCommand(QuestExchange.Command.RECEIPT).setOrder(smith.getOrder()))
                .getPlay().getQuest().getDecision().equals(smith) && smith.getRecipient().equals("npc:wiesenschmied"),
                "original smith payout survived restart with its selected route");
        require(quest(second, QuestExchange.newBuilder().setCommand(QuestExchange.Command.RECEIPT).setOrder(farmer.getOrder()))
                .getPlay().getQuest().getDecision().equals(farmer), "original farmer payout survived restart");
        var priorQuest = original.getQuest().getDecision();
        require(quest(first, QuestExchange.newBuilder().setCommand(QuestExchange.Command.RECEIPT).setOrder(priorQuest.getOrder()))
                .getPlay().getQuest().getDecision().equals(priorQuest), "exact original delivery receipt after restart");
        var purchase = trade(first, MarketExchange.newBuilder().setCommand(MarketExchange.Command.RECEIPT)
                .setOrder(original.getMarket().getOrder()));
        require(purchase.toBuilder().setCommand(MarketExchange.Command.CONFIRM).build().equals(original.getMarket()),
                "exact original purchase after restart");
        require(claim(first, original.getReceipt().getCarried(0), original.getReceipt().getRequest()).getMessage().equals("APPLIED"),
                "original consumed ear claim receipt remains replayable");
        var firstFrame = frame(first);
        require(firstFrame.getInventoryList().contains(original.getReceipt().getItem())
                        && !firstFrame.getInventoryList().contains(original.getReceipt().getCarried(0)),
                "restart preserved purchase and did not dispense consumed delivery again");
        String blade = Files.readString(Path.of("blade"));
        require(firstFrame.getActorsList().stream().filter(VisibleActor::getOwn)
                .flatMap(actor -> actor.getSlotsList().stream()).anyMatch(slot -> slot.getItem().equals(blade)),
                "original crafted blade is still equipped after restart");
        require(quest(first, QuestExchange.newBuilder().setCommand(QuestExchange.Command.RECEIPT)
                .setOrder(original.getReceipt().getAction())).getPlay().getQuest().getDecision().getChoice() == Choice.COMPLETE,
                "original dragon completion persisted");
        require(findActor(first, "Händler am Platz · Erlenbrunn").getReference() > 0
                        && findActor(second, "Händler am Platz · Lehmspeer").getReference() > 0,
                "each original zone and position restored");
        var theirs = quests(second).getJournalList();
        require(theirs.size() == 2 && theirs.stream().allMatch(line -> line.getPhase().equals("COMPLETED"))
                        && theirs.stream().anyMatch(line -> line.getQuest().equals("lehmspeer-hasenohren"))
                        && theirs.stream().anyMatch(line -> line.getRun().equals(farmer.getRun()))
                        && frame(second).getInventoryList().contains(original.getReceipt().getCarried(1)),
                "second character retains only their own completed run and purchase");
        System.out.println("REFERENCE_WORLD_RESTART_OK positions=2 quests=private receipts=original blade=equipped delivery=consumed");
    }

    /**
     * Drive the real travel path from the ordinary starting zone.
     * @param link account connection for the acting character
     * @throws Exception if the account request or fixture observation fails
     */
    private static void toMeadow(AccountLink link) throws Exception {
        travel(link, "zone:fundwiese", "zur-drachenwiese", 4, 3);
    }

    /**
     * Drive the real travel path through Grenzland to one of the towns.
     * @param link account connection for the acting character
     * @param town destination town from the authored fixture
     * @param exitY north cell of the source exit
     * @throws Exception if the account request or fixture observation fails
     */
    private static void toTown(AccountLink link, String town, int exitY) throws Exception {
        move(link, 9, 0);
        move(link, 17, 0);
        travel(link, "zone:drachenwiese", "zum-grenzland", 17, 2);
        travel(link, "zone:grenzland", "nach-" + town.toLowerCase(java.util.Locale.ROOT), 15, exitY);
    }

    /**
     * Confirm a normal free authored exit at its exact reached source.
     * @param link account connection for the acting character
     * @param origin area address where the exit is published
     * @param exit authored exit key
     * @param x east cell coordinate
     * @param y north cell coordinate
     * @throws Exception if the account request or fixture observation fails
     */
    private static void travel(AccountLink link, String origin, String exit, int x, int y) throws Exception {
        move(link, x, y);
        expect(link, op("play").setPlay(Play.newBuilder().setAction("travel").setActionId(key())
                .setItem(origin + "/" + exit)), "TRAVEL_CONFIRMED");
    }

    /**
     * Wait for an authoritative movement arrival at the named cell center.
     * @param link account connection for the acting character
     * @param x east cell coordinate
     * @param y north cell coordinate
     * @throws Exception if the account request or fixture observation fails
     */
    private static void move(AccountLink link, int x, int y) throws Exception {
        if (at(frame(link), x, y)) {
            return;
        }
        Account reply = play(link, Play.newBuilder().setAction("move").setX(x + .5).setY(y + .5));
        require(reply.getMessage().equals("ACCEPTED"), "move accepted to " + x + "," + y + ": " + reply.getMessage());
        try {
            await("arrival at " + x + "," + y, () -> at(frame(link), x, y), 16);
        } catch (AssertionError stalled) {
            var owner = frame(link).getActorsList().stream().filter(VisibleActor::getOwn).findFirst().orElseThrow();
            throw new AssertionError(stalled.getMessage() + ", confirmed " + owner.getX() + "," + owner.getY(), stalled);
        }
    }

    /**
     * Match the exact owner's confirmed cell center.
     * @param frame current confirmed play frame
     * @param x east cell coordinate
     * @param y north cell coordinate
     * @return true when the owner's position is the exact center of the cell
     */
    private static boolean at(Play frame, int x, int y) {
        return frame.getActorsList().stream().anyMatch(a -> a.getOwn() && a.getX() == x + .5 && a.getY() == y + .5);
    }

    /**
     * Resolve a recipient's personally identified current actor.
     * @param link account connection for the acting character
     * @param name released name of the actor to locate
     * @return identified actor with a released interaction reference
     * @throws Exception if the account request or fixture observation fails
     */
    private static VisibleActor findActor(AccountLink link, String name) throws Exception {
        return frame(link).getActorsList().stream().filter(a -> a.getReference() > 0 && a.getName().equals(name))
                .findFirst().orElseThrow(() -> new AssertionError("missing personal actor " + name));
    }

    /**
     * Pick up one personally visible ground piece by its scoped handle and return confirmed private UUID.
     * @param link account connection for the acting character
     * @param x east cell coordinate
     * @param y north cell coordinate
     * @return private ID of the confirmed acquired piece
     * @throws Exception if the account request or fixture observation fails
     */
    private static String pickup(AccountLink link, int x, int y) throws Exception {
        var piece = frame(link).getItemsList().stream().filter(item -> item.hasX() && item.hasY()
                && item.getX() == x + .5 && item.getY() == y + .5)
                .findFirst().orElseThrow(() -> new AssertionError("missing floor piece " + x + "," + y));
        var result = play(link, Play.newBuilder().setAction("pickup").setActionId(key()).setItem(piece.getId()))
                .getPlay().getReceipt();
        require(result.getMessage().equals("APPLIED"), "floor pickup applied: " + result.getMessage());
        return result.getItem();
    }

    /**
     * Hunt an identified actor using scheduled effective damage and personally scoped status.
     * @param link account connection for the acting character
     * @param name released name of the actor to defeat
     * @param health amount of effective damage required for the fixture defeat
     * @throws Exception if the account request or fixture observation fails
     */
    private static void hunt(AccountLink link, String name, int health) throws Exception {
        int damage = 0;
        var decisions = new java.util.ArrayList<String>();
        for (int attempt = 0; attempt < 18 && damage < health; attempt++) {
            var target = findActor(link, name);
            String key = key();
            var order = CombatOrder.newBuilder().setOperation(CombatOrder.Operation.SUBMIT).setOrderId(key)
                    .setTechnique("combat-action:attack").setTarget(target.getReference());
            var accepted = play(link, Play.newBuilder().setCombatOrder(order)).getPlay().getCombatState();
            if (!accepted.getDecision().equals("ACCEPTED")) {
                var actor = frame(link).getActorsList().stream().filter(VisibleActor::getOwn).findFirst().orElseThrow();
                var approach = play(link, Play.newBuilder().setAction("approach").setItem(Long.toString(target.getReference())));
                decisions.add(actor.getX() + "," + actor.getY() + "/" + target.getX() + "," + target.getY()
                        + "/" + accepted.getDecision() + "/" + approach.getMessage());
                if (approach.getMessage().equals("ACCEPTED")) {
                    waitForApproach(link, actor, target);
                } else {
                    Thread.sleep(240);
                }
                continue;
            }
            var released = new int[1];
            await("scheduled strike against " + name, () -> {
                var state = play(link, Play.newBuilder().setCombatOrder(CombatOrder.newBuilder()
                        .setOperation(CombatOrder.Operation.STATUS).setOrderId(key))).getPlay().getCombatState();
                var outcome = state.getOutcomesList().stream().filter(hit -> hit.getOrderId().equals(key)).findFirst();
                if (outcome.isPresent()) {
                    released[0] = outcome.orElseThrow().getDamage();
                    decisions.add(outcome.orElseThrow().getDecision() + "/" + released[0]);
                }
                return outcome.isPresent();
            }, 4);
            damage += released[0];
        }
        require(damage >= health, "confirmed effective damage defeated " + name + " (" + damage + "/" + health + ") " + decisions);
        Thread.sleep(350);
    }

    /**
     * Allow the authoritative walk to advance before replacing it with a new approach request.
     * @param link current account connection
     * @param before exact actor position before issuing movement
     * @param target original independently identified opponent
     * @throws Exception if a fresh confirmed frame cannot be read
     */
    private static void waitForApproach(AccountLink link, VisibleActor before, VisibleActor target) throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (System.nanoTime() < end) {
            var current = frame(link).getActorsList();
            var own = current.stream().filter(VisibleActor::getOwn).findFirst().orElseThrow();
            var enemy = current.stream().filter(actor -> actor.getReference() == target.getReference()).findFirst();
            if (own.getX() != before.getX() || own.getY() != before.getY() || enemy.isEmpty()
                    || Math.abs(own.getX() - enemy.orElseThrow().getX()) + Math.abs(own.getY() - enemy.orElseThrow().getY()) <= 1) {
                return;
            }
            Thread.sleep(40);
        }
    }

    /**
     * Resolve and collect an original private reward.
     * @param link account connection for the acting character
     * @param label expected released label
     * @return original private claim item ID
     * @throws Exception if the account request or fixture observation fails
     */
    private static String collect(AccountLink link, String label) throws Exception {
        var claim = loot(link).getEntriesList().stream().filter(entry -> entry.getLabel().equals(label)).findFirst()
                .orElseThrow(() -> new AssertionError("missing private claim " + label)).getId();
        var result = claim(link, claim, key());
        require(result.getMessage().equals("APPLIED") && result.getItem().equals(claim), "exact private claim " + label);
        return result.getItem();
    }

    /**
     * Read one page of this owner's current reward offers.
     * @param link account connection for the acting character
     * @return current owner's private reward offers
     * @throws Exception if the account request or fixture observation fails
     */
    private static LootExchange loot(AccountLink link) throws Exception {
        var answer = play(link, Play.newBuilder().setLoot(LootExchange.newBuilder().setCommand(LootExchange.Command.LIST)));
        require(answer.getPlay().hasLoot(), "private loot list: " + answer.getMessage());
        return answer.getPlay().getLoot();
    }

    /**
     * Confirm or retry an exact private loot order.
     * @param link account connection for the acting character
     * @param claim private reward claim identifier
     * @param order exact retry identifier for this operation
     * @return receipt for the exact submitted claim
     * @throws Exception if the account request or fixture observation fails
     */
    private static de.jadventure.facade.game.client.protocol.InventoryResult claim(AccountLink link, String claim, String order) throws Exception {
        return play(link, Play.newBuilder().setLoot(LootExchange.newBuilder().setCommand(LootExchange.Command.CLAIM)
                .setClaim(claim).setOrder(order))).getPlay().getLoot().getResult();
    }

    /**
     * Read checked dialogue at this personally released speaker.
     * @param link account connection for the acting character
     * @param speaker personally released interaction reference of the contact
     * @return released dialogue for the selected speaker
     * @throws Exception if the account request or fixture observation fails
     */
    private static QuestExchange talk(AccountLink link, long speaker) throws Exception {
        return quest(link, QuestExchange.newBuilder().setCommand(QuestExchange.Command.TALK).setSpeaker(speaker))
                .getPlay().getQuest();
    }

    /**
     * Confirm one ordinary server-issued quest preview and return its original result.
     * @param link account connection for the acting character
     * @param speaker personally released interaction reference of the contact
     * @param choice typed operation selected from the released dialogue
     * @param id quest definition identifier, or empty when the action has none
     * @param run exact quest run identifier, or empty before admission
     * @return confirmed quest decision
     * @throws Exception if the account request or fixture observation fails
     */
    private static QuestDecision choice(AccountLink link, long speaker, Choice choice, String id, String run) throws Exception {
        await("quest contact available after effective combat", () -> frame(link).getActorsList().stream()
                .filter(VisibleActor::getOwn).anyMatch(actor -> !actor.getCombatLocked()), 18);
        var options = talk(link, speaker).getOptionsList();
        require(options.stream().anyMatch(option -> option.getChoice() == choice
                        && (id.isEmpty() || option.getQuest().equals(id)) && (run.isEmpty() || option.getRun().equals(run))),
                "ordinary contact opened for " + choice + " " + id + " " + run + "; options=" + options);
        var preview = quest(link, QuestExchange.newBuilder().setCommand(QuestExchange.Command.PREVIEW)
                .setSpeaker(speaker).setChoice(choice).setQuest(id).setRun(run));
        require(preview.getPlay().getQuest().hasOffer(), "quest preview " + choice + " " + id + ": " + preview.getMessage());
        var result = quest(link, QuestExchange.newBuilder().setCommand(QuestExchange.Command.CONFIRM)
                .setOfferId(preview.getPlay().getQuest().getOffer().getId()).setOrder(key()));
        require(result.getPlay().getQuest().getDecision().getChoice() == choice, "confirmed quest: " + result.getMessage());
        return result.getPlay().getQuest().getDecision();
    }

    /**
     * Read one's own quest book.
     * @param link account connection for the acting character
     * @return current character's quest journal
     * @throws Exception if the account request or fixture observation fails
     */
    private static QuestExchange quests(AccountLink link) throws Exception {
        return quest(link, QuestExchange.newBuilder().setCommand(QuestExchange.Command.JOURNAL)).getPlay().getQuest();
    }

    /**
     * Confirm a real single-line shop cart after receiving and retaining its exact quote.
     * @param link account connection for the acting character
     * @param speaker personally released interaction reference of the contact
     * @param direction purchase or sale direction
     * @param piece exact piece identifier released for the operation
     * @return confirmed merchant exchange
     * @throws Exception if the account request or fixture observation fails
     */
    private static MarketExchange cart(AccountLink link, long speaker, MarketSelection.Direction direction, String piece) throws Exception {
        var quote = trade(link, MarketExchange.newBuilder().setCommand(MarketExchange.Command.PREVIEW).setMerchant(speaker)
                .addSelections(MarketSelection.newBuilder().setDirection(direction).setPiece(piece)));
        require(!quote.getQuote().isEmpty() && quote.getPiecesCount() == 1, "private non-mutating merchant preview");
        return trade(link, MarketExchange.newBuilder().setCommand(MarketExchange.Command.CONFIRM).setQuote(quote.getQuote()).setOrder(key()));
    }

    /**
     * Read one typed private merchant result.
     * @param link account connection for the acting character
     * @param request generated request fields to send
     * @return typed private market result
     * @throws Exception if the account request or fixture observation fails
     */
    private static MarketExchange trade(AccountLink link, MarketExchange.Builder request) throws Exception {
        var reply = market(link, request);
        require(reply.getPlay().hasMarket(), "market " + request.getCommand() + ": " + reply.getMessage());
        return reply.getPlay().getMarket();
    }

    /**
     * Use the generated private market command over an ordinary account connection.
     * @param link account connection for the acting character
     * @param request generated request fields to send
     * @return account reply carrying the market result or refusal
     * @throws Exception if the account request or fixture observation fails
     */
    private static Account market(AccountLink link, MarketExchange.Builder request) throws Exception {
        return play(link, Play.newBuilder().setMarket(request));
    }

    /**
     * Use the generated private quest command over an ordinary account connection.
     * @param link account connection for the acting character
     * @param request generated request fields to send
     * @return account reply for the private quest request
     * @throws Exception if the account request or fixture observation fails
     */
    private static Account quest(AccountLink link, QuestExchange.Builder request) throws Exception {
        return play(link, Play.newBuilder().setAction("quest").setQuest(request));
    }

    /**
     * Use a normal generated workshop command.
     * @param link account connection for the acting character
     * @param request generated request fields to send
     * @return typed workshop result
     * @throws Exception if the account request or fixture observation fails
     */
    private static CraftExchange craft(AccountLink link, CraftExchange.Builder request) throws Exception {
        var reply = play(link, Play.newBuilder().setCraft(request));
        require(reply.getPlay().hasCraft(), "craft " + request.getOperation() + ": " + reply.getMessage());
        return reply.getPlay().getCraft();
    }

    /**
     * Use the authoritative fresh view to avoid treating a missing delta as an observation.
     * @param link account connection for the acting character
     * @return complete play frame for the current authorized visit
     * @throws Exception if the account request or fixture observation fails
     */
    private static Play frame(AccountLink link) throws Exception {
        return link.request(op("frame").setPlay(Play.newBuilder().setBase(0))).getPlay();
    }

    /**
     * Send a normal private play request.
     * @param link account connection for the acting character
     * @param request generated request fields to send
     * @return account reply for the generated play request
     * @throws Exception if the account request or fixture observation fails
     */
    private static Account play(AccountLink link, Play.Builder request) throws Exception {
        return link.request(op("play").setPlay(request));
    }

    /**
     * Enter the selected character using only the ordinary account path and existing roster.
     * @param link account connection for the acting character
     * @param login synthetic account login
     * @param name synthetic character name
     * @param create whether to create the account and its first character
     * @throws Exception if the account request or fixture observation fails
     */
    private static void enter(AccountLink link, String login, String name, boolean create) throws Exception {
        if (create) {
            expect(link, op("register").setLogin(login).setPassword(PASSWORD), "REGISTERED");
        }
        var result = expect(link, op("login").setLogin(login).setPassword(PASSWORD), "SIGNED_IN");
        if (create) {
            result = expect(link, op("create").setRoster(Roster.newBuilder().setName(name).setRace("human")), "CHARACTER_CREATED");
        }
        expect(link, op("select").setRoster(Roster.newBuilder().setSelected(result.getRoster().getHeroes(0).getId())),
                "CHARACTER_SELECTED");
        expect(link, op("enter"), "ENTERED");
    }

    /**
     * Check the precise result of an account lifecycle command.
     * @param link account connection for the acting character
     * @param request generated request fields to send
     * @param message expected account status text
     * @return matched account reply
     * @throws Exception if the account request or fixture observation fails
     */
    private static Account expect(AccountLink link, Account.Builder request, String message) throws Exception {
        var reply = link.request(request);
        require(reply.getMessage().equals(message), request.getOperation() + " expected " + message + ", got " + reply.getMessage());
        return reply;
    }

    /**
     * Start a generated account command.
     * @param operation generated account operation name
     * @return account builder with its operation set
     */
    private static Account.Builder op(String operation) {
        return Account.newBuilder().setOperation(operation);
    }

    /**
     * Use a fresh exact retry key for an independent action.
     * @return fresh UUID string for an independent operation
     */
    private static String key() {
        return UUID.randomUUID().toString();
    }

    /**
     * Poll ordinary server requests within the probe's deadline.
     * @param description diagnostic context for a failed check
     * @param condition fixture condition that must become true
     * @param seconds maximum wait in seconds
     * @throws Exception if a condition read fails or polling is interrupted
     */
    private static void await(String description, Condition condition, int seconds) throws Exception {
        long until = System.nanoTime() + Duration.ofSeconds(seconds).toNanos();
        while (System.nanoTime() < until) {
            if (condition.met()) {
                return;
            }
            Thread.sleep(35);
        }
        throw new AssertionError("timeout awaiting " + description);
    }

    /**
     * Throw a concrete probe failure without dumping any private account fields.
     * @param passed whether the fixture produced its expected result
     * @param description diagnostic context for a failed check
     */
    private static void require(boolean passed, String description) {
        if (!passed) {
            throw new AssertionError(description);
        }
    }

    /** One condition checked through the normal account request path. */
    @FunctionalInterface
    private interface Condition {
        /**
         * Query the current state through the account connection.
         * @return whether the expected result has arrived
         * @throws Exception if the checked account request fails
         */
        boolean met() throws Exception;
    }
}
