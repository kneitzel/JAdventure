package de.jadventure.client;

import com.google.protobuf.Struct;
import de.jadventure.application.world.ObjectManagement;
import de.jadventure.application.world.Persistence;
import de.jadventure.application.world.Store;
import de.jadventure.application.world.WorldMaps;
import de.jadventure.business.world.area.AreaId;
import de.jadventure.business.world.area.Zone;
import de.jadventure.business.world.item.ItemPiece;
import de.jadventure.business.world.item.ItemTemplate;
import de.jadventure.business.world.player.Player;
import de.jadventure.business.world.quest.FactionIncident;
import de.jadventure.business.world.quest.FactionProtection;
import de.jadventure.business.world.quest.QuestBook;
import de.jadventure.business.world.trade.Market;
import de.jadventure.business.world.trade.TradeReceipt;
import de.jadventure.business.world.trade.TradeRules;
import de.jadventure.business.world.trade.Wallet;
import de.jadventure.facade.game.client.protocol.Account;
import de.jadventure.facade.game.client.protocol.MarketExchange;
import de.jadventure.facade.game.client.protocol.MarketExchange.Command;
import de.jadventure.facade.game.client.protocol.MarketSelection;
import de.jadventure.facade.game.client.protocol.Play;
import de.jadventure.facade.game.client.protocol.SocialWire;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Check shared merchant ownership, operator maintenance and area transfer with ordinary packaged account nodes.
 * All fixture snapshots and credentials belong to the isolated PostgreSQL cluster created by the runner.
 */
public final class ClusterMaintenanceProbe {
    /** Exact synthetic IDs for the stock pieces before either connection can bid. */
    private static final Path ITEMS = Path.of("maintenance-items");
    /** Exact original authenticated winner, its proposal, order and the independent follow-on order. */
    private static final Path CARTS = Path.of("maintenance-carts");
    /** Original receipt bytes before either server restarts. */
    private static final Path RECEIPT = Path.of("maintenance-receipt.pb");
    /** Exact later receipt bytes, saved again after recovery. */
    private static final Path FOLLOW_UP = Path.of("maintenance-followup.pb");
    /** Stable synthetic account names and labels reused through account entry. */
    private static final List<String> BUYERS = List.of("buyerfirst", "buyersecond");
    /** Existing owned public-zone market address. */
    private static final String MARKET = "market/west-bank";
    /** Exact public route to the other packaged node. */
    private static final String ROUTE = "zone:west-bank/bridge";
    /** Original fixture faction with separate ordinary buyer and warrant histories. */
    private static final String FACTION = "river-watch";
    /** Transferred synthetic public area, independent of both paid travel zones. */
    private static final String VAULT = "zone:vault-bank";

    /** Executable fixture only. */
    private ClusterMaintenanceProbe() { }

    /**
     * Execute one stage against the selected temporary profile.
     * @param args named stage, optional account port and optional checkout path
     * @throws Exception if a snapshot, operation or assertion cannot be completed
     */
    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "seed" -> seed();
            case "buy" -> buy(Integer.parseInt(args[1]));
            case "announce" -> announce(Integer.parseInt(args[1]), Path.of(args[2]));
            case "resume-market" -> resumeMarket(Integer.parseInt(args[1]));
            case "follow-up" -> followUp(Integer.parseInt(args[1]));
            case "restore-market" -> readRestored(Integer.parseInt(args[1]));
            case "transferred-area" -> transferredArea(Integer.parseInt(args[1]));
            default -> throw new IllegalArgumentException("Unknown maintenance fixture stage");
        }
    }

    /** Prepare the exact original area, stock and copied gate state before starting either node. */
    private static void seed() throws Exception {
        try (var operator = ClusterAccountProbe.open()) {
            var persistence = new Persistence(operator);
            var maps = new WorldMaps(new ObjectManagement(persistence));
            var vault = maps.openZone("map:vault-bank");
            vault.setGateOpen("sealed-gate", true);
            persistence.save(vault);
            ItemTemplate template = persistence.load("item/practice-shield");
            var first = new ItemPiece(template);
            var second = new ItemPiece(template);
            persistence.save(new Market("west-bank", new AreaId("zone:west-bank"), "merchant",
                    List.of(new Market.Rate("item:practice-shield", 2, -1)), List.of(first, second),
                    Optional.of(new TradeRules(FACTION, List.of()))));
            Files.write(ITEMS, List.of(first.pieceId().toString(), second.pieceId().toString()));
        }
    }

    /**
     * Have two independent account visits confirm quotes for the same original physical piece.
     * @param node current source of public-zone merchant authority
     * @throws Exception if either actual request, snapshot or receipt cannot be checked
     */
    private static void buy(int node) throws Exception {
        String piece = Files.readAllLines(ITEMS).getFirst();
        try (var first = AccountLink.personal(node); var second = AccountLink.personal(node);
             var operator = ClusterAccountProbe.open(); var workers = Executors.newFixedThreadPool(2)) {
            var persistence = new Persistence(operator);
            var firstId = account(first, 0, true);
            var secondId = account(second, 1, true);
            persistence.save(new Wallet("hero-" + firstId, 5));
            persistence.save(new Wallet("hero-" + secondId, 5));
            var firstQuote = preview(first, piece);
            var secondQuote = preview(second, piece);
            String firstOrder = UUID.randomUUID().toString();
            String secondOrder = UUID.randomUUID().toString();
            var gate = new CountDownLatch(1);
            var one = workers.submit(() -> {
                gate.await();
                return confirm(first, firstQuote, firstOrder);
            });
            var two = workers.submit(() -> {
                gate.await();
                return confirm(second, secondQuote, secondOrder);
            });
            gate.countDown();
            var received = one.get(10, TimeUnit.SECONDS);
            var other = two.get(10, TimeUnit.SECONDS);
            require(received.getPlay().hasMarket() != other.getPlay().hasMarket(), "the limited original piece admits one winner");
            int winner = received.getPlay().hasMarket() ? 0 : 1;
            var result = expectTrade(winner == 0 ? received : other);
            verifyPiece(result, piece, "confirmed owner receives the original stock ID");
            Files.write(CARTS, List.of(Integer.toString(winner), winner == 0 ? firstId : secondId,
                    winner == 0 ? secondId : firstId, result.getOrder(), result.getQuote(), UUID.randomUUID().toString()));
            Files.write(RECEIPT, result.toByteArray());
            Wallet winnerWallet = persistence.load("wallet/hero-" + (winner == 0 ? firstId : secondId));
            Wallet otherWallet = persistence.load("wallet/hero-" + (winner == 0 ? secondId : firstId));
            require(winnerWallet.balance() == 3 && otherWallet.balance() == 5, "only the successful contention debits the wallet");
            ClusterAccountProbe.expect(first, op("logout"), "SIGNED_OUT");
            ClusterAccountProbe.expect(second, op("logout"), "SIGNED_OUT");
        }
        System.out.println("CLUSTER_MAINTENANCE_P276_CONTENTION_OK one-piece one-debit");
    }

    /**
     * Announce while a follow-up preview is open, then confirm that it cannot create a new booking at the cutoff.
     * @param node current merchant node
     * @param checkout checkout with the installed database command
     * @throws Exception if the cutoff, client notice or refusal is not observed
     */
    private static void announce(int node, Path checkout) throws Exception {
        var record = Files.readAllLines(CARTS);
        String piece = Files.readAllLines(ITEMS).getLast();
        int winner = Integer.parseInt(record.get(0));
        try (var owner = AccountLink.personal(node); var unrelated = AccountLink.personal(node);
             var petitioner = AccountLink.personal(node); var operator = ClusterAccountProbe.open()) {
            account(owner, winner, false);
            account(unrelated, 1 - winner, false);
            String quote = preview(unrelated, piece);
            String travel = UUID.randomUUID().toString();
            var traveler = unrelated.request(travel("travel-preview", travel, ROUTE)).getMessage().equals("TRAVEL_QUOTED")
                    ? unrelated : owner;
            if (traveler == owner) {
                ClusterAccountProbe.expect(traveler, travel("travel-preview", travel, ROUTE), "TRAVEL_QUOTED");
            }
            var persistence = new Persistence(operator);
            String petitionerId = ClusterAccountProbe.account(petitioner, "petitioner", "River Petitioner", true);
            var payments = preparePayments(petitioner, operator, petitionerId);
            Instant cutoff = Instant.now().plusSeconds(10);
            var command = new ProcessBuilder(checkout.resolve("scripts/world-database").toString(),
                    "cluster-maintenance-announce", cutoff.toString()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            var notice = new String(command.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip();
            require(command.waitFor(15, TimeUnit.SECONDS) && command.exitValue() == 0 && notice.startsWith("MAINTENANCE_ANNOUNCED "),
                    "the operator durably announces a future cutoff");
            Files.writeString(Path.of("maintenance-identity"), notice.split(" ")[1]);
            long deadline = System.nanoTime() + Duration.ofSeconds(18).toNanos();
            boolean announced = false;
            boolean closed = false;
            while (System.nanoTime() < deadline && !closed) {
                var action = SocialWire.text(Struct.newBuilder(), "action", "read");
                var response = owner.request(op(SocialWire.OPERATION).setSpecial(action));
                for (var message : response.getSpecial().getFieldsOrThrow("messages").getListValue().getValuesList()) {
                    String body = message.getStructValue().getFieldsOrThrow("body").getStringValue();
                    announced |= body.startsWith("CLUSTER_MAINTENANCE_ANNOUNCED ");
                    closed |= body.startsWith("CLUSTER_MAINTENANCE_CLOSED ");
                }
                if (!closed) {
                    Thread.sleep(100);
                }
            }
            require(announced && closed, "a current ordinary account sees the announced cutoff and the closing transition");
            var refused = confirm(unrelated, quote, record.get(5));
            require(refused.getMessage().equals("CLUSTER_MAINTENANCE"), "an outstanding unconfirmed selection cannot book after cutoff");
            long originalVisit = traveler.visit();
            ClusterAccountProbe.expect(traveler, travel("travel", travel, ROUTE), "CLUSTER_MAINTENANCE");
            ClusterAccountProbe.expect(traveler, travel("travel-receipt", travel, ""), "RECEIPT_UNAVAILABLE");
            require(traveler.visit() == originalVisit, "a fresh named departure does not withdraw its original visit");
            verifyPayments(petitioner, persistence, petitionerId, payments);
            var original = expectTrade(confirm(owner, record.get(4), record.get(3)));
            require(original.equals(MarketExchange.parseFrom(Files.readAllBytes(RECEIPT))), "exact original receipt remains available while closed");
            Market stock = persistence.load(MARKET);
            Wallet balance = persistence.load("wallet/hero-" + record.get(2));
            require(stock.stock().size() == 1 && stock.stock().getFirst().pieceId().toString().equals(piece)
                    && balance.balance() == 5, "the refused booking does not award or spend anything");
            ClusterAccountProbe.expect(owner, op("logout"), "SIGNED_OUT");
            ClusterAccountProbe.expect(unrelated, op("logout"), "SIGNED_OUT");
            ClusterAccountProbe.expect(petitioner, op("logout"), "SIGNED_OUT");
        }
        System.out.println("CLUSTER_MAINTENANCE_P276_CUTOFF_OK announced new-travel-refused new-payment-refused original-retained");
    }

    /**
     * Settle one original warrant and prepare a distinct payable warrant for the same ordinary account.
     * @param petitioner exact account whose authorized merchant actions are tested
     * @param store fixture operator's store connection
     * @param id petitioner's canonical roster identity
     * @return original private payment and the next quote to test after cutoff
     * @throws Exception if a snapshot or ordinary payment cannot be confirmed
     */
    private static Payments preparePayments(AccountLink petitioner, Store store, String id) throws Exception {
        var owner = "hero-" + id;
        var area = new AreaId("zone:west-bank");
        var terms = new FactionProtection(FACTION, 1, 1);
        var occurred = Instant.now();
        var paid = new FactionIncident(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), area, terms, occurred, Optional.empty());
        var open = new FactionIncident(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), area, terms, occurred, Optional.empty());
        new Persistence(store).save(new Wallet(owner, 5));
        var first = new QuestBook("player:" + owner).report(paid);
        store.saveAll(Map.of(first.address(), first.attributes()));
        store.saveAll(Map.of(first.address(), first.report(open).attributes()));
        long merchant = merchantReference(petitioner);
        String paidQuote = restitutionQuote(petitioner, merchant, paid.identity());
        String paidOrder = UUID.randomUUID().toString();
        var result = expectTrade(market(petitioner, MarketExchange.newBuilder().setCommand(Command.CONFIRM_RESTITUTION)
                .setQuote(paidQuote).setOrder(paidOrder)));
        require(result.getRestitution().getOrder().equals(paidOrder), "pre-cutoff warrant payment confirms the original order");
        return new Payments(paidOrder, result, restitutionQuote(petitioner, merchant, open.identity()), UUID.randomUUID().toString());
    }

    /**
     * Prove that the new payment is refused while the original order remains privately readable.
     * @param petitioner authorized owner of both warrants
     * @param persistence fixture operator's store connection
     * @param id petitioner's canonical roster identity
     * @param expected original paid receipt and the unrelated pending quote
     * @throws Exception if the ordinary account operation or stored payment state cannot be checked
     */
    private static void verifyPayments(AccountLink petitioner, Persistence persistence, String id, Payments expected) throws Exception {
        var denied = market(petitioner, MarketExchange.newBuilder().setCommand(Command.CONFIRM_RESTITUTION)
                .setQuote(expected.newQuote()).setOrder(expected.newOrder()));
        require(denied.getMessage().equals("CLUSTER_MAINTENANCE"), "a new warrant payment cannot debit after cutoff");
        var receipt = expectTrade(market(petitioner, MarketExchange.newBuilder().setCommand(Command.RESTITUTION_RECEIPT)
                .setOrder(expected.paidOrder())));
        require(receipt.getRestitution().equals(expected.paid().getRestitution()), "original restitution remains available during cutoff");
        String owner = "hero-" + id;
        Wallet current = persistence.load("wallet/" + owner);
        QuestBook book = persistence.load(QuestBook.address("player:" + owner));
        require(current.balance() == 4 && book.incidents().stream().filter(incident -> incident.payment().isPresent()).count() == 1,
                "exactly the pre-cutoff restitution debits the original wallet");
    }

    /** Send an ordinary private restitution quote for the merchant and the selected warrant. */
    private static String restitutionQuote(AccountLink petitioner, long merchant, UUID incident) throws Exception {
        return expectTrade(market(petitioner, MarketExchange.newBuilder().setCommand(Command.PREVIEW_RESTITUTION)
                .setMerchant(merchant).setIncidentId(incident.toString()))).getQuote();
    }

    /** One original successful account action and a separately authorized prospective payment. */
    private record Payments(String paidOrder, MarketExchange paid, String newQuote, String newOrder) { }

    /** Read the original paid result through a fresh connection after both processes restart and the market moves. */
    private static void resumeMarket(int node) throws Exception {
        var record = Files.readAllLines(CARTS);
        try (var owner = AccountLink.personal(node); var operator = ClusterAccountProbe.open()) {
            account(owner, Integer.parseInt(record.get(0)), false);
            var original = expectTrade(confirm(owner, record.get(4), record.get(3)));
            require(original.equals(MarketExchange.parseFrom(Files.readAllBytes(RECEIPT))), "the original cart replays after restart and reassignment");
            Player saved = new Persistence(operator).load("player/hero-" + record.get(1));
            String piece = Files.readAllLines(ITEMS).getFirst();
            require(saved.ownership().possessions().carried().stream().anyMatch(item -> item.pieceId().toString().equals(piece)),
                    "winner retains the original item");
            ClusterAccountProbe.expect(owner, op("logout"), "SIGNED_OUT");
        }
    }

    /** Reconfirm the previously unbooked follow-up once with a fresh authorized quote and identical order UUID. */
    private static void followUp(int node) throws Exception {
        var record = Files.readAllLines(CARTS);
        var piece = Files.readAllLines(ITEMS).getLast();
        try (var owner = AccountLink.personal(node); var operator = ClusterAccountProbe.open()) {
            account(owner, 1 - Integer.parseInt(record.get(0)), false);
            var quote = preview(owner, piece);
            var original = expectTrade(confirm(owner, quote, record.get(5)));
            verifyPiece(original, piece, "the outstanding order can obtain the remaining original piece once after reopening");
            require(expectTrade(confirm(owner, quote, record.get(5))).equals(original), "the follow-up replay is exact");
            Market market = new Persistence(operator).load(MARKET);
            require(market.stock().isEmpty(), "neither of the two assigned pieces was offered again");
            Files.write(FOLLOW_UP, original.toByteArray());
            ClusterAccountProbe.expect(owner, op("logout"), "SIGNED_OUT");
        }
        System.out.println("CLUSTER_MAINTENANCE_P276_FOLLOWUP_OK original-order one-debit");
    }

    /** Read both original market receipts and checked ownership on the empty restored database. */
    private static void readRestored(int node) throws Exception {
        var record = Files.readAllLines(CARTS);
        try (var one = AccountLink.personal(node); var two = AccountLink.personal(node); var operator = ClusterAccountProbe.open()) {
            int first = Integer.parseInt(record.get(0));
            account(one, first, false);
            account(two, 1 - first, false);
            var original = expectTrade(confirm(one, record.get(4), record.get(3)));
            var next = MarketExchange.parseFrom(Files.readAllBytes(FOLLOW_UP));
            require(original.equals(MarketExchange.parseFrom(Files.readAllBytes(RECEIPT)))
                    && expectTrade(confirm(two, next.getQuote(), next.getOrder())).equals(next), "both original receipts survive backup and restore");
            var persistence = new Persistence(operator);
            var roots = List.of("hero-" + record.get(1), "hero-" + record.get(2));
            var items = Files.readAllLines(ITEMS);
            for (int i = 0; i < roots.size(); i++) {
                String owner = roots.get(i);
                String piece = items.get(i);
                Player saved = persistence.load("player/" + owner);
                Wallet wallet = persistence.load("wallet/" + owner);
                require(saved.ownership().possessions().carried().stream().anyMatch(item -> item.pieceId().toString().equals(piece))
                        && wallet.balance() == 3, "restored character owns its original piece and was debited once");
            }
            TradeReceipt receipt = persistence.load(TradeReceipt.address(UUID.fromString(record.get(3))));
            Market market = persistence.load(MARKET);
            require(receipt.order().toString().equals(record.get(3)) && market.stock().isEmpty(), "original receipt and exclusive stock are restored");
        }
        System.out.println("CLUSTER_MAINTENANCE_P276_RESTORE_OK original-market original-players original-ownership");
    }

    /** Confirm that the assigned target uses the captured area's genuine state through the normal account entry path. */
    private static void transferredArea(int port) throws Exception {
        try (var owner = AccountLink.personal(port); var operator = ClusterAccountProbe.open()) {
            ClusterAccountProbe.account(owner, "targetvisitor", "Target Visitor", true);
            var frame = ClusterAccountProbe.expect(owner, op("frame"), "").getPlay();
            Zone vault = new Persistence(operator).load(VAULT.replace(':', '/'));
            require(frame.hasTerrain() && vault.isGateOpen("sealed-gate"), "target plays with the transferred and saved gate state");
        }
    }

    /** Obtain the personally reachable merchant's exact quote for one original stock identity. */
    private static String preview(AccountLink buyer, String piece) throws Exception {
        var selection = MarketSelection.newBuilder().setDirection(MarketSelection.Direction.BUY).setPiece(piece);
        return expectTrade(market(buyer, MarketExchange.newBuilder().setCommand(Command.PREVIEW)
                .setMerchant(merchantReference(buyer)).addSelections(selection))).getQuote();
    }

    /** Read this visit's personally visible reference for the fixture merchant. */
    private static long merchantReference(AccountLink buyer) throws Exception {
        var frame = ClusterAccountProbe.expect(buyer, op("frame"), "").getPlay();
        return frame.getActorsList().stream().filter(actor -> actor.getName().equals("River Merchant"))
                .mapToLong(actor -> actor.getReference()).filter(reference -> reference > 0).findFirst().orElseThrow();
    }

    /** Send the exact quote and original stable order without imposing the expected response on the loser. */
    private static Account confirm(AccountLink account, String quote, String order) throws Exception {
        return market(account, MarketExchange.newBuilder().setCommand(Command.CONFIRM).setQuote(quote).setOrder(order));
    }

    /** Send one ordinary generated merchant command for the exact authorized account. */
    private static Account market(AccountLink account, MarketExchange.Builder request) throws Exception {
        return account.request(op("play").setPlay(Play.newBuilder().setMarket(request)));
    }

    /** Prepare a generated account command with the original named route or an empty receipt path. */
    private static Account.Builder travel(String action, String order, String route) {
        return op("play").setPlay(Play.newBuilder().setAction(action).setActionId(order).setItem(route));
    }

    /** Read a successful owner-only quote or original receipt. */
    private static MarketExchange expectTrade(Account response) {
        require(response.getPlay().hasMarket(), "expected a market response, received " + response.getMessage());
        return response.getPlay().getMarket();
    }

    /** Check the transferred piece and commission from the original durable statement. */
    private static void verifyPiece(MarketExchange result, String piece, String label) {
        require(result.getPiecesCount() == 1 && result.getPieces(0).getSelection().getPiece().equals(piece)
                && result.getPaid() == 2 && result.getBalance() == 3, label);
    }

    /** Enter the original ordinary character or create the exact disposable buyer. */
    private static String account(AccountLink link, int index, boolean create) throws Exception {
        return ClusterAccountProbe.account(link, BUYERS.get(index), index == 0 ? "Buyer First" : "Buyer Second", create);
    }

    /** Build the requested generated account operation. */
    private static Account.Builder op(String command) {
        return ClusterAccountProbe.op(command);
    }

    /** Stop execution at the original domain assertion if the fixture drifts. */
    private static void require(boolean valid, String label) {
        if (!valid) {
            throw new AssertionError(label);
        }
    }
}
